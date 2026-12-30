package com.memo.notes.sync

import android.content.Context
import android.graphics.BitmapFactory
import com.memo.notes.NotesApp
import com.memo.notes.data.NotesDb
import com.memo.notes.data.NotesRepository
import com.memo.notes.doc.DocCodec
import com.memo.notes.doc.ImageAttachment
import com.memo.notes.doc.MarkdownCodec
import com.memo.notes.doc.NoteDoc
import com.memo.notes.doc.ParaAttrs
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.util.Locale
import java.util.UUID

/**
 * 开放 Markdown 目录双向增量同步引擎：
 * - 云端目录直接存放标准 UTF-8 `.md` 文件与 `assets/` 图片目录，默认文件夹对应根目录，用户文件夹对应同名子目录；
 * - 兼容 iPhone / iPad / Mac 上的 Obsidian（Remotely Save）、Taio、1Writer、Typora、Nextcloud Notes 与系统访达；
 * - 通过本机三方基线快照（`webdav_md_baseline.json`）结合 ETag / 文件大小快速跳过未变更文件；
 * - 外部删除默认将本地未改动笔记移入「最近删除」（保留 30 天可恢复），双端并发编辑自动生成冲突副本，绝不静默丢稿。
 */
internal object MarkdownWebDavSync {
    private const val BASELINE_VERSION = 1
    private const val BASELINE_FILE = "webdav_md_baseline.json"
    private const val MAX_SCAN_DEPTH = 4
    private val IGNORED_DIRS = setOf("assets", "attachments", "notes", "backups")
    private val INVALID_FILE_CHARS = Regex("[/\\\\:*?\"<>|\\r\\n\\t\\u0000-\\u001F]")
    private val MULTI_SPACE = Regex("\\s+")

    private data class BaselineEntry(
        val syncId: String,
        val remotePath: String,
        val folderSyncId: String,
        val localBodyHash: String,
        val remoteMdHash: String,
        val remoteEtag: String?,
        val remoteSize: Long,
        val remoteMtime: Long,
    )

    private data class RemoteMdFile(
        val remotePath: String, // 例如 "周末计划.md" 或 "工作/周报.md"
        val folderKey: String,  // "" 表示默认根目录，否则为 "工作" 或 "旅行/日本"
        val fileName: String,   // 例如 "周报.md"
        val size: Long,
        val etag: String?,
        val lastModified: Long,
    )

    fun clearBaseline(context: Context) {
        runCatching { File(context.applicationContext.filesDir, BASELINE_FILE).delete() }
    }

