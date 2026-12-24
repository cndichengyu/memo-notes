package com.memo.notes.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.memo.notes.NotesApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException

data class ReleaseInfo(
    val tag: String,
    val version: String,
    val versionCode: Int = 0,
    val title: String,
    val notes: String,
    val publishedDate: String,
    val htmlUrl: String,
    val apkName: String?,
    val apkUrl: String?,
    val apkSize: Long,
    val apkSha256: String?,
    val mirrors: List<String> = emptyList(),
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val currentVersion: String, val checkedAt: Long) : UpdateState
    data class Available(val release: ReleaseInfo) : UpdateState
    data class Downloading(
        val release: ReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val progress: Float?,
        val speedBytesPerSec: Long,
        val routeLabel: String = "",
        val threads: Int = 1,
    ) : UpdateState
    data class ReadyToInstall(val release: ReleaseInfo, val apkFile: File) : UpdateState
    data class Error(val message: String, val release: ReleaseInfo? = null) : UpdateState
}

enum class InstallLaunchResult {
    LAUNCHED,
    NEEDS_PERMISSION,
    FAILED,
}

/**
 * 极速应用内更新管理器：
 * 1. 多源检测：优先从官网 `version.json` 与 jsDelivr CDN 快速获取版本信息，失败自动回退 GitHub Releases API；
 * 2. 并发测速选优：对国内高速加速节点与官方直链并发发起轻量 Range 探测（校验 PK 魔数），自动锁定最快可用线路；
 * 3. 4 线程 HTTP Range 分片并发下载：满速写入 RandomAccessFile，单流不支持分片或节点异常时自动无感降级/切线；
 * 4. 严格 PK 魔数 + 精确字节数 + SHA-256 完整性校验，适配 Android 8.0+ 未知来源权限授权后自动续装；
 * 5. 默认关闭启动自动检查更新，尊重完全离线原则。
 */
object AppUpdateManager {
    private const val PREFS = "settings"
    private const val KEY_AUTO_CHECK = "update_auto_check"
    private const val KEY_IGNORED_VER = "update_ignored_ver"
    private const val KEY_LAST_AUTO_CHECK = "update_last_auto_check"
    private const val AUTO_CHECK_INTERVAL_MS = 12L * 3600_000L
    private const val CHUNK_THREADS = 4

    const val WEBSITE_URL = "https://cndichengyu.github.io/memo-notes/"
    private const val REPO_RELEASES_URL = "https://github.com/cndichengyu/memo-notes/releases"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/cndichengyu/memo-notes/releases/latest"

    private val VERSION_JSON_SOURCES = listOf(
        "https://cndichengyu.github.io/memo-notes/version.json",
        "https://fastly.jsdelivr.net/gh/cndichengyu/memo-notes@main/docs/version.json",
        "https://cdn.jsdelivr.net/gh/cndichengyu/memo-notes@main/docs/version.json",
    )

    private val BUILTIN_PROXY_PREFIXES = listOf(
        "https://gh-proxy.org/",
        "https://gh-proxy.com/",
        "https://hk.gh-proxy.org/",
        "https://gh.ddlc.top/",
        "https://git.yylx.win/",
    )

    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set

    var autoCheckEnabled by mutableStateOf(false)
        private set

    var ignoredVersion by mutableStateOf("")
        private set

    /** 本次会话中用户手动关闭首页横幅后不再反复弹出（设置中仍可见红点） */
    var homeBannerDismissed by mutableStateOf(false)
        private set

    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private val activeDownloadCalls = CopyOnWriteArrayList<Call>()
    @Volatile
    private var downloadCancelled = false
    @Volatile
    private var pendingInstallFile: File? = null

    private val apiHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val probeHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(4000, TimeUnit.MILLISECONDS)
            .readTimeout(4000, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val downloadHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            // 使用 HTTP/1.1 让 4 个分片各自建立独立 TCP 连接，避免代理节点单连接 HTTP/2 复用限速或队头阻塞
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        autoCheckEnabled = p.getBoolean(KEY_AUTO_CHECK, false)
        ignoredVersion = p.getString(KEY_IGNORED_VER, "").orEmpty()
    }

