package com.memo.notes.backup

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.memo.notes.NotesApp
import com.memo.notes.core.AppExecutors
import com.memo.notes.sync.WebDavClient
import com.memo.notes.sync.WebDavException
import com.memo.notes.sync.WebDavSyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class BackupInterval(val hours: Int, val label: String) {
    HOURS_6(6, "每 6 小时"),
    DAILY(24, "每天"),
    DAYS_3(72, "每 3 天"),
    WEEKLY(168, "每周"),
    ;

    val millis: Long get() = hours * 3600_000L

    companion object {
        fun fromHours(h: Int): BackupInterval = entries.firstOrNull { it.hours == h } ?: DAILY
    }
}

data class BackupConfig(
    val localAutoEnabled: Boolean = false,
    val localInterval: BackupInterval = BackupInterval.DAILY,
    val localKeepCount: Int = 5,
    val localTreeUri: String = "",
    val localTreeLabel: String = "",
    val includeLocked: Boolean = false,
    val cloudAutoEnabled: Boolean = false,
    val cloudInterval: BackupInterval = BackupInterval.DAILY,
    val cloudKeepCount: Int = 5,
)

data class LocalBackupEntry(
    val id: String,
    val name: String,
    val lastModified: Long,
    val sizeBytes: Long,
    val locationLabel: String,
    val filePath: String? = null,
    val contentUri: Uri? = null,
)

data class CloudBackupEntry(
    val name: String,
    val lastModified: Long,
    val sizeBytes: Long,
)

/**
 * 本地定期自动备份 + WebDAV 云端定期快照备份管理器：
 * - **本地备份**：每次备份写入完整无损 JSON 快照（含文件夹、富文本与图片），自动滚动保留最近 N 份并同步更新最新副本；
 *   默认同时落盘应用专属备份目录与 Android 10+ 公共 `Documents/MemoNotes/Backups/`（卸载应用不丢），并支持自定义 SAF 本机目录；
 * - **云端定期备份**：在 WebDAV `<remoteDir>/backups/` 独立保存带时间戳的历史完整快照（与实时同步目录隔离，防止误删同步导致云端数据一并丢失）；
 * - **双层调度保障**：原生 `JobScheduler` 后台定时 + 前台启动/恢复到期自动补执行，兼容国产 ROM 后台限制。
 */
object BackupManager {
    private const val PREFS = "backup_settings"
    private const val KEY_LOCAL_ON = "local_auto_on"
    private const val KEY_LOCAL_HOURS = "local_hours"
    private const val KEY_LOCAL_KEEP = "local_keep"
    private const val KEY_LOCAL_TREE_URI = "local_tree_uri"
    private const val KEY_LOCAL_TREE_LABEL = "local_tree_label"
    private const val KEY_INCLUDE_LOCKED = "include_locked"
    private const val KEY_LAST_LOCAL_AT = "last_local_at"
    private const val KEY_LAST_LOCAL_SUMMARY = "last_local_summary"

    private const val KEY_CLOUD_ON = "cloud_auto_on"
    private const val KEY_CLOUD_HOURS = "cloud_hours"
    private const val KEY_CLOUD_KEEP = "cloud_keep"
    private const val KEY_LAST_CLOUD_AT = "last_cloud_at"
    private const val KEY_LAST_CLOUD_SUMMARY = "last_cloud_summary"

    private const val BACKUP_PREFIX = "MemoNotes_backup_"
    private const val CLOUD_PREFIX = "MemoNotes_cloud_"
    private const val LATEST_NAME = "MemoNotes_latest_backup.json"
    private const val CLOUD_DIR = "backups"
    private const val FOREGROUND_THROTTLE_MS = 60_000L
    const val JOB_ID = 4108

    var config by mutableStateOf(BackupConfig())
        private set

    var lastLocalAt by mutableLongStateOf(0L)
        private set
    var lastLocalSummary by mutableStateOf("")
        private set