    suspend fun sync(
        app: NotesApp,
        cfg: WebDavConfig,
        client: WebDavClient,
        silent: Boolean,
        reportState: (SyncState.Syncing) -> Unit,
    ): String {
        val repo = app.repo
        val attachments = app.attachments
        val scopeKey = cfg.rootCollectionUrl()

        reportState(SyncState.Syncing("正在准备 Markdown 目录…", progress = 0.06f))
        client.ensureMarkdownLayout()

        reportState(SyncState.Syncing("正在扫描云端 Markdown 目录…", progress = 0.12f))
        val remoteFiles = LinkedHashMap<String, RemoteMdFile>()
        val ensuredDirs = HashSet<String>()
        scanRemoteDir(
            cfg = cfg,
            client = client,
            relativeDir = "",
            depth = 0,
            out = remoteFiles,
            ensuredDirs = ensuredDirs,
        )

        val remoteAssetNames = client.listFileNames(cfg.childUrl("assets", trailingSlash = true))?.toMutableSet()
        val remoteByLowerPath = HashMap<String, RemoteMdFile>(remoteFiles.size)
        for (rf in remoteFiles.values) {
            remoteByLowerPath[rf.remotePath.lowercase(Locale.ROOT)] = rf
        }

        reportState(SyncState.Syncing("正在比对本地与云端变更…", progress = 0.18f))
        val local = repo.snapshotForSync()
        val baselineMap = loadBaseline(app, scopeKey) // syncId -> BaselineEntry

        // 文件夹映射：syncId -> 名称 / 远端相对目录路径
        val folderNameBySync = HashMap<String, String>()
        val folderSyncByKey = HashMap<String, String>()
        var nextFolderSort = 1
        for (f in local.folders) {
            folderNameBySync[f.syncId] = f.name
            nextFolderSort = maxOf(nextFolderSort, f.sort + 1)
            val key = if (f.syncId == NotesDb.DEFAULT_FOLDER_SYNC_ID) "" else sanitizeFolderPath(f.name)
            if (key !in folderSyncByKey) folderSyncByKey[key] = f.syncId
        }
        folderSyncByKey[""] = NotesDb.DEFAULT_FOLDER_SYNC_ID

        val folderUpserts = ArrayList<NotesRepository.RemoteFolderUpsert>()
        fun ensureLocalFolderForKey(folderKey: String): String {
            if (folderKey.isEmpty()) return NotesDb.DEFAULT_FOLDER_SYNC_ID
            folderSyncByKey[folderKey]?.let { return it }
            // 也尝试忽略大小写匹配已有本地文件夹，避免 macOS/Windows 大小写差异产生重复文件夹
            val ciMatch = folderSyncByKey.entries.firstOrNull { it.key.equals(folderKey, ignoreCase = true) }
            if (ciMatch != null) return ciMatch.value
            val now = System.currentTimeMillis()
            val sid = UUID.randomUUID().toString()
            folderSyncByKey[folderKey] = sid
            folderNameBySync[sid] = folderKey
            folderUpserts += NotesRepository.RemoteFolderUpsert(
                syncId = sid,
                name = folderKey,
                sort = nextFolderSort++,
                created = now,
                updatedAt = now,
            )
            return sid
        }

        fun remoteDirForFolderSync(folderSyncId: String): String {
            if (folderSyncId == NotesDb.DEFAULT_FOLDER_SYNC_ID) return ""
            val name = folderNameBySync[folderSyncId] ?: return ""
            return sanitizeFolderPath(name)
        }

        // 将本地笔记按状态分组
        val activeLocalBySync = LinkedHashMap<String, NotesRepository.SyncNoteRow>()
        val trashedLocalBySync = HashMap<String, NotesRepository.SyncNoteRow>()
        val ignoredLockedSyncIds = HashSet<String>()
        val localBodyHashBySync = HashMap<String, String>()
        for (n in local.notes) {
            if (!cfg.syncLockedNotes && n.locked) {
                ignoredLockedSyncIds += n.syncId
                continue
            }
            if (n.deleted != null) {
                trashedLocalBySync[n.syncId] = n
            } else {
                activeLocalBySync[n.syncId] = n
                localBodyHashBySync[n.syncId] = WebDavSyncManager.sha256Hex(n.body)
            }
        }

        // 统计远端路径占用（小写去重，兼容大小写不敏感网盘/系统）
        val usedPathsLower = HashSet<String>()
        for (rf in remoteFiles.values) usedPathsLower += rf.remotePath.lowercase(Locale.ROOT)
        for (be in baselineMap.values) usedPathsLower += be.remotePath.lowercase(Locale.ROOT)

        fun allocateUniquePath(folderDir: String, rawTitle: String, suffix: String = ""): String {
            val baseStem = sanitizeFileStem(rawTitle) + suffix
            var attempt = 1
            while (true) {
                val fileName = if (attempt == 1) "$baseStem.md" else "$baseStem ($attempt).md"
                val candidate = if (folderDir.isEmpty()) fileName else "$folderDir/$fileName"
                if (usedPathsLower.add(candidate.lowercase(Locale.ROOT))) return candidate
                attempt++
            }
        }

        fun resolveRemoteEntry(path: String): RemoteMdFile? =
            remoteFiles[path] ?: remoteByLowerPath[path.lowercase(Locale.ROOT)]

        // 预估进度单元数（后续若有额外附件/冲突会平滑扩充总量）
        val matchedRemoteLower = HashSet<String>()
        for (be in baselineMap.values) {
            resolveRemoteEntry(be.remotePath)?.let { matchedRemoteLower += it.remotePath.lowercase(Locale.ROOT) }
        }
        val estimatedUnits = run {
            var est = 0
            for ((sid, be) in baselineMap) {
                val ln = activeLocalBySync[sid]
                val re = resolveRemoteEntry(be.remotePath)
                if (sid in ignoredLockedSyncIds) continue
                if (ln != null && re != null) {
                    val localChanged = localBodyHashBySync[sid] != be.localBodyHash || ln.folderSyncId != be.folderSyncId
                    val fastSame = isRemoteMetaUnchanged(re, be)
                    if (localChanged || !fastSame) est++
                } else if (ln != null || re != null) {
                    est++
                }
            }
            for (sid in activeLocalBySync.keys) {
                if (sid !in baselineMap) est++
            }
            for (rf in remoteFiles.values) {
                if (rf.remotePath.lowercase(Locale.ROOT) !in matchedRemoteLower) est++
            }
            est
        }

        var totalUnits = estimatedUnits
        var doneUnits = 0
        fun reportUnit(stagePrefix: String) {
            doneUnits++
            if (doneUnits > totalUnits) totalUnits = doneUnits
            val frac = 0.20f + 0.68f * (doneUnits.toFloat() / totalUnits.coerceAtLeast(1)).coerceIn(0f, 1f)
            reportState(
                SyncState.Syncing(
                    stage = "$stagePrefix ($doneUnits/$totalUnits)…",
                    progress = frac,
                    completed = doneUnits,
                    total = totalUnits,
                )
            )
        }

        if (totalUnits > 0) {
            reportState(SyncState.Syncing("正在同步 Markdown 与图片 (0/$totalUnits)…", progress = 0.20f, completed = 0, total = totalUnits))
        } else {
            reportState(SyncState.Syncing("正在校验云端文件状态…", progress = 0.68f))
        }

        var uploadedCount = 0
        var downloadedCount = 0
        var conflictCount = 0
        var attachmentsSynced = 0
        var trashedCount = 0
        var remoteDeletedCount = 0

        suspend fun uploadImageIfMissing(fileName: String): Boolean {
            val localFile = attachments.file(fileName)
            if (!localFile.exists() || localFile.length() <= 0L) return false
            val url = cfg.childUrl("assets", fileName)
            val alreadyRemote = if (remoteAssetNames != null) {
                fileName in remoteAssetNames
            } else {
                client.exists(url)
            }
            if (alreadyRemote) return false
            val mime = when {
                fileName.endsWith(".png", ignoreCase = true) -> "image/png"
                fileName.endsWith(".webp", ignoreCase = true) -> "image/webp"
                fileName.endsWith(".gif", ignoreCase = true) -> "image/gif"
                else -> "image/jpeg"
            }
            client.putBytes(url, localFile.readBytes(), mime)
            remoteAssetNames?.add(fileName)
            attachmentsSynced++
            reportUnit("正在上传图片附件")
            return true
        }

        // 缓存本次同步已解析的远端图片，避免重复下载
        val imageResolveCache = HashMap<String, MarkdownCodec.ImageMeta?>()

        suspend fun resolveAndDownloadImage(noteFolderKey: String, rawTarget: String): MarkdownCodec.ImageMeta? {
            val cacheKey = "$noteFolderKey|$rawTarget"
            if (cacheKey in imageResolveCache) return imageResolveCache[cacheKey]

            val decodedTarget = decodeTargetPath(rawTarget)
            val candidates = buildImageCandidatePaths(noteFolderKey, rawTarget, decodedTarget)
            val leafName = decodedTarget.substringAfterLast('/').substringAfterLast('\\')
            val localName = safeLocalAttachmentName(leafName)

            // 本地已有同名附件时直接复用，零流量
            val existingLocal = attachments.file(localName)
            if (existingLocal.exists() && existingLocal.length() > 0L) {
                val (w, h) = readImageBounds(existingLocal)
                val meta = MarkdownCodec.ImageMeta(localName, w, h)
                imageResolveCache[cacheKey] = meta
                return meta
            }

            // 优先查已知在 assets/ 下的文件，避免不必要的 404
            val ordered = if (remoteAssetNames != null) {
                candidates.sortedByDescending { cand ->
                    cand.startsWith("assets/") && cand.removePrefix("assets/") in remoteAssetNames
                }
            } else {
                candidates
            }

            for (cand in ordered) {
                if (remoteAssetNames != null && cand.startsWith("assets/")) {
                    val assetLeaf = cand.removePrefix("assets/")
                    if (!assetLeaf.contains('/') && assetLeaf !in remoteAssetNames) continue
                }
                val bytes = runCatching { client.getBytes(cfg.childUrl(cand)) }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    attachments.saveRemoteBytes(localName, bytes)
                    attachmentsSynced++
                    reportUnit("正在下载图片附件")
                    val (w, h) = readImageBounds(bytes)
                    val meta = MarkdownCodec.ImageMeta(localName, w, h)
                    imageResolveCache[cacheKey] = meta
                    return meta
                }
            }
            imageResolveCache[cacheKey] = null
            return null
        }