    fun updateAutoCheck(context: Context, enabled: Boolean) {
        autoCheckEnabled = enabled
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_CHECK, enabled).apply()
        if (enabled) {
            homeBannerDismissed = false
            checkOnStartupIfEnabled(context, force = true)
        }
    }

    fun ignoreVersion(context: Context, version: String) {
        val clean = normalizeVersion(version)
        ignoredVersion = clean
        homeBannerDismissed = true
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_IGNORED_VER, clean).apply()
    }

    fun dismissHomeBanner() {
        homeBannerDismissed = true
    }

    /** 读取当前已安装 APK 的版本名（如 "1.6.0"） */
    fun currentVersionName(context: Context): String {
        val pm = context.applicationContext.packageManager
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
        }.getOrNull()
        return info?.versionName?.takeIf { it.isNotBlank() } ?: "1.0.0"
    }

    fun currentVersionCode(context: Context): Long {
        val pm = context.applicationContext.packageManager
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
        }.getOrNull() ?: return 0L
        return PackageInfoCompat.getLongVersionCode(info)
    }

    /** 当前是否已检测到未忽略的新版本 */
    val availableRelease: ReleaseInfo?
        get() = when (val s = state) {
            is UpdateState.Available -> s.release
            is UpdateState.Downloading -> s.release
            is UpdateState.ReadyToInstall -> s.release
            else -> null
        }

    val hasUnignoredUpdate: Boolean
        get() {
            val rel = availableRelease ?: return false
            return rel.version != ignoredVersion
        }

    val homeBannerRelease: ReleaseInfo?
        get() = if (!homeBannerDismissed && hasUnignoredUpdate) availableRelease else null

    /** 清理已完成安装或残缺的旧版本缓存 APK */
    fun cleanupOldApks(context: Context) {
        val dir = updatesDir(context)
        if (!dir.exists()) return
        val current = currentVersionName(context)
        dir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".tmp") || file.name.endsWith(".part")) {
                file.delete()
            } else if (file.name.endsWith(".apk")) {
                val ver = extractVersionFromFileName(file.name)
                if (ver == null || compareVersions(ver, current) <= 0) {
                    file.delete()
                }
            }
        }
    }

    /** 仅当用户主动开启「启动时自动检查更新」时执行节流后台检查 */
    fun checkOnStartupIfEnabled(context: Context, force: Boolean = false) {
        if (!autoCheckEnabled) return
        val ctx = context.applicationContext
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = p.getLong(KEY_LAST_AUTO_CHECK, 0L)
        if (!force && now - last < AUTO_CHECK_INTERVAL_MS) return
        if (!hasNetwork(ctx)) return
        p.edit().putLong(KEY_LAST_AUTO_CHECK, now).apply()
        checkForUpdate(ctx, manual = false)
    }

    /** 多源检查最新版本（官网 version.json → jsDelivr CDN → GitHub Releases API） */
    fun checkForUpdate(context: Context, manual: Boolean) {
        val ctx = context.applicationContext
        if (state is UpdateState.Checking || state is UpdateState.Downloading) return
        if (!hasNetwork(ctx)) {
            if (manual) state = UpdateState.Error("当前无可用网络连接")
            return
        }
        checkJob?.cancel()
        checkJob = NotesApp.instance.appScope.launch {
            if (manual) state = UpdateState.Checking
            val current = currentVersionName(ctx)
            val currentCode = currentVersionCode(ctx)
            val result = withContext(Dispatchers.IO) {
                runCatching { fetchLatestRelease(current) }
            }
            result.fold(
                onSuccess = { release ->
                    val newer = isNewerRelease(release, currentCode, current)
                    if (newer) {
                        val cached = findValidCachedApk(ctx, release)
                        if (manual && release.version == ignoredVersion) {
                            ignoredVersion = ""
                            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_IGNORED_VER).apply()
                        }
                        if (!manual && release.version == ignoredVersion) {
                            return@fold
                        }
                        homeBannerDismissed = false
                        state = if (cached != null) {
                            AppChangelog.recordPendingOtaRelease(ctx, release)
                            UpdateState.ReadyToInstall(release, cached)
                        } else {
                            UpdateState.Available(release)
                        }
                    } else {
                        if (manual) {
                            state = UpdateState.UpToDate(current, System.currentTimeMillis())
                        }
                    }
                },
                onFailure = { e ->
                    if (e is CancellationException) throw e
                    if (manual) {
                        state = UpdateState.Error(friendlyNetworkError(e))
                    }
                },
            )
        }
    }

    /** 自动测速优选国内加速节点 + 4 线程分片高速下载 APK（支持无感回退与 SHA-256 校验） */
    fun startDownload(context: Context, release: ReleaseInfo) {
        val ctx = context.applicationContext
        val candidates = buildCandidateUrls(release)
        if (candidates.isEmpty()) {
            state = UpdateState.Error("当前版本未提供 APK 下载地址，请点击「浏览器打开」下载", release)
            return
        }
        if (state is UpdateState.Downloading) return
        if (!hasNetwork(ctx)) {
            state = UpdateState.Error("当前无可用网络连接", release)
            return
        }

        // 若本地已有完整校验通过的安装包，直接就绪免重复下载
        val existing = findValidCachedApk(ctx, release)
        if (existing != null) {
            state = UpdateState.ReadyToInstall(release, existing)
            return
        }

        downloadCancelled = false
        cancelActiveCalls()
        downloadJob?.cancel()
        downloadJob = NotesApp.instance.appScope.launch {
            val expectedTotal = release.apkSize.coerceAtLeast(0L)
            state = UpdateState.Downloading(
                release = release,
                downloadedBytes = 0L,
                totalBytes = expectedTotal,
                progress = null,
                speedBytesPerSec = 0L,
                routeLabel = "正在测速优选最快国内节点…",
                threads = 1,
            )
            val result = withContext(Dispatchers.IO) {
                runCatching { downloadWithMirrorRanking(ctx, release, candidates) }
            }
            cancelActiveCalls()
            result.fold(
                onSuccess = { apkFile ->
                    AppChangelog.recordPendingOtaRelease(ctx, release)
                    state = UpdateState.ReadyToInstall(release, apkFile)
                },
                onFailure = { e ->
                    if (e is CancellationException || downloadCancelled) {
                        state = UpdateState.Available(release)
                        if (e is CancellationException) throw e
                    } else {
                        state = UpdateState.Error(friendlyNetworkError(e), release)
                    }
                },
            )
        }
    }

    /** 取消正在进行的 APK 下载（立刻中止所有并发连接） */
    fun cancelDownload() {
        val cur = state as? UpdateState.Downloading ?: return
        downloadCancelled = true
        cancelActiveCalls()
        downloadJob?.cancel()
        downloadJob = null
        state = UpdateState.Available(cur.release)
    }

    /** 拉起系统包安装器；若尚未开启「允许安装未知应用」则返回 [InstallLaunchResult.NEEDS_PERMISSION] */
    fun installApk(context: Context, apkFile: File): InstallLaunchResult {
        if (!apkFile.exists() || apkFile.length() <= 0L) return InstallLaunchResult.FAILED
        availableRelease?.let { AppChangelog.recordPendingOtaRelease(context, it) }
        if (!context.packageManager.canRequestPackageInstalls()) {
            pendingInstallFile = apkFile
            return InstallLaunchResult.NEEDS_PERMISSION
        }
        pendingInstallFile = null
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            InstallLaunchResult.LAUNCHED
        }.getOrElse { InstallLaunchResult.FAILED }
    }

    /** 跳转到本应用的「允许安装未知应用」系统设置页 */
    fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    /** 从系统授权页返回后，若已获得安装权限则自动继续拉起安装器 */
    fun onAppResume(context: Context) {
        val pending = pendingInstallFile ?: return
        if (!pending.exists()) {
            pendingInstallFile = null
            return
        }
        if (context.packageManager.canRequestPackageInstalls()) {
            installApk(context, pending)
        }
    }

    /** 浏览器兜底打开页面（优先官网高速下载或 GitHub Releases） */
    fun openInBrowser(context: Context, url: String = WEBSITE_URL) {
        val target = url.ifBlank { WEBSITE_URL }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    // ---------------------------------------------------------------- 多源版本检测

    private fun fetchLatestRelease(currentVersion: String): ReleaseInfo {
        val ts = System.currentTimeMillis()
        var versionJsonBest: ReleaseInfo? = null
        for (src in VERSION_JSON_SOURCES) {
            val parsed = runCatching { fetchFromVersionJson("$src?t=$ts", currentVersion) }.getOrNull()
            if (parsed != null) {
                versionJsonBest = parsed
                break
            }
        }
        if (versionJsonBest != null) return versionJsonBest
        return fetchFromGitHubApi(currentVersion)
    }

    private fun fetchFromVersionJson(url: String, currentVersion: String): ReleaseInfo {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .header("User-Agent", "MemoNotes-Android/$currentVersion")
            .get()
            .build()
        apiHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body?.string().orEmpty()
            if (body.isBlank()) throw IOException("version.json 为空")
            return parseVersionJson(body)
        }
    }

    internal fun parseVersionJson(jsonText: String): ReleaseInfo {
        val root = JSONObject(jsonText)
        val rawVer = root.optString("versionName").trim()
        val version = normalizeVersion(rawVer)
        val apkUrl = root.optString("apkUrl").trim().takeIf { it.isNotBlank() }
        if (version.isBlank() || apkUrl == null) throw IOException("version.json 缺少必要字段")
        val tag = root.optString("tag").trim().ifBlank { "v$version" }
        val mirrors = buildList {
            val arr = root.optJSONArray("mirrors")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val m = arr.optString(i).trim()
                    if (m.isNotEmpty()) add(m)
                }
            }
        }
        val sha = root.optString("apkSha256").trim().lowercase(Locale.US).takeIf { it.length == 64 }
        return ReleaseInfo(
            tag = tag,
            version = version,
            versionCode = root.optInt("versionCode", 0),
            title = root.optString("title").trim().ifBlank { tag },
            notes = formatReleaseNotes(root.optString("notes")),
            publishedDate = root.optString("publishedDate").trim().take(10),
            htmlUrl = root.optString("releaseUrl").trim().ifBlank { REPO_RELEASES_URL },
            apkName = root.optString("apkName").trim().takeIf { it.isNotBlank() } ?: "memo-notes-v$version.apk",
            apkUrl = apkUrl,
            apkSize = root.optLong("apkSize", 0L).coerceAtLeast(0L),
            apkSha256 = sha,
            mirrors = mirrors,
        )
    }

    private fun fetchFromGitHubApi(currentVersion: String): ReleaseInfo {
        val request = Request.Builder()
            .url(LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "MemoNotes-Android/$currentVersion")
            .get()
            .build()

        apiHttp.newCall(request).execute().use { resp ->
            if (resp.code == 403 || resp.code == 429) {
                throw IOException("GitHub 访问过于频繁（${resp.code}），请稍后再试或点击「浏览器查看」")
            }
            if (!resp.isSuccessful) {
                throw IOException("检查更新失败（HTTP ${resp.code}），请稍后重试")
            }
            val body = resp.body?.string().orEmpty()
            if (body.isBlank()) throw IOException("未获取到版本信息，请稍后重试")
            return parseReleaseJson(body)
        }
    }

    internal fun parseReleaseJson(jsonText: String): ReleaseInfo {
        val root = JSONObject(jsonText)
        val tag = root.optString("tag_name").trim()
        if (tag.isBlank()) throw IOException("版本信息格式异常")
        val version = normalizeVersion(tag)
        val title = root.optString("name").trim().ifBlank { tag }
        val rawBody = root.optString("body").orEmpty()
        val published = root.optString("published_at").take(10)
        val htmlUrl = root.optString("html_url").trim().ifBlank { REPO_RELEASES_URL }

        var apkName: String? = null
        var apkUrl: String? = null
        var apkSize = 0L
        var apkSha256: String? = null

        val assets = root.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name").trim()
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkName = name
                    apkUrl = a.optString("browser_download_url").trim().takeIf { it.isNotBlank() }
                    apkSize = a.optLong("size", 0L).coerceAtLeast(0L)
                    val digest = a.optString("digest").trim()
                    if (digest.startsWith("sha256:", ignoreCase = true)) {
                        apkSha256 = digest.substringAfter(':').trim().lowercase(Locale.US)
                            .takeIf { it.length == 64 }
                    }
                    break
                }
            }
        }
        if (apkSha256 == null) {
            apkSha256 = Regex("SHA-256[^0-9a-fA-F]{1,8}([0-9a-fA-F]{64})", RegexOption.IGNORE_CASE)
                .find(rawBody)?.groupValues?.get(1)?.lowercase(Locale.US)
        }

        return ReleaseInfo(
            tag = tag,
            version = version,
            versionCode = 0,
            title = title,
            notes = formatReleaseNotes(rawBody),
            publishedDate = published,
            htmlUrl = htmlUrl,
            apkName = apkName,
            apkUrl = apkUrl,
            apkSize = apkSize,
            apkSha256 = apkSha256,
        )
    }

    // ---------------------------------------------------------------- 多节点并发测速 + 4 线程分片下载

    internal fun buildCandidateUrls(release: ReleaseInfo): List<String> {
        val seen = LinkedHashSet<String>()
        release.mirrors.forEach { u -> if (u.isNotBlank()) seen += u.trim() }
        val primary = release.apkUrl?.trim().orEmpty()
        if (primary.startsWith("https://github.com/")) {
            BUILTIN_PROXY_PREFIXES.forEach { prefix -> seen += "$prefix$primary" }
        }
        if (primary.isNotBlank()) seen += primary
        return seen.toList()
    }

    private fun describeRoute(url: String): String {
        val lower = url.lowercase(Locale.US)
        return when {
            "hk.gh-proxy." in lower -> "香港高速线路"
            "gh-proxy.org" in lower -> "国内高速线路 1"
            "gh-proxy.com" in lower -> "国内高速线路 2"
            "gh.ddlc.top" in lower -> "国内高速线路 3"
            "git.yylx.win" in lower -> "国内高速线路 4"
            "github.com" in lower || "githubusercontent.com" in lower -> "GitHub 官方直链"
            else -> "高速加速线路"
        }
    }

    private data class MirrorProbe(
        val url: String,
        val finalUrl: String,
        val routeLabel: String,
        val latencyMs: Long,
        val contentLength: Long,
        val supportsRange: Boolean,
        val reachable: Boolean,
    )

    private suspend fun downloadWithMirrorRanking(
        context: Context,
        release: ReleaseInfo,
        candidates: List<String>,
    ): File {
        val ua = "MemoNotes-Android/${currentVersionName(context)}"
        val ranked = rankFastestMirrors(candidates, ua)
        var lastError: Throwable? = null

        for (probe in ranked) {
            if (downloadCancelled || !currentCoroutineContext().isActive) {
                throw CancellationException("用户取消下载")
            }
            try {
                return downloadSmartFromProbe(context, release, probe, ua)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (downloadCancelled) throw CancellationException("用户取消下载")
                lastError = t
            }
        }
        throw lastError ?: IOException("所有下载线路暂时不可用，请点击「浏览器查看」手动下载")
    }

    private suspend fun rankFastestMirrors(urls: List<String>, userAgent: String): List<MirrorProbe> = coroutineScope {
        val probes = urls.map { url ->
            async(Dispatchers.IO) { probeMirror(url, userAgent) }
        }.awaitAll()
        val ok = probes.filter { it.reachable }.sortedBy { it.latencyMs }
        if (ok.isNotEmpty()) ok else probes
    }

    private fun probeMirror(url: String, userAgent: String): MirrorProbe {
        val label = describeRoute(url)
        val startNs = System.nanoTime()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Range", "bytes=0-1")
            .header("Accept", "*/*")
            .get()
            .build()
        val call = probeHttp.newCall(req)
        activeDownloadCalls += call
        return try {
            call.execute().use { resp ->
                val code = resp.code
                val finalUrl = resp.request.url.toString()
                val cr = resp.header("Content-Range")
                val lenFromRange = cr?.substringAfter('/', "")?.toLongOrNull() ?: -1L
                val body = resp.body
                val len = if (lenFromRange > 0L) lenFromRange else (body?.contentLength() ?: -1L)
                val headerBytes = ByteArray(2)
                var readTotal = 0
                if (body != null && (code == 206 || code == 200)) {
                    body.byteStream().use { ins ->
                        while (readTotal < 2) {
                            val n = ins.read(headerBytes, readTotal, 2 - readTotal)
                            if (n <= 0) break
                            readTotal += n
                        }
                    }
                }
                val isPk = readTotal == 2 && headerBytes[0].toInt() == 0x50 && headerBytes[1].toInt() == 0x4B
                val ms = (System.nanoTime() - startNs) / 1_000_000L
                MirrorProbe(
                    url = url,
                    finalUrl = finalUrl,
                    routeLabel = label,
                    latencyMs = ms,
                    contentLength = len,
                    supportsRange = code == 206 && len > 2_000_000L,
                    reachable = (code == 206 || code == 200) && isPk,
                )
            }
        } catch (_: Throwable) {
            MirrorProbe(url, url, label, Long.MAX_VALUE, -1L, supportsRange = false, reachable = false)
        } finally {
            activeDownloadCalls -= call
        }
    }

    private suspend fun downloadSmartFromProbe(
        context: Context,
        release: ReleaseInfo,
        probe: MirrorProbe,
        userAgent: String,
    ): File {
        val totalLen = probe.contentLength.takeIf { it > 0L } ?: release.apkSize.coerceAtLeast(0L)
        if (probe.supportsRange && totalLen > 2_000_000L) {
            try {
                return downloadChunked(
                    context = context,
                    release = release,
                    url = probe.finalUrl.ifBlank { probe.url },
                    totalLen = totalLen,
                    routeLabel = probe.routeLabel,
                    userAgent = userAgent,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                if (downloadCancelled) throw CancellationException("用户取消下载")
                // 分片遇阻时自动无感降级为同节点单流下载
            }
        }
        return downloadSingleStream(
            context = context,
            release = release,
            url = probe.url,
            routeLabel = probe.routeLabel,
            userAgent = userAgent,
        )
    }

    /** 4 线程 HTTP Range 分片并发高速下载 */
    private suspend fun downloadChunked(
        context: Context,
        release: ReleaseInfo,
        url: String,
        totalLen: Long,
        routeLabel: String,
        userAgent: String,
    ): File {
        val dir = updatesDir(context).apply { mkdirs() }
        val safeName = sanitizeApkFileName(release.apkName, release.version)
        val targetFile = File(dir, safeName)
        val tmpFile = File(dir, "$safeName.part")
        if (tmpFile.exists()) tmpFile.delete()

        RandomAccessFile(tmpFile, "rw").use { it.setLength(totalLen) }
        val downloadedAtomic = AtomicLong(0L)

        state = UpdateState.Downloading(
            release = release,
            downloadedBytes = 0L,
            totalBytes = totalLen,
            progress = 0f,
            speedBytesPerSec = 0L,
            routeLabel = routeLabel,
            threads = CHUNK_THREADS,
        )

        try {
            coroutineScope {
                val ticker = launch {
                    var lastElapsed = SystemClock.elapsedRealtime()
                    var lastBytes = 0L
                    while (isActive) {
                        delay(150L)
                        val now = SystemClock.elapsedRealtime()
                        val cur = downloadedAtomic.get()
                        val dtMs = (now - lastElapsed).coerceAtLeast(1L)
                        val spd = ((cur - lastBytes) * 1000L / dtMs).coerceAtLeast(0L)
                        state = UpdateState.Downloading(
                            release = release,
                            downloadedBytes = cur,
                            totalBytes = totalLen,
                            progress = (cur.toFloat() / totalLen.toFloat()).coerceIn(0f, 1f),
                            speedBytesPerSec = spd,
                            routeLabel = routeLabel,
                            threads = CHUNK_THREADS,
                        )
                        lastElapsed = now
                        lastBytes = cur
                    }
                }
                try {
                    val chunkSize = totalLen / CHUNK_THREADS
                    val jobs = (0 until CHUNK_THREADS).map { idx ->
                        val start = idx * chunkSize
                        val end = if (idx == CHUNK_THREADS - 1) totalLen - 1L else (start + chunkSize - 1L)
                        async(Dispatchers.IO) {
                            downloadRangeChunk(url, tmpFile, start, end, downloadedAtomic, userAgent)
                        }
                    }
                    jobs.awaitAll()
                } finally {
                    ticker.cancel()
                }
            }

            if (downloadedAtomic.get() != totalLen) {
                throw IOException("分片下载字节数不一致，正在切换备用线路")
            }
            verifyDownloadedApk(tmpFile, totalLen, release.apkSha256)
            return commitDownloadedFile(tmpFile, targetFile)
        } catch (t: Throwable) {
            tmpFile.delete()
            if (downloadCancelled && t !is CancellationException) {
                throw CancellationException("用户取消下载")
            }
            throw t
        }
    }

    private suspend fun downloadRangeChunk(
        url: String,
        partFile: File,
        start: Long,
        end: Long,
        downloadedAtomic: AtomicLong,
        userAgent: String,
    ) {
        val expected = end - start + 1L
        var chunkGot = 0L
        var attempt = 0
        val maxAttempts = 3

        while (chunkGot < expected) {
            if (downloadCancelled || !currentCoroutineContext().isActive) {
                throw CancellationException("用户取消下载")
            }
            val rangeStart = start + chunkGot
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Range", "bytes=$rangeStart-$end")
                .header("Accept", "*/*")
                .get()
                .build()
            val call = downloadHttp.newCall(req)
            activeDownloadCalls += call
            try {
                call.execute().use { resp ->
                    if (resp.code != 206) throw IOException("节点不支持分片（HTTP ${resp.code}）")
                    val body = resp.body ?: throw IOException("分片响应为空")
                    body.byteStream().use { input ->
                        RandomAccessFile(partFile, "rw").use { raf ->
                            raf.seek(rangeStart)
                            val buf = ByteArray(64 * 1024)
                            while (chunkGot < expected) {
                                if (downloadCancelled || call.isCanceled() || !currentCoroutineContext().isActive) {
                                    throw CancellationException("用户取消下载")
                                }
                                val toRead = minOf(buf.size.toLong(), expected - chunkGot).toInt()
                                val n = input.read(buf, 0, toRead)
                                if (n <= 0) break
                                raf.write(buf, 0, n)
                                chunkGot += n
                                downloadedAtomic.addAndGet(n.toLong())
                            }
                        }
                    }
                }
                if (chunkGot < expected) {
                    throw IOException("分片连接提前中断（$chunkGot / $expected）")
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                attempt++
                if (downloadCancelled || attempt >= maxAttempts) throw t
                delay(350L * attempt)
            } finally {
                activeDownloadCalls -= call
            }
        }
    }

    /** 单流兜底下载（当加速节点不支持 Range 分片时自动降级使用） */
    private suspend fun downloadSingleStream(
        context: Context,
        release: ReleaseInfo,
        url: String,
        routeLabel: String,
        userAgent: String,
    ): File {
        val dir = updatesDir(context).apply { mkdirs() }
        val safeName = sanitizeApkFileName(release.apkName, release.version)
        val targetFile = File(dir, safeName)
        val tmpFile = File(dir, "$safeName.tmp")
        if (tmpFile.exists()) tmpFile.delete()

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .get()
            .build()
        val call = downloadHttp.newCall(req)
        activeDownloadCalls += call

        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("下载安装包失败（HTTP ${resp.code}）")
                }
                val body = resp.body ?: throw IOException("安装包响应为空")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.apkSize.coerceAtLeast(0L)
                val digest = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(64 * 1024)
                var downloaded = 0L
                var lastEmitElapsed = SystemClock.elapsedRealtime()
                var lastEmitBytes = 0L

                state = UpdateState.Downloading(
                    release = release,
                    downloadedBytes = 0L,
                    totalBytes = totalBytes,
                    progress = if (totalBytes > 0L) 0f else null,
                    speedBytesPerSec = 0L,
                    routeLabel = routeLabel,
                    threads = 1,
                )

                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        while (true) {
                            if (downloadCancelled || call.isCanceled() || !currentCoroutineContext().isActive) {
                                throw CancellationException("用户取消下载")
                            }
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            digest.update(buf, 0, read)
                            downloaded += read

                            val now = SystemClock.elapsedRealtime()
                            if (now - lastEmitElapsed >= 140L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                val dtMs = (now - lastEmitElapsed).coerceAtLeast(1L)
                                val speed = ((downloaded - lastEmitBytes) * 1000L / dtMs).coerceAtLeast(0L)
                                val frac = if (totalBytes > 0L) (downloaded.toFloat() / totalBytes).coerceIn(0f, 1f) else null
                                state = UpdateState.Downloading(
                                    release = release,
                                    downloadedBytes = downloaded,
                                    totalBytes = totalBytes,
                                    progress = frac,
                                    speedBytesPerSec = speed,
                                    routeLabel = routeLabel,
                                    threads = 1,
                                )
                                lastEmitElapsed = now
                                lastEmitBytes = downloaded
                            }
                        }
                        output.flush()
                    }
                }

                if (downloaded <= 0L) throw IOException("下载的安装包为空")
                if (totalBytes > 0L && downloaded != totalBytes) throw IOException("安装包下载不完整")
                if (!isValidPkFile(tmpFile)) throw IOException("下载的文件不是有效 APK 安装包")
                val expectedSha = release.apkSha256
                if (!expectedSha.isNullOrBlank()) {
                    val actualSha = bytesToHex(digest.digest())
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        throw IOException("安装包 SHA-256 校验未通过，正在尝试备用线路")
                    }
                }
            }
            return commitDownloadedFile(tmpFile, targetFile)
        } catch (t: Throwable) {
            tmpFile.delete()
            if ((downloadCancelled || call.isCanceled()) && t !is CancellationException) {
                throw CancellationException("用户取消下载")
            }
            throw t
        } finally {
            activeDownloadCalls -= call
        }
    }

    private fun verifyDownloadedApk(file: File, expectedSize: Long, expectedSha: String?) {
        if (!file.exists() || file.length() <= 0L) throw IOException("安装包文件缺失")
        if (expectedSize > 0L && file.length() != expectedSize) {
            throw IOException("安装包大小校验未通过（${formatBytes(file.length())} / ${formatBytes(expectedSize)}）")
        }
        if (!isValidPkFile(file)) {
            throw IOException("下载的文件不是有效 APK 安装包")
        }
        if (!expectedSha.isNullOrBlank()) {
            val actualSha = sha256File(file)
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                throw IOException("安装包 SHA-256 完整性校验未通过")
            }
        }
    }

    private fun commitDownloadedFile(tmpFile: File, targetFile: File): File {
        if (targetFile.exists()) targetFile.delete()
        if (!tmpFile.renameTo(targetFile)) {
            tmpFile.copyTo(targetFile, overwrite = true)
            tmpFile.delete()
        }
        return targetFile
    }

    private fun cancelActiveCalls() {
        val snapshot = activeDownloadCalls.toList()
        activeDownloadCalls.clear()
        snapshot.forEach { runCatching { it.cancel() } }
    }

    private fun isNewerRelease(release: ReleaseInfo, currentCode: Long, currentName: String): Boolean {
        if (release.versionCode > 0 && currentCode > 0L && release.versionCode.toLong() > currentCode) return true
        return compareVersions(release.version, currentName) > 0
    }

    private fun findValidCachedApk(context: Context, release: ReleaseInfo): File? {
        val dir = updatesDir(context)
        val file = File(dir, sanitizeApkFileName(release.apkName, release.version))
        if (!file.exists() || file.length() <= 0L) return null
        if (release.apkSize > 0L && file.length() != release.apkSize) {
            file.delete()
            return null
        }
        if (!isValidPkFile(file)) {
            file.delete()
            return null
        }
        val expectedSha = release.apkSha256
        if (!expectedSha.isNullOrBlank()) {
            val actual = runCatching { sha256File(file) }.getOrNull()
            if (actual == null || !actual.equals(expectedSha, ignoreCase = true)) {
                file.delete()
                return null
            }
        }
        return file
    }

    private fun isValidPkFile(file: File): Boolean {
        if (!file.exists() || file.length() < 1024L) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                raf.read() == 0x50 && raf.read() == 0x4B
            }
        }.getOrDefault(false)
    }

    private fun updatesDir(context: Context): File = File(context.applicationContext.cacheDir, "updates")

    private fun sanitizeApkFileName(rawName: String?, version: String): String {
        val base = rawName?.substringAfterLast('/')?.substringAfterLast('\\')
            ?.replace(Regex("[^A-Za-z0-9._-]"), "")
            ?.takeIf { it.endsWith(".apk", ignoreCase = true) && it.length > 4 }
        return base ?: "memo-notes-v$version.apk"
    }

    private fun extractVersionFromFileName(name: String): String? {
        val m = Regex("(\\d+\\.\\d+(?:\\.\\d+)?)").find(name) ?: return null
        return m.groupValues[1]
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return bytesToHex(digest.digest())
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val chars = "0123456789abcdef"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = chars[v ushr 4]
            out[i * 2 + 1] = chars[v and 0x0F]
        }
        return String(out)
    }

    /** 语义版本规范化（去前缀 v/V） */
    fun normalizeVersion(raw: String): String = raw.trim().removePrefix("v").removePrefix("V")

    /** 比较版本号：返回 >0 表示 a 更新，0 表示一致，<0 表示 b 更新 */
    fun compareVersions(a: String, b: String): Int {
        val na = normalizeVersion(a)
        val nb = normalizeVersion(b)
        val coreA = na.substringBefore('-').split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val coreB = nb.substringBefore('-').split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val len = maxOf(coreA.size, coreB.size)
        for (i in 0 until len) {
            val va = coreA.getOrElse(i) { 0 }
            val vb = coreB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        val preA = na.contains('-')
        val preB = nb.contains('-')
        return when {
            preA == preB -> 0
            preA -> -1
            else -> 1
        }
    }

    /** 将更新日志整理为简洁可读的中文纯文本 */
    private fun formatReleaseNotes(raw: String): String {
        if (raw.isBlank()) return "包含体验优化与稳定性改进。"
        val lines = raw.replace("\r\n", "\n").lines()
        val out = ArrayList<String>(lines.size)
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                if (out.isNotEmpty() && out.last().isNotEmpty()) out += ""
                continue
            }
            val cleaned = trimmed
                .replace(Regex("^#{1,6}\\s+"), "")
                .replace(Regex("^[-*]\\s+"), "• ")
                .replace("**", "")
                .replace("`", "")
                .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            out += cleaned
        }
        while (out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.lastIndex)
        return out.joinToString("\n").ifBlank { "包含体验优化与稳定性改进。" }
    }

    private fun friendlyNetworkError(e: Throwable): String = when (e) {
        is UnknownHostException -> "无法连接更新服务器，请检查网络设置"
        is SocketTimeoutException -> "连接下载节点超时，可稍后重试或点击「浏览器打开」"
        is SSLException -> "HTTPS 安全连接失败，请检查网络或系统时间"
        else -> e.message?.takeIf { it.isNotBlank() } ?: "检查更新失败，请稍后重试"
    }

    private fun hasNetwork(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