    var lastCloudAt by mutableLongStateOf(0L)
        private set
    var lastCloudSummary by mutableStateOf("")
        private set

    var localBusy by mutableStateOf(false)
        private set
    var cloudBusy by mutableStateOf(false)
        private set

    private val localMutex = Mutex()
    private val cloudMutex = Mutex()
    private var lastForegroundCheckElapsed = 0L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun internalBackupDir(context: Context): File =
        File(context.applicationContext.filesDir, "backups").apply { if (!exists()) mkdirs() }

    fun init(context: Context) {
        val ctx = context.applicationContext
        val p = prefs(ctx)
        config = BackupConfig(
            localAutoEnabled = p.getBoolean(KEY_LOCAL_ON, false),
            localInterval = BackupInterval.fromHours(p.getInt(KEY_LOCAL_HOURS, BackupInterval.DAILY.hours)),
            localKeepCount = p.getInt(KEY_LOCAL_KEEP, 5).coerceIn(1, 20),
            localTreeUri = p.getString(KEY_LOCAL_TREE_URI, "").orEmpty(),
            localTreeLabel = p.getString(KEY_LOCAL_TREE_LABEL, "").orEmpty(),
            includeLocked = p.getBoolean(KEY_INCLUDE_LOCKED, false),
            cloudAutoEnabled = p.getBoolean(KEY_CLOUD_ON, false),
            cloudInterval = BackupInterval.fromHours(p.getInt(KEY_CLOUD_HOURS, BackupInterval.DAILY.hours)),
            cloudKeepCount = p.getInt(KEY_CLOUD_KEEP, 5).coerceIn(1, 20),
        )
        lastLocalAt = p.getLong(KEY_LAST_LOCAL_AT, 0L)
        lastLocalSummary = p.getString(KEY_LAST_LOCAL_SUMMARY, "").orEmpty()
        lastCloudAt = p.getLong(KEY_LAST_CLOUD_AT, 0L)
        lastCloudSummary = p.getString(KEY_LAST_CLOUD_SUMMARY, "").orEmpty()

        syncSchedule(ctx)
    }

    fun updateConfig(context: Context, transform: (BackupConfig) -> BackupConfig) {
        val ctx = context.applicationContext
        val next = transform(config)
        config = next
        prefs(ctx).edit()
            .putBoolean(KEY_LOCAL_ON, next.localAutoEnabled)
            .putInt(KEY_LOCAL_HOURS, next.localInterval.hours)
            .putInt(KEY_LOCAL_KEEP, next.localKeepCount)
            .putString(KEY_LOCAL_TREE_URI, next.localTreeUri)
            .putString(KEY_LOCAL_TREE_LABEL, next.localTreeLabel)
            .putBoolean(KEY_INCLUDE_LOCKED, next.includeLocked)
            .putBoolean(KEY_CLOUD_ON, next.cloudAutoEnabled)
            .putInt(KEY_CLOUD_HOURS, next.cloudInterval.hours)
            .putInt(KEY_CLOUD_KEEP, next.cloudKeepCount)
            .apply()
        syncSchedule(ctx)
    }

    fun setLocalBackupFolder(context: Context, treeUri: Uri) {
        val ctx = context.applicationContext
        val label = describeTreeUri(treeUri)
        updateConfig(ctx) {
            it.copy(
                localTreeUri = treeUri.toString(),
                localTreeLabel = label,
                localAutoEnabled = true,
            )
        }
    }

    fun clearLocalBackupFolder(context: Context) {
        updateConfig(context) { it.copy(localTreeUri = "", localTreeLabel = "") }
    }