        suspend fun decodeRemoteMarkdown(noteFolderKey: String, mdBytes: ByteArray): Pair<NoteDoc, ByteArray> {
            val mdText = String(mdBytes, Charsets.UTF_8)
            val refs = MarkdownCodec.extractImageRefs(mdText)
            val resolved = HashMap<String, MarkdownCodec.ImageMeta>(refs.size)
            for (ref in refs) {
                val meta = resolveAndDownloadImage(noteFolderKey, ref)
                if (meta != null) resolved[ref] = meta
            }
            val doc = MarkdownCodec.decode(mdText) { target -> resolved[target] }
            val body = DocCodec.encode(doc)
            return doc to body
        }

        suspend fun uploadDocAsMarkdown(
            remotePath: String,
            doc: NoteDoc,
            files: List<String>,
            stagePrefix: String,
        ): Pair<ByteArray, String?> {
            val dir = remotePath.substringBeforeLast('/', "")
            if (dir.isNotEmpty()) client.ensureRelativeDir(dir, ensuredDirs)
            val mdText = MarkdownCodec.encode(doc, assetsRelPrefixForDir(dir))
            val mdBytes = mdText.toByteArray(Charsets.UTF_8)
            val etag = client.putBytesWithEtag(cfg.childUrl(remotePath), mdBytes, "text/markdown; charset=utf-8")
            reportUnit(stagePrefix)
            val imgFiles = (files + doc.attachments.filterIsInstance<ImageAttachment>().map { it.file }).distinct()
            for (f in imgFiles) uploadImageIfMissing(f)
            return mdBytes to etag
        }

        val nextBaseline = LinkedHashMap<String, BaselineEntry>()
        val noteUpserts = ArrayList<NotesRepository.RemoteNoteUpsert>()
        val handledRemoteLower = HashSet<String>()
        val handledLocalSyncIds = HashSet<String>()

