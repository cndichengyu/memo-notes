package com.memo.notes.editor

import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import com.memo.notes.doc.Attachment
import com.memo.notes.doc.CharKind
import com.memo.notes.doc.CharRun
import com.memo.notes.doc.ImageAttachment
import com.memo.notes.doc.ListKind
import com.memo.notes.doc.NoteDoc
import com.memo.notes.doc.ParaAttrs
import com.memo.notes.doc.ParaStyle
import com.memo.notes.doc.TableAttachment

/**
 * NoteDoc <-> Editable。
 * 编辑器缓冲区约定：文本末尾永远有一个哨兵 '\n'，因此每个段落（包括最后一个空段落）
 * 都至少有一个字符，段落 span 永远非空 —— 空清单项、空标题行都能正确显示符号和光标高度。
 */
object DocSpannable {

    fun build(doc: NoteDoc, host: AttachmentHost): SpannableStringBuilder {
        val theme = host.theme
        val sb = SpannableStringBuilder(doc.text)
        sb.append('\n')
        val counters = IntArray(ParaAttrs.MAX_INDENT + 1)
        var pStart = 0
        var idx = 0
        var i = TextUtils.indexOf(sb, '\n', 0)
        while (i >= 0) {
            val a = doc.paras.getOrElse(idx) { ParaAttrs.BODY }
            sb.setSpan(ParaSpan(a, Numbering.next(a, counters), theme), pStart, i + 1, PARA_FLAGS)
            pStart = i + 1
            idx++
            i = TextUtils.indexOf(sb, '\n', pStart)
        }
        val len = doc.text.length
        for (r in doc.runs) {
            val s = r.start.coerceIn(0, len)
            val e = r.end.coerceIn(0, len + 1)
            if (e > s) sb.setSpan(newCharSpan(r.kind, r.value, theme), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        for (a in doc.attachments) {
            if (a.offset !in 0 until len || sb[a.offset] != NoteDoc.OBJ) continue
            sb.setSpan(attachmentSpan(a, host), a.offset, a.offset + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    fun attachmentSpan(a: Attachment, host: AttachmentHost): Any = when (a) {
        is ImageAttachment -> ImageAttachmentSpan(a.file, a.width, a.height, host)
        is TableAttachment -> TableAttachmentSpan(a.cells, host)
    }

    /** 从编辑器缓冲区导出（忽略哨兵、链接、查找高亮等临时 span） */
    fun extract(s: Spanned, from: Int = 0, to: Int = -1): NoteDoc {
        val full = s.length
        val endAll = if (to < 0) (if (full > 0 && s[full - 1] == '\n') full - 1 else full) else to
        val text = s.subSequence(from, endAll).toString()

        val paraCount = text.count { it == '\n' } + 1
        val starts = IntArray(paraCount)
        var k = 1
        for (i in text.indices) if (text[i] == '\n') starts[k++] = i + 1
        val paras = Array(paraCount) { ParaAttrs.BODY }
        for (sp in s.getSpans(from, endAll + 1, ParaSpan::class.java)) {
            val st = s.getSpanStart(sp) - from
            if (s.getSpanEnd(sp) - from <= st) continue
            val idx = starts.binarySearch(st)
            if (idx >= 0) paras[idx] = sp.attrs
            else if (st < 0) paras[0] = sp.attrs // 片段从段落中间开始
        }

        val runs = ArrayList<CharRun>()
        for (sp in s.getSpans(from, endAll, RichCharSpan::class.java)) {
            val st = (s.getSpanStart(sp) - from).coerceIn(0, text.length)
            val en = (s.getSpanEnd(sp) - from).coerceIn(0, text.length)
            if (en > st) runs += CharRun(sp.kind, st, en, sp.value)
        }
        runs.sortWith(compareBy({ it.kind.ordinal }, { it.value }, { it.start }))
        val merged = ArrayList<CharRun>(runs.size)
        for (r in runs) {
            val last = merged.lastOrNull()
            if (last != null && last.kind == r.kind && last.value == r.value && r.start <= last.end) {
                merged[merged.lastIndex] = last.copy(end = maxOf(last.end, r.end))
            } else merged += r
        }

        val atts = ArrayList<Attachment>()
        for (sp in s.getSpans(from, endAll, ImageAttachmentSpan::class.java)) {
            val st = s.getSpanStart(sp)
            val en = s.getSpanEnd(sp)
            val off = st - from
            if (en > st && off in text.indices && text[off] == NoteDoc.OBJ) {
                atts += ImageAttachment(off, sp.file, sp.imgWidth, sp.imgHeight)
            }
        }
        for (sp in s.getSpans(from, endAll, TableAttachmentSpan::class.java)) {
            val st = s.getSpanStart(sp)
            val en = s.getSpanEnd(sp)
            val off = st - from
            if (en > st && off in text.indices && text[off] == NoteDoc.OBJ) {
                atts += TableAttachment(off, sp.cells)
            }
        }
        atts.sortBy { it.offset }
        return NoteDoc(text, paras.toList(), merged, atts)
    }

    /** 纯文本导出（分享用）：清单 / 列表转成可读符号 */
    fun toShareText(doc: NoteDoc): String {
        val sb = StringBuilder()
        val lines = doc.text.split('\n')
        val counters = IntArray(ParaAttrs.MAX_INDENT + 1)
        lines.forEachIndexed { i, raw ->
            val a = doc.paras.getOrElse(i) { ParaAttrs.BODY }
            val n = Numbering.next(a, counters)
            val line = raw.replace(NoteDoc.OBJ.toString(), "")
            if (i > 0) sb.append('\n')
            repeat(a.indent) { sb.append("    ") }
            if (a.quote) sb.append("> ")
            when (a.list) {
                ListKind.BULLET -> sb.append("• ")
                ListKind.DASH -> sb.append("- ")
                ListKind.NUMBER -> sb.append(n).append(". ")
                ListKind.CHECK -> sb.append(if (a.checked) "☑︎ " else "☐ ")
                ListKind.NONE -> Unit
            }
            sb.append(line)
        }
        return sb.toString().trim()
    }

    /** 富文本 HTML 导出（供分享给其他支持富文本的应用，或跨应用回传保留排版） */
    fun toShareHtml(doc: NoteDoc): String {
        val fgPalette = arrayOf("#AF52DE", "#FF2D55", "#F08A24", "#00B5AD", "#007AFF")
        val bgPalette = arrayOf("#EED6FA", "#FFD6DF", "#FFE6BF", "#C8F3F0", "#CCE6FF")
        val attByOffset = doc.attachments.associateBy { it.offset }
        val sb = StringBuilder(doc.text.length * 2)
        val lines = doc.text.split('\n')
        var offset = 0
        lines.forEachIndexed { idx, raw ->
            val lineStart = offset
            val lineEnd = offset + raw.length
            offset = lineEnd + 1
            val a = doc.paras.getOrElse(idx) { ParaAttrs.BODY }

            // 独占表格段落直接输出 HTML <table>
            if (raw.length == 1 && raw[0] == NoteDoc.OBJ) {
                val tbl = attByOffset[lineStart] as? TableAttachment
                if (tbl != null) {
                    sb.append("<table>")
                    for (row in tbl.cells) {
                        sb.append("<tr>")
                        for (cell in row) sb.append("<td>").append(escHtml(cell)).append("</td>")
                        sb.append("</tr>")
                    }
                    sb.append("</table>")
                }
                return@forEachIndexed
            }

            val inner = renderInlineHtml(doc.text, lineStart, lineEnd, doc.runs, fgPalette, bgPalette)
            val content = inner.ifEmpty { "<br>" }
            val tag = when (a.style) {
                ParaStyle.TITLE -> "h1"
                ParaStyle.HEADING -> "h2"
                ParaStyle.SUBHEADING -> "h3"
                ParaStyle.MONO -> "pre"
                ParaStyle.BODY -> "p"
            }
            val wrapped = when (a.list) {
                ListKind.BULLET, ListKind.DASH -> "<ul><li>$content</li></ul>"
                ListKind.NUMBER -> "<ol><li>$content</li></ol>"
                ListKind.CHECK -> "<ul><li><input type=\"checkbox\"${if (a.checked) " checked" else ""}> $content</li></ul>"
                ListKind.NONE -> "<$tag>$content</$tag>"
            }
            if (a.quote) sb.append("<blockquote>").append(wrapped).append("</blockquote>")
            else sb.append(wrapped)
        }
        return sb.toString()
    }

    private fun renderInlineHtml(
        text: String,
        lineStart: Int,
        lineEnd: Int,
        runs: List<CharRun>,
        fgPalette: Array<String>,
        bgPalette: Array<String>,
    ): String {
        if (lineEnd <= lineStart) return ""
        val active = runs.filter { it.end > lineStart && it.start < lineEnd }
        if (active.isEmpty()) {
            return escHtml(text.substring(lineStart, lineEnd).replace(NoteDoc.OBJ.toString(), ""))
        }
        val pts = sortedSetOf(lineStart, lineEnd)
        for (r in active) {
            pts += r.start.coerceIn(lineStart, lineEnd)
            pts += r.end.coerceIn(lineStart, lineEnd)
        }
        val arr = pts.toIntArray()
        val sb = StringBuilder()
        for (k in 0 until arr.size - 1) {
            val s = arr[k]
            val e = arr[k + 1]
            if (e <= s) continue
            val chunk = text.substring(s, e).replace(NoteDoc.OBJ.toString(), "")
            if (chunk.isEmpty()) continue
            var seg = escHtml(chunk)
            var bold = false
            var italic = false
            var under = false
            var strike = false
            var fg: Int? = null
            var bg: Int? = null
            for (r in active) {
                if (r.start <= s && r.end >= e) {
                    when (r.kind) {
                        CharKind.BOLD -> bold = true
                        CharKind.ITALIC -> italic = true
                        CharKind.UNDERLINE -> under = true
                        CharKind.STRIKE -> strike = true
                        CharKind.COLOR -> fg = r.value
                        CharKind.HIGHLIGHT -> bg = r.value
                    }
                }
            }
            if (bold) seg = "<b>$seg</b>"
            if (italic) seg = "<i>$seg</i>"
            if (under) seg = "<u>$seg</u>"
            if (strike) seg = "<s>$seg</s>"
            if (fg != null || bg != null) {
                val css = buildString {
                    fg?.let { append("color:").append(fgPalette[it.coerceIn(0, 4)]).append(';') }
                    bg?.let { append("background-color:").append(bgPalette[it.coerceIn(0, 4)]).append(';') }
                }
                seg = "<span style=\"$css\">$seg</span>"
            }
            sb.append(seg)
        }
        return sb.toString()
    }

    private fun escHtml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    fun removeAll(s: Spannable, type: Class<*>) {
        for (sp in s.getSpans(0, s.length, type)) s.removeSpan(sp)
    }
}

/** 有序列表编号：按缩进层级计数，被非编号段落打断 */
object Numbering {
    fun next(a: ParaAttrs, counters: IntArray): Int {
        val lvl = a.indent.coerceIn(0, counters.lastIndex)
        return when (a.list) {
            ListKind.NUMBER -> {
                counters[lvl]++
                for (j in lvl + 1..counters.lastIndex) counters[j] = 0
                counters[lvl]
            }
            else -> {
                for (j in lvl..counters.lastIndex) counters[j] = 0
                0
            }
        }
    }
}
