package com.memo.notes.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.memo.notes.NotesApp
import com.memo.notes.data.NotesDb
import com.memo.notes.data.NotesRepository
import com.memo.notes.doc.CharRun
import com.memo.notes.doc.DocCodec
import com.memo.notes.doc.ImageAttachment
import com.memo.notes.doc.NoteDoc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

sealed interface SyncState {
    data object Idle : SyncState
    data class Syncing(
        val stage: String = "正在同步…",
        /** 0f..1f 精确进度；null 表示连接中（显示流动进度条） */
        val progress: Float? = null,
        val completed: Int = 0,
        val total: Int = 0,
    ) : SyncState
    data class Success(val summary: String, val at: Long) : SyncState
    data class Error(val message: String, val at: Long) : SyncState
}

/**
 * WebDAV 双向增量同步引擎：
 * - 单次拉取 `manifest.json` 对比 `sync_id + updated_at + sha256(body)`，仅增量传输变更的笔记与附件；
 * - 远端与本地同篇笔记在两次同步间均有不同内容修改时，保留较新版本并自动生成「同步冲突副本」，绝不静默丢稿；
 * - 永久删除与删文件夹通过墓碑记录双向传播，避免旧设备反复复活已删内容；
 * - 隐私笔记同步默认关闭，可在设置中按需开启。
 */
object WebDavSyncManager {
    private const val MANIFEST_VERSION = 1
    private const val MANIFEST_FILE = "manifest.json"
    private const val AUTO_DEBOUNCE_MS = 5_000L
    private const val RESUME_MIN_INTERVAL_MS = 30_000L

    var config by mutableStateOf(WebDavConfig())
        private set

    var state by mutableStateOf<SyncState>(SyncState.Idle)
        private set

    var lastSyncedAt by mutableLongStateOf(0L)
        private set

    var lastSummary by mutableStateOf("")
        private set

    val isSyncing: Boolean get() = state is SyncState.Syncing

    private val syncMutex = Mutex()
    private var debounceJob: Job? = null
    private var pendingResync = false
    private var lastAutoAttemptElapsed = 0L

    fun init(context: Context) {
        val ctx = context.applicationContext
        // 避免在冷启动主线程上调用 AndroidKeyStore / Cipher IPC，异步加载凭据与上次同步状态
        NotesApp.instance.appScope.launch(com.memo.notes.core.AppExecutors.io) {
            val loadedCfg = WebDavPrefs.load(ctx)
            val loadedAt = WebDavPrefs.loadLastSyncAt(ctx)
            val loadedSummary = WebDavPrefs.loadLastSummary(ctx)
            withContext(Dispatchers.Main.immediate) {
                config = loadedCfg
                lastSyncedAt = loadedAt
                lastSummary = loadedSummary
                state = if (loadedAt > 0L && loadedSummary.isNotEmpty()) {
                    SyncState.Success(loadedSummary, loadedAt)
                } else {
                    SyncState.Idle
                }
            }
            if (loadedCfg.isActive) {
                triggerOnForeground()
            }
        }
    }

    fun saveConfig(context: Context, next: WebDavConfig) {
        val ctx = context.applicationContext
        val prev = config
        val clean = next.copy(
            serverUrl = next.serverUrl.trim(),
            remoteDir = next.remoteDir.trim().ifBlank { WebDavConfig.DEFAULT_REMOTE_DIR },
            username = next.username.trim(),
        )
        if (prev.mode != clean.mode || prev.rootCollectionUrl() != clean.rootCollectionUrl()) {
            MarkdownWebDavSync.clearBaseline(ctx)
        }
        config = clean
        NotesApp.instance.appScope.launch(com.memo.notes.core.AppExecutors.io) {
            WebDavPrefs.save(ctx, clean)
        }
        if (!clean.isActive) {
            debounceJob?.cancel()
            if (state is SyncState.Error) state = SyncState.Idle
        }
    }

    fun disconnect(context: Context) {
        debounceJob?.cancel()
        pendingResync = false
        WebDavPrefs.clear(context)
        MarkdownWebDavSync.clearBaseline(context)
        config = WebDavConfig()
        lastSyncedAt = 0L
        lastSummary = ""
        state = SyncState.Idle
    }

