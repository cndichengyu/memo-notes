package com.memo.notes.backup

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.memo.notes.NotesApp
import com.memo.notes.core.AppExecutors
import com.memo.notes.data.NotesDb
import com.memo.notes.data.NotesRepository
import com.memo.notes.doc.DocCodec
import com.memo.notes.doc.ImageAttachment
import com.memo.notes.doc.MarkdownCodec
import com.memo.notes.doc.NoteDoc
import com.memo.notes.doc.ParaAttrs
import com.memo.notes.doc.ParaStyle
import com.memo.notes.editor.DocSpannable
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class SingleExportFormat(val ext: String, val mime: String, val label: String) {
    MD("md", "text/markdown", "Markdown (.md)"),
    TXT("txt", "text/plain", "纯文本 (.txt)"),
    JSON("json", "application/json", "JSON (.json)"),
}

data class TransferResult(
    val notes: Int = 0,
    val folders: Int = 0,
    val attachments: Int = 0,
    val summary: String,
)

data class BackupPayload(
    val bytes: ByteArray,
    val noteCount: Int,
    val folderCount: Int,
    val attachmentCount: Int,
)

/**
 * 全格式数据导入 / 导出引擎（支持 Markdown / TXT / JSON 及 ZIP 归档）：
 * - JSON 备份包同时包含可读纯文本、标准 Markdown、原生无损富文本二进制与 Base64 图片附件；
 * - 导入智能兼容：本应用无损 JSON 备份、常见第三方便签软件导出的 JSON、单/多选 `.md`/`.txt` 以及整包 `.zip` 迁移。
 */
object DataTransfer {
    const val BACKUP_FORMAT = "memo-notes-backup"
    const val BACKUP_VERSION = 1

    private val INVALID_NAME = Regex("[/\\\\:*?\"<>|\\r\\n\\t\\u0000-\\u001F]")

    // =========================================================================
    // 导出：全库 JSON / Markdown ZIP / TXT ZIP & 单篇 MD / TXT / JSON
    // =========================================================================

    /** 生成完整 JSON 备份字节（用于导出、本地定期自动备份与云端定期自动备份） */
    suspend fun buildJsonBackup(
        app: NotesApp,
        includeLocked: Boolean = false,
        includeDeleted: Boolean = true,
        includeAttachments: Boolean = true,
    ): BackupPayload = withContext(AppExecutors.io) {
        val snap = app.repo.snapshotForSync()
        val folderBySync = snap.folders.associateBy { it.syncId }
        val filteredNotes = snap.notes.filter { n ->
            (includeLocked || !n.locked) && (includeDeleted || n.deleted == null)
        }

        val root = JSONObject().apply {
            put("format", BACKUP_FORMAT)
            put("version", BACKUP_VERSION)
            put("app", "MemoNotes")
            put("exportedAt", System.currentTimeMillis())
            put("includeLocked", includeLocked)
        }

        val foldersArr = JSONArray()
        for (f in snap.folders) {
            foldersArr.put(JSONObject().apply {
                put("syncId", f.syncId)
                put("name", f.name)
                put("sort", f.sort)
                put("created", f.created)
                put("updatedAt", f.updatedAt)
            })
        }
        root.put("folders", foldersArr)

        val referencedFiles = LinkedHashSet<String>()
        val notesArr = JSONArray()
        for (n in filteredNotes) {
            val doc = DocCodec.decode(n.body)
            val sum = doc.summary()
            val plain = DocSpannable.toShareText(doc)
            val md = MarkdownCodec.encode(doc, assetsRelPrefix = "assets/")
            val docFiles = doc.attachments.filterIsInstance<ImageAttachment>().map { it.file }
            val allFiles = (n.files + docFiles).distinct()
            referencedFiles.addAll(allFiles)

            notesArr.put(JSONObject().apply {
                put("syncId", n.syncId)
                put("folderSyncId", n.folderSyncId)
                put("folderName", folderBySync[n.folderSyncId]?.name ?: "备忘录")
                put("title", sum.title)
                put("content", plain)
                put("markdown", md)
                put("docBase64", Base64.encodeToString(n.body, Base64.NO_WRAP))
                put("created", n.created)
                put("modified", n.modified)
                put("updatedAt", n.updatedAt)
                put("pinned", n.pinned)
                if (n.deleted != null) put("deleted", n.deleted) else put("deleted", JSONObject.NULL)
                put("locked", n.locked)
                put("files", JSONArray(allFiles))
            })
        }
        root.put("notes", notesArr)

        val attObj = JSONObject()
        var attCount = 0
        if (includeAttachments) {
            for (fileName in referencedFiles) {
                val safe = File(fileName).name
                if (safe.isEmpty() || safe != fileName) continue
                val f = app.attachments.file(safe)
                if (f.isFile && f.length() in 1L..25_000_000L) {
                    val b64 = runCatching { Base64.encodeToString(f.readBytes(), Base64.NO_WRAP) }.getOrNull()
                    if (!b64.isNullOrEmpty()) {
                        attObj.put(safe, b64)
                        attCount++
                    }
                }
            }
        }
        root.put("attachments", attObj)

        val bytes = root.toString(2).toByteArray(Charsets.UTF_8)
        BackupPayload(
            bytes = bytes,
            noteCount = filteredNotes.size,
            folderCount = snap.folders.size,
            attachmentCount = attCount,
        )
    }