    /** 刷新原生 JobScheduler 周期调度 */
    fun syncSchedule(context: Context) {
        val ctx = context.applicationContext
        val scheduler = ctx.getSystemService(JobScheduler::class.java) ?: return
        val cfg = config
        if (!cfg.localAutoEnabled && !cfg.cloudAutoEnabled) {
            scheduler.cancel(JOB_ID)
            return
        }
        val minInterval = listOfNotNull(
            if (cfg.localAutoEnabled) cfg.localInterval.millis else null,
            if (cfg.cloudAutoEnabled) cfg.cloudInterval.millis else null,
        ).minOrNull()?.coerceAtLeast(15 * 60_000L) ?: (24 * 3600_000L)

        val builder = JobInfo.Builder(JOB_ID, ComponentName(ctx, BackupJobService::class.java))
            .setPeriodic(minInterval)
            .setRequiresBatteryNotLow(true)
        if (cfg.cloudAutoEnabled && !cfg.localAutoEnabled) {
            builder.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        }
        runCatching { scheduler.schedule(builder.build()) }
    }

    /** 启动或回到前台时检查是否已到定期备份时间，到期自动在后台静默补执行 */
    fun checkDueOnForeground(context: Context) {
        val cfg = config
        if (!cfg.localAutoEnabled && !cfg.cloudAutoEnabled) return
        val elapsed = SystemClock.elapsedRealtime()
        if (elapsed - lastForegroundCheckElapsed < FOREGROUND_THROTTLE_MS) return
        lastForegroundCheckElapsed = elapsed
        NotesApp.instance.appScope.launch(AppExecutors.io) {
            runDueBackups(context.applicationContext)
        }
    }

    /** 由前台检查或后台 JobService 调用：按周期执行到期的本地与云端定期备份 */
    suspend fun runDueBackups(context: Context) {
        val app = NotesApp.instance
        val cfg = config
        val now = System.currentTimeMillis()
        if (cfg.localAutoEnabled && (lastLocalAt == 0L || now - lastLocalAt >= cfg.localInterval.millis)) {
            runLocalBackupNow(app)
        }
        if (cfg.cloudAutoEnabled &&
            WebDavSyncManager.config.isConfigured &&
            hasNetwork(context) &&
            (lastCloudAt == 0L || now - lastCloudAt >= cfg.cloudInterval.millis)
        ) {
            runCloudBackupNow(app)
        }
    }

    // =========================================================================
    // 本地备份：写入快照 + 滚动保留 + 同步更新最新备份
    // =========================================================================

    suspend fun runLocalBackupNow(app: NotesApp = NotesApp.instance): Result<TransferResult> = localMutex.withLock {
        withContext(Dispatchers.Main.immediate) { localBusy = true }
        try {
            val res = withContext(AppExecutors.io) {
                runCatching {
                    val cfg = config
                    val payload = DataTransfer.buildJsonBackup(
                        app = app,
                        includeLocked = cfg.includeLocked,
                        includeDeleted = true,
                        includeAttachments = true,
                    )
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val fileName = "$BACKUP_PREFIX$stamp.json"

                    // 1. 写入应用内部滚动备份目录（始终可用，方便随时在应用内一键恢复）
                    val internalDir = internalBackupDir(app)
                    val targetInternal = File(internalDir, fileName)
                    writeAtomic(targetInternal, payload.bytes)
                    writeAtomic(File(internalDir, LATEST_NAME), payload.bytes)
                    pruneLocalFiles(internalDir, cfg.localKeepCount)

                    // 2. 若用户选定了自定义 SAF 公共目录，同步写入并滚动清理；否则在 Android 10+ 同步写入公共 Documents/MemoNotes/Backups
                    var destLabel = "应用本地目录"
                    if (cfg.localTreeUri.isNotBlank()) {
                        val ok = writeBackupToSafTree(app, Uri.parse(cfg.localTreeUri), fileName, payload.bytes, cfg.localKeepCount)
                        destLabel = if (ok) {
                            cfg.localTreeLabel.ifBlank { "自定义目录" }
                        } else {
                            "应用本地目录（自定义目录权限已失效）"
                        }
                    } else if (Build.VERSION.SDK_INT >= 29) {
                        val ok = writeBackupToPublicDocuments(app, fileName, payload.bytes)
                        if (ok) destLabel = "Documents/MemoNotes/Backups"
                    }

                    val summary = "已备份 ${payload.noteCount} 篇（${formatBytes(payload.bytes.size.toLong())}）至 $destLabel"
                    val now = System.currentTimeMillis()
                    prefs(app).edit()
                        .putLong(KEY_LAST_LOCAL_AT, now)
                        .putString(KEY_LAST_LOCAL_SUMMARY, summary)
                        .apply()
                    withContext(Dispatchers.Main.immediate) {
                        lastLocalAt = now
                        lastLocalSummary = summary
                    }
                    TransferResult(
                        notes = payload.noteCount,
                        folders = payload.folderCount,
                        attachments = payload.attachmentCount,
                        summary = summary,
                    )
                }
            }
            res
        } finally {
            withContext(Dispatchers.Main.immediate) { localBusy = false }
        }
    }