        // ----------------------------------------------------------------
        // 阶段 1：处理所有历史基线中的笔记（三方增量合并）
        // ----------------------------------------------------------------
        for ((sid, base) in baselineMap) {
            if (sid in ignoredLockedSyncIds) continue
            val ln = activeLocalBySync[sid]
            val isTrashedLocally = sid in trashedLocalBySync
            val re = resolveRemoteEntry(base.remotePath)
            if (re != null) handledRemoteLower += re.remotePath.lowercase(Locale.ROOT)
            if (ln != null) handledLocalSyncIds += sid

            when {
                // 双方均存在
                ln != null && re != null -> {
                    val localHash = localBodyHashBySync[sid] ?: WebDavSyncManager.sha256Hex(ln.body)
                    val localChanged = localHash != base.localBodyHash || ln.folderSyncId != base.folderSyncId

                    // 远端变更判定：先走 ETag / mtime+size 快速路径，必要时下载比对内容哈希
                    var fetchedRemoteBytes: ByteArray? = null
                    var fetchedRemoteHash: String? = null
                    val remoteChanged = if (isRemoteMetaUnchanged(re, base)) {
                        false
                    } else {
                        val bytes = client.getBytes(cfg.childUrl(re.remotePath))
                        if (bytes == null) {
                            false
                        } else {
                            fetchedRemoteBytes = bytes
                            val h = WebDavSyncManager.sha256Hex(bytes)
                            fetchedRemoteHash = h
                            h != base.remoteMdHash
                        }
                    }

                    when {
                        !localChanged && !remoteChanged -> {
                            // 双方内容一致：补传可能缺失的图片，并回填最新 ETag 加速下次同步
                            for (f in ln.files.distinct()) uploadImageIfMissing(f)
                            nextBaseline[sid] = base.copy(
                                remotePath = re.remotePath,
                                remoteEtag = re.etag ?: base.remoteEtag,
                                remoteSize = if (re.size >= 0L) re.size else base.remoteSize,
                                remoteMtime = if (re.lastModified > 0L) re.lastModified else base.remoteMtime,
                            )
                        }

                        localChanged && !remoteChanged -> {
                            val doc = DocCodec.decode(ln.body)
                            val targetDir = remoteDirForFolderSync(ln.folderSyncId)
                            val curDir = re.folderKey
                            val curBaseName = re.fileName
                            val newTitle = doc.summary().title
                            val shouldRenameDraft = curBaseName.startsWith("未命名备忘录") &&
                                newTitle.isNotBlank() && newTitle != "未命名备忘录"
                            val targetPath = when {
                                shouldRenameDraft -> allocateUniquePath(targetDir, newTitle)
                                targetDir != curDir -> {
                                    val candidate = if (targetDir.isEmpty()) curBaseName else "$targetDir/$curBaseName"
                                    if (usedPathsLower.add(candidate.lowercase(Locale.ROOT))) candidate
                                    else allocateUniquePath(targetDir, stripMdExt(curBaseName))
                                }
                                else -> re.remotePath
                            }
                            val (mdBytes, putEtag) = uploadDocAsMarkdown(targetPath, doc, ln.files, "正在上传 Markdown")
                            if (!targetPath.equals(re.remotePath, ignoreCase = true)) {
                                runCatching { client.delete(cfg.childUrl(re.remotePath)) }
                            }
                            nextBaseline[sid] = BaselineEntry(
                                syncId = sid,
                                remotePath = targetPath,
                                folderSyncId = ln.folderSyncId,
                                localBodyHash = localHash,
                                remoteMdHash = WebDavSyncManager.sha256Hex(mdBytes),
                                remoteEtag = putEtag,
                                remoteSize = mdBytes.size.toLong(),
                                remoteMtime = System.currentTimeMillis(),
                            )
                            uploadedCount++
                        }

                        !localChanged && remoteChanged -> {
                            val mdBytes = fetchedRemoteBytes ?: client.getBytes(cfg.childUrl(re.remotePath)) ?: continue
                            val mdHash = fetchedRemoteHash ?: WebDavSyncManager.sha256Hex(mdBytes)
                            reportUnit("正在下载 Markdown")
                            val (_, newBody) = decodeRemoteMarkdown(re.folderKey, mdBytes)
                            val targetFolderSid = ensureLocalFolderForKey(re.folderKey)
                            val now = System.currentTimeMillis()
                            val modAt = if (re.lastModified > 0L) maxOf(re.lastModified, ln.modified) else now
                            noteUpserts += NotesRepository.RemoteNoteUpsert(
                                syncId = sid,
                                folderSyncId = targetFolderSid,
                                body = newBody,
                                created = ln.created,
                                modified = modAt,
                                updatedAt = now,
                                pinned = ln.pinned,
                                deleted = null,
                                locked = ln.locked,
                            )
                            nextBaseline[sid] = BaselineEntry(
                                syncId = sid,
                                remotePath = re.remotePath,
                                folderSyncId = targetFolderSid,
                                localBodyHash = WebDavSyncManager.sha256Hex(newBody),
                                remoteMdHash = mdHash,
                                remoteEtag = re.etag,
                                remoteSize = if (re.size >= 0L) re.size else mdBytes.size.toLong(),
                                remoteMtime = re.lastModified,
                            )
                            downloadedCount++
                        }

                        else -> {
                            // 双端并发冲突：保留较新版本，较旧版本另存为「（同步冲突副本）」并双端落盘
                            val mdBytes = fetchedRemoteBytes ?: client.getBytes(cfg.childUrl(re.remotePath)) ?: continue
                            val mdHash = fetchedRemoteHash ?: WebDavSyncManager.sha256Hex(mdBytes)
                            val now = System.currentTimeMillis()
                            val localWins = re.lastModified <= 0L || ln.updatedAt >= re.lastModified

                            if (localWins) {
                                // 远端版本保存为冲突副本
                                val (_, remoteBody) = decodeRemoteMarkdown(re.folderKey, mdBytes)
                                val copyBody = WebDavSyncManager.markConflictCopyBody(remoteBody)
                                val copyDoc = DocCodec.decode(copyBody)
                                val copyFolderSid = ensureLocalFolderForKey(re.folderKey)
                                val copySid = UUID.randomUUID().toString()
                                val copyPath = allocateUniquePath(re.folderKey, stripMdExt(re.fileName), "（同步冲突副本）")
                                val (copyMdBytes, copyEtag) = uploadDocAsMarkdown(copyPath, copyDoc, emptyList(), "正在保存冲突副本")
                                noteUpserts += NotesRepository.RemoteNoteUpsert(
                                    syncId = copySid,
                                    folderSyncId = copyFolderSid,
                                    body = copyBody,
                                    created = ln.created,
                                    modified = now,
                                    updatedAt = now,
                                    pinned = false,
                                    deleted = null,
                                    locked = ln.locked,
                                )
                                nextBaseline[copySid] = BaselineEntry(
                                    syncId = copySid,
                                    remotePath = copyPath,
                                    folderSyncId = copyFolderSid,
                                    localBodyHash = WebDavSyncManager.sha256Hex(copyBody),
                                    remoteMdHash = WebDavSyncManager.sha256Hex(copyMdBytes),
                                    remoteEtag = copyEtag,
                                    remoteSize = copyMdBytes.size.toLong(),
                                    remoteMtime = now,
                                )
                                conflictCount++

                                // 本地胜出版本覆盖原路径（如更换文件夹则迁移）
                                val localDoc = DocCodec.decode(ln.body)
                                val targetDir = remoteDirForFolderSync(ln.folderSyncId)
                                val targetPath = if (targetDir != re.folderKey) {
                                    val cand = if (targetDir.isEmpty()) re.fileName else "$targetDir/${re.fileName}"
                                    if (usedPathsLower.add(cand.lowercase(Locale.ROOT))) cand
                                    else allocateUniquePath(targetDir, stripMdExt(re.fileName))
                                } else re.remotePath
                                val (winMdBytes, winEtag) = uploadDocAsMarkdown(targetPath, localDoc, ln.files, "正在上传 Markdown")
                                if (!targetPath.equals(re.remotePath, ignoreCase = true)) {
                                    runCatching { client.delete(cfg.childUrl(re.remotePath)) }
                                }
                                nextBaseline[sid] = BaselineEntry(
                                    syncId = sid,
                                    remotePath = targetPath,
                                    folderSyncId = ln.folderSyncId,
                                    localBodyHash = localHash,
                                    remoteMdHash = WebDavSyncManager.sha256Hex(winMdBytes),
                                    remoteEtag = winEtag,
                                    remoteSize = winMdBytes.size.toLong(),
                                    remoteMtime = now,
                                )
                                uploadedCount++
                            } else {
                                // 本地版本另存为冲突副本
                                val copyBody = WebDavSyncManager.markConflictCopyBody(ln.body)
                                val copyDoc = DocCodec.decode(copyBody)
                                val copyDir = remoteDirForFolderSync(ln.folderSyncId)
                                val copySid = UUID.randomUUID().toString()
                                val copyPath = allocateUniquePath(copyDir, stripMdExt(re.fileName), "（同步冲突副本）")
                                val (copyMdBytes, copyEtag) = uploadDocAsMarkdown(copyPath, copyDoc, ln.files, "正在保存冲突副本")
                                noteUpserts += NotesRepository.RemoteNoteUpsert(
                                    syncId = copySid,
                                    folderSyncId = ln.folderSyncId,
                                    body = copyBody,
                                    created = ln.created,
                                    modified = now,
                                    updatedAt = now,
                                    pinned = false,
                                    deleted = null,
                                    locked = ln.locked,
                                )
                                nextBaseline[copySid] = BaselineEntry(
                                    syncId = copySid,
                                    remotePath = copyPath,
                                    folderSyncId = ln.folderSyncId,
                                    localBodyHash = WebDavSyncManager.sha256Hex(copyBody),
                                    remoteMdHash = WebDavSyncManager.sha256Hex(copyMdBytes),
                                    remoteEtag = copyEtag,
                                    remoteSize = copyMdBytes.size.toLong(),
                                    remoteMtime = now,
                                )
                                conflictCount++

                                // 远端胜出版本覆盖本地
                                reportUnit("正在下载 Markdown")
                                val (_, winBody) = decodeRemoteMarkdown(re.folderKey, mdBytes)
                                val targetFolderSid = ensureLocalFolderForKey(re.folderKey)
                                noteUpserts += NotesRepository.RemoteNoteUpsert(
                                    syncId = sid,
                                    folderSyncId = targetFolderSid,
                                    body = winBody,
                                    created = ln.created,
                                    modified = maxOf(re.lastModified, now),
                                    updatedAt = now,
                                    pinned = ln.pinned,
                                    deleted = null,
                                    locked = ln.locked,
                                )
                                nextBaseline[sid] = BaselineEntry(
                                    syncId = sid,
                                    remotePath = re.remotePath,
                                    folderSyncId = targetFolderSid,
                                    localBodyHash = WebDavSyncManager.sha256Hex(winBody),
                                    remoteMdHash = mdHash,
                                    remoteEtag = re.etag,
                                    remoteSize = if (re.size >= 0L) re.size else mdBytes.size.toLong(),
                                    remoteMtime = re.lastModified,
                                )
                                downloadedCount++
                            }
                        }
                    }
                }

                // 远端已删除该 .md 文件
                ln != null && re == null -> {
                    val localHash = localBodyHashBySync[sid] ?: WebDavSyncManager.sha256Hex(ln.body)
                    val localChanged = localHash != base.localBodyHash || ln.folderSyncId != base.folderSyncId
                    if (localChanged) {
                        // 本地有未同步改动：安全优先，重新上传至远端
                        val doc = DocCodec.decode(ln.body)
                        val targetDir = remoteDirForFolderSync(ln.folderSyncId)
                        val targetPath = allocateUniquePath(targetDir, doc.summary().title)
                        val (mdBytes, putEtag) = uploadDocAsMarkdown(targetPath, doc, ln.files, "正在重新上传 Markdown")
                        nextBaseline[sid] = BaselineEntry(
                            syncId = sid,
                            remotePath = targetPath,
                            folderSyncId = ln.folderSyncId,
                            localBodyHash = localHash,
                            remoteMdHash = WebDavSyncManager.sha256Hex(mdBytes),
                            remoteEtag = putEtag,
                            remoteSize = mdBytes.size.toLong(),
                            remoteMtime = System.currentTimeMillis(),
                        )
                        uploadedCount++
                    } else {
                        // 外部正常删除：将本地笔记安全移入「最近删除」（30 天内可随时恢复）
                        val now = System.currentTimeMillis()
                        noteUpserts += NotesRepository.RemoteNoteUpsert(
                            syncId = sid,
                            folderSyncId = ln.folderSyncId,
                            body = ln.body,
                            created = ln.created,
                            modified = ln.modified,
                            updatedAt = now,
                            pinned = ln.pinned,
                            deleted = now,
                            locked = ln.locked,
                        )
                        reportUnit("正在同步远端删除")
                        trashedCount++
                    }
                }

                // 本地已移入回收站或彻底删除，远端仍存在
                ln == null && re != null -> {
                    var fetchedBytes: ByteArray? = null
                    var fetchedHash: String? = null
                    val remoteChanged = if (isRemoteMetaUnchanged(re, base)) {
                        false
                    } else {
                        val bytes = client.getBytes(cfg.childUrl(re.remotePath))
                        if (bytes == null) false else {
                            fetchedBytes = bytes
                            val h = WebDavSyncManager.sha256Hex(bytes)
                            fetchedHash = h
                            h != base.remoteMdHash
                        }
                    }
                    if (!remoteChanged) {
                        runCatching { client.delete(cfg.childUrl(re.remotePath)) }
                        reportUnit("正在清理云端已删笔记")
                        remoteDeletedCount++
                    } else {
                        // 远端被其他设备更新过：从远端恢复该笔记，避免丢稿
                        val mdBytes = fetchedBytes ?: client.getBytes(cfg.childUrl(re.remotePath)) ?: continue
                        val mdHash = fetchedHash ?: WebDavSyncManager.sha256Hex(mdBytes)
                        reportUnit("正在恢复远端更新笔记")
                        val (_, newBody) = decodeRemoteMarkdown(re.folderKey, mdBytes)
                        val targetFolderSid = ensureLocalFolderForKey(re.folderKey)
                        val now = System.currentTimeMillis()
                        val trashedRow = trashedLocalBySync[sid]
                        noteUpserts += NotesRepository.RemoteNoteUpsert(
                            syncId = sid,
                            folderSyncId = targetFolderSid,
                            body = newBody,
                            created = trashedRow?.created ?: (if (re.lastModified > 0L) re.lastModified else now),
                            modified = if (re.lastModified > 0L) re.lastModified else now,
                            updatedAt = now,
                            pinned = trashedRow?.pinned ?: false,
                            deleted = null,
                            locked = trashedRow?.locked ?: false,
                        )
                        nextBaseline[sid] = BaselineEntry(
                            syncId = sid,
                            remotePath = re.remotePath,
                            folderSyncId = targetFolderSid,
                            localBodyHash = WebDavSyncManager.sha256Hex(newBody),
                            remoteMdHash = mdHash,
                            remoteEtag = re.etag,
                            remoteSize = if (re.size >= 0L) re.size else mdBytes.size.toLong(),
                            remoteMtime = re.lastModified,
                        )
                        downloadedCount++
                    }
                }

                // 双方均已删除 -> 清理基线即可
                else -> Unit
            }
        }

