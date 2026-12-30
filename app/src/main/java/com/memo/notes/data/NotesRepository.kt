package com.memo.notes.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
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
import java.util.UUID

/**
 * 所有数据库读写都在 IO 线程。写入后递增 [version]，各个查询 Flow 自动刷新。
 */
class NotesRepository(context: Context) {
    private val appContext = context.applicationContext
    private val helper = NotesDb(appContext)
    private val db get() = helper.writableDatabase
    private val version = MutableStateFlow(0L)

    /** 本地用户变更回调（供 WebDAV 自动同步防抖触发；远端拉取写回时不触发） */
    @Volatile
    var onLocalMutation: (() -> Unit)? = null

    private fun bump(local: Boolean = true) {
        version.value = version.value + 1
        if (local) onLocalMutation?.invoke()
        com.memo.notes.widget.MemoWidgetUpdater.scheduleRefresh(appContext)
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

    /** 批量单次 SQL 读取多篇备忘录，并保持传入的 ID 顺序（用于多选批量分享） */
    suspend fun loadAll(ids: List<Long>): List<NoteRecord> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val byId = HashMap<Long, NoteRecord>(ids.size)
        for (chunk in ids.chunked(200)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val args = chunk.map { it.toString() }.toTypedArray()
            db.rawQuery(
                "SELECT id, folder_id, body, created, modified, pinned, deleted, locked FROM notes WHERE id IN ($placeholders)",
                args,
            ).use { c ->
                while (c.moveToNext()) {
                    val rec = NoteRecord(
                        id = c.getLong(0),
                        folderId = c.getLong(1),
                        body = c.getBlob(2),
                        created = c.getLong(3),
                        modified = c.getLong(4),
                        pinned = c.getInt(5) != 0,
                        deleted = if (c.isNull(6)) null else c.getLong(6),
                        locked = c.getInt(7) != 0,
                    )
                    byId[rec.id] = rec
                }
            }
        }
        ids.mapNotNull { byId[it] }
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
                put("updated_at", now)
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
                    cv.put("sync_id", UUID.randomUUID().toString())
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
            bump(local = true)
            result
        }

    suspend fun setPinned(id: Long, pinned: Boolean) = update(id) { put("pinned", if (pinned) 1 else 0) }

    suspend fun setPinnedAll(ids: Collection<Long>, pinned: Boolean) = updateBatch(ids) { put("pinned", if (pinned) 1 else 0) }

    suspend fun setLocked(id: Long, locked: Boolean) = update(id) { put("locked", if (locked) 1 else 0) }

    suspend fun setLockedAll(ids: Collection<Long>, locked: Boolean) = updateBatch(ids) { put("locked", if (locked) 1 else 0) }

