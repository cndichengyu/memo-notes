package com.memo.notes.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import com.memo.notes.doc.DocCodec
import com.memo.notes.doc.ImageAttachment
import com.memo.notes.doc.NoteDoc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * 所有数据库读写都在 IO 线程。写入后递增 [version]，各个查询 Flow 自动刷新。
 */
class NotesRepository(context: Context) {
    private val helper = NotesDb(context)
    private val db get() = helper.writableDatabase
    private val version = MutableStateFlow(0L)

    private fun bump() {
        version.value = version.value + 1
    }

    // ---------------------------------------------------------------- 查询

    val folders: Flow<FoldersState> = version
        .map { queryFolders() }
        .flowOn(Dispatchers.IO)
        .conflate()
        .distinctUntilChanged()

    fun notes(ref: FolderRef, sort: SortOrder): Flow<List<NoteSummary>> = version
        .map { queryNotes(ref, sort, null) }
        .flowOn(Dispatchers.IO)
        .conflate()
        .distinctUntilChanged()

    suspend fun search(ref: FolderRef, query: String, sort: SortOrder): List<NoteSummary> =
        withContext(Dispatchers.IO) { queryNotes(ref, sort, query) }

    fun searchFlow(ref: FolderRef, query: String, sort: SortOrder): Flow<List<NoteSummary>> = version
        .map { queryNotes(ref, sort, query) }
        .flowOn(Dispatchers.IO)
        .conflate()
        .distinctUntilChanged()

    private fun queryFolders(): FoldersState {
        val counts = HashMap<Long, Int>()
        db.rawQuery("SELECT folder_id, COUNT(*) FROM notes WHERE deleted IS NULL AND locked = 0 GROUP BY folder_id", null).use {
            while (it.moveToNext()) counts[it.getLong(0)] = it.getInt(1)
        }
        val list = ArrayList<Folder>()
        db.rawQuery("SELECT id, name FROM folders ORDER BY (id = 1) DESC, sort, created", null).use {
            while (it.moveToNext()) {
                val id = it.getLong(0)
                list += Folder(id, it.getString(1), counts[id] ?: 0)
            }
        }
        val locked = db.rawQuery("SELECT COUNT(*) FROM notes WHERE deleted IS NULL AND locked != 0", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        val trash = db.rawQuery("SELECT COUNT(*) FROM notes WHERE deleted IS NOT NULL", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        return FoldersState(list, list.sumOf { it.count }, locked, trash)
    }

    private fun queryNotes(ref: FolderRef, sort: SortOrder, query: String?): List<NoteSummary> {
        val where = StringBuilder()
        val args = ArrayList<String>()
        when (ref) {
            FolderRef.All -> where.append("n.deleted IS NULL AND n.locked = 0")
            FolderRef.Locked -> where.append("n.deleted IS NULL AND n.locked != 0")
            FolderRef.Trash -> where.append("n.deleted IS NOT NULL")
            is FolderRef.Id -> {
                where.append("n.deleted IS NULL AND n.locked = 0 AND n.folder_id = ?")
                args += ref.id.toString()
            }
        }
        if (!query.isNullOrBlank()) {
            // 未解锁隐私笔记时，不允许在回收站或隐私库中通过搜索反推锁定内容
            if (ref == FolderRef.Locked && !com.memo.notes.security.PrivacyLock.unlocked) {
                return emptyList()
            }
            val q = "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            if (ref == FolderRef.Trash && !com.memo.notes.security.PrivacyLock.unlocked) {
                where.append(" AND n.locked = 0 AND (n.title LIKE ? ESCAPE '\\' OR n.plain LIKE ? ESCAPE '\\')")
            } else {
                where.append(" AND (n.title LIKE ? ESCAPE '\\' OR n.plain LIKE ? ESCAPE '\\')")
            }
            args += q
            args += q
        }
        val order = when {
            ref == FolderRef.Trash -> "n.deleted DESC"
            sort == SortOrder.MODIFIED -> "n.pinned DESC, n.modified DESC"
            sort == SortOrder.CREATED -> "n.pinned DESC, n.created DESC"
            else -> "n.pinned DESC, n.title COLLATE NOCASE ASC"
        }
        val sql = """SELECT n.id, n.folder_id, n.title, n.snippet, n.created, n.modified, n.pinned, n.thumb, n.deleted, f.name, n.locked
            FROM notes n LEFT JOIN folders f ON f.id = n.folder_id
            WHERE $where ORDER BY $order"""
        val out = ArrayList<NoteSummary>()
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            while (c.moveToNext()) out += c.toSummary()
        }
        return out
    }

