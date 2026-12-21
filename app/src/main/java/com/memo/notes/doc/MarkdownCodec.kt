package com.memo.notes.doc

import android.graphics.Color
import com.memo.notes.editor.Numbering
import kotlin.math.abs

/**
 * 标准开放 Markdown <-> [NoteDoc] 双向编解码器（兼容 Obsidian / Taio / 1Writer / Typora / Nextcloud Notes）：
 * - 标题（`#` / `##` / `###`）、代码块（```` ``` ````）、引用（`> `）、缩进与无序/有序/勾选清单（`- [x]` / `- [ ]`）
 * - 行内粗体（`**`）、斜体（`*`）、删除线（`~~`）、高亮（`==`）、下划线（`<u>`）与五色文字（`<span style="color:...">`）
 * - GFM 管道表格（`| a | b |`）双向转为原生 [TableAttachment]
 * - 图片附件使用相对路径 `![](assets/xxx.png)` 或 `![](../assets/xxx.png)`，导入时同时兼容 Obsidian `![[xxx.png]]`
 */
object MarkdownCodec {
    private val FG_HEX = arrayOf("#AF52DE", "#FF2D55", "#F08A24", "#00B5AD", "#007AFF")
    private val PALETTE_RGB = intArrayOf(0xAF52DE, 0xFF2D55, 0xF08A24, 0x00B5AD, 0x007AFF)

    data class ImageMeta(val file: String, val width: Int, val height: Int)

    /** 将 [NoteDoc] 编码为干净可读的标准 Markdown（UTF-8） */
    fun encode(doc: NoteDoc, assetsRelPrefix: String = "assets/"): String {
        val prefix = if (assetsRelPrefix.isEmpty() || assetsRelPrefix.endsWith("/")) assetsRelPrefix else "$assetsRelPrefix/"
        val attByOffset = doc.attachments.associateBy { it.offset }
        val lines = doc.text.split('\n')
        val counters = IntArray(ParaAttrs.MAX_INDENT + 1)
        val out = StringBuilder(doc.text.length * 2)

        var offset = 0
        var inCode = false

        fun closeCodeIfOpen() {
            if (inCode) {
                out.append("```\n")
                inCode = false
            }
        }

        lines.forEachIndexed { idx, raw ->
            val lineStart = offset
            val lineEnd = offset + raw.length
            offset = lineEnd + 1
            val a = doc.paras.getOrElse(idx) { ParaAttrs.BODY }
            val num = Numbering.next(a, counters)

            // 独占附件行（图片或表格）
            if (raw.length == 1 && raw[0] == NoteDoc.OBJ) {
                closeCodeIfOpen()
                when (val att = attByOffset[lineStart]) {
                    is ImageAttachment -> {
                        if (out.isNotEmpty() && !out.endsWith("\n\n")) {
                            if (!out.endsWith("\n")) out.append('\n')
                        }
                        out.append("![]($prefix${att.file.replace(" ", "%20")})\n")
                    }
                    is TableAttachment -> {
                        if (out.isNotEmpty() && !out.endsWith("\n\n")) {
                            if (!out.endsWith("\n")) out.append('\n')
                        }
                        appendGfmTable(out, att.cells)
                        out.append('\n')
                    }
                    null -> Unit
                }
                return@forEachIndexed
            }

            // 等宽段落自动合并为 fenced code block
            if (a.style == ParaStyle.MONO && a.list == ListKind.NONE && !a.quote && a.indent == 0) {
                if (!inCode) {
                    if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                    out.append("```\n")
                    inCode = true
                }
                out.append(raw.replace(NoteDoc.OBJ.toString(), "")).append('\n')
                return@forEachIndexed
            } else {
                closeCodeIfOpen()
            }

            val lineContent = renderInlineMarkdown(doc.text, lineStart, lineEnd, doc.runs, attByOffset, prefix)
            if (lineContent.isEmpty() && !a.hasDecoration && a.style == ParaStyle.BODY) {
                out.append('\n')
                return@forEachIndexed
            }

            repeat(a.indent) { out.append("    ") }
            if (a.quote) out.append("> ")
            when (a.list) {
                ListKind.BULLET, ListKind.DASH -> out.append("- ")
                ListKind.NUMBER -> out.append(num).append(". ")
                ListKind.CHECK -> out.append(if (a.checked) "- [x] " else "- [ ] ")
                ListKind.NONE -> when (a.style) {
                    ParaStyle.TITLE -> out.append("# ")
                    ParaStyle.HEADING -> out.append("## ")
                    ParaStyle.SUBHEADING -> out.append("### ")
                    else -> Unit
                }
            }
            out.append(lineContent).append('\n')
        }
        closeCodeIfOpen()
        return out.toString().trimEnd('\n') + "\n"
    }