    /** 关闭隐私笔记保护时，将所有锁定笔记安全解除锁定并归入普通文件夹 */
    suspend fun unlockAllLockedNotes() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val count = db.update(
            "notes",
            ContentValues().apply {
                put("locked", 0)
                put("updated_at", now)
            },
            "locked != 0",
            null,
        )
        if (count > 0) bump(local = true)
    }

    suspend fun move(id: Long, folderId: Long) = update(id) { put("folder_id", folderId) }

    suspend fun moveAll(ids: Collection<Long>, folderId: Long) = updateBatch(ids) { put("folder_id", folderId) }

    suspend fun trash(id: Long) = update(id) { put("deleted", System.currentTimeMillis()) }

    suspend fun trashAll(ids: Collection<Long>) {
        val now = System.currentTimeMillis()
        updateBatch(ids) { put("deleted", now) }
    }

    suspend fun restore(id: Long) = restoreAll(listOf(id))

    /** 单事务批量恢复多篇备忘录，只触发一次数据库刷新，消除多选批量操作掉帧 */
    suspend fun restoreAll(ids: Collection<Long>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        val database = db
        database.beginTransaction()
        try {
            for (id in ids) {
                database.execSQL(
                    """UPDATE notes SET deleted = NULL, updated_at = ?,
                       folder_id = CASE WHEN EXISTS(SELECT 1 FROM folders WHERE id = notes.folder_id) THEN folder_id ELSE ${NotesDb.DEFAULT_FOLDER_ID} END
                       WHERE id = ?""",
                    arrayOf<Any>(now, id)
                )
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        bump(local = true)
    }

    suspend fun deleteForever(id: Long) = deleteForeverAll(listOf(id))

    suspend fun deleteForeverAll(ids: Collection<Long>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        val database = db
        database.beginTransaction()
        try {
            for (id in ids) {
                val arg = arrayOf(id.toString())
                database.rawQuery("SELECT sync_id FROM notes WHERE id = ?", arg).use { c ->
                    if (c.moveToFirst()) recordTombstone(database, "note", c.getString(0), now)
                }
                database.delete("note_files", "note_id = ?", arg)
                database.delete("notes", "id = ?", arg)
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        bump(local = true)
    }

    private suspend fun updateBatch(ids: Collection<Long>, block: ContentValues.() -> Unit) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        val cv = ContentValues().apply {
            block()
            put("updated_at", System.currentTimeMillis())
        }
        val database = db
        database.beginTransaction()
        try {
            for (chunk in ids.toList().chunked(200)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                database.update("notes", cv, "id IN ($placeholders)", args)
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        bump(local = true)
    }

    suspend fun emptyTrash() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.rawQuery("SELECT sync_id FROM notes WHERE deleted IS NOT NULL", null).use { c ->
                while (c.moveToNext()) recordTombstone(db, "note", c.getString(0), now)
            }
            db.execSQL("DELETE FROM note_files WHERE note_id IN (SELECT id FROM notes WHERE deleted IS NOT NULL)")
            db.execSQL("DELETE FROM notes WHERE deleted IS NOT NULL")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        bump(local = true)
    }

    private suspend fun update(id: Long, block: ContentValues.() -> Unit) = withContext(Dispatchers.IO) {
        val cv = ContentValues().apply {
            block()
            put("updated_at", System.currentTimeMillis())
        }
        db.update("notes", cv, "id = ?", arrayOf(id.toString()))
        bump(local = true)
    }

    suspend fun createFolder(name: String): Long = withContext(Dispatchers.IO) {
        val sort = db.rawQuery("SELECT COALESCE(MAX(sort), 0) + 1 FROM folders", null).use {
            if (it.moveToFirst()) it.getInt(0) else 1
        }
        val now = System.currentTimeMillis()
        db.insert("folders", null, ContentValues().apply {
            put("name", name)
            put("sort", sort)
            put("created", now)
            put("sync_id", UUID.randomUUID().toString())
            put("updated_at", now)
        }).also { bump(local = true) }
    }

    suspend fun renameFolder(id: Long, name: String) = withContext(Dispatchers.IO) {
        db.update("folders", ContentValues().apply {
            put("name", name)
            put("updated_at", System.currentTimeMillis())
        }, "id = ?", arrayOf(id.toString()))
        bump(local = true)
    }

    /** 删除文件夹：未锁定的备忘录移到“最近删除”；已锁定的隐私笔记改挂到默认文件夹而不误删 */
    suspend fun deleteFolder(id: Long) = withContext(Dispatchers.IO) {
        if (id == NotesDb.DEFAULT_FOLDER_ID) return@withContext
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.rawQuery("SELECT sync_id FROM folders WHERE id = ?", arrayOf(id.toString())).use { c ->
                if (c.moveToFirst()) recordTombstone(db, "folder", c.getString(0), now)
            }
            db.execSQL(
                "UPDATE notes SET folder_id = ${NotesDb.DEFAULT_FOLDER_ID}, updated_at = ? WHERE folder_id = ? AND locked != 0 AND deleted IS NULL",
                arrayOf<Any>(now, id)
            )
            db.execSQL(
                "UPDATE notes SET deleted = ?, updated_at = ? WHERE folder_id = ? AND locked = 0 AND deleted IS NULL",
                arrayOf<Any>(now, now, id)
            )
            db.delete("folders", "id = ?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        bump(local = true)
    }

    suspend fun folderNameTaken(name: String, exceptId: Long? = null): Boolean = withContext(Dispatchers.IO) {
        db.rawQuery(
            "SELECT 1 FROM folders WHERE name = ? AND id != ?",
            arrayOf(name, (exceptId ?: -1).toString())
        ).use { it.moveToFirst() }
    }

    /** 启动时清理：超过 30 天的已删除备忘录，以及超过 90 天的同步墓碑 */
    suspend fun purgeOldTrash() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cutoff = now - 30L * 24 * 3600 * 1000
        val tombstoneCutoff = now - 90L * 24 * 3600 * 1000
        var removedAny = false
        db.beginTransaction()
        try {
            db.rawQuery("SELECT sync_id FROM notes WHERE deleted IS NOT NULL AND deleted < ?", arrayOf(cutoff.toString())).use { c ->
                while (c.moveToNext()) {
                    recordTombstone(db, "note", c.getString(0), now)
                    removedAny = true
                }
            }
            db.execSQL(
                "DELETE FROM note_files WHERE note_id IN (SELECT id FROM notes WHERE deleted IS NOT NULL AND deleted < ?)",
                arrayOf<Any>(cutoff)
            )
            db.execSQL("DELETE FROM notes WHERE deleted IS NOT NULL AND deleted < ?", arrayOf<Any>(cutoff))
            db.execSQL("DELETE FROM sync_tombstones WHERE deleted_at < ?", arrayOf<Any>(tombstoneCutoff))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (removedAny) bump(local = false)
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

    // ---------------------------------------------------------------- 桌面小组件专用安全只读查询（严格过滤隐私与回收站）

    data class WidgetFolderHeader(val resolvedFolderId: Long, val name: String, val count: Int)

    data class WidgetSingleNote(
        val id: Long,
        val folderId: Long,
        val title: String,
        val body: ByteArray?,
        val modified: Long,
        val pinned: Boolean,
        val folderName: String?,
    )

    fun queryWidgetFolders(): List<Folder> = queryFolders().folders

    fun queryWidgetFolderHeader(folderId: Long): WidgetFolderHeader {
        val st = queryFolders()
        if (folderId <= 0L) {
            return WidgetFolderHeader(-1L, "全部备忘录", st.total)
        }
        val match = st.folders.firstOrNull { it.id == folderId }
        return if (match != null) {
            WidgetFolderHeader(match.id, match.name, match.count)
        } else {
            WidgetFolderHeader(-1L, "全部备忘录", st.total)
        }
    }

    fun queryWidgetNotes(folderId: Long, limit: Int = 25): List<NoteSummary> {
        val where = if (folderId > 0L) {
            "n.deleted IS NULL AND n.locked = 0 AND n.folder_id = ?"
        } else {
            "n.deleted IS NULL AND n.locked = 0"
        }
        val args = if (folderId > 0L) arrayOf(folderId.toString()) else null
        val sql = """SELECT n.id, n.folder_id, n.title, n.snippet, n.created, n.modified, n.pinned, n.thumb, n.deleted, f.name, n.locked
            FROM notes n LEFT JOIN folders f ON f.id = n.folder_id
            WHERE $where ORDER BY n.pinned DESC, n.modified DESC LIMIT $limit"""
        val out = ArrayList<NoteSummary>()
        db.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out += c.toSummary()
        }
        return out
    }

    fun queryWidgetSingleNote(noteId: Long): WidgetSingleNote? {
        val sql: String
        val args: Array<String>?
        if (noteId > 0L) {
            sql = """SELECT n.id, n.folder_id, n.title, n.body, n.modified, n.pinned, f.name
                FROM notes n LEFT JOIN folders f ON f.id = n.folder_id
                WHERE n.id = ? AND n.deleted IS NULL AND n.locked = 0 LIMIT 1"""
            args = arrayOf(noteId.toString())
        } else {
            sql = """SELECT n.id, n.folder_id, n.title, n.body, n.modified, n.pinned, f.name
                FROM notes n LEFT JOIN folders f ON f.id = n.folder_id
                WHERE n.deleted IS NULL AND n.locked = 0
                ORDER BY n.pinned DESC, n.modified DESC LIMIT 1"""
            args = null
        }
        return db.rawQuery(sql, args).use { c ->
            if (!c.moveToFirst()) null
            else WidgetSingleNote(
                id = c.getLong(0),
                folderId = c.getLong(1),
                title = c.getString(2),
                body = c.getBlob(3),
                modified = c.getLong(4),
                pinned = c.getInt(5) != 0,
                folderName = c.getStringOrNull(6),
            )
        }
    }

    // ---------------------------------------------------------------- WebDAV 同步专用读写

    data class SyncFolderRow(
        val localId: Long,
        val syncId: String,
        val name: String,
        val sort: Int,
        val created: Long,
        val updatedAt: Long,
    )

    data class SyncNoteRow(
        val localId: Long,
        val syncId: String,
        val folderSyncId: String,
        val body: ByteArray,
        val created: Long,
        val modified: Long,
        val updatedAt: Long,
        val pinned: Boolean,
        val deleted: Long?,
        val locked: Boolean,
        val files: List<String>,
    )

    data class SyncTombstoneRow(
        val kind: String,
        val syncId: String,
        val deletedAt: Long,
    )

    data class SyncLocalSnapshot(
        val folders: List<SyncFolderRow>,
        val notes: List<SyncNoteRow>,
        val tombstones: List<SyncTombstoneRow>,
    )

    data class RemoteFolderUpsert(
        val syncId: String,
        val name: String,
        val sort: Int,
        val created: Long,
        val updatedAt: Long,
    )

    data class RemoteNoteUpsert(
        val syncId: String,
        val folderSyncId: String,
        val body: ByteArray,
        val created: Long,
        val modified: Long,
        val updatedAt: Long,
        val pinned: Boolean,
        val deleted: Long?,
        val locked: Boolean,
    )

    /** 读取本地完整同步快照（在单次事务中保持文件夹、笔记、附件与墓碑一致性） */
    suspend fun snapshotForSync(): SyncLocalSnapshot = withContext(Dispatchers.IO) {
        val database = db
        val folders = ArrayList<SyncFolderRow>()
        val folderSyncById = HashMap<Long, String>()
        val filesByNoteId = HashMap<Long, MutableList<String>>()
        val notes = ArrayList<SyncNoteRow>()
        val tombstones = ArrayList<SyncTombstoneRow>()

        database.beginTransactionNonExclusive()
        try {
            database.rawQuery("SELECT id, sync_id, name, sort, created, updated_at FROM folders", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val sid = c.getString(1) ?: if (id == NotesDb.DEFAULT_FOLDER_ID) NotesDb.DEFAULT_FOLDER_SYNC_ID else UUID.randomUUID().toString()
                    folderSyncById[id] = sid
                    folders += SyncFolderRow(id, sid, c.getString(2), c.getInt(3), c.getLong(4), c.getLong(5))
                }
            }
            database.rawQuery("SELECT note_id, file FROM note_files", null).use { c ->
                while (c.moveToNext()) {
                    filesByNoteId.getOrPut(c.getLong(0)) { ArrayList() } += c.getString(1)
                }
            }
            database.rawQuery(
                "SELECT id, sync_id, folder_id, body, created, modified, updated_at, pinned, deleted, locked FROM notes",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val sid = c.getString(1) ?: UUID.randomUUID().toString()
                    val fSid = folderSyncById[c.getLong(2)] ?: NotesDb.DEFAULT_FOLDER_SYNC_ID
                    val body = c.getBlob(3) ?: ByteArray(0)
                    val created = c.getLong(4)
                    val modified = c.getLong(5)
                    val updatedAt = c.getLong(6).let { if (it > 0L) it else modified }
                    notes += SyncNoteRow(
                        localId = id,
                        syncId = sid,
                        folderSyncId = fSid,
                        body = body,
                        created = created,
                        modified = modified,
                        updatedAt = updatedAt,
                        pinned = c.getInt(7) != 0,
                        deleted = if (c.isNull(8)) null else c.getLong(8),
                        locked = c.getInt(9) != 0,
                        files = filesByNoteId[id].orEmpty(),
                    )
                }
            }
            database.rawQuery("SELECT kind, sync_id, deleted_at FROM sync_tombstones", null).use { c ->
                while (c.moveToNext()) {
                    tombstones += SyncTombstoneRow(c.getString(0), c.getString(1), c.getLong(2))
                }
            }
        } finally {
            database.endTransaction()
        }
        SyncLocalSnapshot(folders, notes, tombstones)
    }

    /** 将 WebDAV 双向合并结果原子写入本地数据库（不触发自动同步回环） */
    suspend fun applySyncChanges(
        folderSyncRemaps: Map<String, String>,
        folderUpserts: List<RemoteFolderUpsert>,
        folderDeletes: Set<String>,
        noteUpserts: List<RemoteNoteUpsert>,
        noteDeletes: Set<String>,
        tombstoneUpserts: List<SyncTombstoneRow>,
    ) = withContext(Dispatchers.IO) {
        val database = db
        val now = System.currentTimeMillis()
        val tombstoneCutoff = now - 90L * 24 * 3600 * 1000
        var changed = false

        database.beginTransaction()
        try {
            // 1. 同名文件夹首次合并时的 sync_id 对齐
            for ((oldSid, newSid) in folderSyncRemaps) {
                if (oldSid == newSid || oldSid == NotesDb.DEFAULT_FOLDER_SYNC_ID) continue
                val exists = database.rawQuery("SELECT 1 FROM folders WHERE sync_id = ?", arrayOf(newSid)).use { it.moveToFirst() }
                if (!exists) {
                    val rows = database.update("folders", ContentValues().apply { put("sync_id", newSid) }, "sync_id = ?", arrayOf(oldSid))
                    if (rows > 0) changed = true
                }
            }

            // 2. 文件夹新增 / 更新
            for (f in folderUpserts) {
                val existingId = database.rawQuery("SELECT id FROM folders WHERE sync_id = ?", arrayOf(f.syncId)).use {
                    if (it.moveToFirst()) it.getLong(0) else null
                }
                if (existingId != null) {
                    database.update("folders", ContentValues().apply {
                        put("name", f.name)
                        put("sort", f.sort)
                        put("updated_at", f.updatedAt)
                    }, "id = ?", arrayOf(existingId.toString()))
                } else if (f.syncId == NotesDb.DEFAULT_FOLDER_SYNC_ID) {
                    database.update("folders", ContentValues().apply {
                        put("name", f.name)
                        put("sort", f.sort)
                        put("updated_at", f.updatedAt)
                    }, "id = ?", arrayOf(NotesDb.DEFAULT_FOLDER_ID.toString()))
                } else {
                    database.insert("folders", null, ContentValues().apply {
                        put("name", f.name)
                        put("sort", f.sort)
                        put("created", f.created)
                        put("sync_id", f.syncId)
                        put("updated_at", f.updatedAt)
                    })
                }
                changed = true
            }

            // 建立 sync_id -> localId 映射供笔记归属使用
            val folderIdBySync = HashMap<String, Long>()
            database.rawQuery("SELECT id, sync_id FROM folders", null).use { c ->
                while (c.moveToNext()) {
                    val sid = c.getString(1)
                    if (sid != null) folderIdBySync[sid] = c.getLong(0)
                }
            }

            // 3. 删除墓碑标记的文件夹（确保不会误删默认文件夹与隐私笔记）
            for (sid in folderDeletes) {
                if (sid == NotesDb.DEFAULT_FOLDER_SYNC_ID) continue
                val localId = folderIdBySync[sid] ?: continue
                if (localId == NotesDb.DEFAULT_FOLDER_ID) continue
                database.execSQL(
                    "UPDATE notes SET folder_id = ${NotesDb.DEFAULT_FOLDER_ID} WHERE folder_id = ?",
                    arrayOf<Any>(localId)
                )
                database.delete("folders", "id = ?", arrayOf(localId.toString()))
                folderIdBySync.remove(sid)
                changed = true
            }

            // 4. 笔记新增 / 更新（同时重建标题/摘要/纯文本检索索引与附件表）
            for (n in noteUpserts) {
                val doc = DocCodec.decode(n.body)
                val sum = doc.summary()
                val images = doc.attachments.filterIsInstance<ImageAttachment>()
                val folderId = folderIdBySync[n.folderSyncId] ?: NotesDb.DEFAULT_FOLDER_ID
                val cv = ContentValues().apply {
                    put("folder_id", folderId)
                    put("title", sum.title)
                    put("snippet", sum.snippet)
                    put("plain", sum.plain)
                    put("body", n.body)
                    put("created", n.created)
                    put("modified", n.modified)
                    put("updated_at", n.updatedAt)
                    put("pinned", if (n.pinned) 1 else 0)
                    if (n.deleted != null) put("deleted", n.deleted) else putNull("deleted")
                    put("thumb", images.firstOrNull()?.file)
                    put("has_check", if (sum.hasCheck) 1 else 0)
                    put("locked", if (n.locked) 1 else 0)
                    put("sync_id", n.syncId)
                }
                val existingId = database.rawQuery("SELECT id FROM notes WHERE sync_id = ?", arrayOf(n.syncId)).use {
                    if (it.moveToFirst()) it.getLong(0) else null
                }
                val noteId = if (existingId != null) {
                    database.update("notes", cv, "id = ?", arrayOf(existingId.toString()))
                    existingId
                } else {
                    database.insert("notes", null, cv)
                }
                database.delete("note_files", "note_id = ?", arrayOf(noteId.toString()))
                for (img in images) {
                    database.insert("note_files", null, ContentValues().apply {
                        put("note_id", noteId)
                        put("file", img.file)
                    })
                }
                changed = true
            }

            // 5. 永久删除墓碑标记的笔记
            for (sid in noteDeletes) {
                val existingId = database.rawQuery("SELECT id FROM notes WHERE sync_id = ?", arrayOf(sid)).use {
                    if (it.moveToFirst()) it.getLong(0) else null
                } ?: continue
                database.delete("note_files", "note_id = ?", arrayOf(existingId.toString()))
                database.delete("notes", "id = ?", arrayOf(existingId.toString()))
                changed = true
            }

            // 6. 合并墓碑记录并清理过期墓碑
            for (t in tombstoneUpserts) {
                if (t.deletedAt >= tombstoneCutoff) {
                    recordTombstone(database, t.kind, t.syncId, t.deletedAt)
                }
            }
            database.execSQL("DELETE FROM sync_tombstones WHERE deleted_at < ?", arrayOf<Any>(tombstoneCutoff))

            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        if (changed) bump(local = false)
    }

    /**
     * 从本地备份 / 导入 / 云端快照还原数据（单事务原子写入）：
     * - [replaceAll] = false（合并模式）：按 `syncId` 或同名文件夹安全合并，保留本机已有其他笔记；
     * - [replaceAll] = true（覆盖模式）：清空非默认文件夹与未锁定笔记（若 [includeLocked] 则连同隐私笔记一并替换）后完整还原。
     * 返回实际写入的 (文件夹数, 备忘录数)。
     */
    suspend fun restoreFromBackup(
        folders: List<RemoteFolderUpsert>,
        notes: List<RemoteNoteUpsert>,
        replaceAll: Boolean,
        includeLocked: Boolean,
        triggerSync: Boolean = true,
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val database = db
        var writtenFolders = 0
        var writtenNotes = 0

        database.beginTransaction()
        try {
            if (replaceAll) {
                if (includeLocked) {
                    database.delete("note_files", null, null)
                    database.delete("notes", null, null)
                } else {
                    database.execSQL("DELETE FROM note_files WHERE note_id IN (SELECT id FROM notes WHERE locked = 0)")
                    database.delete("notes", "locked = 0", null)
                }
                database.execSQL(
                    "UPDATE notes SET folder_id = ${NotesDb.DEFAULT_FOLDER_ID} WHERE folder_id != ${NotesDb.DEFAULT_FOLDER_ID}"
                )
                database.delete("folders", "id != ?", arrayOf(NotesDb.DEFAULT_FOLDER_ID.toString()))
                database.delete("sync_tombstones", null, null)
            }

            // 建立现有文件夹映射（sync_id 与 name 双索引，避免重复创建同名文件夹）
            val folderIdBySync = HashMap<String, Long>()
            val folderIdByName = HashMap<String, Long>()
            database.rawQuery("SELECT id, sync_id, name FROM folders", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val sid = c.getString(1)
                    val name = c.getString(2)
                    if (!sid.isNullOrBlank()) folderIdBySync[sid] = id
                    if (!name.isNullOrBlank()) folderIdByName[name] = id
                }
            }
            folderIdBySync.putIfAbsent(NotesDb.DEFAULT_FOLDER_SYNC_ID, NotesDb.DEFAULT_FOLDER_ID)

            // 1. 写入 / 合并文件夹
            val backupSyncToLocalId = HashMap<String, Long>()
            backupSyncToLocalId[NotesDb.DEFAULT_FOLDER_SYNC_ID] = NotesDb.DEFAULT_FOLDER_ID

            for (f in folders) {
                if (f.syncId == NotesDb.DEFAULT_FOLDER_SYNC_ID) {
                    backupSyncToLocalId[f.syncId] = NotesDb.DEFAULT_FOLDER_ID
                    continue
                }
                val cleanName = f.name.trim().ifEmpty { "导入的文件夹" }
                val existingBySync = folderIdBySync[f.syncId]
                val existingByName = folderIdByName[cleanName]
                val localId = when {
                    existingBySync != null -> {
                        database.update("folders", ContentValues().apply {
                            put("name", cleanName)
                            put("sort", f.sort)
                            put("updated_at", f.updatedAt)
                        }, "id = ?", arrayOf(existingBySync.toString()))
                        existingBySync
                    }
                    existingByName != null -> existingByName
                    else -> {
                        val newId = database.insert("folders", null, ContentValues().apply {
                            put("name", cleanName)
                            put("sort", f.sort)
                            put("created", f.created)
                            put("sync_id", f.syncId)
                            put("updated_at", f.updatedAt)
                        })
                        folderIdBySync[f.syncId] = newId
                        folderIdByName[cleanName] = newId
                        writtenFolders++
                        newId
                    }
                }
                backupSyncToLocalId[f.syncId] = localId
            }

            // 2. 写入 / 合并备忘录
            for (n in notes) {
                if (n.locked && !includeLocked) continue
                val doc = DocCodec.decode(n.body)
                val sum = doc.summary()
                val images = doc.attachments.filterIsInstance<ImageAttachment>()
                val folderId = backupSyncToLocalId[n.folderSyncId]
                    ?: folderIdBySync[n.folderSyncId]
                    ?: NotesDb.DEFAULT_FOLDER_ID
                val cv = ContentValues().apply {
                    put("folder_id", folderId)
                    put("title", sum.title)
                    put("snippet", sum.snippet)
                    put("plain", sum.plain)
                    put("body", n.body)
                    put("created", n.created)
                    put("modified", n.modified)
                    put("updated_at", n.updatedAt)
                    put("pinned", if (n.pinned) 1 else 0)
                    if (n.deleted != null) put("deleted", n.deleted) else putNull("deleted")
                    put("thumb", images.firstOrNull()?.file)
                    put("has_check", if (sum.hasCheck) 1 else 0)
                    put("locked", if (n.locked) 1 else 0)
                    put("sync_id", n.syncId)
                }
                val existingId = database.rawQuery("SELECT id FROM notes WHERE sync_id = ?", arrayOf(n.syncId)).use {
                    if (it.moveToFirst()) it.getLong(0) else null
                }
                val noteId = if (existingId != null) {
                    database.update("notes", cv, "id = ?", arrayOf(existingId.toString()))
                    existingId
                } else {
                    database.insert("notes", null, cv)
                }
                database.delete("note_files", "note_id = ?", arrayOf(noteId.toString()))
                for (img in images) {
                    database.insert("note_files", null, ContentValues().apply {
                        put("note_id", noteId)
                        put("file", img.file)
                    })
                }
                // 还原的笔记清除旧删除墓碑，防止后续同步把刚恢复的笔记再次删掉
                database.delete("sync_tombstones", "kind = ? AND sync_id = ?", arrayOf("note", n.syncId))
                writtenNotes++
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        if (writtenFolders > 0 || writtenNotes > 0 || replaceAll) {
            bump(local = triggerSync)
        }
        writtenFolders to writtenNotes
    }

    /** 清空本地删除墓碑（用于从 WebDAV 云端强制还原时，避免旧墓碑拦截远端数据） */
    suspend fun clearSyncTombstones() = withContext(Dispatchers.IO) {
        db.delete("sync_tombstones", null, null)
    }

    /** 按文件夹名查找或创建文件夹（供导入 MD/TXT/第三方 JSON 时归类使用） */
    suspend fun findOrCreateFolderByName(name: String): Long = withContext(Dispatchers.IO) {
        val clean = name.trim()
        if (clean.isEmpty() || clean == "备忘录" || clean == "默认") return@withContext NotesDb.DEFAULT_FOLDER_ID
        val existing = db.rawQuery("SELECT id FROM folders WHERE name = ? LIMIT 1", arrayOf(clean)).use {
            if (it.moveToFirst()) it.getLong(0) else null
        }
        if (existing != null) return@withContext existing
        createFolder(clean)
    }

    private fun recordTombstone(database: SQLiteDatabase, kind: String, syncId: String?, deletedAt: Long) {
        if (syncId.isNullOrBlank()) return
        database.insertWithOnConflict(
            "sync_tombstones",
            null,
            ContentValues().apply {
                put("kind", kind)
                put("sync_id", syncId)
                put("deleted_at", deletedAt)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }
}