    private fun Cursor.toSummary() = NoteSummary(
        id = getLong(0),
        folderId = getLong(1),
        title = getString(2),
        snippet = getString(3),
        created = getLong(4),
        modified = getLong(5),
        pinned = getInt(6) != 0,
        thumb = getStringOrNull(7),
        deleted = if (isNull(8)) null else getLong(8),
        folderName = getStringOrNull(9),
        locked = getInt(10) != 0,
    )

    private fun Cursor.getStringOrNull(i: Int): String? = if (isNull(i)) null else getString(i)

    suspend fun load(id: Long): NoteRecord? = withContext(Dispatchers.IO) {
        db.rawQuery(
            "SELECT id, folder_id, body, created, modified, pinned, deleted, locked FROM notes WHERE id = ?",
            arrayOf(id.toString())
        ).use { c ->
            if (!c.moveToFirst()) null
            else NoteRecord(
                id = c.getLong(0),
                folderId = c.getLong(1),
                body = c.getBlob(2),
                created = c.getLong(3),
                modified = c.getLong(4),
                pinned = c.getInt(5) != 0,
                deleted = if (c.isNull(6)) null else c.getLong(6),
                locked = c.getInt(7) != 0,
            )
        }
    }

    // ---------------------------------------------------------------- 写入

    /** 保存（不存在则新建），返回 note id */
    suspend fun save(
        id: Long?,
        folderId: Long,
        doc: NoteDoc,
        body: ByteArray,
        touch: Boolean,
        locked: Boolean = false,
    ): Long =
        withContext(Dispatchers.IO) {
            val sum = doc.summary()
            val images = doc.attachments.filterIsInstance<ImageAttachment>()
            val now = System.currentTimeMillis()
            val cv = ContentValues().apply {
                put("title", sum.title)
                put("snippet", sum.snippet)
                put("plain", sum.plain)
                put("body", body)
                put("thumb", images.firstOrNull()?.file)
                put("has_check", if (sum.hasCheck) 1 else 0)
                if (touch) put("modified", now)
            }
            val database = db
            database.beginTransaction()
            val result = try {
                val noteId = if (id == null) {
                    cv.put("folder_id", folderId)
                    cv.put("created", now)
                    cv.put("modified", now)
                    cv.put("locked", if (locked) 1 else 0)
                    database.insert("notes", null, cv)
                } else {
                    database.update("notes", cv, "id = ?", arrayOf(id.toString()))
                    id
                }
                database.delete("note_files", "note_id = ?", arrayOf(noteId.toString()))
                for (img in images) {
                    database.insert("note_files", null, ContentValues().apply {
                        put("note_id", noteId)
                        put("file", img.file)
                    })
                }
                database.setTransactionSuccessful()
                noteId
            } finally {
                database.endTransaction()
            }
            bump()
            result
        }

    suspend fun setPinned(id: Long, pinned: Boolean) = update(id) { put("pinned", if (pinned) 1 else 0) }

    suspend fun setLocked(id: Long, locked: Boolean) = update(id) { put("locked", if (locked) 1 else 0) }

    suspend fun move(id: Long, folderId: Long) = update(id) { put("folder_id", folderId) }

    suspend fun trash(id: Long) = update(id) { put("deleted", System.currentTimeMillis()) }