    /** 导出完整 JSON 到指定 SAF Uri */
    suspend fun exportJsonToUri(
        app: NotesApp,
        uri: Uri,
        includeLocked: Boolean = false,
    ): TransferResult = withContext(AppExecutors.io) {
        val payload = buildJsonBackup(app, includeLocked = includeLocked, includeDeleted = true, includeAttachments = true)
        app.contentResolver.openOutputStream(uri)?.use { it.write(payload.bytes) }
            ?: error("无法写入目标文件")
        TransferResult(
            notes = payload.noteCount,
            folders = payload.folderCount,
            attachments = payload.attachmentCount,
            summary = "已导出 ${payload.noteCount} 篇备忘录（含 ${payload.attachmentCount} 张图片）为 JSON",
        )
    }

    /** 导出全部备忘录为标准 Markdown ZIP 包（按文件夹分类 + assets/ 图片目录） */
    suspend fun exportMarkdownZipToUri(
        app: NotesApp,
        uri: Uri,
        includeLocked: Boolean = false,
    ): TransferResult = withContext(AppExecutors.io) {
        val snap = app.repo.snapshotForSync()
        val folderBySync = snap.folders.associateBy { it.syncId }
        val activeNotes = snap.notes.filter { it.deleted == null && (includeLocked || !it.locked) }

        val usedPaths = HashSet<String>()
        val referencedFiles = LinkedHashSet<String>()
        var exportedNotes = 0
        var exportedAtts = 0

        app.contentResolver.openOutputStream(uri)?.use { rawOut ->
            ZipOutputStream(rawOut.buffered()).use { zos ->
                for (n in activeNotes) {
                    val doc = DocCodec.decode(n.body)
                    val sum = doc.summary()
                    val folderName = if (n.folderSyncId == NotesDb.DEFAULT_FOLDER_SYNC_ID) {
                        ""
                    } else {
                        sanitizeFileName(folderBySync[n.folderSyncId]?.name.orEmpty()).ifEmpty { "备忘录" }
                    }
                    val relAssets = if (folderName.isEmpty()) "assets/" else "../assets/"
                    val md = MarkdownCodec.encode(doc, assetsRelPrefix = relAssets)
                    val baseTitle = sanitizeFileName(sum.title).ifEmpty { "未命名备忘录" }
                    val entryPath = uniqueEntryPath(
                        prefix = if (folderName.isEmpty()) "" else "$folderName/",
                        base = baseTitle,
                        ext = "md",
                        used = usedPaths,
                    )
                    zos.putNextEntry(ZipEntry(entryPath))
                    zos.write(md.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                    exportedNotes++

                    doc.attachments.filterIsInstance<ImageAttachment>().forEach { referencedFiles += it.file }
                    referencedFiles.addAll(n.files)
                }

                for (fileName in referencedFiles) {
                    val safe = File(fileName).name
                    if (safe.isEmpty() || safe != fileName) continue
                    val f = app.attachments.file(safe)
                    if (f.isFile && f.length() > 0L) {
                        zos.putNextEntry(ZipEntry("assets/$safe"))
                        f.inputStream().use { it.copyTo(zos, 32 * 1024) }
                        zos.closeEntry()
                        exportedAtts++
                    }
                }
            }
        } ?: error("无法写入目标文件")

        TransferResult(
            notes = exportedNotes,
            folders = snap.folders.size,
            attachments = exportedAtts,
            summary = "已导出 $exportedNotes 篇 Markdown（含 $exportedAtts 张图片）",
        )
    }

    /** 导出全部备忘录为纯文本 TXT ZIP 包（按文件夹分类） */
    suspend fun exportTxtZipToUri(
        app: NotesApp,
        uri: Uri,
        includeLocked: Boolean = false,
    ): TransferResult = withContext(AppExecutors.io) {
        val snap = app.repo.snapshotForSync()
        val folderBySync = snap.folders.associateBy { it.syncId }
        val activeNotes = snap.notes.filter { it.deleted == null && (includeLocked || !it.locked) }

        val usedPaths = HashSet<String>()
        var exportedNotes = 0

        app.contentResolver.openOutputStream(uri)?.use { rawOut ->
            ZipOutputStream(rawOut.buffered()).use { zos ->
                for (n in activeNotes) {
                    val doc = DocCodec.decode(n.body)
                    val sum = doc.summary()
                    val folderName = if (n.folderSyncId == NotesDb.DEFAULT_FOLDER_SYNC_ID) {
                        ""
                    } else {
                        sanitizeFileName(folderBySync[n.folderSyncId]?.name.orEmpty()).ifEmpty { "备忘录" }
                    }
                    val txt = DocSpannable.toShareText(doc).trimEnd('\n') + "\n"
                    val baseTitle = sanitizeFileName(sum.title).ifEmpty { "未命名备忘录" }
                    val entryPath = uniqueEntryPath(
                        prefix = if (folderName.isEmpty()) "" else "$folderName/",
                        base = baseTitle,
                        ext = "txt",
                        used = usedPaths,
                    )
                    zos.putNextEntry(ZipEntry(entryPath))
                    zos.write(txt.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                    exportedNotes++
                }
            }
        } ?: error("无法写入目标文件")

        TransferResult(
            notes = exportedNotes,
            folders = snap.folders.size,
            attachments = 0,
            summary = "已导出 $exportedNotes 篇纯文本 (.txt)",
        )
    }

    /** 导出单篇备忘录为 .md / .txt / .json 字节 */
    suspend fun exportSingleNoteToUri(
        app: NotesApp,
        uri: Uri,
        doc: NoteDoc,
        format: SingleExportFormat,
        folderName: String = "备忘录",
        created: Long = System.currentTimeMillis(),
        modified: Long = System.currentTimeMillis(),
        pinned: Boolean = false,
    ): TransferResult = withContext(AppExecutors.io) {
        val bytes = when (format) {
            SingleExportFormat.MD -> MarkdownCodec.encode(doc, assetsRelPrefix = "assets/").toByteArray(Charsets.UTF_8)
            SingleExportFormat.TXT -> (DocSpannable.toShareText(doc).trimEnd('\n') + "\n").toByteArray(Charsets.UTF_8)
            SingleExportFormat.JSON -> {
                val sum = doc.summary()
                val rawBody = DocCodec.encode(doc)
                val files = doc.attachments.filterIsInstance<ImageAttachment>().map { it.file }.distinct()
                val attObj = JSONObject()
                for (fn in files) {
                    val f = app.attachments.file(File(fn).name)
                    if (f.isFile && f.length() in 1L..25_000_000L) {
                        runCatching { Base64.encodeToString(f.readBytes(), Base64.NO_WRAP) }.getOrNull()?.let {
                            attObj.put(File(fn).name, it)
                        }
                    }
                }
                val noteObj = JSONObject().apply {
                    put("syncId", UUID.randomUUID().toString())
                    put("folderSyncId", NotesDb.DEFAULT_FOLDER_SYNC_ID)
                    put("folderName", folderName)
                    put("title", sum.title)
                    put("content", DocSpannable.toShareText(doc))
                    put("markdown", MarkdownCodec.encode(doc, assetsRelPrefix = "assets/"))
                    put("docBase64", Base64.encodeToString(rawBody, Base64.NO_WRAP))
                    put("created", created)
                    put("modified", modified)
                    put("updatedAt", modified)
                    put("pinned", pinned)
                    put("deleted", JSONObject.NULL)
                    put("locked", false)
                    put("files", JSONArray(files))
                }
                JSONObject().apply {
                    put("format", BACKUP_FORMAT)
                    put("version", BACKUP_VERSION)
                    put("app", "MemoNotes")
                    put("exportedAt", System.currentTimeMillis())
                    put("folders", JSONArray())
                    put("notes", JSONArray().put(noteObj))
                    put("attachments", attObj)
                }.toString(2).toByteArray(Charsets.UTF_8)
            }
        }
        app.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入目标文件")
        TransferResult(notes = 1, summary = "已导出为 ${format.label}")
    }

    fun suggestedFileName(base: String, ext: String): String {
        val clean = sanitizeFileName(base).ifEmpty { "备忘录" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        return "${clean}_$stamp.$ext"
    }

    // =========================================================================
    // 导入：支持多选 .md / .txt / .json / .zip（含第三方便签 JSON 智能迁移）
    // =========================================================================

    suspend fun importFromUris(
        app: NotesApp,
        uris: List<Uri>,
        replaceOnBackup: Boolean = false,
    ): TransferResult = withContext(AppExecutors.io) {
        var totalNotes = 0
        var totalFolders = 0
        var totalAtts = 0

        for (uri in uris) {
            val name = queryDisplayName(app, uri).orEmpty()
            val bytes = app.contentResolver.openInputStream(uri)?.use { readAllBounded(it) } ?: continue
            if (bytes.isEmpty()) continue
            val res = importBytes(app, name, bytes, replaceOnBackup = replaceOnBackup)
            totalNotes += res.notes
            totalFolders += res.folders
            totalAtts += res.attachments
        }

        val msg = when {
            totalNotes == 0 -> "未在所选文件中识别到可导入的备忘录"
            totalAtts > 0 -> "已成功导入 $totalNotes 篇备忘录（含 $totalAtts 张图片）"
            totalFolders > 0 -> "已成功导入 $totalNotes 篇备忘录与 $totalFolders 个文件夹"
            else -> "已成功导入 $totalNotes 篇备忘录"
        }
        TransferResult(totalNotes, totalFolders, totalAtts, msg)
    }

    /** 直接从内存字节导入（供本地/云端 JSON 备份还原与文件导入共用） */
    suspend fun importBytes(
        app: NotesApp,
        fileName: String,
        bytes: ByteArray,
        replaceOnBackup: Boolean = false,
        triggerSync: Boolean = true,
    ): TransferResult = withContext(AppExecutors.io) {
        if (bytes.isEmpty()) return@withContext TransferResult(summary = "文件内容为空")
        // 识别 ZIP 归档（PK\x03\x04）
        if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()
        ) {
            return@withContext importZipBytes(app, bytes, replaceOnBackup, triggerSync)
        }

        val lower = fileName.lowercase(Locale.ROOT)
        val text = decodeUtf8StripBom(bytes)
        val trimmed = text.trimStart()

        if (lower.endsWith(".json") || trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val jsonRes = runCatching { importJsonText(app, trimmed, replaceOnBackup, triggerSync) }.getOrNull()
            if (jsonRes != null && (jsonRes.notes > 0 || jsonRes.folders > 0 || replaceOnBackup)) {
                return@withContext jsonRes
            }
            if (lower.endsWith(".json")) {
                return@withContext jsonRes ?: TransferResult(summary = "JSON 格式无法识别")
            }
        }

        val baseName = fileName.substringAfterLast('/').substringBeforeLast('.').trim()
        val isMd = lower.endsWith(".md") || lower.endsWith(".markdown")
        val doc = if (isMd) {
            buildMarkdownDocWithFallbackTitle(text, baseName)
        } else {
            buildPlainTextDoc(text, baseName)
        }
        if (doc.isBlank) return@withContext TransferResult(summary = "文件无正文内容")

        val body = DocCodec.encode(doc)
        app.repo.save(
            id = null,
            folderId = NotesDb.DEFAULT_FOLDER_ID,
            doc = doc,
            body = body,
            touch = true,
        )
        TransferResult(notes = 1, summary = "已导入 1 篇备忘录")
    }

    /** 解析本应用 JSON 备份包或常见第三方便签软件导出的 JSON */
    suspend fun importJsonText(
        app: NotesApp,
        text: String,
        replaceOnBackup: Boolean = false,
        triggerSync: Boolean = true,
    ): TransferResult = withContext(AppExecutors.io) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return@withContext TransferResult(summary = "JSON 内容为空")

        if (trimmed.startsWith("{")) {
            val root = JSONObject(trimmed)
            if (root.optString("format") == BACKUP_FORMAT && root.has("notes")) {
                return@withContext restoreMemoBackupJson(app, root, replaceOnBackup, triggerSync)
            }
            // 第三方便签单对象或包含数组字段的对象（如 notes / items / data / records / memos / list）
            val arrayKeys = listOf("notes", "items", "data", "records", "memos", "list", "entries")
            for (key in arrayKeys) {
                val arr = root.optJSONArray(key)
                if (arr != null) {
                    return@withContext importGenericJsonArray(app, arr)
                }
            }
            // 单个第三方便签 JSON 对象
            val singleArr = JSONArray().put(root)
            return@withContext importGenericJsonArray(app, singleArr)
        }

        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            return@withContext importGenericJsonArray(app, arr)
        }

        TransferResult(summary = "不是有效的 JSON 文件")
    }