    /** 提取 Markdown 文本中引用的全部本地/相对图片路径（排除 http/https 外链） */
    fun extractImageRefs(markdown: String): List<String> {
        val text = stripFrontmatter(markdown.replace("\r\n", "\n").replace("\r", "\n"))
        val refs = LinkedHashSet<String>()
        var inCode = false
        for (line in text.lines()) {
            if (line.trim().startsWith("```")) {
                inCode = !inCode
                continue
            }
            if (inCode) continue
            for (m in MD_IMAGE_REGEX.findAll(line)) {
                val target = cleanImageTarget(m.groupValues[2])
                if (isLocalImageTarget(target)) refs += target
            }
            for (m in WIKI_IMAGE_REGEX.findAll(line)) {
                val target = cleanImageTarget(m.groupValues[1].substringBefore('|'))
                if (isLocalImageTarget(target)) refs += target
            }
        }
        return refs.toList()
    }

    /**
     * 将开放 Markdown 文本解析为原生 [NoteDoc]：
     * [resolveImage] 根据 Markdown 中的图片目标路径返回已导入本机的 [ImageMeta]（找不到时返回 null）。
     */
    fun decode(markdown: String, resolveImage: (String) -> ImageMeta? = { null }): NoteDoc {
        val normalized = stripFrontmatter(markdown.replace("\r\n", "\n").replace("\r", "\n")).trim('\n')
        if (normalized.isBlank()) return NoteDoc.empty()

        val lines = normalized.lines()
        val outText = StringBuilder(normalized.length)
        val outParas = ArrayList<ParaAttrs>(lines.size)
        val outRuns = ArrayList<CharRun>()
        val outAtts = ArrayList<Attachment>()

        var inCode = false
        var i = 0
        while (i < lines.size) {
            val rawLine = lines[i]
            val trimmed = rawLine.trim()

            // 代码块围栏
            if (trimmed.startsWith("```")) {
                inCode = !inCode
                i++
                continue
            }
            if (inCode) {
                if (outParas.isNotEmpty()) outText.append('\n')
                outText.append(rawLine)
                outParas += ParaAttrs(style = ParaStyle.MONO)
                i++
                continue
            }

            // GFM 管道表格：当前行含 `|` 且下一行是分隔行（| --- | --- |）
            if (i + 1 < lines.size && isGfmTableHeader(trimmed, lines[i + 1].trim())) {
                val rows = ArrayList<List<String>>()
                rows += splitGfmRow(trimmed)
                i += 2 // 跳过分隔行
                while (i < lines.size) {
                    val rowTrim = lines[i].trim()
                    if (rowTrim.isEmpty() || !rowTrim.contains('|')) break
                    rows += splitGfmRow(rowTrim)
                    i++
                }
                val maxCols = rows.maxOf { it.size }.coerceAtLeast(1)
                val rect = rows.map { r -> if (r.size == maxCols) r else r + List(maxCols - r.size) { "" } }
                if (outParas.isNotEmpty()) outText.append('\n')
                val off = outText.length
                outText.append(NoteDoc.OBJ)
                outParas += ParaAttrs.BODY
                outAtts += TableAttachment(off, rect)
                continue
            }

            // 独占一行的图片：![alt](path) 或 Obsidian ![[path]]
            val standaloneTarget = matchStandaloneImage(trimmed)
            if (standaloneTarget != null) {
                val meta = resolveImage(standaloneTarget)
                if (meta != null) {
                    if (outParas.isNotEmpty()) outText.append('\n')
                    val off = outText.length
                    outText.append(NoteDoc.OBJ)
                    outParas += ParaAttrs.BODY
                    outAtts += ImageAttachment(off, meta.file, meta.width, meta.height)
                    i++
                    continue
                }
            }

            // 空行
            if (trimmed.isEmpty()) {
                if (outParas.isNotEmpty()) {
                    outText.append('\n')
                    outParas += ParaAttrs.BODY
                }
                i++
                continue
            }

            // 缩进 / 引用 / 列表 / 标题前缀
            var indent = 0
            var rest = rawLine
            while (rest.startsWith("    ") || rest.startsWith("\t") || (rest.startsWith("  ") && isListOrQuote(rest.substring(2)))) {
                rest = when {
                    rest.startsWith("\t") -> rest.substring(1)
                    rest.startsWith("    ") -> rest.substring(4)
                    else -> rest.substring(2)
                }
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
                rest.startsWith("#### ") || rest.startsWith("##### ") || rest.startsWith("###### ") -> {
                    style = ParaStyle.SUBHEADING
                    rest = rest.replaceFirst(Regex("^#{4,6}\\s+"), "")
                }
                rest.startsWith("- [x] ", true) || rest.startsWith("* [x] ", true) -> {
                    list = ListKind.CHECK; checked = true; rest = rest.substring(6)
                }
                rest.startsWith("- [ ] ") || rest.startsWith("* [ ] ") -> {
                    list = ListKind.CHECK; checked = false; rest = rest.substring(6)
                }
                rest.startsWith("• ") || rest.startsWith("* ") -> {
                    list = ListKind.BULLET; rest = rest.substring(2)
                }
                rest.startsWith("- ") || rest.startsWith("– ") -> {
                    list = ListKind.BULLET; rest = rest.substring(2)
                }
                Regex("^\\d+\\.\\s+").containsMatchIn(rest) -> {
                    list = ListKind.NUMBER
                    rest = rest.replaceFirst(Regex("^\\d+\\.\\s+"), "")
                }
            }

            if (outParas.isNotEmpty()) outText.append('\n')
            parseInlineInto(rest, outText, outRuns, outAtts, resolveImage)
            outParas += ParaAttrs(style = style, list = list, checked = checked, indent = indent, quote = quote)
            i++
        }

        while (outParas.size > 1 && outText.endsWith("\n")) {
            outText.deleteCharAt(outText.length - 1)
            outParas.removeAt(outParas.lastIndex)
        }

        val finalText = outText.toString()
        val normalizedParas = NoteDoc.normalizeParas(finalText, outParas)
        return NoteDoc(finalText, normalizedParas, mergeRuns(outRuns), outAtts)
    }