    suspend fun restore(id: Long) = withContext(Dispatchers.IO) {
        // 原文件夹已删除则恢复到默认“备忘录”
        db.execSQL(
            """UPDATE notes SET deleted = NULL,
               folder_id = CASE WHEN EXISTS(SELECT 1 FROM folders WHERE id = notes.folder_id) THEN folder_id ELSE ${NotesDb.DEFAULT_FOLDER_ID} END
               WHERE id = ?""",
            arrayOf<Any>(id)
        )
        bump()
    }

    suspend fun deleteForever(id: Long) = withContext(Dispatchers.IO) {
        db.delete("note_files", "note_id = ?", arrayOf(id.toString()))
        db.delete("notes", "id = ?", arrayOf(id.toString()))
        bump()
    }

    suspend fun emptyTrash() = withContext(Dispatchers.IO) {
        db.execSQL("DELETE FROM note_files WHERE note_id IN (SELECT id FROM notes WHERE deleted IS NOT NULL)")
        db.execSQL("DELETE FROM notes WHERE deleted IS NOT NULL")
        bump()
    }

    private suspend fun update(id: Long, block: ContentValues.() -> Unit) = withContext(Dispatchers.IO) {
        db.update("notes", ContentValues().apply(block), "id = ?", arrayOf(id.toString()))
        bump()
    }

    suspend fun createFolder(name: String): Long = withContext(Dispatchers.IO) {
        val sort = db.rawQuery("SELECT COALESCE(MAX(sort), 0) + 1 FROM folders", null).use {
            if (it.moveToFirst()) it.getInt(0) else 1
        }
        db.insert("folders", null, ContentValues().apply {
            put("name", name)
            put("sort", sort)
            put("created", System.currentTimeMillis())
        }).also { bump() }
    }

    suspend fun renameFolder(id: Long, name: String) = withContext(Dispatchers.IO) {
        db.update("folders", ContentValues().apply { put("name", name) }, "id = ?", arrayOf(id.toString()))
        bump()
    }

    /** 删除文件夹：未锁定的备忘录移到“最近删除”；已锁定的隐私笔记改挂到默认文件夹而不误删 */
    suspend fun deleteFolder(id: Long) = withContext(Dispatchers.IO) {
        if (id == NotesDb.DEFAULT_FOLDER_ID) return@withContext
        db.beginTransaction()
        try {
            db.execSQL(
                "UPDATE notes SET folder_id = ${NotesDb.DEFAULT_FOLDER_ID} WHERE folder_id = ? AND locked != 0 AND deleted IS NULL",
                arrayOf<Any>(id)
            )
            db.execSQL(
                "UPDATE notes SET deleted = ? WHERE folder_id = ? AND locked = 0 AND deleted IS NULL",
                arrayOf<Any>(System.currentTimeMillis(), id)
            )
            db.delete("folders", "id = ?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        bump()
    }

    suspend fun folderNameTaken(name: String, exceptId: Long? = null): Boolean = withContext(Dispatchers.IO) {
        db.rawQuery(
            "SELECT 1 FROM folders WHERE name = ? AND id != ?",
            arrayOf(name, (exceptId ?: -1).toString())
        ).use { it.moveToFirst() }
    }

    /** 启动时清理：超过 30 天的已删除备忘录 */
    suspend fun purgeOldTrash() = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
        db.execSQL(
            "DELETE FROM note_files WHERE note_id IN (SELECT id FROM notes WHERE deleted IS NOT NULL AND deleted < ?)",
            arrayOf<Any>(cutoff)
        )
        db.execSQL("DELETE FROM notes WHERE deleted IS NOT NULL AND deleted < ?", arrayOf<Any>(cutoff))
        bump()
    }

    suspend fun referencedFiles(): Set<String> = withContext(Dispatchers.IO) {
        val out = HashSet<String>()
        db.rawQuery("SELECT file FROM note_files", null).use { while (it.moveToNext()) out += it.getString(0) }
        out
    }

    suspend fun noteCount(): Int = withContext(Dispatchers.IO) {
        db.rawQuery("SELECT COUNT(*) FROM notes", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    fun encode(doc: NoteDoc): ByteArray = DocCodec.encode(doc)
}