    private suspend fun restoreMemoBackupJson(
        app: NotesApp,
        root: JSONObject,
        replaceAll: Boolean,
        triggerSync: Boolean,
    ): TransferResult {
        val includeLocked = root.optBoolean("includeLocked", false)
        var importedAtts = 0

        // 1. 恢复内嵌图片附件
        val attObj = root.optJSONObject("attachments")
        if (attObj != null) {
            val keys = attObj.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                val safe = File(name).name
                if (safe.isEmpty() || safe != name || safe.contains("..")) continue
                val b64 = attObj.optString(name, "")
                if (b64.isEmpty()) continue
                val raw = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: continue
                if (raw.isNotEmpty()) {
                    app.attachments.saveRemoteBytes(safe, raw)
                    importedAtts++
                }
            }
        }

        // 2. 文件夹列表
        val folders = ArrayList<NotesRepository.RemoteFolderUpsert>()
        val fArr = root.optJSONArray("folders")
        if (fArr != null) {
            for (i in 0 until fArr.length()) {
                val o = fArr.optJSONObject(i) ?: continue
                val sid = o.optString("syncId").ifBlank { UUID.randomUUID().toString() }
                val name = o.optString("name").ifBlank { "备忘录" }
                val now = System.currentTimeMillis()
                folders += NotesRepository.RemoteFolderUpsert(
                    syncId = sid,
                    name = name,
                    sort = o.optInt("sort", i + 1),
                    created = o.optLong("created", now).let { if (it > 0L) it else now },
                    updatedAt = o.optLong("updatedAt", now).let { if (it > 0L) it else now },
                )
            }
        }

