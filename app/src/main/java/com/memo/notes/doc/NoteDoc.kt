package com.memo.notes.doc

/**
 * 备忘录文档模型（与 UI 无关，可序列化）。
 *
 * - text：纯文本，段落以 '\n' 分隔；附件在文本中占一个 [OBJ] 字符
 * - paras：每个段落一条属性，数量 = text 中 '\n' 个数 + 1
 * - runs：字符级样式区间 [start, end)
 * - attachments：附件（图片 / 表格），offset 指向 text 中的 [OBJ] 字符
 */
enum class ParaStyle {
    TITLE, HEADING, SUBHEADING, BODY, MONO;

    val isHeading: Boolean get() = this == TITLE || this == HEADING || this == SUBHEADING
}

enum class ListKind { NONE, BULLET, DASH, NUMBER, CHECK }

data class ParaAttrs(
    val style: ParaStyle = ParaStyle.BODY,
    val list: ListKind = ListKind.NONE,
    val checked: Boolean = false,
    val indent: Int = 0,
    val quote: Boolean = false,
) {
    /** 回车产生的新段落：标题类变正文，清单项变未勾选 */
    fun continuation(): ParaAttrs =
        copy(style = if (style.isHeading) ParaStyle.BODY else style, checked = false)

    val hasDecoration: Boolean get() = list != ListKind.NONE || quote || indent > 0

    companion object {
        val BODY = ParaAttrs()
        val TITLE = ParaAttrs(style = ParaStyle.TITLE)
        const val MAX_INDENT = 8
    }
}

enum class CharKind { BOLD, ITALIC, UNDERLINE, STRIKE, COLOR, HIGHLIGHT }

data class CharRun(val kind: CharKind, val start: Int, val end: Int, val value: Int = 0)

sealed interface Attachment {
    val offset: Int
    fun withOffset(o: Int): Attachment
}

data class ImageAttachment(
    override val offset: Int,
    val file: String,
    val width: Int,
    val height: Int,
) : Attachment {
    override fun withOffset(o: Int) = copy(offset = o)
}

data class TableAttachment(
    override val offset: Int,
    val cells: List<List<String>>,
) : Attachment {
    override fun withOffset(o: Int) = copy(offset = o)
    val rows: Int get() = cells.size
    val cols: Int get() = cells.firstOrNull()?.size ?: 0
}

class NoteDoc(
    val text: String,
    val paras: List<ParaAttrs>,
    val runs: List<CharRun>,
    val attachments: List<Attachment>,
) {
    val isBlank: Boolean
        get() = attachments.isEmpty() && text.none { !it.isWhitespace() && it != OBJ }

    /** 列表页需要的标题、摘要、全文（用于搜索） */
    fun summary(): Summary {
        var title = ""
        val snippet = StringBuilder()
        var hasCheck = false
        var start = 0
        var idx = 0
        while (start <= text.length) {
            val nl = text.indexOf('\n', start).let { if (it < 0) text.length else it }
            val line = text.substring(start, nl).replace(OBJ.toString(), "").trim()
            if (paras.getOrNull(idx)?.list == ListKind.CHECK) hasCheck = true
            if (line.isNotEmpty()) {
                if (title.isEmpty()) title = line.take(120)
                else if (snippet.length < 160) {
                    if (snippet.isNotEmpty()) snippet.append(' ')
                    snippet.append(line.take(160 - snippet.length))
                }
            }
            start = nl + 1
            idx++
        }
        val plain = text.replace(OBJ.toString(), "")
        return Summary(title, snippet.toString(), plain, hasCheck)
    }

    data class Summary(val title: String, val snippet: String, val plain: String, val hasCheck: Boolean)

    companion object {
        const val OBJ = '￼'

        fun empty(first: ParaAttrs = ParaAttrs.TITLE) = NoteDoc("", listOf(first), emptyList(), emptyList())

        /** 段落数与文本对齐（容错：多截少补） */
        fun normalizeParas(text: String, paras: List<ParaAttrs>): List<ParaAttrs> {
            val n = text.count { it == '\n' } + 1
            if (paras.size == n) return paras
            return List(n) { paras.getOrNull(it) ?: ParaAttrs.BODY }
        }
    }
}