    // ---------------------------------------------------------------- 编码辅助

    private fun appendGfmTable(out: StringBuilder, cells: List<List<String>>) {
        if (cells.isEmpty()) return
        val cols = cells.maxOf { it.size }.coerceAtLeast(1)
        fun escCell(s: String) = s.replace("\n", " ").replace("|", "\\|").trim()
        fun writeRow(r: List<String>) {
            out.append('|')
            for (c in 0 until cols) {
                out.append(' ').append(escCell(r.getOrElse(c) { "" })).append(" |")
            }
            out.append('\n')
        }
        writeRow(cells.first())
        out.append('|')
        repeat(cols) { out.append(" --- |") }
        out.append('\n')
        for (r in 1 until cells.size) writeRow(cells[r])
    }

    private fun renderInlineMarkdown(
        text: String,
        lineStart: Int,
        lineEnd: Int,
        runs: List<CharRun>,
        attByOffset: Map<Int, Attachment>,
        assetsPrefix: String,
    ): String {
        if (lineEnd <= lineStart) return ""
        val active = runs.filter { it.end > lineStart && it.start < lineEnd }
        val pts = sortedSetOf(lineStart, lineEnd)
        for (r in active) {
            pts += r.start.coerceIn(lineStart, lineEnd)
            pts += r.end.coerceIn(lineStart, lineEnd)
        }
        // 确保内嵌 OBJ 单独切分
        for (p in lineStart until lineEnd) {
            if (text[p] == NoteDoc.OBJ) {
                pts += p
                pts += (p + 1)
            }
        }
        val arr = pts.toIntArray()
        val sb = StringBuilder()
        for (k in 0 until arr.size - 1) {
            val s = arr[k]
            val e = arr[k + 1]
            if (e <= s) continue
            if (e - s == 1 && text[s] == NoteDoc.OBJ) {
                val img = attByOffset[s] as? ImageAttachment
                if (img != null) sb.append("![]($assetsPrefix${img.file.replace(" ", "%20")})")
                continue
            }
            val chunk = text.substring(s, e).replace(NoteDoc.OBJ.toString(), "")
            if (chunk.isEmpty()) continue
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
            var seg = chunk
            if (bold) seg = "**$seg**"
            if (italic) seg = "*$seg*"
            if (strike) seg = "~~$seg~~"
            if (under) seg = "<u>$seg</u>"
            if (bg != null) seg = if (bg == 2) "==$seg==" else "<mark data-c=\"${bg.coerceIn(0, 4)}\">$seg</mark>"
            if (fg != null) seg = "<span style=\"color:${FG_HEX[fg.coerceIn(0, 4)]}\">$seg</span>"
            sb.append(seg)
        }
        return sb.toString()
    }