        // ----------------------------------------------------------------
        // 阶段 2：处理尚未纳入基线的本地新增活跃笔记（含首次连接同名去重）
        // ----------------------------------------------------------------
        for ((sid, ln) in activeLocalBySync) {
            if (sid in handledLocalSyncIds) continue
            val doc = DocCodec.decode(ln.body)
            val localHash = localBodyHashBySync[sid] ?: WebDavSyncManager.sha256Hex(ln.body)
            val targetDir = remoteDirForFolderSync(ln.folderSyncId)
            val preferredFile = "${sanitizeFileStem(doc.summary().title)}.md"
            val preferredPath = if (targetDir.isEmpty()) preferredFile else "$targetDir/$preferredFile"
            val preferredLower = preferredPath.lowercase(Locale.ROOT)

            // 首次连接非空目录时，若远端同名未认领文件与本地内容完全一致，直接建立映射不重复上传
            val unmatchedRemote = remoteByLowerPath[preferredLower]?.takeIf { preferredLower !in handledRemoteLower }
            if (unmatchedRemote != null) {
                val localMdBytes = MarkdownCodec.encode(doc, assetsRelPrefixForDir(targetDir)).toByteArray(Charsets.UTF_8)
                val remoteBytes = client.getBytes(cfg.childUrl(unmatchedRemote.remotePath))
                if (remoteBytes != null && normalizeForDedup(String(remoteBytes, Charsets.UTF_8)) == normalizeForDedup(String(localMdBytes, Charsets.UTF_8))) {
                    handledRemoteLower += preferredLower
                    for (f in ln.files.distinct()) uploadImageIfMissing(f)
                    nextBaseline[sid] = BaselineEntry(
                        syncId = sid,
                        remotePath = unmatchedRemote.remotePath,
                        folderSyncId = ln.folderSyncId,
                        localBodyHash = localHash,
                        remoteMdHash = WebDavSyncManager.sha256Hex(remoteBytes),
                        remoteEtag = unmatchedRemote.etag,
                        remoteSize = if (unmatchedRemote.size >= 0L) unmatchedRemote.size else remoteBytes.size.toLong(),
                        remoteMtime = unmatchedRemote.lastModified,
                    )
                    reportUnit("正在关联云端同名笔记")
                    continue
                }
            }

            val finalPath = allocateUniquePath(targetDir, doc.summary().title)
            val (mdBytes, putEtag) = uploadDocAsMarkdown(finalPath, doc, ln.files, "正在上传 Markdown")
            nextBaseline[sid] = BaselineEntry(
                syncId = sid,
                remotePath = finalPath,
                folderSyncId = ln.folderSyncId,
                localBodyHash = localHash,
                remoteMdHash = WebDavSyncManager.sha256Hex(mdBytes),
                remoteEtag = putEtag,
                remoteSize = mdBytes.size.toLong(),
                remoteMtime = System.currentTimeMillis(),
            )
            uploadedCount++
        }