        // 3. 备忘录列表（优先用无损 docBase64，缺省时从 markdown / content 重建）
        val notes = ArrayList<NotesRepository.RemoteNoteUpsert>()
        val nArr = root.optJSONArray("notes")
        val now = System.currentTimeMillis()
        if (nArr != null) {
            for (i in 0 until nArr.length()) {
                val o = nArr.optJSONObject(i) ?: continue
                val sid = o.optString("syncId").ifBlank { UUID.randomUUID().toString() }
                val folderSyncId = o.optString("folderSyncId").ifBlank { NotesDb.DEFAULT_FOLDER_SYNC_ID }
                val docB64 = o.optString("docBase64", "")
                val rawBody = if (docB64.isNotEmpty()) {
                    runCatching { Base64.decode(docB64, Base64.DEFAULT) }.getOrNull()?.takeIf { it.isNotEmpty() }
                } else null
                val body = rawBody ?: run {
                    val md = o.optString("markdown", "")
                    val doc = if (md.isNotBlank()) {
                        MarkdownCodec.decode(md) { resolveLocalAttachmentMeta(app, it) }
                    } else {
                        buildPlainTextDoc(o.optString("content", ""), o.optString("title", ""))
                    }
                    DocCodec.encode(doc)
                }
                val created = o.optLong("created", now).let { if (it > 0L) it else now }
                val modified = o.optLong("modified", created).let { if (it > 0L) it else created }
                val updatedAt = o.optLong("updatedAt", modified).let { if (it > 0L) it else modified }
                val deleted = if (o.isNull("deleted")) null else o.optLong("deleted", 0L).takeIf { it > 0L }
                notes += NotesRepository.RemoteNoteUpsert(
                    syncId = sid,
                    folderSyncId = folderSyncId,
                    body = body,
                    created = created,
                    modified = modified,
                    updatedAt = updatedAt,
                    pinned = o.optBoolean("pinned", false),
                    deleted = deleted,
                    locked = o.optBoolean("locked", false),
                )
            }
        }