    /** 测试服务器连通性、账号密码与目录权限（不修改本地数据） */
    suspend fun testConnection(candidate: WebDavConfig): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = candidate.copy(
                serverUrl = candidate.serverUrl.trim(),
                remoteDir = candidate.remoteDir.trim().ifBlank { WebDavConfig.DEFAULT_REMOTE_DIR },
                username = candidate.username.trim(),
            )
            if (clean.serverUrl.isBlank()) throw WebDavException(0, "请填写 WebDAV 服务器地址")
            if (clean.username.isBlank()) throw WebDavException(0, "请填写账号")
            if (clean.password.isBlank()) throw WebDavException(0, "请填写密码或应用密码")
            WebDavClient(clean).testConnection()
            val dirLabel = clean.remoteDirSegments().joinToString("/").ifEmpty { "/" }
            "连接成功（${clean.mode.label}），同步目录「$dirLabel」已就绪"
        }
    }

    /** 本地发生编辑/新建/移动/删除时触发防抖自动同步 */
    fun notifyLocalChange() {
        val cfg = config
        if (!cfg.isActive || !cfg.autoSync) return
        if (syncMutex.isLocked) {
            pendingResync = true
            return
        }
        debounceJob?.cancel()
        debounceJob = NotesApp.instance.appScope.launch {
            delay(AUTO_DEBOUNCE_MS)
            debounceJob = null
            syncNow(silent = true)
        }
    }

    /** 应用启动或回到前台时按节流自动同步 */
    fun triggerOnForeground() {
        val cfg = config
        if (!cfg.isActive || !cfg.autoSync) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastAutoAttemptElapsed < RESUME_MIN_INTERVAL_MS) return
        lastAutoAttemptElapsed = now
        NotesApp.instance.appScope.launch {
            syncNow(silent = true)
        }
    }

    /** 手动或后台触发一次完整双向增量同步 */
    fun launchSync(silent: Boolean = false) {
        NotesApp.instance.appScope.launch { syncNow(silent = silent) }
    }

    /**
     * 从 WebDAV 同步目录直接还原数据到本地（兼容原生无损模式与开放 Markdown 模式）：
     * - [replaceLocal] = false（安全合并还原）：清除本机墓碑与增量基线，强制拉取云端全部笔记与附件合并到本机；
     * - [replaceLocal] = true（云端覆盖还原）：用云端现有文件夹与备忘录完整覆盖本机非锁定笔记（原生模式支持直接覆盖；Markdown 模式自动先清空基线再全量拉回）。
     */
    suspend fun restoreFromCloud(replaceLocal: Boolean = false): Result<String> {
        val app = NotesApp.instance
        val cfg = config
        if (!cfg.isConfigured) {
            return Result.failure(WebDavException(0, "请先填写并保存 WebDAV 服务器配置"))
        }
        if (!hasNetwork(app)) {
            return Result.failure(WebDavException(0, "当前无可用网络连接"))
        }
        return syncMutex.withLock {
            pendingResync = false
            debounceJob?.cancel()
            debounceJob = null
            state = SyncState.Syncing("正在连接 WebDAV 还原数据…", progress = 0.05f)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val client = WebDavClient(cfg)
                    if (cfg.mode == WebDavSyncMode.MARKDOWN) {
                        MarkdownWebDavSync.clearBaseline(app)
                        app.repo.clearSyncTombstones()
                        if (replaceLocal) {
                            app.repo.restoreFromBackup(
                                folders = emptyList(),
                                notes = emptyList(),
                                replaceAll = true,
                                includeLocked = cfg.syncLockedNotes,
                                triggerSync = false,
                            )
                        }
                        val summary = MarkdownWebDavSync.sync(app, cfg, client, silent = false) { nextState ->
                            state = nextState
                        }
                        "已从云端还原 · $summary"
                    } else {
                        performNativeRestoreFromCloud(app, cfg, client, replaceLocal)
                    }
                }
            }
            result.fold(
                onSuccess = { summary ->
                    val doneAt = System.currentTimeMillis()
                    lastSyncedAt = doneAt
                    lastSummary = summary
                    WebDavPrefs.saveLastSync(app, doneAt, summary)
                    state = SyncState.Success(summary, doneAt)
                    Result.success(summary)
                },
                onFailure = { e ->
                    if (e is CancellationException) throw e
                    val msg = (e as? WebDavException)?.userMessage ?: (e.message ?: "从云端还原失败")
                    state = SyncState.Error(msg, System.currentTimeMillis())
                    Result.failure(e)
                },
            )
        }
    }

    private suspend fun performNativeRestoreFromCloud(
        app: NotesApp,
        cfg: WebDavConfig,
        client: WebDavClient,
        replaceLocal: Boolean,
    ): String {
        state = SyncState.Syncing("正在读取云端索引…", progress = 0.12f)
        val manifestBytes = client.getBytes(cfg.childUrl(MANIFEST_FILE))
            ?: throw WebDavException(404, "云端目录中未找到同步数据（manifest.json）")
        if (manifestBytes.isEmpty()) throw WebDavException(0, "云端索引为空，暂无可还原数据")

        val remote = parseManifest(manifestBytes)
        val targetNotes = remote.notes.values.filter { cfg.syncLockedNotes || !it.locked }
        if (targetNotes.isEmpty() && remote.folders.isEmpty()) {
            throw WebDavException(0, "云端暂无可还原的备忘录")
        }

        val folderUpserts = remote.folders.values.map { rf ->
            NotesRepository.RemoteFolderUpsert(rf.syncId, rf.name, rf.sort, rf.created, rf.updatedAt)
        }
        val noteUpserts = ArrayList<NotesRepository.RemoteNoteUpsert>(targetNotes.size)
        val attachments = app.attachments
        var restoredAtts = 0

        targetNotes.forEachIndexed { idx, rn ->
            val frac = 0.16f + 0.72f * ((idx + 1).toFloat() / targetNotes.size.coerceAtLeast(1))
            state = SyncState.Syncing(
                stage = "正在从云端还原备忘录 (${idx + 1}/${targetNotes.size})…",
                progress = frac,
                completed = idx + 1,
                total = targetNotes.size,
            )
            val body = client.getBytes(cfg.childUrl("notes", "${rn.syncId}.bin")) ?: return@forEachIndexed
            val doc = DocCodec.decode(body)
            val docFiles = doc.attachments.filterIsInstance<ImageAttachment>().map { it.file }
            for (f in (rn.files + docFiles).distinct()) {
                val localFile = attachments.file(f)
                if (!localFile.exists() || localFile.length() <= 0L) {
                    val bytes = client.getBytes(cfg.childUrl("attachments", f))
                    if (bytes != null && bytes.isNotEmpty()) {
                        attachments.saveRemoteBytes(f, bytes)
                        restoredAtts++
                    }
                }
            }
            noteUpserts += NotesRepository.RemoteNoteUpsert(
                syncId = rn.syncId,
                folderSyncId = rn.folderSyncId,
                body = body,
                created = rn.created,
                modified = rn.modified,
                updatedAt = rn.updatedAt,
                pinned = rn.pinned,
                deleted = rn.deleted,
                locked = rn.locked,
            )
        }

        state = SyncState.Syncing("正在写入本机数据库…", progress = 0.94f)
        val (_, writtenNotes) = app.repo.restoreFromBackup(
            folders = folderUpserts,
            notes = noteUpserts,
            replaceAll = replaceLocal,
            includeLocked = cfg.syncLockedNotes,
            triggerSync = false,
        )
        state = SyncState.Syncing("还原完成", progress = 1f)
        delay(200L)
        return if (restoredAtts > 0) "已从 WebDAV 还原 $writtenNotes 篇备忘录（含 $restoredAtts 张图片）"
        else "已从 WebDAV 还原 $writtenNotes 篇备忘录"
    }

    suspend fun syncNow(silent: Boolean = false): Result<String> {
        val app = NotesApp.instance
        val cfg = config
        if (!cfg.isActive) {
            val err = WebDavException(0, "尚未开启或配置 WebDAV 同步")
            if (!silent) state = SyncState.Error(err.userMessage, System.currentTimeMillis())
            return Result.failure(err)
        }
        if (!hasNetwork(app)) {
            val err = WebDavException(0, "当前无可用网络连接")
            if (!silent) state = SyncState.Error(err.userMessage, System.currentTimeMillis())
            return Result.failure(err)
        }

        var shouldResync = false
        val finalResult = syncMutex.withLock {
            pendingResync = false
            val curJob = currentCoroutineContext()[Job]
            val pendingJob = debounceJob
            if (pendingJob != null && pendingJob !== curJob) {
                pendingJob.cancel()
                debounceJob = null
            }
            state = SyncState.Syncing("正在连接 WebDAV…", progress = null)
            try {
                val result = withContext(Dispatchers.IO) {
                    runCatching { performTwoWaySync(app, cfg, silent) }
                }
                result.fold(
                    onSuccess = { summary ->
                        val doneAt = System.currentTimeMillis()
                        lastSyncedAt = doneAt
                        lastSummary = summary
                        WebDavPrefs.saveLastSync(app, doneAt, summary)
                        state = SyncState.Success(summary, doneAt)
                        shouldResync = pendingResync
                        pendingResync = false
                        Result.success(summary)
                    },
                    onFailure = { e ->
                        if (e is CancellationException) throw e
                        val msg = (e as? WebDavException)?.userMessage ?: (e.message ?: "同步失败，请稍后重试")
                        state = SyncState.Error(msg, System.currentTimeMillis())
                        pendingResync = false
                        Result.failure(e)
                    },
                )
            } catch (e: CancellationException) {
                if (state is SyncState.Syncing) {
                    state = if (lastSyncedAt > 0L && lastSummary.isNotEmpty()) {
                        SyncState.Success(lastSummary, lastSyncedAt)
                    } else {
                        SyncState.Idle
                    }
                }
                throw e
            }
        }
        if (shouldResync && config.isActive && config.autoSync) {
            notifyLocalChange()
        }
        return finalResult
    }

    // ---------------------------------------------------------------- 核心双向合并算法

    private data class RemoteFolder(
        val syncId: String,
        val name: String,
        val sort: Int,
        val created: Long,
        val updatedAt: Long,
    )

    private data class RemoteNoteMeta(
        val syncId: String,
        val folderSyncId: String,
        val created: Long,
        val modified: Long,
        val updatedAt: Long,
        val pinned: Boolean,
        val deleted: Long?,
        val locked: Boolean,
        val contentHash: String,
        val files: List<String>,
    )

    private data class RemoteManifest(
        val folders: Map<String, RemoteFolder>,
        val notes: Map<String, RemoteNoteMeta>,
        val tombstones: Map<Pair<String, String>, Long>,
    )

    private suspend fun performTwoWaySync(app: NotesApp, cfg: WebDavConfig, silent: Boolean): String {
        val client = WebDavClient(cfg)
        if (cfg.mode == WebDavSyncMode.MARKDOWN) {
            return MarkdownWebDavSync.sync(app, cfg, client, silent) { nextState ->
                state = nextState
            }
        }
        val repo = app.repo
        val attachments = app.attachments
        val prevSyncAt = lastSyncedAt

        client.ensureSyncLayout()

        state = SyncState.Syncing("正在拉取云端索引…", progress = 0.08f)
        val manifestUrl = cfg.childUrl(MANIFEST_FILE)
        val remoteBytes = client.getBytes(manifestUrl)
        val remote = if (remoteBytes != null && remoteBytes.isNotEmpty()) {
            parseManifest(remoteBytes)
        } else {
            RemoteManifest(emptyMap(), emptyMap(), emptyMap())
        }

        state = SyncState.Syncing("正在比对本地与云端变更…", progress = 0.14f)
        val local = repo.snapshotForSync()

        // 1. 合并删除墓碑（双方取最新 deletedAt）
        val mergedTombstones = HashMap<Pair<String, String>, Long>()
        for ((k, ts) in remote.tombstones) mergedTombstones[k] = ts
        for (t in local.tombstones) {
            val key = t.kind to t.syncId
            mergedTombstones[key] = maxOf(mergedTombstones[key] ?: 0L, t.deletedAt)
        }

        // 2. 合并文件夹（支持默认文件夹对齐与同名用户文件夹首次去重合并）
        val localFoldersBySync = local.folders.associateBy { it.syncId }.toMutableMap()
        val folderSyncRemaps = HashMap<String, String>() // localOldSyncId -> adoptedRemoteSyncId
        val remoteFoldersByName = remote.folders.values
            .filter { it.syncId != NotesDb.DEFAULT_FOLDER_SYNC_ID }
            .associateBy { it.name }

        for (lf in local.folders) {
            if (lf.syncId == NotesDb.DEFAULT_FOLDER_SYNC_ID) continue
            if (lf.syncId in remote.folders) continue
            val sameNameRemote = remoteFoldersByName[lf.name]
            if (sameNameRemote != null && sameNameRemote.syncId !in localFoldersBySync) {
                val tombTs = mergedTombstones["folder" to sameNameRemote.syncId] ?: 0L
                if (tombTs < maxOf(lf.updatedAt, sameNameRemote.updatedAt)) {
                    folderSyncRemaps[lf.syncId] = sameNameRemote.syncId
                }
            }
        }

        val effectiveLocalFolders = local.folders.associate { lf ->
            val sid = folderSyncRemaps[lf.syncId] ?: lf.syncId
            sid to lf.copy(syncId = sid)
        }

        val allFolderIds = LinkedHashSet<String>().apply {
            addAll(effectiveLocalFolders.keys)
            addAll(remote.folders.keys)
        }

        val finalFolders = LinkedHashMap<String, RemoteFolder>()
        val folderUpserts = ArrayList<NotesRepository.RemoteFolderUpsert>()
        val folderDeletes = HashSet<String>()

        for (sid in allFolderIds) {
            val lf = effectiveLocalFolders[sid]
            val rf = remote.folders[sid]
            val tombTs = if (sid == NotesDb.DEFAULT_FOLDER_SYNC_ID) 0L else (mergedTombstones["folder" to sid] ?: 0L)
            val maxUpdated = maxOf(lf?.updatedAt ?: 0L, rf?.updatedAt ?: 0L)
            if (tombTs > 0L && tombTs >= maxUpdated) {
                if (lf != null) folderDeletes += sid
                continue
            }
            when {
                lf != null && rf == null -> {
                    finalFolders[sid] = RemoteFolder(sid, lf.name, lf.sort, lf.created, lf.updatedAt)
                }
                lf == null && rf != null -> {
                    finalFolders[sid] = rf
                    folderUpserts += NotesRepository.RemoteFolderUpsert(rf.syncId, rf.name, rf.sort, rf.created, rf.updatedAt)
                }
                lf != null && rf != null -> {
                    if (rf.updatedAt > lf.updatedAt) {
                        finalFolders[sid] = rf
                        if (rf.name != lf.name || rf.sort != lf.sort) {
                            folderUpserts += NotesRepository.RemoteFolderUpsert(rf.syncId, rf.name, rf.sort, rf.created, rf.updatedAt)
                        }
                    } else {
                        finalFolders[sid] = RemoteFolder(sid, lf.name, lf.sort, lf.created, lf.updatedAt)
                    }
                }
            }
        }

        // 3. 一次性列出远端附件目录，避免对每个图片发 HEAD 请求
        val remoteAttachmentNames = client.listFileNames(cfg.childUrl("attachments", trailingSlash = true))?.toMutableSet()

        fun localFileNeedsUpload(fileName: String): Boolean {
            val localFile = attachments.file(fileName)
            if (!localFile.exists() || localFile.length() <= 0L) return false
            return remoteAttachmentNames == null || fileName !in remoteAttachmentNames
        }

        fun remoteFileNeedsDownload(fileName: String): Boolean {
            val localFile = attachments.file(fileName)
            return !localFile.exists() || localFile.length() <= 0L
        }

        // 4. 合并备忘录前先预估本次实际网络传输单元，驱动精确进度条（0.18 -> 0.86）
        val localNotesBySync = local.notes.associateBy { it.syncId }
        val localHashes = HashMap<String, String>(local.notes.size)
        for (ln in local.notes) localHashes[ln.syncId] = sha256Hex(ln.body)

        val allNoteIds = LinkedHashSet<String>().apply {
            addAll(localNotesBySync.keys)
            addAll(remote.notes.keys)
        }

        var totalUnits = 0
        for (sid in allNoteIds) {
            val ln = localNotesBySync[sid]
            val rn = remote.notes[sid]
            if (!cfg.syncLockedNotes && ((ln?.locked == true) || (rn?.locked == true))) continue
            val tombTs = mergedTombstones["note" to sid] ?: 0L
            val maxUpdated = maxOf(ln?.updatedAt ?: 0L, rn?.updatedAt ?: 0L)
            if (tombTs > 0L && tombTs >= maxUpdated) {
                if (rn != null) totalUnits += 1
                continue
            }
            when {
                ln != null && rn == null -> {
                    totalUnits += 1 + ln.files.distinct().count(::localFileNeedsUpload)
                }
                ln == null && rn != null -> {
                    totalUnits += 1 + rn.files.distinct().count(::remoteFileNeedsDownload)
                }
                ln != null && rn != null -> {
                    val localHash = localHashes[sid].orEmpty()
                    if (localHash == rn.contentHash) {
                        totalUnits += ln.files.distinct().count(::localFileNeedsUpload)
                    } else {
                        val isConflict = prevSyncAt > 0L && ln.updatedAt > prevSyncAt && rn.updatedAt > prevSyncAt
                        totalUnits += if (isConflict) 2 else 1
                        totalUnits += if (ln.updatedAt >= rn.updatedAt) {
                            ln.files.distinct().count(::localFileNeedsUpload)
                        } else {
                            rn.files.distinct().count(::remoteFileNeedsDownload)
                        }
                    }
                }
            }
        }

        var doneUnits = 0
        fun reportUnit(stagePrefix: String) {
            doneUnits++
            if (doneUnits > totalUnits) totalUnits = doneUnits
            val frac = 0.18f + 0.68f * (doneUnits.toFloat() / totalUnits.coerceAtLeast(1)).coerceIn(0f, 1f)
            state = SyncState.Syncing(
                stage = "$stagePrefix ($doneUnits/$totalUnits)…",
                progress = frac,
                completed = doneUnits,
                total = totalUnits,
            )
        }

        if (totalUnits > 0) {
            state = SyncState.Syncing("正在同步备忘录与附件 (0/$totalUnits)…", progress = 0.18f, completed = 0, total = totalUnits)
        } else {
            state = SyncState.Syncing("正在校验同步状态…", progress = 0.65f)
        }

        suspend fun uploadAttachmentIfMissing(fileName: String): Boolean {
            val localFile = attachments.file(fileName)
            if (!localFile.exists() || localFile.length() <= 0L) return false
            val url = cfg.childUrl("attachments", fileName)
            val alreadyRemote = if (remoteAttachmentNames != null) {
                fileName in remoteAttachmentNames
            } else {
                client.exists(url)
            }
            if (alreadyRemote) return false
            val mime = if (fileName.endsWith(".png", ignoreCase = true)) "image/png" else "image/jpeg"
            client.putBytes(url, localFile.readBytes(), mime)
            remoteAttachmentNames?.add(fileName)
            reportUnit("正在上传图片附件")
            return true
        }

        suspend fun downloadAttachmentIfMissing(fileName: String): Boolean {
            val localFile = attachments.file(fileName)
            if (localFile.exists() && localFile.length() > 0L) return false
            val bytes = client.getBytes(cfg.childUrl("attachments", fileName)) ?: return false
            if (bytes.isEmpty()) return false
            attachments.saveRemoteBytes(fileName, bytes)
            reportUnit("正在下载图片附件")
            return true
        }

        val finalNotes = LinkedHashMap<String, RemoteNoteMeta>()
        val noteUpserts = ArrayList<NotesRepository.RemoteNoteUpsert>()
        val noteDeletes = HashSet<String>()

        var uploadedCount = 0
        var downloadedCount = 0
        var conflictCount = 0
        var attachmentsSynced = 0

        for (sid in allNoteIds) {
            val lnRaw = localNotesBySync[sid]
            val ln = lnRaw?.let {
                val remappedFolder = folderSyncRemaps[it.folderSyncId] ?: it.folderSyncId
                if (remappedFolder != it.folderSyncId) it.copy(folderSyncId = remappedFolder) else it
            }
            val rn = remote.notes[sid]

            // 隐私笔记保护：当未开启「同步隐私笔记」时，本机隐私笔记绝不上传，也不误删远端已有隐私记录
            if (!cfg.syncLockedNotes) {
                if (ln != null && ln.locked && rn == null) continue
                if (rn != null && rn.locked && ln == null) {
                    finalNotes[sid] = rn
                    continue
                }
                if ((ln?.locked == true) || (rn?.locked == true)) {
                    if (rn != null) finalNotes[sid] = rn
                    continue
                }
            }

            val tombTs = mergedTombstones["note" to sid] ?: 0L
            val maxUpdated = maxOf(ln?.updatedAt ?: 0L, rn?.updatedAt ?: 0L)
            if (tombTs > 0L && tombTs >= maxUpdated) {
                if (ln != null) noteDeletes += sid
                if (rn != null) {
                    try {
                        client.delete(cfg.childUrl("notes", "$sid.bin"))
                    } catch (_: Exception) {
                    }
                    reportUnit("正在清理已删笔记")
                }
                continue
            }

            when {
                // 仅本地存在 → 上传
                ln != null && rn == null -> {
                    val hash = localHashes[sid] ?: sha256Hex(ln.body)
                    client.putBytes(cfg.childUrl("notes", "$sid.bin"), ln.body)
                    reportUnit("正在上传备忘录")
                    for (f in ln.files.distinct()) {
                        if (uploadAttachmentIfMissing(f)) attachmentsSynced++
                    }
                    finalNotes[sid] = RemoteNoteMeta(
                        syncId = sid,
                        folderSyncId = ln.folderSyncId,
                        created = ln.created,
                        modified = ln.modified,
                        updatedAt = ln.updatedAt,
                        pinned = ln.pinned,
                        deleted = ln.deleted,
                        locked = ln.locked,
                        contentHash = hash,
                        files = ln.files,
                    )
                    uploadedCount++
                }

                // 仅远端存在 → 下载
                ln == null && rn != null -> {
                    val body = client.getBytes(cfg.childUrl("notes", "$sid.bin"))
                    reportUnit("正在下载备忘录")
                    if (body == null) {
                        // 远端正文文件缺失时跳过本次写入，保持远端记录不丢失
                        finalNotes[sid] = rn
                        continue
                    }
                    val doc = DocCodec.decode(body)
                    val files = doc.attachments.filterIsInstance<ImageAttachment>().map { it.file }
                    for (f in (rn.files + files).distinct()) {
                        if (downloadAttachmentIfMissing(f)) attachmentsSynced++
                    }
                    noteUpserts += NotesRepository.RemoteNoteUpsert(
                        syncId = sid,
                        folderSyncId = rn.folderSyncId,
                        body = body,
                        created = rn.created,
                        modified = rn.modified,
                        updatedAt = rn.updatedAt,
                        pinned = rn.pinned,
                        deleted = rn.deleted,
                        locked = rn.locked,
                    )
                    finalNotes[sid] = rn
                    downloadedCount++
                }

                // 双方都存在 → 增量比对 + 冲突保护
                ln != null && rn != null -> {
                    val localHash = localHashes[sid] ?: sha256Hex(ln.body)
                    val metaSame = ln.folderSyncId == rn.folderSyncId &&
                        ln.pinned == rn.pinned &&
                        ln.deleted == rn.deleted &&
                        ln.locked == rn.locked &&
                        ln.modified == rn.modified

                    if (localHash == rn.contentHash) {
                        if (metaSame) {
                            // 完全一致：仍确保远端/本地附件完整（修复异常中断留下的缺图）
                            for (f in ln.files) {
                                if (uploadAttachmentIfMissing(f)) attachmentsSynced++
                            }
                            finalNotes[sid] = if (ln.updatedAt >= rn.updatedAt) {
                                rn.copy(updatedAt = ln.updatedAt)
                            } else rn
                        } else if (ln.updatedAt >= rn.updatedAt) {
                            finalNotes[sid] = RemoteNoteMeta(
                                syncId = sid,
                                folderSyncId = ln.folderSyncId,
                                created = ln.created,
                                modified = ln.modified,
                                updatedAt = ln.updatedAt,
                                pinned = ln.pinned,
                                deleted = ln.deleted,
                                locked = ln.locked,
                                contentHash = localHash,
                                files = ln.files,
                            )
                            uploadedCount++
                        } else {
                            noteUpserts += NotesRepository.RemoteNoteUpsert(
                                syncId = sid,
                                folderSyncId = rn.folderSyncId,
                                body = ln.body,
                                created = rn.created,
                                modified = rn.modified,
                                updatedAt = rn.updatedAt,
                                pinned = rn.pinned,
                                deleted = rn.deleted,
                                locked = rn.locked,
                            )
                            finalNotes[sid] = rn
                            downloadedCount++
                        }
                    } else {
                        // 内容不同：判断是否属于双端并发编辑冲突
                        val isConcurrentConflict = prevSyncAt > 0L &&
                            ln.updatedAt > prevSyncAt &&
                            rn.updatedAt > prevSyncAt

                        if (ln.updatedAt >= rn.updatedAt) {
                            // 本地较新胜出
                            if (isConcurrentConflict) {
                                // 将远端较旧版本另存为冲突副本，避免丢稿
                                val remoteBody = client.getBytes(cfg.childUrl("notes", "$sid.bin"))
                                if (remoteBody != null && remoteBody.isNotEmpty()) {
                                    val copyBody = markConflictCopyBody(remoteBody)
                                    val copyDoc = DocCodec.decode(copyBody)
                                    val copyFiles = copyDoc.attachments.filterIsInstance<ImageAttachment>().map { it.file }
                                    for (f in (rn.files + copyFiles).distinct()) {
                                        if (downloadAttachmentIfMissing(f)) attachmentsSynced++
                                    }
                                    val copySid = UUID.randomUUID().toString()
                                    val copyNow = System.currentTimeMillis()
                                    client.putBytes(cfg.childUrl("notes", "$copySid.bin"), copyBody)
                                    reportUnit("正在保存冲突副本")
                                    noteUpserts += NotesRepository.RemoteNoteUpsert(
                                        syncId = copySid,
                                        folderSyncId = rn.folderSyncId,
                                        body = copyBody,
                                        created = rn.created,
                                        modified = copyNow,
                                        updatedAt = copyNow,
                                        pinned = false,
                                        deleted = null,
                                        locked = rn.locked,
                                    )
                                    finalNotes[copySid] = RemoteNoteMeta(
                                        syncId = copySid,
                                        folderSyncId = rn.folderSyncId,
                                        created = rn.created,
                                        modified = copyNow,
                                        updatedAt = copyNow,
                                        pinned = false,
                                        deleted = null,
                                        locked = rn.locked,
                                        contentHash = sha256Hex(copyBody),
                                        files = copyFiles,
                                    )
                                    conflictCount++
                                }
                            }
                            client.putBytes(cfg.childUrl("notes", "$sid.bin"), ln.body)
                            reportUnit("正在上传备忘录")
                            for (f in ln.files.distinct()) {
                                if (uploadAttachmentIfMissing(f)) attachmentsSynced++
                            }
                            finalNotes[sid] = RemoteNoteMeta(
                                syncId = sid,
                                folderSyncId = ln.folderSyncId,
                                created = ln.created,
                                modified = ln.modified,
                                updatedAt = ln.updatedAt,
                                pinned = ln.pinned,
                                deleted = ln.deleted,
                                locked = ln.locked,
                                contentHash = localHash,
                                files = ln.files,
                            )
                            uploadedCount++
                        } else {
                            // 远端较新胜出
                            val remoteBody = client.getBytes(cfg.childUrl("notes", "$sid.bin"))
                            reportUnit("正在下载备忘录")
                            if (remoteBody == null) {
                                finalNotes[sid] = rn
                                continue
                            }
                            if (isConcurrentConflict) {
                                // 将本地较旧版本另存为冲突副本并同步上传
                                val copyBody = markConflictCopyBody(ln.body)
                                val copySid = UUID.randomUUID().toString()
                                val copyNow = System.currentTimeMillis()
                                client.putBytes(cfg.childUrl("notes", "$copySid.bin"), copyBody)
                                reportUnit("正在保存冲突副本")
                                for (f in ln.files.distinct()) {
                                    if (uploadAttachmentIfMissing(f)) attachmentsSynced++
                                }
                                noteUpserts += NotesRepository.RemoteNoteUpsert(
                                    syncId = copySid,
                                    folderSyncId = ln.folderSyncId,
                                    body = copyBody,
                                    created = ln.created,
                                    modified = copyNow,
                                    updatedAt = copyNow,
                                    pinned = false,
                                    deleted = null,
                                    locked = ln.locked,
                                )
                                finalNotes[copySid] = RemoteNoteMeta(
                                    syncId = copySid,
                                    folderSyncId = ln.folderSyncId,
                                    created = ln.created,
                                    modified = copyNow,
                                    updatedAt = copyNow,
                                    pinned = false,
                                    deleted = null,
                                    locked = ln.locked,
                                    contentHash = sha256Hex(copyBody),
                                    files = ln.files,
                                )
                                conflictCount++
                            }
                            val remoteDoc = DocCodec.decode(remoteBody)
                            val remoteFiles = remoteDoc.attachments.filterIsInstance<ImageAttachment>().map { it.file }
                            for (f in (rn.files + remoteFiles).distinct()) {
                                if (downloadAttachmentIfMissing(f)) attachmentsSynced++
                            }
                            noteUpserts += NotesRepository.RemoteNoteUpsert(
                                syncId = sid,
                                folderSyncId = rn.folderSyncId,
                                body = remoteBody,
                                created = rn.created,
                                modified = rn.modified,
                                updatedAt = rn.updatedAt,
                                pinned = rn.pinned,
                                deleted = rn.deleted,
                                locked = rn.locked,
                            )
                            finalNotes[sid] = rn
                            downloadedCount++
                        }
                    }
                }
            }
        }

        // 5. 原子落盘本地数据库
        state = SyncState.Syncing("正在保存本地数据…", progress = 0.90f, completed = doneUnits, total = totalUnits)
        val now = System.currentTimeMillis()
        val tombstoneCutoff = now - 90L * 24 * 3600 * 1000
        val prunedTombstones = mergedTombstones
            .filterValues { it >= tombstoneCutoff }
            .map { (k, ts) -> NotesRepository.SyncTombstoneRow(k.first, k.second, ts) }

        repo.applySyncChanges(
            folderSyncRemaps = folderSyncRemaps,
            folderUpserts = folderUpserts,
            folderDeletes = folderDeletes,
            noteUpserts = noteUpserts,
            noteDeletes = noteDeletes,
            tombstoneUpserts = prunedTombstones,
        )

        // 6. 最后提交合并后的 manifest.json（作为原子提交点）
        state = SyncState.Syncing("正在更新云端索引…", progress = 0.95f, completed = doneUnits, total = totalUnits)
        val nextManifestBytes = encodeManifest(
            syncedAt = now,
            folders = finalFolders.values.toList(),
            notes = finalNotes.values.toList(),
            tombstones = prunedTombstones,
        )
        client.putBytes(manifestUrl, nextManifestBytes, "application/json; charset=utf-8")

        state = SyncState.Syncing("同步完成", progress = 1f, completed = totalUnits, total = totalUnits)
        if (!silent) delay(220L)

        return buildSummary(uploadedCount, downloadedCount, attachmentsSynced, conflictCount, folderUpserts.size + folderDeletes.size + noteDeletes.size)
    }

    private fun buildSummary(uploaded: Int, downloaded: Int, attachments: Int, conflicts: Int, structural: Int): String {
        val parts = ArrayList<String>()
        if (uploaded > 0) parts += "上传 $uploaded 篇"
        if (downloaded > 0) parts += "下载 $downloaded 篇"
        if (attachments > 0) parts += "图片 $attachments 张"
        if (conflicts > 0) parts += "冲突副本 $conflicts 篇"
        return when {
            parts.isNotEmpty() -> "已同步 · ${parts.joinToString("，")}"
            structural > 0 -> "已同步文件夹与删除状态"
            else -> "已是最新"
        }
    }

    /** 给冲突副本首行标题追加「（同步冲突副本）」并平移后续富文本区间与附件偏移，保证排版零错位 */
    internal fun markConflictCopyBody(rawBody: ByteArray): ByteArray {
        val doc = DocCodec.decode(rawBody)
        val suffix = "（同步冲突副本）"
        val firstNl = doc.text.indexOf('\n')
        val insertAt = if (firstNl < 0) doc.text.length else firstNl
        val firstLine = doc.text.substring(0, insertAt)
        if (firstLine.endsWith(suffix)) return rawBody
        val newText = doc.text.substring(0, insertAt) + suffix + doc.text.substring(insertAt)
        val delta = suffix.length
        val newRuns = doc.runs.map { r ->
            val s = if (r.start > insertAt) r.start + delta else r.start
            val e = if (r.end > insertAt) r.end + delta else r.end
            CharRun(r.kind, s, e, r.value)
        }
        val newAtts = doc.attachments.map { a ->
            val off = if (a.offset >= insertAt) a.offset + delta else a.offset
            a.withOffset(off)
        }
        return DocCodec.encode(NoteDoc(newText, doc.paras, newRuns, newAtts))
    }

    private fun parseManifest(bytes: ByteArray): RemoteManifest {
        val obj = runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrNull()
            ?: throw WebDavException(0, "云端同步索引文件损坏，请检查同步目录")
        val folders = LinkedHashMap<String, RemoteFolder>()
        val fArr = obj.optJSONArray("folders") ?: JSONArray()
        for (i in 0 until fArr.length()) {
            val f = fArr.optJSONObject(i) ?: continue
            val sid = f.optString("syncId")
            if (sid.isBlank()) continue
            folders[sid] = RemoteFolder(
                syncId = sid,
                name = f.optString("name", "未命名"),
                sort = f.optInt("sort", 0),
                created = f.optLong("created", 0L),
                updatedAt = f.optLong("updatedAt", 0L),
            )
        }
        val notes = LinkedHashMap<String, RemoteNoteMeta>()
        val nArr = obj.optJSONArray("notes") ?: JSONArray()
        for (i in 0 until nArr.length()) {
            val n = nArr.optJSONObject(i) ?: continue
            val sid = n.optString("syncId")
            if (sid.isBlank()) continue
            val filesArr = n.optJSONArray("files")
            val files = ArrayList<String>()
            if (filesArr != null) {
                for (j in 0 until filesArr.length()) {
                    val fn = filesArr.optString(j)
                    if (fn.isNotBlank()) files += fn
                }
            }
            notes[sid] = RemoteNoteMeta(
                syncId = sid,
                folderSyncId = n.optString("folderSyncId", NotesDb.DEFAULT_FOLDER_SYNC_ID),
                created = n.optLong("created", 0L),
                modified = n.optLong("modified", 0L),
                updatedAt = n.optLong("updatedAt", 0L),
                pinned = n.optBoolean("pinned", false),
                deleted = if (n.isNull("deleted")) null else n.optLong("deleted"),
                locked = n.optBoolean("locked", false),
                contentHash = n.optString("contentHash", ""),
                files = files,
            )
        }
        val tombstones = HashMap<Pair<String, String>, Long>()
        val tArr = obj.optJSONArray("tombstones") ?: JSONArray()
        for (i in 0 until tArr.length()) {
            val t = tArr.optJSONObject(i) ?: continue
            val kind = t.optString("kind")
            val sid = t.optString("syncId")
            val delAt = t.optLong("deletedAt", 0L)
            if (kind.isNotBlank() && sid.isNotBlank() && delAt > 0L) {
                tombstones[kind to sid] = delAt
            }
        }
        return RemoteManifest(folders, notes, tombstones)
    }

    private fun encodeManifest(
        syncedAt: Long,
        folders: List<RemoteFolder>,
        notes: List<RemoteNoteMeta>,
        tombstones: List<NotesRepository.SyncTombstoneRow>,
    ): ByteArray {
        val root = JSONObject()
        root.put("version", MANIFEST_VERSION)
        root.put("syncedAt", syncedAt)
        val fArr = JSONArray()
        for (f in folders) {
            fArr.put(JSONObject().apply {
                put("syncId", f.syncId)
                put("name", f.name)
                put("sort", f.sort)
                put("created", f.created)
                put("updatedAt", f.updatedAt)
            })
        }
        root.put("folders", fArr)
        val nArr = JSONArray()
        for (n in notes) {
            nArr.put(JSONObject().apply {
                put("syncId", n.syncId)
                put("folderSyncId", n.folderSyncId)
                put("created", n.created)
                put("modified", n.modified)
                put("updatedAt", n.updatedAt)
                put("pinned", n.pinned)
                if (n.deleted != null) put("deleted", n.deleted) else put("deleted", JSONObject.NULL)
                put("locked", n.locked)
                put("contentHash", n.contentHash)
                val filesArr = JSONArray()
                for (fn in n.files) filesArr.put(fn)
                put("files", filesArr)
            })
        }
        root.put("notes", nArr)
        val tArr = JSONArray()
        for (t in tombstones) {
            tArr.put(JSONObject().apply {
                put("kind", t.kind)
                put("syncId", t.syncId)
                put("deletedAt", t.deletedAt)
            })
        }
        root.put("tombstones", tArr)
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    internal fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = CharArray(digest.size * 2)
        val chars = "0123456789abcdef"
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            hex[i * 2] = chars[v ushr 4]
            hex[i * 2 + 1] = chars[v and 0x0F]
        }
        return String(hex)
    }

    private fun hasNetwork(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