    /** 列出本机所有可用备份快照（优先读取自定义目录 + 应用本地目录，按时间倒序） */
    suspend fun listLocalBackups(context: Context): List<LocalBackupEntry> = withContext(AppExecutors.io) {
        val out = ArrayList<LocalBackupEntry>()
        val seenNames = HashSet<String>()
        val cfg = config

        if (cfg.localTreeUri.isNotBlank()) {
            val safEntries = listSafTreeBackups(context, Uri.parse(cfg.localTreeUri), cfg.localTreeLabel.ifBlank { "自定义目录" })
            for (e in safEntries) {
                if (seenNames.add(e.name)) out += e
            }
        }

        val dir = internalBackupDir(context)
        dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json", ignoreCase = true) && it.name != LATEST_NAME }
            ?.sortedByDescending { it.lastModified() }
            ?.forEach { f ->
                if (seenNames.add(f.name)) {
                    out += LocalBackupEntry(
                        id = "file:${f.absolutePath}",
                        name = f.name,
                        lastModified = f.lastModified(),
                        sizeBytes = f.length(),
                        locationLabel = "本机快照",
                        filePath = f.absolutePath,
                    )
                }
            }

        out.sortedByDescending { it.lastModified }
    }

    /** 从选中的本地快照一键还原 */
    suspend fun restoreLocalBackup(
        app: NotesApp,
        entry: LocalBackupEntry,
        replaceAll: Boolean,
    ): Result<TransferResult> = withContext(AppExecutors.io) {
        runCatching {
            val bytes = when {
                entry.contentUri != null -> app.contentResolver.openInputStream(entry.contentUri)?.use { it.readBytes() }
                entry.filePath != null -> File(entry.filePath).takeIf { it.isFile }?.readBytes()
                else -> null
            } ?: error("无法读取备份文件")
            DataTransfer.importBytes(app, entry.name, bytes, replaceOnBackup = replaceAll, triggerSync = true)
        }
    }

    // =========================================================================
    // WebDAV 云端定期自动备份快照（独立目录 <remoteDir>/backups/）
    // =========================================================================