        // ----------------------------------------------------------------
        // 阶段 3：拉取远端新增（或由 Obsidian / Taio / Finder 创建）的 .md 文件
        // ----------------------------------------------------------------
        for (rf in remoteFiles.values) {
            if (rf.remotePath.lowercase(Locale.ROOT) in handledRemoteLower) continue
            val mdBytes = client.getBytes(cfg.childUrl(rf.remotePath)) ?: continue
            val mdHash = WebDavSyncManager.sha256Hex(mdBytes)
            reportUnit("正在下载 Markdown")
            val (doc, body) = decodeRemoteMarkdown(rf.folderKey, mdBytes)
            val targetFolderSid = ensureLocalFolderForKey(rf.folderKey)
            val now = System.currentTimeMillis()
            val ts = if (rf.lastModified > 0L) rf.lastModified else now
            val newSid = UUID.randomUUID().toString()
            // 若远端文档首行无标题，用文件名补全可读性；MarkdownCodec.decode 保留原文，这里不强行改写正文
            val finalBody = if (doc.isBlank) {
                DocCodec.encode(NoteDoc(stripMdExt(rf.fileName), listOf(ParaAttrs.TITLE), emptyList(), emptyList()))
            } else {
                body
            }
            noteUpserts += NotesRepository.RemoteNoteUpsert(
                syncId = newSid,
                folderSyncId = targetFolderSid,
                body = finalBody,
                created = ts,
                modified = ts,
                updatedAt = now,
                pinned = false,
                deleted = null,
                locked = false,
            )
            nextBaseline[newSid] = BaselineEntry(
                syncId = newSid,
                remotePath = rf.remotePath,
                folderSyncId = targetFolderSid,
                localBodyHash = WebDavSyncManager.sha256Hex(finalBody),
                remoteMdHash = mdHash,
                remoteEtag = rf.etag,
                remoteSize = if (rf.size >= 0L) rf.size else mdBytes.size.toLong(),
                remoteMtime = rf.lastModified,
            )
            downloadedCount++
        }

