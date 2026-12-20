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
import com.memo.notes.NotesApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

data class ReleaseInfo(
    val tag: String,
    val version: String,
    val title: String,
    val notes: String,
    val publishedDate: String,
    val htmlUrl: String,
    val apkName: String?,
    val apkUrl: String?,
    val apkSize: Long,
    val apkSha256: String?,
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
 * 应用内更新管理器：
 * - 对接 GitHub Releases API 检查最新版本与更新日志；
 * - 支持带实时进度、下载速度、取消下载与 SHA-256 完整性校验的 APK 下载；
 * - 适配 Android 8.0+ 未知来源应用安装权限检测与返回自动续装；
 * - 默认关闭自动检查更新，尊重完全离线原则；用户手动点击「检查更新」或主动开启自动检查时才发起网络请求。
 */
object AppUpdateManager {
    private const val PREFS = "settings"
    private const val KEY_AUTO_CHECK = "update_auto_check"
    private const val KEY_IGNORED_VER = "update_ignored_ver"
    private const val KEY_LAST_AUTO_CHECK = "update_last_auto_check"
    private const val AUTO_CHECK_INTERVAL_MS = 12L * 3600_000L

    private const val REPO_RELEASES_URL = "https://github.com/cndichengyu/memo-notes/releases"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/cndichengyu/memo-notes/releases/latest"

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
    @Volatile
    private var activeDownloadCall: Call? = null
    @Volatile
    private var pendingInstallFile: File? = null

    private val apiHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val downloadHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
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

    /** 读取当前已安装 APK 的版本名（如 "1.3.0"） */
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
            if (file.name.endsWith(".tmp")) {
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

    /** 检查 GitHub 最新 Release */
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
            val result = withContext(Dispatchers.IO) {
                runCatching { fetchLatestRelease(current) }
            }
            result.fold(
                onSuccess = { release ->
                    if (compareVersions(release.version, current) > 0) {
                        val cached = findValidCachedApk(ctx, release)
                        if (manual && release.version == ignoredVersion) {
                            // 手动检查时清除忽略标记，便于用户重新更新
                            ignoredVersion = ""
                            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_IGNORED_VER).apply()
                        }
                        if (!manual && release.version == ignoredVersion) {
                            return@fold
                        }
                        homeBannerDismissed = false
                        state = if (cached != null) {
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

    /** 开始下载新版本 APK（带实时进度、速度与 SHA-256 校验） */
    fun startDownload(context: Context, release: ReleaseInfo) {
        val ctx = context.applicationContext
        val apkUrl = release.apkUrl
        if (apkUrl.isNullOrBlank()) {
            state = UpdateState.Error("当前版本未提供 APK 直链，请点击「浏览器打开」下载", release)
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

        downloadJob?.cancel()
        downloadJob = NotesApp.instance.appScope.launch {
            val expectedTotal = release.apkSize.coerceAtLeast(0L)
            state = UpdateState.Downloading(
                release = release,
                downloadedBytes = 0L,
                totalBytes = expectedTotal,
                progress = null,
                speedBytesPerSec = 0L,
            )
            val result = withContext(Dispatchers.IO) {
                runCatching { downloadApkFile(ctx, release, apkUrl) }
            }
            activeDownloadCall = null
            result.fold(
                onSuccess = { apkFile ->
                    state = UpdateState.ReadyToInstall(release, apkFile)
                },
                onFailure = { e ->
                    if (e is CancellationException) {
                        state = UpdateState.Available(release)
                        throw e
                    }
                    state = UpdateState.Error(friendlyNetworkError(e), release)
                },
            )
        }
    }

    /** 取消正在进行的 APK 下载 */
    fun cancelDownload() {
        val cur = state as? UpdateState.Downloading ?: return
        activeDownloadCall?.cancel()
        activeDownloadCall = null
        downloadJob?.cancel()
        downloadJob = null
        state = UpdateState.Available(cur.release)
    }

    /** 拉起系统包安装器；若尚未开启「允许安装未知应用」则返回 [InstallLaunchResult.NEEDS_PERMISSION] */
    fun installApk(context: Context, apkFile: File): InstallLaunchResult {
        if (!apkFile.exists() || apkFile.length() <= 0L) return InstallLaunchResult.FAILED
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

    /** 浏览器兜底打开 GitHub Release 页面 */
    fun openInBrowser(context: Context, url: String = REPO_RELEASES_URL) {
        val target = url.ifBlank { REPO_RELEASES_URL }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    // ---------------------------------------------------------------- 网络请求与校验实现

    private fun fetchLatestRelease(currentVersion: String): ReleaseInfo {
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

        return ReleaseInfo(
            tag = tag,
            version = version,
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

    private fun downloadApkFile(context: Context, release: ReleaseInfo, url: String): File {
        val dir = updatesDir(context).apply { mkdirs() }
        val safeName = sanitizeApkFileName(release.apkName, release.version)
        val targetFile = File(dir, safeName)
        val tmpFile = File(dir, "$safeName.tmp")
        if (tmpFile.exists()) tmpFile.delete()

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "MemoNotes-Android/${currentVersionName(context)}")
            .get()
            .build()
        val call = downloadHttp.newCall(req)
        activeDownloadCall = call

        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("下载安装包失败（HTTP ${resp.code}）")
                }
                val body = resp.body ?: throw IOException("安装包响应为空")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.apkSize.coerceAtLeast(0L)
                val digest = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(32 * 1024)
                var downloaded = 0L
                val startElapsed = SystemClock.elapsedRealtime()
                var lastEmitElapsed = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        while (true) {
                            if (call.isCanceled()) throw CancellationException("用户取消下载")
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            digest.update(buf, 0, read)
                            downloaded += read

                            val now = SystemClock.elapsedRealtime()
                            if (now - lastEmitElapsed >= 100L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                lastEmitElapsed = now
                                val elapsedMs = (now - startElapsed).coerceAtLeast(1L)
                                val speed = downloaded * 1000L / elapsedMs
                                val frac = if (totalBytes > 0L) (downloaded.toFloat() / totalBytes).coerceIn(0f, 1f) else null
                                state = UpdateState.Downloading(
                                    release = release,
                                    downloadedBytes = downloaded,
                                    totalBytes = totalBytes,
                                    progress = frac,
                                    speedBytesPerSec = speed,
                                )
                            }
                        }
                        output.flush()
                    }
                }

                if (downloaded <= 0L) {
                    throw IOException("下载的安装包为空，请重试")
                }
                if (totalBytes > 0L && downloaded != totalBytes) {
                    throw IOException("安装包下载不完整，请重试")
                }
                val expectedSha = release.apkSha256
                if (!expectedSha.isNullOrBlank()) {
                    val actualSha = bytesToHex(digest.digest())
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        throw IOException("安装包 SHA-256 校验未通过，已自动清理，请重试")
                    }
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
            return targetFile
        } catch (t: Throwable) {
            tmpFile.delete()
            if (call.isCanceled() && t !is CancellationException) {
                throw CancellationException("用户取消下载")
            }
            throw t
        }
    }

    private fun findValidCachedApk(context: Context, release: ReleaseInfo): File? {
        val dir = updatesDir(context)
        val file = File(dir, sanitizeApkFileName(release.apkName, release.version))
        if (!file.exists() || file.length() <= 0L) return null
        if (release.apkSize > 0L && file.length() != release.apkSize) {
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
        val buf = ByteArray(32 * 1024)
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
        val coreA = na.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val coreB = nb.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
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

    /** 将 GitHub Markdown 更新日志整理为简洁可读的中文纯文本 */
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
        is UnknownHostException -> "无法连接更新服务器，请检查网络或代理设置"
        is SocketTimeoutException -> "连接 GitHub 超时，可稍后重试或点击「浏览器打开」"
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
