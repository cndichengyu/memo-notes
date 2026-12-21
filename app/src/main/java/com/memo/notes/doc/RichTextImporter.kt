package com.memo.notes.doc

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.text.Html
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.BulletSpan
import android.text.style.ForegroundColorSpan
import android.text.style.QuoteSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import android.text.style.UnderlineSpan
import com.memo.notes.data.AttachmentStore
import kotlin.math.abs

/**
 * 富文本与系统分享导入引擎：
 * - 支持 Android [Intent.ACTION_SEND] / [Intent.ACTION_SEND_MULTIPLE] 分享接收；
 * - 支持解析 HTML 富文本（标题、加粗、斜体、下划线、删除线、五色文字与高亮、无序/有序/勾选清单、引用、代码块、表格与链接）；
 * - 支持解析 Android [Spanned] 与常见 Markdown 语法；
 * - 支持导入单张或多张分享图片并自动压缩、生成缩略图后以原生 [ImageAttachment] 嵌入正文。
 */
object RichTextImporter {
    private const val MAX_TEXT_STREAM_BYTES = 2 * 1024 * 1024 // 2 MB 安全上限
    private const val MAX_SHARED_IMAGES = 24
    private const val MAX_TABLE_ROWS = 30
    private const val MAX_TABLE_COLS = 12

    // 段落标记前缀（使用私有区 Unicode 字符，绝不与正文冲突）
    private const val MARK_PREFIX = "\uE000"
    private const val MARK_SUFFIX = "\uE001"

    // 与 EditorTheme 一致的五色色相参考值（紫、粉红、橙、绿青、蓝）
    private val PALETTE_RGB = intArrayOf(
        0xAF52DE, // 0 紫
        0xFF2D55, // 1 粉红
        0xF08A24, // 2 橙
        0x00B5AD, // 3 绿青
        0x007AFF, // 4 蓝
    )

    fun isShareIntent(intent: Intent?): Boolean {
        val act = intent?.action ?: return false
        return act == Intent.ACTION_SEND || act == Intent.ACTION_SEND_MULTIPLE
    }