    suspend fun runCloudBackupNow(app: NotesApp = NotesApp.instance): Result<TransferResult> = cloudMutex.withLock {
        val davCfg = WebDavSyncManager.config
        if (!davCfg.isConfigured) {
            return Result.failure(WebDavException(0, "尚未配置 WebDAV 服务器"))
        }
        if (!hasNetwork(app)) {
            return Result.failure(WebDavException(0, "当前无可用网络连接"))
        }
        withContext(Dispatchers.Main.immediate) { cloudBusy = true }
        try {
            withContext(AppExecutors.io) {
                runCatching {
                    val cfg = config
                    val payload = DataTransfer.buildJsonBackup(
                        app = app,
                        includeLocked = davCfg.syncLockedNotes && cfg.includeLocked,
                        includeDeleted = true,
                        includeAttachments = true,
                    )
                    val client = WebDavClient(davCfg)
                    client.ensureRootDir()
                    val ensured = HashSet<String>()
                    client.ensureRelativeDir(CLOUD_DIR, ensured)

                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val name = "$CLOUD_PREFIX$stamp.json"
                    val url = davCfg.childUrl(CLOUD_DIR, name)
                    client.putBytes(url, payload.bytes, "application/json; charset=utf-8")

                    // 自动滚动清理超出保留份数的最旧云端快照
                    val existing = client.listEntries(davCfg.childUrl(CLOUD_DIR, trailingSlash = true))
                        .orEmpty()
                        .filter { !it.isDir && it.name.startsWith(CLOUD_PREFIX) && it.name.endsWith(".json", ignoreCase = true) }
                        .sortedByDescending { it.name }
                    if (existing.size > cfg.cloudKeepCount) {
                        for (old in existing.drop(cfg.cloudKeepCount)) {
                            try { client.delete(davCfg.childUrl(CLOUD_DIR, old.name)) } catch (_: Throwable) {}
                        }
                    }

                    val summary = "已备份 ${payload.noteCount} 篇（${formatBytes(payload.bytes.size.toLong())}）至云端快照"
                    val now = System.currentTimeMillis()
                    prefs(app).edit()
                        .putLong(KEY_LAST_CLOUD_AT, now)
                        .putString(KEY_LAST_CLOUD_SUMMARY, summary)
                        .apply()
                    withContext(Dispatchers.Main.immediate) {
                        lastCloudAt = now
                        lastCloudSummary = summary
                    }
                    TransferResult(
                        notes = payload.noteCount,
                        folders = payload.folderCount,
                        attachments = payload.attachmentCount,
                        summary = summary,
                    )
                }
            }
        } finally {
            withContext(Dispatchers.Main.immediate) { cloudBusy = false }
        }
    }

    /** 列出 WebDAV `<remoteDir>/backups/` 中的全部历史云端快照 */
    suspend fun listCloudBackups(): Result<List<CloudBackupEntry>> = withContext(AppExecutors.io) {
        val davCfg = WebDavSyncManager.config
        if (!davCfg.isConfigured) {
            return@withContext Result.failure(WebDavException(0, "尚未配置 WebDAV 服务器"))
        }
        runCatching {
            val client = WebDavClient(davCfg)
            val entries = client.listEntries(davCfg.childUrl(CLOUD_DIR, trailingSlash = true)).orEmpty()
            entries
                .filter { !it.isDir && it.name.endsWith(".json", ignoreCase = true) }
                .map { e ->
                    val ts = if (e.lastModified > 0L) e.lastModified else parseStampFromName(e.name)
                    CloudBackupEntry(e.name, ts, e.size.coerceAtLeast(0L))
                }
                .sortedByDescending { it.lastModified }
        }
    }

    /** 下载指定 WebDAV 云端历史快照并一键还原到本地 */
    suspend fun restoreCloudSnapshot(
        app: NotesApp,
        entry: CloudBackupEntry,
        replaceAll: Boolean,
    ): Result<TransferResult> = withContext(AppExecutors.io) {
        val davCfg = WebDavSyncManager.config
        if (!davCfg.isConfigured) {
            return@withContext Result.failure(WebDavException(0, "尚未配置 WebDAV 服务器"))
        }
        runCatching {
            val client = WebDavClient(davCfg)
            val bytes = client.getBytes(davCfg.childUrl(CLOUD_DIR, entry.name))
                ?: throw WebDavException(404, "云端备份文件不存在或已被移除")
            DataTransfer.importBytes(app, entry.name, bytes, replaceOnBackup = replaceAll, triggerSync = false)
        }
    }

    // =========================================================================
    // 内部工具（原子写入、SAF 目录读写、公共 Documents 写入、格式化）
    // =========================================================================

    private fun writeAtomic(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
    }

