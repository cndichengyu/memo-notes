package com.memo.notes.editor

import androidx.compose.runtime.Immutable
import com.memo.notes.doc.ListKind
import com.memo.notes.doc.ParaStyle

/** 光标/选区处的格式状态，用于格式面板高亮当前项 */
@Immutable
data class FormatState(
    val style: ParaStyle = ParaStyle.BODY,
    val list: ListKind = ListKind.NONE,
    val quote: Boolean = false,
    val indent: Int = 0,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    /** -1 表示无 */
    val color: Int = -1,
    val highlight: Int = -1,
    val hasSelection: Boolean = false,
)