    /** 从系统分享 Intent 构建完整富文本 [NoteDoc]（应在 IO 线程调用） */
    suspend fun fromShareIntent(context: Context, intent: Intent, attachments: AttachmentStore): NoteDoc? {
        if (!isShareIntent(intent)) return null

        val subject = (intent.getStringExtra(Intent.EXTRA_SUBJECT)
            ?: intent.getStringExtra(Intent.EXTRA_TITLE))
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        var htmlText = intent.getStringExtra(Intent.EXTRA_HTML_TEXT)?.takeIf { it.isNotBlank() }
        val rawExtraText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
        var plainText = rawExtraText?.toString()?.takeIf { it.isNotBlank() }
        val spannedExtra = rawExtraText as? Spanned

        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                val item = clip.getItemAt(i) ?: continue
                if (htmlText == null && !item.htmlText.isNullOrBlank()) {
                    htmlText = item.htmlText
                }
                if (plainText == null && !item.text.isNullOrBlank()) {
                    plainText = item.text.toString()
                }
            }
        }

        // 收集所有共享的 URI（支持 EXTRA_STREAM 与 ClipData 去重）
        val uris = LinkedHashSet<Uri>()
        if (intent.action == Intent.ACTION_SEND) {
            getParcelableUri(intent, Intent.EXTRA_STREAM)?.let { uris += it }
        } else if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            getParcelableUriList(intent, Intent.EXTRA_STREAM).forEach { uris += it }
        }
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { uris += it }
            }
        }

        val mime = intent.type.orEmpty().lowercase()
        val imageUris = ArrayList<Uri>()
        for (uri in uris) {
            val resolvedMime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty().lowercase()
            val pathLower = uri.toString().lowercase()
            val isImage = resolvedMime.startsWith("image/") ||
                (resolvedMime.isEmpty() && mime.startsWith("image/")) ||
                pathLower.endsWith(".png") || pathLower.endsWith(".jpg") || pathLower.endsWith(".jpeg") ||
                pathLower.endsWith(".webp") || pathLower.endsWith(".gif") || pathLower.endsWith(".heic") ||
                pathLower.endsWith(".bmp")
            if (isImage) {
                if (imageUris.size < MAX_SHARED_IMAGES) imageUris += uri
                continue
            }
            val isHtmlFile = resolvedMime == "text/html" ||
                pathLower.endsWith(".html") || pathLower.endsWith(".htm")
            val isTextFile = resolvedMime.startsWith("text/") ||
                pathLower.endsWith(".txt") || pathLower.endsWith(".md") || pathLower.endsWith(".markdown")
            if (isHtmlFile && htmlText == null) {
                readStreamText(context, uri)?.takeIf { it.isNotBlank() }?.let { htmlText = it }
            } else if (isTextFile && plainText == null) {
                readStreamText(context, uri)?.takeIf { it.isNotBlank() }?.let { plainText = it }
            }
        }

        // 1. 解析主体文本（优先级：HTML > Spanned > Markdown/纯文本）
        val htmlSnapshot = htmlText
        val plainSnapshot = plainText
        var doc: NoteDoc? = when {
            !htmlSnapshot.isNullOrBlank() -> fromHtml(htmlSnapshot)
            spannedExtra != null && hasUsefulSpans(spannedExtra) -> fromSpanned(spannedExtra)
            !plainSnapshot.isNullOrBlank() -> fromPlainOrMarkdown(plainSnapshot)
            else -> null
        }

        // 2. 若带有主题/标题且正文首行不含该标题，则作为标题段置顶
        if (subject != null) {
            doc = if (doc == null || doc.isBlank) {
                NoteDoc(subject, listOf(ParaAttrs.TITLE), emptyList(), emptyList())
            } else {
                val firstLine = doc.text.substringBefore('\n').trim()
                if (firstLine.equals(subject, ignoreCase = true) || firstLine.contains(subject, ignoreCase = true)) {
                    doc
                } else {
                    prependTitle(doc, subject)
                }
            }
        }

        // 3. 导入分享的图片附件并嵌入文末
        if (imageUris.isNotEmpty()) {
            val imported = ArrayList<AttachmentStore.Imported>(imageUris.size)
            for (uri in imageUris) {
                attachments.importImage(uri)?.let { imported += it }
            }
            if (imported.isNotEmpty()) {
                doc = appendImages(doc, imported)
            }
        }

        return doc?.takeIf { !it.isBlank }
    }

    /** 解析外部 HTML 富文本为 [NoteDoc]（供系统分享与外部剪贴板粘贴共用） */
    fun fromHtml(rawHtml: String): NoteDoc {
        val cleaned = rawHtml
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(Regex("(?is)<(script|style|head|meta|link)[^>]*>.*?</\\1>"), "")
            .replace(Regex("(?is)<(meta|link|base)[^>]*/?>"), "")

        // 先提取 <table> 为原生 TableAttachment 占位符
        val tables = ArrayList<TableAttachment>()
        var html = Regex("(?is)<table\\b[^>]*>.*?</table>").replace(cleaned) { m ->
            val cells = parseHtmlTable(m.value)
            if (cells.isNotEmpty()) {
                val idx = tables.size
                tables += TableAttachment(0, cells)
                "<p>${marker("TBL:$idx")}</p>"
            } else {
                ""
            }
        }

        // 将 <pre> 代码块逐行保留等宽样式
        html = Regex("(?is)<pre\\b[^>]*>(.*?)</pre>").replace(html) { m ->
            val inner = m.groupValues[1]
                .replace(Regex("(?is)</?code[^>]*>"), "")
            val text = Html.fromHtml(inner, Html.FROM_HTML_MODE_COMPACT).toString().trim('\n')
            if (text.isBlank()) "" else text.lines().joinToString("") { line ->
                "<p>${marker("MONO")}${escapeHtml(line)}</p>"
            }
        }

        // 保留 <ol> 与 <ul> 的精确列表类型、嵌套缩进与 checkbox 状态
        html = preprocessLists(html)

        // 保留 <h1>..<h6> 与 <mark>
        html = Regex("(?is)<h1\\b[^>]*>(.*?)</h1>").replace(html) { "<p>${marker("H1")}${it.groupValues[1]}</p>" }
        html = Regex("(?is)<h2\\b[^>]*>(.*?)</h2>").replace(html) { "<p>${marker("H2")}${it.groupValues[1]}</p>" }
        html = Regex("(?is)<h[3-6]\\b[^>]*>(.*?)</h[3-6]>").replace(html) { "<p>${marker("H3")}${it.groupValues[1]}</p>" }
        html = Regex("(?is)<mark\\b[^>]*>(.*?)</mark>").replace(html) {
            """<span style="background-color:#FFF08A;">${it.groupValues[1]}</span>"""
        }

        val spanned = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT)
        return fromSpanned(spanned, tables)
    }

    /** 将 Android [Spanned] 转为 [NoteDoc] */
    fun fromSpanned(spanned: Spanned, tables: List<TableAttachment> = emptyList()): NoteDoc {
        val raw = spanned.toString().replace('\u00A0', ' ')
        if (raw.isEmpty() && tables.isEmpty()) return NoteDoc.empty()

        // 按行解析并清理多余连续空行与内部段落标记
        val outText = StringBuilder(raw.length)
        val outParas = ArrayList<ParaAttrs>()
        val outRuns = ArrayList<CharRun>()
        val outAtts = ArrayList<Attachment>()

        // 预先收集原始偏移上的所有字符级 span 与段落级 span
        val styleSpans = spanned.getSpans(0, spanned.length, StyleSpan::class.java)
        val underSpans = spanned.getSpans(0, spanned.length, UnderlineSpan::class.java)
        val strikeSpans = spanned.getSpans(0, spanned.length, StrikethroughSpan::class.java)
        val fgSpans = spanned.getSpans(0, spanned.length, ForegroundColorSpan::class.java)
        val bgSpans = spanned.getSpans(0, spanned.length, BackgroundColorSpan::class.java)
        val sizeSpans = spanned.getSpans(0, spanned.length, RelativeSizeSpan::class.java)
        val faceSpans = spanned.getSpans(0, spanned.length, TypefaceSpan::class.java)
        val quoteSpans = spanned.getSpans(0, spanned.length, QuoteSpan::class.java)
        val bulletSpans = spanned.getSpans(0, spanned.length, BulletSpan::class.java)
        val urlSpans = spanned.getSpans(0, spanned.length, URLSpan::class.java)

        // 把段落切片逐行映射，精准维护每个原字符在新文本中的偏移
        val origToNew = IntArray(raw.length + 1) { -1 }

        var pos = 0
        var emptyStreak = 0
        while (pos <= raw.length) {
            val nl = raw.indexOf('\n', pos).let { if (it < 0) raw.length else it }
            var lineStart = pos
            var lineEnd = nl
            // 去除行尾多余回车/空白
            while (lineEnd > lineStart && raw[lineEnd - 1] == '\r') lineEnd--

            // 解析前置自定义段落标记
            var para = ParaAttrs.BODY
            var tableIdx: Int? = null
            while (lineStart < lineEnd && raw[lineStart] == MARK_PREFIX[0]) {
                val close = raw.indexOf(MARK_SUFFIX[0], lineStart + 1)
                if (close < 0 || close >= lineEnd) break
                val tag = raw.substring(lineStart + 1, close)
                when {
                    tag == "H1" -> para = para.copy(style = ParaStyle.TITLE)
                    tag == "H2" -> para = para.copy(style = ParaStyle.HEADING)
                    tag == "H3" -> para = para.copy(style = ParaStyle.SUBHEADING)
                    tag == "MONO" -> para = para.copy(style = ParaStyle.MONO)
                    tag.startsWith("UL:") -> {
                        val lvl = tag.substring(3).toIntOrNull()?.coerceIn(0, ParaAttrs.MAX_INDENT) ?: 0
                        para = para.copy(list = ListKind.BULLET, indent = lvl)
                    }
                    tag.startsWith("OL:") -> {
                        val lvl = tag.substring(3).toIntOrNull()?.coerceIn(0, ParaAttrs.MAX_INDENT) ?: 0
                        para = para.copy(list = ListKind.NUMBER, indent = lvl)
                    }
                    tag.startsWith("CHK1:") -> {
                        val lvl = tag.substring(5).toIntOrNull()?.coerceIn(0, ParaAttrs.MAX_INDENT) ?: 0
                        para = para.copy(list = ListKind.CHECK, checked = true, indent = lvl)
                    }
                    tag.startsWith("CHK0:") -> {
                        val lvl = tag.substring(5).toIntOrNull()?.coerceIn(0, ParaAttrs.MAX_INDENT) ?: 0
                        para = para.copy(list = ListKind.CHECK, checked = false, indent = lvl)
                    }
                    tag.startsWith("TBL:") -> {
                        tableIdx = tag.substring(4).toIntOrNull()
                    }
                }
                lineStart = close + 1
            }

            // 表格占位段
            if (tableIdx != null && tableIdx in tables.indices) {
                if (outParas.isNotEmpty()) outText.append('\n')
                val off = outText.length
                outText.append(NoteDoc.OBJ)
                outParas += ParaAttrs.BODY
                outAtts += tables[tableIdx].withOffset(off)
                emptyStreak = 0
                pos = nl + 1
                continue
            }

            // 检测原生 QuoteSpan / BulletSpan / RelativeSizeSpan / Monospace
            val hasQuote = quoteSpans.any { spanned.getSpanStart(it) <= lineStart && spanned.getSpanEnd(it) >= lineEnd && lineEnd > lineStart }
            val hasBullet = bulletSpans.any { spanned.getSpanStart(it) <= lineStart && spanned.getSpanEnd(it) >= lineEnd && lineEnd > lineStart }
            if (hasQuote) para = para.copy(quote = true)
            if (hasBullet && para.list == ListKind.NONE) para = para.copy(list = ListKind.BULLET)

            if (para.style == ParaStyle.BODY && lineEnd > lineStart) {
                val maxRel = sizeSpans
                    .filter { spanned.getSpanStart(it) <= lineStart && spanned.getSpanEnd(it) >= lineEnd }
                    .maxOfOrNull { it.sizeChange }
                if (maxRel != null) {
                    para = when {
                        maxRel >= 1.45f -> para.copy(style = ParaStyle.TITLE)
                        maxRel >= 1.25f -> para.copy(style = ParaStyle.HEADING)
                        maxRel >= 1.12f -> para.copy(style = ParaStyle.SUBHEADING)
                        else -> para
                    }
                }
                val isMono = faceSpans.any {
                    it.family.equals("monospace", ignoreCase = true) &&
                        spanned.getSpanStart(it) <= lineStart && spanned.getSpanEnd(it) >= lineEnd
                }
                if (isMono) para = para.copy(style = ParaStyle.MONO)
            }

            // 跳过首部空白行，合并连续超过 1 行的空行
            val lineSlice = raw.substring(lineStart, lineEnd)
            val isEmptyLine = lineSlice.isBlank()
            if (isEmptyLine) {
                if (outParas.isEmpty() || emptyStreak >= 1) {
                    pos = nl + 1
                    continue
                }
                emptyStreak++
            } else {
                emptyStreak = 0
            }

            if (outParas.isNotEmpty()) outText.append('\n')
            val newLineStart = outText.length
            for (i in lineStart until lineEnd) {
                val ch = raw[i]
                if (ch == NoteDoc.OBJ || ch == MARK_PREFIX[0] || ch == MARK_SUFFIX[0]) continue
                origToNew[i] = outText.length
                outText.append(ch)
            }
            origToNew[lineEnd] = outText.length

            // 若该行含外部链接且可见文字不包含 URL，则自动附上链接便于编辑器一键点击
            for (u in urlSpans) {
                val us = spanned.getSpanStart(u)
                val ue = spanned.getSpanEnd(u)
                val href = u.url?.trim().orEmpty()
                if (us >= lineStart && ue <= lineEnd && ue > us &&
                    (href.startsWith("http://", true) || href.startsWith("https://", true))
                ) {
                    val label = raw.substring(us, ue).trim()
                    if (label.isNotEmpty() && !label.contains("http://", true) && !label.contains("https://", true) &&
                        !outText.substring(newLineStart).contains(href)
                    ) {
                        outText.append(" (").append(href).append(')')
                    }
                }
            }

            outParas += para
            pos = nl + 1
        }

        // 去除末尾多余空行
        while (outParas.size > 1 && outText.endsWith("\n")) {
            outText.deleteCharAt(outText.length - 1)
            outParas.removeAt(outParas.lastIndex)
        }

        val finalText = outText.toString()
        if (finalText.isEmpty() && outAtts.isEmpty()) return NoteDoc.empty()

        // 映射字符级样式区间到新文本偏移
        fun mapRange(os: Int, oe: Int): Pair<Int, Int>? {
            val s = os.coerceIn(0, raw.length)
            val e = oe.coerceIn(0, raw.length)
            if (e <= s) return null
            var ns = -1
            for (i in s until e) {
                val m = origToNew[i]
                if (m >= 0) { ns = m; break }
            }
            if (ns < 0) return null
            var ne = ns
            for (i in (e - 1) downTo s) {
                val m = origToNew[i]
                if (m >= 0) { ne = m + 1; break }
            }
            return if (ne > ns) ns.coerceIn(0, finalText.length) to ne.coerceIn(0, finalText.length) else null
        }

        for (sp in styleSpans) {
            val (s, e) = mapRange(spanned.getSpanStart(sp), spanned.getSpanEnd(sp)) ?: continue
            if (sp.style == Typeface.BOLD || sp.style == Typeface.BOLD_ITALIC) {
                outRuns += CharRun(CharKind.BOLD, s, e)
            }
            if (sp.style == Typeface.ITALIC || sp.style == Typeface.BOLD_ITALIC) {
                outRuns += CharRun(CharKind.ITALIC, s, e)
            }
        }
        for (sp in underSpans) {
            val (s, e) = mapRange(spanned.getSpanStart(sp), spanned.getSpanEnd(sp)) ?: continue
            outRuns += CharRun(CharKind.UNDERLINE, s, e)
        }
        for (sp in strikeSpans) {
            val (s, e) = mapRange(spanned.getSpanStart(sp), spanned.getSpanEnd(sp)) ?: continue
            outRuns += CharRun(CharKind.STRIKE, s, e)
        }
        for (sp in fgSpans) {
            val idx = mapColorToPalette(sp.foregroundColor, isBackground = false) ?: continue
            val (s, e) = mapRange(spanned.getSpanStart(sp), spanned.getSpanEnd(sp)) ?: continue
            outRuns += CharRun(CharKind.COLOR, s, e, idx)
        }
        for (sp in bgSpans) {
            val idx = mapColorToPalette(sp.backgroundColor, isBackground = true) ?: continue
            val (s, e) = mapRange(spanned.getSpanStart(sp), spanned.getSpanEnd(sp)) ?: continue
            outRuns += CharRun(CharKind.HIGHLIGHT, s, e, idx)
        }

        // 标题行本身已加粗，去除覆盖整行标题的多余 BOLD run，保持编辑器格式状态干净
        val normalizedParas = NoteDoc.normalizeParas(finalText, outParas)
        return NoteDoc(finalText, normalizedParas, mergeRuns(outRuns), outAtts)
    }

    /** 解析纯文本或含 Markdown 标记的分享文本为 [NoteDoc] */
    fun fromPlainOrMarkdown(rawText: String): NoteDoc {
        val text = rawText.replace("\r\n", "\n").replace("\r", "\n").trim('\n')
        if (text.isBlank()) return NoteDoc.empty()

        val lines = text.lines()
        val outText = StringBuilder(text.length)
        val outParas = ArrayList<ParaAttrs>(lines.size)
        val outRuns = ArrayList<CharRun>()
        var inCodeBlock = false
        var emptyStreak = 0

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("```")) {
                inCodeBlock = !inCodeBlock
                continue
            }
            if (inCodeBlock) {
                if (outParas.isNotEmpty()) outText.append('\n')
                outText.append(rawLine)
                outParas += ParaAttrs(style = ParaStyle.MONO)
                emptyStreak = 0
                continue
            }

            if (trimmed.isEmpty()) {
                if (outParas.isEmpty() || emptyStreak >= 1) continue
                emptyStreak++
                outText.append('\n')
                outParas += ParaAttrs.BODY
                continue
            }
            emptyStreak = 0

            var indent = 0
            var rest = rawLine
            while (rest.startsWith("    ") || rest.startsWith("\t")) {
                rest = if (rest.startsWith("\t")) rest.substring(1) else rest.substring(4)
                indent = (indent + 1).coerceAtMost(ParaAttrs.MAX_INDENT)
            }
            rest = rest.trimStart()

            var quote = false
            if (rest.startsWith("> ")) {
                quote = true
                rest = rest.substring(2).trimStart()
            } else if (rest == ">") {
                quote = true
                rest = ""
            }

            var style = ParaStyle.BODY
            var list = ListKind.NONE
            var checked = false

            when {
                rest.startsWith("# ") -> { style = ParaStyle.TITLE; rest = rest.substring(2).trimStart() }
                rest.startsWith("## ") -> { style = ParaStyle.HEADING; rest = rest.substring(3).trimStart() }
                rest.startsWith("### ") -> { style = ParaStyle.SUBHEADING; rest = rest.substring(4).trimStart() }
                rest.startsWith("#### ") -> { style = ParaStyle.SUBHEADING; rest = rest.substring(5).trimStart() }
                rest.startsWith("- [x] ", true) || rest.startsWith("* [x] ", true) -> {
                    list = ListKind.CHECK; checked = true; rest = rest.substring(6)
                }
                rest.startsWith("- [ ] ") || rest.startsWith("* [ ] ") -> {
                    list = ListKind.CHECK; checked = false; rest = rest.substring(6)
                }
                rest.startsWith("☑︎ ") || rest.startsWith("☑ ") || rest.startsWith("✅ ") -> {
                    list = ListKind.CHECK; checked = true
                    rest = rest.removePrefix("☑︎ ").removePrefix("☑ ").removePrefix("✅ ")
                }
                rest.startsWith("☐ ") || rest.startsWith("⬜ ") -> {
                    list = ListKind.CHECK; checked = false
                    rest = rest.removePrefix("☐ ").removePrefix("⬜ ")
                }
                rest.startsWith("• ") || rest.startsWith("* ") -> {
                    list = ListKind.BULLET; rest = rest.substring(2)
                }
                rest.startsWith("- ") || rest.startsWith("– ") -> {
                    list = ListKind.DASH; rest = rest.substring(2)
                }
                Regex("^\\d+\\.\\s+").containsMatchIn(rest) -> {
                    list = ListKind.NUMBER
                    rest = rest.replaceFirst(Regex("^\\d+\\.\\s+"), "")
                }
            }

            if (outParas.isNotEmpty()) outText.append('\n')
            val lineStart = outText.length
            parseInlineMarkdown(rest, lineStart, outText, outRuns)
            outParas += ParaAttrs(style = style, list = list, checked = checked, indent = indent, quote = quote)
        }

        while (outParas.size > 1 && outText.endsWith("\n")) {
            outText.deleteCharAt(outText.length - 1)
            outParas.removeAt(outParas.lastIndex)
        }

        val finalText = outText.toString()
        val normalized = NoteDoc.normalizeParas(finalText, outParas)
        return NoteDoc(finalText, normalized, mergeRuns(outRuns), emptyList())
    }

    // ---------------------------------------------------------------- 内部工具方法

    private fun parseInlineMarkdown(
        src: String,
        baseOffset: Int,
        out: StringBuilder,
        runs: MutableList<CharRun>,
    ) {
        var i = 0
        val n = src.length
        while (i < n) {
            // Markdown 链接 [label](url)
            if (src[i] == '[') {
                val closeBracket = src.indexOf(']', i + 1)
                if (closeBracket > i + 1 && closeBracket + 1 < n && src[closeBracket + 1] == '(') {
                    val closeParen = src.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket + 2) {
                        val label = src.substring(i + 1, closeBracket)
                        val url = src.substring(closeBracket + 2, closeParen).trim()
                        if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                            out.append(label)
                            if (!label.contains(url)) out.append(" (").append(url).append(')')
                            i = closeParen + 1
                            continue
                        }
                    }
                }
            }
            // 加粗 **...**
            if (i + 1 < n && src[i] == '*' && src[i + 1] == '*') {
                val end = src.indexOf("**", i + 2)
                if (end > i + 2) {
                    val s = out.length
                    out.append(src, i + 2, end)
                    runs += CharRun(CharKind.BOLD, s, out.length)
                    i = end + 2
                    continue
                }
            }
            // 删除线 ~~...~~
            if (i + 1 < n && src[i] == '~' && src[i + 1] == '~') {
                val end = src.indexOf("~~", i + 2)
                if (end > i + 2) {
                    val s = out.length
                    out.append(src, i + 2, end)
                    runs += CharRun(CharKind.STRIKE, s, out.length)
                    i = end + 2
                    continue
                }
            }
            // 高亮 ==...==
            if (i + 1 < n && src[i] == '=' && src[i + 1] == '=') {
                val end = src.indexOf("==", i + 2)
                if (end > i + 2) {
                    val s = out.length
                    out.append(src, i + 2, end)
                    runs += CharRun(CharKind.HIGHLIGHT, s, out.length, 2)
                    i = end + 2
                    continue
                }
            }
            // 斜体 *...*（避免误伤数学乘号或孤立星号）
            if (src[i] == '*' && i + 1 < n && !src[i + 1].isWhitespace()) {
                val end = src.indexOf('*', i + 1)
                if (end > i + 1 && !src[end - 1].isWhitespace()) {
                    val s = out.length
                    out.append(src, i + 1, end)
                    runs += CharRun(CharKind.ITALIC, s, out.length)
                    i = end + 1
                    continue
                }
            }
            // 行内代码 `...`
            if (src[i] == '`') {
                val end = src.indexOf('`', i + 1)
                if (end > i + 1) {
                    out.append(src, i + 1, end)
                    i = end + 1
                    continue
                }
            }
            out.append(src[i])
            i++
        }
        // baseOffset 参数用于调用语义清晰（out.length 已包含 baseOffset）
        @Suppress("UNUSED_EXPRESSION")
        baseOffset
    }

    private fun preprocessLists(html: String): String {
        val tokenRegex = Regex("(?is)<(/?)(ul|ol|li)\\b([^>]*)>")
        val stack = ArrayList<String>() // "ul" or "ol"
        val sb = StringBuilder(html.length + 64)
        var last = 0
        for (m in tokenRegex.findAll(html)) {
            sb.append(html, last, m.range.first)
            val closing = m.groupValues[1] == "/"
            val tag = m.groupValues[2].lowercase()
            when {
                !closing && (tag == "ul" || tag == "ol") -> stack.add(tag)
                closing && (tag == "ul" || tag == "ol") -> if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
                !closing && tag == "li" -> {
                    val level = (stack.size - 1).coerceIn(0, ParaAttrs.MAX_INDENT)
                    val kind = stack.lastOrNull() ?: "ul"
                    val restPreview = html.substring(m.range.last + 1, (m.range.last + 160).coerceAtMost(html.length))
                    val chkMatch = Regex("(?is)^\\s*<input\\b[^>]*type=['\"]?checkbox['\"]?[^>]*>").find(restPreview)
                    if (chkMatch != null) {
                        val isChecked = Regex("(?i)\\bchecked\\b").containsMatchIn(chkMatch.value)
                        sb.append("<p>").append(marker(if (isChecked) "CHK1:$level" else "CHK0:$level"))
                        last = m.range.last + 1 + chkMatch.range.last + 1
                        continue
                    } else {
                        sb.append("<p>").append(marker(if (kind == "ol") "OL:$level" else "UL:$level"))
                    }
                }
                closing && tag == "li" -> sb.append("</p>")
            }
            last = m.range.last + 1
        }
        sb.append(html, last, html.length)
        return sb.toString()
    }

    private fun parseHtmlTable(tableHtml: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        val trRegex = Regex("(?is)<tr\\b[^>]*>(.*?)</tr>")
        val cellRegex = Regex("(?is)<t[hd]\\b[^>]*>(.*?)</t[hd]>")
        for (tr in trRegex.findAll(tableHtml)) {
            if (rows.size >= MAX_TABLE_ROWS) break
            val row = ArrayList<String>()
            for (cell in cellRegex.findAll(tr.groupValues[1])) {
                if (row.size >= MAX_TABLE_COLS) break
                val text = Html.fromHtml(cell.groupValues[1], Html.FROM_HTML_MODE_COMPACT)
                    .toString()
                    .replace('\u00A0', ' ')
                    .replace(Regex("\\s+"), " ")
                    .trim()
                row += text
            }
            if (row.isNotEmpty()) rows += row
        }
        if (rows.isEmpty()) return emptyList()
        val maxCols = rows.maxOf { it.size }.coerceAtLeast(1)
        return rows.map { r -> if (r.size == maxCols) r else r + List(maxCols - r.size) { "" } }
    }

    private fun prependTitle(doc: NoteDoc, title: String): NoteDoc {
        val prefix = "$title\n"
        val delta = prefix.length
        val newText = prefix + doc.text
        val newParas = listOf(ParaAttrs.TITLE) + doc.paras
        val newRuns = doc.runs.map { it.copy(start = it.start + delta, end = it.end + delta) }
        val newAtts = doc.attachments.map { it.withOffset(it.offset + delta) }
        return NoteDoc(newText, NoteDoc.normalizeParas(newText, newParas), newRuns, newAtts)
    }

    private fun appendImages(doc: NoteDoc?, images: List<AttachmentStore.Imported>): NoteDoc {
        val sb = StringBuilder(doc?.text.orEmpty())
        val paras = ArrayList<ParaAttrs>(doc?.paras ?: emptyList())
        val runs = doc?.runs ?: emptyList()
        val atts = ArrayList<Attachment>(doc?.attachments ?: emptyList())

        for (imp in images) {
            if (paras.isNotEmpty()) sb.append('\n')
            val off = sb.length
            sb.append(NoteDoc.OBJ)
            paras += ParaAttrs.BODY
            atts += ImageAttachment(off, imp.file, imp.width, imp.height)
        }
        val finalText = sb.toString()
        return NoteDoc(finalText, NoteDoc.normalizeParas(finalText, paras), runs, atts)
    }

    private fun hasUsefulSpans(s: Spanned): Boolean {
        val n = s.length
        if (n <= 0) return false
        return s.getSpans(0, n, StyleSpan::class.java).isNotEmpty() ||
            s.getSpans(0, n, UnderlineSpan::class.java).isNotEmpty() ||
            s.getSpans(0, n, StrikethroughSpan::class.java).isNotEmpty() ||
            s.getSpans(0, n, ForegroundColorSpan::class.java).isNotEmpty() ||
            s.getSpans(0, n, BackgroundColorSpan::class.java).isNotEmpty() ||
            s.getSpans(0, n, QuoteSpan::class.java).isNotEmpty() ||
            s.getSpans(0, n, BulletSpan::class.java).isNotEmpty()
    }

    /** 将任意 RGB 颜色映射到最接近的 5 色调色板索引（忽略黑白灰与透明色） */
    private fun mapColorToPalette(colorInt: Int, isBackground: Boolean): Int? {
        val a = Color.alpha(colorInt)
        if (a < 24) return null
        val hsv = FloatArray(3)
        Color.colorToHSV(colorInt, hsv)
        val sat = hsv[1]
        val value = hsv[2]
        // 过滤常规正文黑/灰/白或纯白/纯黑背景
        if (isBackground) {
            if (sat < 0.12f || value < 0.15f) return null
        } else {
            if (sat < 0.22f || value < 0.18f) return null
        }
        val targetHue = hsv[0]
        var bestIdx = 2
        var bestDist = Float.MAX_VALUE
        val refHsv = FloatArray(3)
        for (i in PALETTE_RGB.indices) {
            Color.colorToHSV(0xFF000000.toInt() or PALETTE_RGB[i], refHsv)
            val rawDiff = abs(targetHue - refHsv[0])
            val dist = minOf(rawDiff, 360f - rawDiff)
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun mergeRuns(runs: List<CharRun>): List<CharRun> {
        if (runs.size <= 1) return runs
        val sorted = runs.sortedWith(compareBy({ it.kind.ordinal }, { it.value }, { it.start }))
        val out = ArrayList<CharRun>(sorted.size)
        for (r in sorted) {
            if (r.end <= r.start) continue
            val last = out.lastOrNull()
            if (last != null && last.kind == r.kind && last.value == r.value && r.start <= last.end) {
                out[out.lastIndex] = last.copy(end = maxOf(last.end, r.end))
            } else {
                out += r
            }
        }
        return out
    }

    private fun marker(tag: String) = "$MARK_PREFIX$tag$MARK_SUFFIX"

    private fun escapeHtml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun readStreamText(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (total < MAX_TEXT_STREAM_BYTES) {
                val n = input.read(buf, 0, minOf(buf.size, MAX_TEXT_STREAM_BYTES - total))
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
            out.toString(Charsets.UTF_8.name())
        }
    }.getOrNull()

    private fun getParcelableUri(intent: Intent, key: String): Uri? =
        if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(key, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(key)
        }

    private fun getParcelableUriList(intent: Intent, key: String): List<Uri> =
        if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableArrayListExtra(key, Uri::class.java).orEmpty()
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(key).orEmpty()
        }
}