    private fun pruneLocalFiles(dir: File, keepCount: Int) {
        val snapshots = dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith(BACKUP_PREFIX) && it.name.endsWith(".json", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        if (snapshots.size > keepCount) {
            for (old in snapshots.drop(keepCount)) {
                old.delete()
            }
        }
    }

    private fun writeBackupToSafTree(
        context: Context,
        treeUri: Uri,
        fileName: String,
        bytes: ByteArray,
        keepCount: Int,
    ): Boolean = runCatching {
        val cr = context.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)

        // 写入带时间戳的快照
        val createdUri = DocumentsContract.createDocument(cr, parentUri, "application/json", fileName)
            ?: return@runCatching false
        cr.openOutputStream(createdUri, "wt")?.use { it.write(bytes) } ?: return@runCatching false

        // 同步更新固定名称的最新备份（覆盖旧 latest）
        val children = listSafTreeBackups(context, treeUri, "", includeLatest = true)
        children.firstOrNull { it.name == LATEST_NAME }?.contentUri?.let { oldLatest ->
            try { DocumentsContract.deleteDocument(cr, oldLatest) } catch (_: Throwable) {}
        }
        DocumentsContract.createDocument(cr, parentUri, "application/json", LATEST_NAME)?.let { latestUri ->
            try { cr.openOutputStream(latestUri, "wt")?.use { it.write(bytes) } } catch (_: Throwable) {}
        }

        // 滚动清理超出保留份数的最旧快照
        val snapshots = children
            .filter { it.name.startsWith(BACKUP_PREFIX) && it.name.endsWith(".json", ignoreCase = true) }
            .sortedByDescending { it.lastModified }
        if (snapshots.size > keepCount) {
            for (old in snapshots.drop(keepCount)) {
                old.contentUri?.let { uri ->
                    try { DocumentsContract.deleteDocument(cr, uri) } catch (_: Throwable) {}
                }
            }
        }
        true
    }.getOrDefault(false)

    private fun listSafTreeBackups(
        context: Context,
        treeUri: Uri,
        locationLabel: String,
        includeLatest: Boolean = false,
    ): List<LocalBackupEntry> = runCatching {
        val cr = context.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        val proj = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val out = ArrayList<LocalBackupEntry>()
        cr.query(childrenUri, proj, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val docId = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                if (!name.endsWith(".json", ignoreCase = true)) continue
                if (!includeLatest && name == LATEST_NAME) continue
                val mtime = c.getLong(2)
                val size = c.getLong(3)
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                out += LocalBackupEntry(
                    id = "uri:$docUri",
                    name = name,
                    lastModified = if (mtime > 0L) mtime else parseStampFromName(name),
                    sizeBytes = size.coerceAtLeast(0L),
                    locationLabel = locationLabel,
                    contentUri = docUri,
                )
            }
        }
        out.sortedByDescending { it.lastModified }
    }.getOrDefault(emptyList())

    private fun writeBackupToPublicDocuments(context: Context, fileName: String, bytes: ByteArray): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        return runCatching {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/MemoNotes/Backups")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = MediaStore.Files.getContentUri("external")
            val uri = resolver.insert(collection, values) ?: return@runCatching false
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IllegalStateException("null stream")
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                true
            } catch (t: Throwable) {
                try { resolver.delete(uri, null, null) } catch (_: Throwable) {}
                throw t
            }
        }.getOrDefault(false)
    }

    private fun describeTreeUri(uri: Uri): String {
        val raw = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
        return raw.substringAfter(':', raw).ifBlank { "已选目录" }
    }

    private fun parseStampFromName(name: String): Long {
        val m = Regex("(\\d{8}_\\d{6})").find(name) ?: return 0L
        return runCatching {
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).parse(m.groupValues[1])?.time ?: 0L
        }.getOrDefault(0L)
    }

    private fun hasNetwork(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1_000_000L -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
        bytes >= 1_000L -> String.format(Locale.US, "%.1f KB", bytes / 1_000.0)
        else -> "$bytes B"
    }
}