    // ---------------------------------------------------------------- 解码辅助

    private fun stripFrontmatter(md: String): String {
        if (!md.startsWith("---\n")) return md
        val endIdx = md.indexOf("\n---\n", 4)
        if (endIdx < 0) {
            return if (md.endsWith("\n---")) "" else md
        }
        return md.substring(endIdx + 5)
    }

    private fun isListOrQuote(s: String): Boolean =
        s.startsWith("- ") || s.startsWith("* ") || s.startsWith("• ") || s.startsWith("> ") || Regex("^\\d+\\.\\s+").containsMatchIn(s)

    private fun isGfmTableHeader(header: String, sep: String): Boolean {
        if (!header.contains('|') || !sep.contains('|')) return false
        val cols = splitGfmRow(sep)
        if (cols.isEmpty()) return false
        return cols.all { c -> c.matches(Regex("^:?-{2,}:?$")) }
    }

    private fun splitGfmRow(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith('|')) s = s.substring(1)
        if (s.endsWith('|') && !s.endsWith("\\|")) s = s.substring(0, s.length - 1)
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var idx = 0
        while (idx < s.length) {
            if (s[idx] == '\\' && idx + 1 < s.length && s[idx + 1] == '|') {
                cur.append('|')
                idx += 2
            } else if (s[idx] == '|') {
                out += cur.toString().trim()
                cur.setLength(0)
                idx++
            } else {
                cur.append(s[idx])
                idx++
            }
        }
        out += cur.toString().trim()
        return out
    }

    private fun matchStandaloneImage(trimmed: String): String? {
        MD_IMAGE_REGEX.matchEntire(trimmed)?.let { m ->
            val target = cleanImageTarget(m.groupValues[2])
            if (isLocalImageTarget(target)) return target
        }
        WIKI_IMAGE_REGEX.matchEntire(trimmed)?.let { m ->
            val target = cleanImageTarget(m.groupValues[1].substringBefore('|'))
            if (isLocalImageTarget(target)) return target
        }
        return null
    }

    private fun parseInlineInto(
        src: String,
        out: StringBuilder,
        runs: MutableList<CharRun>,
        atts: MutableList<Attachment>,
        resolveImage: (String) -> ImageMeta?,
    ) {
        var i = 0
        val n = src.length
        while (i < n) {
            // 行内图片 ![alt](path)
            if (src[i] == '!' && i + 1 < n && src[i + 1] == '[') {
                if (i + 2 < n && src[i + 2] == '[') {
                    val close = src.indexOf("]]", i + 3)
                    if (close > i + 3) {
                        val target = cleanImageTarget(src.substring(i + 3, close).substringBefore('|'))
                        val meta = if (isLocalImageTarget(target)) resolveImage(target) else null
                        if (meta != null) {
                            val off = out.length
                            out.append(NoteDoc.OBJ)
                            atts += ImageAttachment(off, meta.file, meta.width, meta.height)
                            i = close + 2
                            continue
                        }
                    }
                } else {
                    val closeB = src.indexOf(']', i + 2)
                    if (closeB > i + 1 && closeB + 1 < n && src[closeB + 1] == '(') {
                        val closeP = src.indexOf(')', closeB + 2)
                        if (closeP > closeB + 2) {
                            val target = cleanImageTarget(src.substring(closeB + 2, closeP))
                            val meta = if (isLocalImageTarget(target)) resolveImage(target) else null
                            if (meta != null) {
                                val off = out.length
                                out.append(NoteDoc.OBJ)
                                atts += ImageAttachment(off, meta.file, meta.width, meta.height)
                                i = closeP + 1
                                continue
                            }
                        }
                    }
                }
            }

            // <span style="color:#...">...</span>
            if (src.startsWith("<span", i, ignoreCase = true)) {
                val openEnd = src.indexOf('>', i)
                val closeStart = if (openEnd > i) src.indexOf("</span>", openEnd + 1, ignoreCase = true) else -1
                if (openEnd > i && closeStart > openEnd) {
                    val openTag = src.substring(i, openEnd + 1)
                    val colorHex = Regex("color\\s*:\\s*(#[0-9a-fA-F]{6})", RegexOption.IGNORE_CASE).find(openTag)?.groupValues?.get(1)
                    val colIdx = colorHex?.let(::mapHexToPalette)
                    val inner = src.substring(openEnd + 1, closeStart)
                    val s = out.length
                    parseInlineInto(inner, out, runs, atts, resolveImage)
                    if (colIdx != null && out.length > s) runs += CharRun(CharKind.COLOR, s, out.length, colIdx)
                    i = closeStart + 7
                    continue
                }
            }

            // <mark ...>...</mark>
            if (src.startsWith("<mark", i, ignoreCase = true)) {
                val openEnd = src.indexOf('>', i)
                val closeStart = if (openEnd > i) src.indexOf("</mark>", openEnd + 1, ignoreCase = true) else -1
                if (openEnd > i && closeStart > openEnd) {
                    val openTag = src.substring(i, openEnd + 1)
                    val idx = Regex("data-c=['\"]?(\\d)['\"]?").find(openTag)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, 4) ?: 2
                    val inner = src.substring(openEnd + 1, closeStart)
                    val s = out.length
                    parseInlineInto(inner, out, runs, atts, resolveImage)
                    if (out.length > s) runs += CharRun(CharKind.HIGHLIGHT, s, out.length, idx)
                    i = closeStart + 7
                    continue
                }
            }

            // <u>...</u>
            if (src.startsWith("<u>", i, ignoreCase = true)) {
                val close = src.indexOf("</u>", i + 3, ignoreCase = true)
                if (close > i + 3) {
                    val inner = src.substring(i + 3, close)
                    val s = out.length
                    parseInlineInto(inner, out, runs, atts, resolveImage)
                    if (out.length > s) runs += CharRun(CharKind.UNDERLINE, s, out.length)
                    i = close + 4
                    continue
                }
            }

            // ==高亮==
            if (i + 1 < n && src[i] == '=' && src[i + 1] == '=') {
                val end = src.indexOf("==", i + 2)
                if (end > i + 2) {
                    val s = out.length
                    parseInlineInto(src.substring(i + 2, end), out, runs, atts, resolveImage)
                    if (out.length > s) runs += CharRun(CharKind.HIGHLIGHT, s, out.length, 2)
                    i = end + 2
                    continue
                }
            }

            // ~~删除线~~
            if (i + 1 < n && src[i] == '~' && src[i + 1] == '~') {
                val end = src.indexOf("~~", i + 2)
                if (end > i + 2) {
                    val s = out.length
                    parseInlineInto(src.substring(i + 2, end), out, runs, atts, resolveImage)
                    if (out.length > s) runs += CharRun(CharKind.STRIKE, s, out.length)
                    i = end + 2
                    continue
                }
            }

            // **粗体**
            if (i + 1 < n && src[i] == '*' && src[i + 1] == '*') {
                val end = src.indexOf("**", i + 2)
                if (end > i + 2) {
                    val s = out.length
                    parseInlineInto(src.substring(i + 2, end), out, runs, atts, resolveImage)
                    if (out.length > s) runs += CharRun(CharKind.BOLD, s, out.length)
                    i = end + 2
                    continue
                }
            }

            // *斜体*
            if (src[i] == '*' && i + 1 < n && !src[i + 1].isWhitespace()) {
                val end = src.indexOf('*', i + 1)
                if (end > i + 1 && !src[end - 1].isWhitespace()) {
                    val s = out.length
                    parseInlineInto(src.substring(i + 1, end), out, runs, atts, resolveImage)
                    if (out.length > s) runs += CharRun(CharKind.ITALIC, s, out.length)
                    i = end + 1
                    continue
                }
            }

            // Markdown 链接 [label](url)
            if (src[i] == '[') {
                val closeB = src.indexOf(']', i + 1)
                if (closeB > i + 1 && closeB + 1 < n && src[closeB + 1] == '(') {
                    val closeP = src.indexOf(')', closeB + 2)
                    if (closeP > closeB + 2) {
                        val label = src.substring(i + 1, closeB)
                        val url = src.substring(closeB + 2, closeP).trim()
                        if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                            out.append(label)
                            if (!label.contains(url)) out.append(" (").append(url).append(')')
                            i = closeP + 1
                            continue
                        }
                    }
                }
            }

            // 行内代码 `code`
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
    }

    private fun cleanImageTarget(raw: String): String {
        var s = raw.trim()
        if (s.startsWith('<') && s.endsWith('>') && s.length >= 2) {
            s = s.substring(1, s.length - 1).trim()
        }
        // 去掉可选标题 `path "title"`
        val q = s.indexOf(" \"")
        if (q > 0) s = s.substring(0, q).trim()
        return s.removePrefix("./")
    }

    private fun isLocalImageTarget(target: String): Boolean {
        if (target.isBlank()) return false
        if (target.startsWith("http://", true) || target.startsWith("https://", true) || target.startsWith("data:", true)) return false
        val lower = target.lowercase()
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
            lower.endsWith(".webp") || lower.endsWith(".gif") || lower.endsWith(".bmp") || lower.endsWith(".heic")
    }

    private fun mapHexToPalette(hex: String): Int? {
        val colorInt = runCatching { Color.parseColor(hex) }.getOrNull() ?: return null
        val hsv = FloatArray(3)
        Color.colorToHSV(colorInt, hsv)
        if (hsv[1] < 0.18f || hsv[2] < 0.18f) return null
        var bestIdx = 2
        var bestDist = Float.MAX_VALUE
        val ref = FloatArray(3)
        for (i in PALETTE_RGB.indices) {
            Color.colorToHSV(0xFF000000.toInt() or PALETTE_RGB[i], ref)
            val diff = abs(hsv[0] - ref[0])
            val d = minOf(diff, 360f - diff)
            if (d < bestDist) {
                bestDist = d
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

    private val MD_IMAGE_REGEX = Regex("!\\[([^\\]]*)]\\(([^)]+)\\)")
    private val WIKI_IMAGE_REGEX = Regex("!\\[\\[([^\\]]+)]]")
}
