package com.memo.notes.data

import androidx.compose.runtime.Immutable

@Immutable
data class Folder(val id: Long, val name: String, val count: Int)

@Immutable
data class FoldersState(val folders: List<Folder>, val total: Int, val locked: Int, val trash: Int)

/** 列表里要打开的“文件夹”：全部 / 某个文件夹 / 隐私笔记 / 最近删除 */
@Immutable
sealed interface FolderRef {
    val key: String

    data object All : FolderRef { override val key = "all" }
    data object Locked : FolderRef { override val key = "locked" }
    data object Trash : FolderRef { override val key = "trash" }
    data class Id(val id: Long) : FolderRef { override val key = "f$id" }
}

@Immutable
data class NoteSummary(
    val id: Long,
    val folderId: Long,
    val title: String,
    val snippet: String,
    val created: Long,
    val modified: Long,
    val pinned: Boolean,
    val thumb: String?,
    val deleted: Long?,
    val folderName: String?,
    val locked: Boolean = false,
)

class NoteRecord(
    val id: Long,
    val folderId: Long,
    val body: ByteArray?,
    val created: Long,
    val modified: Long,
    val pinned: Boolean,
    val deleted: Long?,
    val locked: Boolean = false,
)

enum class SortOrder { MODIFIED, CREATED, TITLE }
