package com.memo.notes.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

/** 直接使用系统 SQLite（WAL），不引入 ORM / 注解处理器。 */
class NotesDb(context: Context) : SQLiteOpenHelper(context, "notes.db", null, 3) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
        // WAL 模式下放宽同步刷盘级别并开启内存页缓存与内存映射，大幅提升多线程并发读取速度
        try {
            db.rawQuery("PRAGMA synchronous = NORMAL", null).use {}
            db.rawQuery("PRAGMA temp_store = MEMORY", null).use {}
            db.rawQuery("PRAGMA cache_size = -8000", null).use {}
            db.rawQuery("PRAGMA mmap_size = 33554432", null).use {}
        } catch (_: Throwable) {
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE folders(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                sort INTEGER NOT NULL DEFAULT 0,
                created INTEGER NOT NULL,
                sync_id TEXT NOT NULL,
                updated_at INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL("CREATE UNIQUE INDEX idx_folders_sync_id ON folders(sync_id)")
        db.execSQL(
            """CREATE TABLE notes(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                folder_id INTEGER NOT NULL,
                title TEXT NOT NULL DEFAULT '',
                snippet TEXT NOT NULL DEFAULT '',
                plain TEXT NOT NULL DEFAULT '',
                body BLOB,
                created INTEGER NOT NULL,
                modified INTEGER NOT NULL,
                pinned INTEGER NOT NULL DEFAULT 0,
                deleted INTEGER,
                thumb TEXT,
                has_check INTEGER NOT NULL DEFAULT 0,
                locked INTEGER NOT NULL DEFAULT 0,
                sync_id TEXT NOT NULL,
                updated_at INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL("CREATE INDEX idx_notes_folder ON notes(folder_id, deleted, locked, pinned, modified)")
        db.execSQL("CREATE INDEX idx_notes_deleted ON notes(deleted)")
        db.execSQL("CREATE INDEX idx_notes_locked ON notes(locked, deleted, pinned, modified)")
        db.execSQL("CREATE UNIQUE INDEX idx_notes_sync_id ON notes(sync_id)")
        db.execSQL("CREATE TABLE note_files(note_id INTEGER NOT NULL, file TEXT NOT NULL)")
        db.execSQL("CREATE INDEX idx_note_files ON note_files(note_id)")
        db.execSQL(
            """CREATE TABLE sync_tombstones(
                kind TEXT NOT NULL,
                sync_id TEXT NOT NULL,
                deleted_at INTEGER NOT NULL,
                PRIMARY KEY(kind, sync_id))"""
        )

        val now = System.currentTimeMillis()
        db.insert("folders", null, ContentValues().apply {
            put("id", DEFAULT_FOLDER_ID)
            put("name", "备忘录")
            put("sort", 0)
            put("created", now)
            put("sync_id", DEFAULT_FOLDER_SYNC_ID)
            put("updated_at", now)
        })
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE notes ADD COLUMN locked INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_locked ON notes(locked, deleted, pinned, modified)")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE folders ADD COLUMN sync_id TEXT")
            db.execSQL("ALTER TABLE folders ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE notes ADD COLUMN sync_id TEXT")
            db.execSQL("ALTER TABLE notes ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0")

            db.rawQuery("SELECT id, created FROM folders", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val created = c.getLong(1)
                    val sid = if (id == DEFAULT_FOLDER_ID) DEFAULT_FOLDER_SYNC_ID else UUID.randomUUID().toString()
                    db.update("folders", ContentValues().apply {
                        put("sync_id", sid)
                        put("updated_at", created)
                    }, "id = ?", arrayOf(id.toString()))
                }
            }
            db.rawQuery("SELECT id, modified, deleted FROM notes", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val mod = c.getLong(1)
                    val del = if (c.isNull(2)) 0L else c.getLong(2)
                    db.update("notes", ContentValues().apply {
                        put("sync_id", UUID.randomUUID().toString())
                        put("updated_at", maxOf(mod, del))
                    }, "id = ?", arrayOf(id.toString()))
                }
            }

            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_folders_sync_id ON folders(sync_id)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_notes_sync_id ON notes(sync_id)")
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS sync_tombstones(
                    kind TEXT NOT NULL,
                    sync_id TEXT NOT NULL,
                    deleted_at INTEGER NOT NULL,
                    PRIMARY KEY(kind, sync_id))"""
            )
        }
    }

    companion object {
        const val DEFAULT_FOLDER_ID = 1L
        const val DEFAULT_FOLDER_SYNC_ID = "default"
    }
}
