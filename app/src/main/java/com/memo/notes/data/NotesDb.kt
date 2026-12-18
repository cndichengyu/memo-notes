package com.memo.notes.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** 直接使用系统 SQLite（WAL），不引入 ORM / 注解处理器。 */
class NotesDb(context: Context) : SQLiteOpenHelper(context, "notes.db", null, 2) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE folders(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                sort INTEGER NOT NULL DEFAULT 0,
                created INTEGER NOT NULL)"""
        )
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
                locked INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL("CREATE INDEX idx_notes_folder ON notes(folder_id, deleted, locked, pinned, modified)")
        db.execSQL("CREATE INDEX idx_notes_deleted ON notes(deleted)")
        db.execSQL("CREATE INDEX idx_notes_locked ON notes(locked, deleted, pinned, modified)")
        db.execSQL("CREATE TABLE note_files(note_id INTEGER NOT NULL, file TEXT NOT NULL)")
        db.execSQL("CREATE INDEX idx_note_files ON note_files(note_id)")

        val now = System.currentTimeMillis()
        db.insert("folders", null, ContentValues().apply {
            put("id", DEFAULT_FOLDER_ID)
            put("name", "备忘录")
            put("sort", 0)
            put("created", now)
        })
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE notes ADD COLUMN locked INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_locked ON notes(locked, deleted, pinned, modified)")
        }
    }

    companion object {
        const val DEFAULT_FOLDER_ID = 1L
    }
}