        val (writtenFolders, writtenNotes) = app.repo.restoreFromBackup(
            folders = folders,
            notes = notes,
            replaceAll = replaceAll,
            includeLocked = includeLocked,
            triggerSync = triggerSync,
        )
        val verb = if (replaceAll) "已还原" else "已导入"
        return TransferResult(
            notes = writtenNotes,
            folders = writtenFolders,
            attachments = importedAtts,
            summary = if (importedAtts > 0) "$verb $writtenNotes 篇备忘录（含 $importedAtts 张图片）"
            else "$verb $writtenNotes 篇备忘录",
        )
    }

    /** 兼容常见第三方便签导出的通用 JSON 数组结构 */
    private suspend fun importGenericJsonArray(app: NotesApp, arr: JSONArray): TransferResult {
        val foldersMap = LinkedHashMap<String, NotesRepository.RemoteFolderUpsert>()
        val notes = ArrayList<NotesRepository.RemoteNoteUpsert>()
        val now = System.currentTimeMillis()

        for (i in 0 until arr.length()) {
            val item = arr.opt(i) ?: continue
            when (item) {
                is String -> {
                    if (item.isBlank()) continue
                    val doc = buildPlainTextDoc(item, "")
                    notes += NotesRepository.RemoteNoteUpsert(
                        syncId = UUID.randomUUID().toString(),
                        folderSyncId = NotesDb.DEFAULT_FOLDER_SYNC_ID,
                        body = DocCodec.encode(doc),
                        created = now,
                        modified = now,
                        updatedAt = now,
                        pinned = false,
                        deleted = null,
                        locked = false,
                    )
                }
                is JSONObject -> {
                    val title = firstNonBlank(item, "title", "subject", "name", "headline")
                    val markdown = firstNonBlank(item, "markdown", "md")
                    val bodyText = firstNonBlank(item, "content", "body", "text", "memo", "note", "detail", "snippet")
                    if (title.isEmpty() && markdown.isEmpty() && bodyText.isEmpty()) continue

                    val doc = if (markdown.isNotEmpty()) {
                        buildMarkdownDocWithFallbackTitle(markdown, title)
                    } else if (looksLikeMarkdown(bodyText)) {
                        buildMarkdownDocWithFallbackTitle(bodyText, title)
                    } else {
                        buildPlainTextDoc(bodyText, title)
                    }
                    if (doc.isBlank) continue

                    val folderName = extractFolderName(item)
                    val folderSyncId = if (folderName.isEmpty() || folderName == "备忘录" || folderName == "默认") {
                        NotesDb.DEFAULT_FOLDER_SYNC_ID
                    } else {
                        foldersMap.getOrPut(folderName) {
                            NotesRepository.RemoteFolderUpsert(
                                syncId = UUID.randomUUID().toString(),
                                name = folderName,
                                sort = foldersMap.size + 10,
                                created = now,
                                updatedAt = now,
                            )
                        }.syncId
                    }

                    val created = parseTimestamp(item, "created", "createdAt", "createTime", "create_time", "created_at", "date", "timestamp") ?: now
                    val modified = parseTimestamp(item, "modified", "updated", "updatedAt", "updateTime", "update_time", "updated_at", "mtime") ?: created
                    val pinned = item.optBoolean("pinned", false) || item.optBoolean("isPinned", false) || item.optBoolean("top", false)

                    notes += NotesRepository.RemoteNoteUpsert(
                        syncId = UUID.randomUUID().toString(),
                        folderSyncId = folderSyncId,
                        body = DocCodec.encode(doc),
                        created = created,
                        modified = modified,
                        updatedAt = modified,
                        pinned = pinned,
                        deleted = null,
                        locked = false,
                    )
                }
            }
        }

        if (notes.isEmpty()) return TransferResult(summary = "未在 JSON 中找到可导入的笔记条目")
        val (wf, wn) = app.repo.restoreFromBackup(
            folders = foldersMap.values.toList(),
            notes = notes,
            replaceAll = false,
            includeLocked = false,
            triggerSync = true,
        )
        return TransferResult(
            notes = wn,
            folders = wf,
            summary = "已从 JSON 导入 $wn 篇备忘录",
        )
    }

    /** 导入 ZIP 归档：自动保留子目录作为文件夹、导入包内图片附件，支持 .md / .txt / .json */
    private suspend fun importZipBytes(
        app: NotesApp,
        bytes: ByteArray,
        replaceOnBackup: Boolean,
        triggerSync: Boolean,
    ): TransferResult {
        val textEntries = ArrayList<Pair<String, ByteArray>>()
        val imageEntries = LinkedHashMap<String, ByteArray>()

        ZipInputStream(BufferedInputStream(ByteArrayInputStream(bytes))).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) continue
                val rawPath = entry.name.replace('\\', '/').trimStart('/')
                if (rawPath.isEmpty() || rawPath.contains("..") || rawPath.startsWith("__MACOSX/") || rawPath.substringAfterLast('/').startsWith("._")) {
                    continue
                }
                val data = readAllBounded(zis, maxBytes = 25_000_000)
                if (data.isEmpty()) continue
                val lower = rawPath.lowercase(Locale.ROOT)
                when {
                    lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                        lower.endsWith(".webp") || lower.endsWith(".gif") -> {
                        imageEntries[rawPath] = data
                    }
                    lower.endsWith(".md") || lower.endsWith(".markdown") ||
                        lower.endsWith(".txt") || lower.endsWith(".json") -> {
                        textEntries += rawPath to data
                    }
                }
            }
        }

        // 先导入包内图片并建立路径索引
        val importedByPath = HashMap<String, MarkdownCodec.ImageMeta>()
        val importedByFileName = HashMap<String, MarkdownCodec.ImageMeta>()
        var importedAtts = 0
        for ((path, imgBytes) in imageEntries) {
            val origName = File(path).name
            val ext = origName.substringAfterLast('.', "jpg").lowercase(Locale.ROOT)
            val safeExt = if (ext in setOf("png", "jpg", "jpeg", "webp", "gif")) ext else "jpg"
            val storeName = if (origName.matches(Regex("[0-9a-fA-F\\-]{20,}\\.[a-zA-Z0-9]+"))) {
                origName
            } else {
                "${UUID.randomUUID()}.$safeExt"
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                app.attachments.saveRemoteBytes(storeName, imgBytes)
                val meta = MarkdownCodec.ImageMeta(storeName, bounds.outWidth, bounds.outHeight)
                importedByPath[path.lowercase(Locale.ROOT)] = meta
                importedByFileName[origName.lowercase(Locale.ROOT)] = meta
                importedAtts++
            }
        }

        // 若包内仅包含单个本应用 JSON 备份文件，直接走完整还原
        if (textEntries.size == 1 && textEntries[0].first.lowercase(Locale.ROOT).endsWith(".json")) {
            val res = importJsonText(app, decodeUtf8StripBom(textEntries[0].second), replaceOnBackup, triggerSync)
            return res.copy(attachments = res.attachments + importedAtts)
        }

        var totalNotes = 0
        var totalFolders = 0
        val folderCache = HashMap<String, Long>()

        for ((path, data) in textEntries) {
            val lower = path.lowercase(Locale.ROOT)
            val content = decodeUtf8StripBom(data)
            if (lower.endsWith(".json")) {
                val r = runCatching { importJsonText(app, content, replaceOnBackup = false, triggerSync = triggerSync) }.getOrNull()
                if (r != null) {
                    totalNotes += r.notes
                    totalFolders += r.folders
                    importedAtts += r.attachments
                }
                continue
            }

            val segments = path.split('/').filter { it.isNotEmpty() }
            val fileName = segments.lastOrNull().orEmpty()
            val dirName = if (segments.size >= 2) segments[segments.size - 2] else ""
            val folderId = if (dirName.isEmpty() || dirName.equals("备忘录", true) || dirName.equals("MemoNotes", true)) {
                NotesDb.DEFAULT_FOLDER_ID
            } else {
                folderCache.getOrPut(dirName) {
                    val existed = app.repo.folderNameTaken(dirName)
                    val fid = app.repo.findOrCreateFolderByName(dirName)
                    if (!existed) totalFolders++
                    fid
                }
            }

            val baseTitle = fileName.substringBeforeLast('.').trim()
            val doc = if (lower.endsWith(".md") || lower.endsWith(".markdown")) {
                buildMarkdownDocWithFallbackTitle(content, baseTitle) { target ->
                    val clean = target.trim().removePrefix("./").removePrefix("../").lowercase(Locale.ROOT)
                    importedByPath[clean]
                        ?: importedByFileName[clean.substringAfterLast('/')]
                        ?: resolveLocalAttachmentMeta(app, target)
                }
            } else {
                buildPlainTextDoc(content, baseTitle)
            }
            if (doc.isBlank) continue

            app.repo.save(
                id = null,
                folderId = folderId,
                doc = doc,
                body = DocCodec.encode(doc),
                touch = true,
            )
            totalNotes++
        }

        val summary = when {
            totalNotes == 0 -> "压缩包中未发现可导入的 .md / .txt / .json 备忘录"
            importedAtts > 0 -> "已从压缩包导入 $totalNotes 篇备忘录（含 $importedAtts 张图片）"
            else -> "已从压缩包导入 $totalNotes 篇备忘录"
        }
        return TransferResult(totalNotes, totalFolders, importedAtts, summary)
    }

    // =========================================================================
    // 辅助函数
    // =========================================================================

    private fun resolveLocalAttachmentMeta(app: NotesApp, target: String): MarkdownCodec.ImageMeta? {
        val name = File(target.substringAfterLast('/')).name
        if (name.isEmpty()) return null
        val f = app.attachments.file(name)
        if (!f.isFile) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        return if (o.outWidth > 0 && o.outHeight > 0) MarkdownCodec.ImageMeta(name, o.outWidth, o.outHeight) else null
    }

    private fun buildMarkdownDocWithFallbackTitle(
        markdown: String,
        fallbackTitle: String,
        resolveImage: (String) -> MarkdownCodec.ImageMeta? = { null },
    ): NoteDoc {
        val cleanTitle = fallbackTitle.trim()
        val body = markdown.replace("\r\n", "\n").replace("\r", "\n").trimStart('\uFEFF')
        val hasHeading = body.trimStart().startsWith("#")
        val combined = if (!hasHeading && cleanTitle.isNotEmpty() && !body.trimStart().startsWith(cleanTitle)) {
            "# $cleanTitle\n\n$body"
        } else {
            body
        }
        return MarkdownCodec.decode(combined, resolveImage)
    }

    private fun buildPlainTextDoc(rawText: String, fallbackTitle: String): NoteDoc {
        val normalized = rawText.replace("\r\n", "\n").replace("\r", "\n").trimStart('\uFEFF').trimEnd('\n')
        val cleanTitle = fallbackTitle.trim()
        val full = when {
            normalized.isBlank() && cleanTitle.isBlank() -> return NoteDoc.empty()
            normalized.isBlank() -> cleanTitle
            cleanTitle.isNotEmpty() && !normalized.lineSequence().first().trim().equals(cleanTitle, ignoreCase = true) ->
                "$cleanTitle\n$normalized"
            else -> normalized
        }
        val lines = full.split('\n')
        val paras = lines.mapIndexed { idx, _ ->
            if (idx == 0) ParaAttrs(style = ParaStyle.TITLE) else ParaAttrs.BODY
        }
        return NoteDoc(text = full, paras = paras, runs = emptyList(), attachments = emptyList())
    }

    private fun looksLikeMarkdown(s: String): Boolean {
        return s.contains("\n# ") || s.startsWith("# ") || s.contains("\n- [ ] ") ||
            s.contains("\n- [x] ") || s.contains("**") || s.contains("```")
    }

    private fun firstNonBlank(obj: JSONObject, vararg keys: String): String {
        for (k in keys) {
            if (!obj.has(k) || obj.isNull(k)) continue
            val v = obj.optString(k, "").trim()
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private fun extractFolderName(obj: JSONObject): String {
        val direct = firstNonBlank(obj, "folderName", "folder", "category", "notebook", "group", "tag")
        if (direct.isNotEmpty()) return direct
        val tags = obj.optJSONArray("tags") ?: obj.optJSONArray("labels")
        if (tags != null && tags.length() > 0) {
            val first = tags.optString(0, "").trim()
            if (first.isNotEmpty()) return first
        }
        return ""
    }

    private fun parseTimestamp(obj: JSONObject, vararg keys: String): Long? {
        for (k in keys) {
            if (!obj.has(k) || obj.isNull(k)) continue
            val raw = obj.opt(k) ?: continue
            when (raw) {
                is Number -> {
                    val v = raw.toLong()
                    if (v > 0L) return if (v < 10_000_000_000L) v * 1000L else v
                }
                is String -> {
                    val s = raw.trim()
                    if (s.isEmpty()) continue
                    s.toLongOrNull()?.let { v ->
                        if (v > 0L) return if (v < 10_000_000_000L) v * 1000L else v
                    }
                    parseDateString(s)?.let { return it }
                }
            }
        }
        return null
    }

    private fun parseDateString(s: String): Long? {
        val patterns = arrayOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy/MM/dd HH:mm:ss",
            "yyyy-MM-dd",
        )
        for (p in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(p, Locale.US).apply {
                    if (p.endsWith("'Z'")) timeZone = TimeZone.getTimeZone("UTC")
                }.parse(s)?.time
            }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return null
    }

    private fun decodeUtf8StripBom(bytes: ByteArray): String {
        val offset = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
        return String(bytes, offset, bytes.size - offset, Charsets.UTF_8)
    }

    private fun readAllBounded(input: java.io.InputStream, maxBytes: Int = 64 * 1024 * 1024): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment
    }.getOrNull()

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(INVALID_NAME, " ").replace(Regex("\\s+"), " ").trim().take(48)
    }

    private fun uniqueEntryPath(prefix: String, base: String, ext: String, used: MutableSet<String>): String {
        var candidate = "$prefix$base.$ext"
        var n = 2
        while (!used.add(candidate.lowercase(Locale.ROOT))) {
            candidate = "$prefix${base}_$n.$ext"
            n++
        }
        return candidate
    }
}