        // ----------------------------------------------------------------
        // 阶段 4：原子写入本地数据库并保存最新基线
        // ----------------------------------------------------------------
        reportState(SyncState.Syncing("正在保存本地数据…", progress = 0.93f, completed = doneUnits, total = totalUnits))
        if (folderUpserts.isNotEmpty() || noteUpserts.isNotEmpty()) {
            repo.applySyncChanges(
                folderSyncRemaps = emptyMap(),
                folderUpserts = folderUpserts,
                folderDeletes = emptySet(),
                noteUpserts = noteUpserts,
                noteDeletes = emptySet(),
                tombstoneUpserts = emptyList(),
            )
        }
        saveBaseline(app, scopeKey, nextBaseline.values.toList())

        reportState(SyncState.Syncing("同步完成", progress = 1f, completed = totalUnits, total = totalUnits))
        if (!silent) delay(220L)

        return buildSummary(
            uploaded = uploadedCount,
            downloaded = downloadedCount,
            attachments = attachmentsSynced,
            conflicts = conflictCount,
            structural = trashedCount + remoteDeletedCount + folderUpserts.size,
        )
    }

    // ---------------------------------------------------------------- 目录扫描与工具

    private fun scanRemoteDir(
        cfg: WebDavConfig,
        client: WebDavClient,
        relativeDir: String,
        depth: Int,
        out: MutableMap<String, RemoteMdFile>,
        ensuredDirs: MutableSet<String>,
    ) {
        if (depth > MAX_SCAN_DEPTH) return
        val dirUrl = if (relativeDir.isEmpty()) cfg.rootCollectionUrl() else cfg.childUrl(relativeDir, trailingSlash = true)
        val entries = client.listEntries(dirUrl)
            ?: if (relativeDir.isEmpty()) {
                throw WebDavException(0, "无法列出云端 Markdown 目录，请确认服务器支持 WebDAV 目录浏览")
            } else {
                return
            }

        for (entry in entries) {
            val name = entry.name
            if (name.isEmpty() || name.startsWith(".")) continue
            if (entry.isDir) {
                if (depth == 0 && name.lowercase(Locale.ROOT) in IGNORED_DIRS) continue
                val subDir = if (relativeDir.isEmpty()) name else "$relativeDir/$name"
                ensuredDirs += subDir
                scanRemoteDir(cfg, client, subDir, depth + 1, out, ensuredDirs)
            } else if (name.endsWith(".md", ignoreCase = true) || name.endsWith(".markdown", ignoreCase = true)) {
                val relPath = if (relativeDir.isEmpty()) name else "$relativeDir/$name"
                out[relPath] = RemoteMdFile(
                    remotePath = relPath,
                    folderKey = relativeDir,
                    fileName = name,
                    size = entry.size,
                    etag = entry.etag,
                    lastModified = entry.lastModified,
                )
            }
        }
    }

    private fun isRemoteMetaUnchanged(re: RemoteMdFile, base: BaselineEntry): Boolean {
        if (!base.remoteEtag.isNullOrEmpty() && !re.etag.isNullOrEmpty()) {
            val sizeMatch = re.size < 0L || base.remoteSize < 0L || re.size == base.remoteSize
            return re.etag == base.remoteEtag && sizeMatch
        }
        if (re.lastModified > 0L && base.remoteMtime > 0L && re.size >= 0L && base.remoteSize >= 0L) {
            return re.lastModified == base.remoteMtime && re.size == base.remoteSize
        }
        return false
    }

    private fun assetsRelPrefixForDir(relativeDir: String): String {
        if (relativeDir.isEmpty()) return "assets/"
        val depth = relativeDir.split('/').count { it.isNotEmpty() }
        return "../".repeat(depth) + "assets/"
    }

    private fun sanitizeFolderPath(name: String): String {
        val segs = name.split('/')
            .map { sanitizeSegment(it) }
            .filter { it.isNotEmpty() }
        if (segs.isEmpty()) return ""
        val first = segs.first()
        val fixedFirst = if (first.lowercase(Locale.ROOT) in IGNORED_DIRS) "${first}_notes" else first
        return (listOf(fixedFirst) + segs.drop(1)).joinToString("/")
    }

    private fun sanitizeSegment(raw: String): String {
        val cleaned = raw
            .replace(INVALID_FILE_CHARS, "_")
            .replace(MULTI_SPACE, " ")
            .trim()
            .trim('.')
            .trim()
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return ""
        return if (cleaned.length > 48) cleaned.substring(0, 48).trimEnd('.', ' ') else cleaned
    }

    private fun stripMdExt(fileName: String): String = when {
        fileName.endsWith(".markdown", ignoreCase = true) -> fileName.dropLast(9)
        fileName.endsWith(".md", ignoreCase = true) -> fileName.dropLast(3)
        else -> fileName
    }

    private fun sanitizeFileStem(title: String): String {
        val cleaned = title
            .replace(INVALID_FILE_CHARS, " ")
            .replace(MULTI_SPACE, " ")
            .trim()
            .trim('.')
            .trim()
        val base = if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "未命名备忘录" else cleaned
        return if (base.length > 60) base.substring(0, 60).trimEnd('.', ' ') else base
    }

    private fun decodeTargetPath(raw: String): String =
        if ('%' in raw) runCatching { URLDecoder.decode(raw.replace("+", "%2B"), Charsets.UTF_8.name()) }.getOrDefault(raw) else raw

    private fun buildImageCandidatePaths(noteFolderKey: String, rawTarget: String, decodedTarget: String): List<String> {
        val out = LinkedHashSet<String>()
        fun addNormalized(baseDir: String, rel: String) {
            val parts = ArrayList<String>()
            if (baseDir.isNotEmpty()) parts.addAll(baseDir.split('/').filter { it.isNotEmpty() })
            for (seg in rel.replace('\\', '/').split('/')) {
                when {
                    seg.isEmpty() || seg == "." -> Unit
                    seg == ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                    else -> parts += seg
                }
            }
            if (parts.isNotEmpty()) out += parts.joinToString("/")
        }
        for (t in listOf(decodedTarget, rawTarget).distinct()) {
            val cleaned = t.trim().removePrefix("/")
            if (cleaned.isEmpty()) continue
            addNormalized(noteFolderKey, cleaned)
            if (!cleaned.contains('/')) {
                out += "assets/$cleaned"
                if (noteFolderKey.isNotEmpty()) {
                    out += "$noteFolderKey/assets/$cleaned"
                    out += "$noteFolderKey/$cleaned"
                }
                out += "attachments/$cleaned"
                out += cleaned
            } else {
                val leaf = cleaned.substringAfterLast('/')
                if (leaf.isNotEmpty()) out += "assets/$leaf"
            }
        }
        return out.toList()
    }

    private fun safeLocalAttachmentName(leafName: String): String {
        val trimmed = leafName.trim().replace(INVALID_FILE_CHARS, "_")
        val ext = trimmed.substringAfterLast('.', "").lowercase(Locale.ROOT).let {
            if (it in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")) it else "jpg"
        }
        val stem = trimmed.substringBeforeLast('.', trimmed).replace(".t.", "_t_").trim('.', ' ')
        if (stem.isNotEmpty() && stem.length <= 64 && !stem.startsWith(".") && !trimmed.contains("..")) {
            return "$stem.$ext"
        }
        return "${WebDavSyncManager.sha256Hex(leafName.toByteArray(Charsets.UTF_8)).take(16)}.$ext"
    }

    private fun readImageBounds(file: File): Pair<Int, Int> {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        val w = if (opts.outWidth > 0) opts.outWidth else 800
        val h = if (opts.outHeight > 0) opts.outHeight else 600
        return w to h
    }

    private fun readImageBounds(bytes: ByteArray): Pair<Int, Int> {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        val w = if (opts.outWidth > 0) opts.outWidth else 800
        val h = if (opts.outHeight > 0) opts.outHeight else 600
        return w to h
    }

    private fun normalizeForDedup(md: String): String =
        md.replace("\r\n", "\n").replace("\r", "\n").trim()

    private fun buildSummary(uploaded: Int, downloaded: Int, attachments: Int, conflicts: Int, structural: Int): String {
        val parts = ArrayList<String>()
        if (uploaded > 0) parts += "上传 $uploaded 篇"
        if (downloaded > 0) parts += "下载 $downloaded 篇"
        if (attachments > 0) parts += "图片 $attachments 张"
        if (conflicts > 0) parts += "冲突副本 $conflicts 篇"
        return when {
            parts.isNotEmpty() -> "Markdown 已同步 · ${parts.joinToString("，")}"
            structural > 0 -> "已同步目录与删除状态"
            else -> "Markdown 已是最新"
        }
    }

    // ---------------------------------------------------------------- 基线持久化

    private fun loadBaseline(context: Context, expectedScope: String): Map<String, BaselineEntry> {
        val file = File(context.applicationContext.filesDir, BASELINE_FILE)
        if (!file.exists()) return emptyMap()
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            if (root.optInt("version", 0) != BASELINE_VERSION) return@runCatching emptyMap()
            if (root.optString("scope", "") != expectedScope) return@runCatching emptyMap()
            val arr = root.optJSONArray("entries") ?: return@runCatching emptyMap()
            val map = LinkedHashMap<String, BaselineEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val sid = o.optString("syncId")
                val path = o.optString("remotePath")
                if (sid.isBlank() || path.isBlank()) continue
                map[sid] = BaselineEntry(
                    syncId = sid,
                    remotePath = path,
                    folderSyncId = o.optString("folderSyncId", NotesDb.DEFAULT_FOLDER_SYNC_ID),
                    localBodyHash = o.optString("localBodyHash", ""),
                    remoteMdHash = o.optString("remoteMdHash", ""),
                    remoteEtag = if (o.isNull("remoteEtag")) null else o.optString("remoteEtag").ifBlank { null },
                    remoteSize = o.optLong("remoteSize", -1L),
                    remoteMtime = o.optLong("remoteMtime", 0L),
                )
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun saveBaseline(context: Context, scope: String, entries: List<BaselineEntry>) {
        val root = JSONObject()
        root.put("version", BASELINE_VERSION)
        root.put("scope", scope)
        val arr = JSONArray()
        for (e in entries) {
            arr.put(JSONObject().apply {
                put("syncId", e.syncId)
                put("remotePath", e.remotePath)
                put("folderSyncId", e.folderSyncId)
                put("localBodyHash", e.localBodyHash)
                put("remoteMdHash", e.remoteMdHash)
                if (e.remoteEtag != null) put("remoteEtag", e.remoteEtag) else put("remoteEtag", JSONObject.NULL)
                put("remoteSize", e.remoteSize)
                put("remoteMtime", e.remoteMtime)
            })
        }
        root.put("entries", arr)
        val file = File(context.applicationContext.filesDir, BASELINE_FILE)
        val tmp = File(context.applicationContext.filesDir, "$BASELINE_FILE.tmp")
        tmp.writeText(root.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(root.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }
}
