package com.memo.notes.editor

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import android.widget.TextView
import com.memo.notes.doc.Attachment
import com.memo.notes.doc.CharKind
import com.memo.notes.doc.ListKind
import com.memo.notes.doc.NoteDoc
import com.memo.notes.doc.NoteDoc.Companion.OBJ
import com.memo.notes.doc.ParaAttrs
import com.memo.notes.doc.ParaStyle
import java.io.File
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 富文本编辑器（原生 EditText + 自定义 Span）。
 *
 * 性能要点：
 * - 普通打字只检查当前段落的段落 span 是否完好，不做全文扫描；
 * - 只有段落结构变化（回车、跨段删除、粘贴多段）才重建受影响段落的 span，编号只重算所在列表块；
 * - 撤销快照只在“一组输入”开始时生成（停顿 1 秒 / 光标跳转 / 格式操作）；
 * - 图片后台按显示宽度降采样解码。
 */
@SuppressLint("ViewConstructor")
class RichEditText(context: Context, theme: EditorTheme, private val attachmentsDir: File) :
    EditText(context), AttachmentHost {

    interface Listener {
        fun onContentChanged() {}
        fun onFormatChanged(state: FormatState) {}
        fun onHistoryChanged(canUndo: Boolean, canRedo: Boolean) {}
        fun onImageTapped(offset: Int, file: String) {}
        fun onTableTapped(offset: Int, cells: List<List<String>>) {}
        fun onLinkTapped(url: String) {}
    }

    private var currentTheme: EditorTheme = theme
    override val theme: EditorTheme get() = currentTheme

    var listener: Listener? = null

    var readOnly: Boolean = false
        set(v) {
            field = v
            isFocusable = !v
            isFocusableInTouchMode = !v
            isCursorVisible = !v
            if (v) clearFocus()
        }

    private var ready = false
    private var suppress = 0
    private var inEdit = false

    // —— 一次文本变化的上下文（beforeTextChanged 中记录） ——
    private var cStart = 0
    private var cRemoved = 0
    private var cInserted = 0
    private var cRemovedNewline = false
    private var cRemovedChar = '\u0000'
    private var cFirstAttrs = ParaAttrs.BODY
    private var cLastAttrs = ParaAttrs.BODY
    private var cFirstParaEmpty = false
    private var cTyping: Map<CharKind, Int> = emptyMap()

    /** 用户在无选区时点了 B/I/U 等：下次输入生效；值为 null 表示关闭该样式 */
    private val typingOverrides = HashMap<CharKind, Int?>()
    private var lastChangeEnd = -1

    private val history = History()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var findMatches = IntArray(0)
    private var findLen = 0
    private var spacingJitter = false

    /**
     * 触发 TextView.nullLayouts() 重建 DynamicLayout 及其硬件文本块缓存（Editor.mTextDisplayLists），
     * 彻底根治 AOSP DynamicLayout 在多块文本中修改某段字号/行高后，后续文本块 Y 坐标滞留导致的重叠或空洞。
     * 仅在段落字号/样式/附件变更时触发，不影响普通打字性能，也不干扰光标、选区、焦点与输入法组合态。
     */
    private fun forceRelayoutBlocks() {
        if (layout == null) return
        spacingJitter = !spacingJitter
        setLineSpacing(theme.dp(2.5f) + if (spacingJitter) 0.001f else 0f, 1f)
    }


    private fun applyThemeBasics() {
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, theme.bodySize)
        typeface = theme.regular
        setTextColor(theme.textColor)
        setLineSpacing(theme.dp(2.5f), 1f)
        highlightColor = (0x55 shl 24) or (theme.tint and 0xFFFFFF)
        if (Build.VERSION.SDK_INT >= 29) {
            textCursorDrawable = GradientDrawable().apply {
                setColor(theme.tint)
                setSize(theme.dp(2f).toInt(), 0)
            }
        }
    }

    // =====================================================================
    // 文档读写
    // =====================================================================

    fun setDoc(doc: NoteDoc) {
        suppress++
        try {
            setText(DocSpannable.build(doc, this), TextView.BufferType.EDITABLE)
            autoLink(text!!, 0, text!!.length)
            setSelection(0)
        } finally {
            suppress--
        }
        typingOverrides.clear()
        history.reset()
        notifyHistory()
        scheduleFormatUpdate()
    }

    fun snapshot(): NoteDoc = DocSpannable.extract(text!!)

    /** 深浅色或字体设置切换：用新主题重建 span，保留选区与撤销栈 */
    fun applyTheme(newTheme: EditorTheme) {
        if (newTheme.dark == theme.dark && newTheme.fontVersion == theme.fontVersion) return
        val doc = snapshot()
        val a = selectionStart
        val b = selectionEnd
        currentTheme = newTheme
        applyThemeBasics()
        suppress++
        try {
            setText(DocSpannable.build(doc, this), TextView.BufferType.EDITABLE)
            autoLink(text!!, 0, text!!.length)
            val max = (text!!.length - 1).coerceAtLeast(0)
            setSelection(a.coerceIn(0, max), b.coerceIn(0, max))
        } finally {
            suppress--
        }
    }

    // =====================================================================
    // AttachmentHost
    // =====================================================================

    override fun contentWidth(): Int {
        val w = width - totalPaddingLeft - totalPaddingRight
        return if (w > 0) w else resources.displayMetrics.widthPixels - theme.dp(40f).toInt()
    }

    override fun bitmapFor(span: ImageAttachmentSpan, reqWidth: Int): Bitmap? =
        ImageCache.get(File(attachmentsDir, span.file), reqWidth) { bmp -> if (bmp != null) refreshSpan(span) }

    private fun refreshSpan(span: Any) {
        val s = text ?: return
        val st = s.getSpanStart(span)
        if (st < 0) return
        val en = s.getSpanEnd(span)
        val fl = s.getSpanFlags(span)
        s.removeSpan(span)
        s.setSpan(span, st, en, fl)
        forceRelayoutBlocks()
    }

    private var lastLayoutWidth = 0

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != lastLayoutWidth) {
            lastLayoutWidth = w
            // 附件尺寸依赖宽度：宽度变化后重新挂一次触发重排
            post {
                val s = text ?: return@post
                for (sp in s.getSpans(0, s.length, ImageAttachmentSpan::class.java)) refreshSpan(sp)
                for (sp in s.getSpans(0, s.length, TableAttachmentSpan::class.java)) refreshSpan(sp)
            }
        }
    }

    // =====================================================================
    // 文本变化处理
    // =====================================================================

    private val watcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
            if (suppress > 0 || !ready) return
            inEdit = true
            val sp = s as Spanned
            history.onBeforeEdit()
            cStart = start
            cRemoved = count
            cInserted = after
            cRemovedNewline = count > 0 && TextUtils.indexOf(s, '\n', start, start + count) >= 0
            cRemovedChar = if (count == 1) s[start] else '\u0000'
            cFirstAttrs = paraAttrsAt(sp, start)
            cLastAttrs = if (count == 0) cFirstAttrs else paraAttrsAt(sp, start + count)
            cFirstParaEmpty = count == 0 && start < s.length && s[start] == '\n' && (start == 0 || s[start - 1] == '\n')
            cTyping = typingStyleAt(sp, start)
        }

        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
            if (suppress > 0 || !ready) return
            cInserted = count
        }

        override fun afterTextChanged(s: Editable) {
            if (suppress > 0 || !ready) return
            suppress++
            try {
                handleChange(s)
            } finally {
                suppress--
                inEdit = false
            }
            listener?.onContentChanged()
            notifyHistory()
            scheduleFormatUpdate()
        }
    }

    private fun handleChange(s: Editable) {
        var start = cStart
        var insEnd = start + cInserted
        var firstAttrs = cFirstAttrs
        var structural = false

        // 哨兵：缓冲区永远以 '\n' 结尾
        if (s.isEmpty() || s[s.length - 1] != '\n') s.append('\n')
        insEnd = insEnd.coerceAtMost(s.length - 1)

        // 1) 空的列表/引用/缩进段落上按回车：退出该格式；
        //    但清单（ListKind.CHECK）在空白格上换行时保留原空白清单项并继续清单格式（与苹果备忘录一致），
        //    可通过退格键或点按工具栏清单按钮退出清单。
        if (cRemoved == 0 && cInserted == 1 && s[start] == '\n' && cFirstParaEmpty &&
            cFirstAttrs.hasDecoration && cFirstAttrs.list != ListKind.CHECK
        ) {
            s.delete(start, start + 1)
            setParasIn(s, paraStart(s, start), paraEnd(s, start)) { exitAttrs(cFirstAttrs) }
            renumber(s, start, paraEnd(s, start))
            lastChangeEnd = start
            return
        }

        // 2) 退格删掉了图片后面的换行：删除图片本身，而不是把文字并到图片行
        if (cRemoved == 1 && cRemovedChar == '\n' && cInserted == 0 && start > 0 && s[start - 1] == OBJ) {
            s.delete(start - 1, start)
            start -= 1
            insEnd = start
            firstAttrs = cLastAttrs
            structural = true
        }

        // 3) 附件独占一段：在图片行前后直接打字时自动换行
        if (cInserted > 0) {
            if (start > 0 && s[start - 1] == OBJ && s[start] != '\n') {
                s.insert(start, "\n")
                start += 1
                insEnd += 1
                firstAttrs = ParaAttrs.BODY
                structural = true
            }
            if (insEnd < s.length && s[insEnd] == OBJ && insEnd > 0 && s[insEnd - 1] != '\n') {
                s.insert(insEnd, "\n")
                structural = true
            }
        }

        // 4) 段落 span：结构变化时重建受影响段落
        val insertedNewline = TextUtils.indexOf(s, '\n', start, insEnd) >= 0
        val pStart = paraStart(s, start)
        val pEnd = paraEnd(s, insEnd)
        if (structural || cRemovedNewline || insertedNewline || !paraConsistent(s, pStart, pEnd)) {
            val n = countParas(s, pStart, pEnd)
            val tailEmpty = insEnd < s.length && s[insEnd] == '\n'
            rebuildParas(s, pStart, pEnd) { i, ps, pe ->
                when {
                    n == 1 -> firstAttrs
                    i == 0 -> when {
                        pe - ps == 1 && cFirstParaEmpty && firstAttrs.list == ListKind.CHECK -> firstAttrs
                        pe - ps == 1 -> firstAttrs.copy(checked = false)
                        else -> firstAttrs
                    }
                    i == n - 1 -> if (tailEmpty) cLastAttrs.continuation() else cLastAttrs
                    else -> firstAttrs.continuation()
                }
            }
            renumber(s, pStart, pEnd)
        }

        // 5) 新输入文字的字符样式（继承前一个字符 + 用户切换的样式）
        if (insEnd > start) applyTypingStyles(s, start, insEnd)

        // 6) Markdown 式快捷：行首 "- " "* " "1. " 自动转列表
        var linkStart = pStart
        if (cRemoved == 0 && cInserted == 1 && s[start] == ' ' &&
            BaseInputConnection.getComposingSpanStart(s) == -1
        ) {
            val ps = maybeAutoList(s, start)
            if (ps >= 0) {
                linkStart = ps
                insEnd = ps
            }
        }

        // 7) 链接识别（仅当前段落）
        autoLink(s, linkStart.coerceAtMost(s.length), paraEnd(s, insEnd.coerceAtMost(s.length - 1)))
        if (findMatches.isNotEmpty()) clearFind()
        lastChangeEnd = selectionEnd
    }

    private fun exitAttrs(a: ParaAttrs): ParaAttrs = when {
        a.list != ListKind.NONE && a.indent > 0 -> a.copy(indent = a.indent - 1)
        a.list != ListKind.NONE -> a.copy(list = ListKind.NONE, checked = false)
        a.quote -> a.copy(quote = false)
        a.indent > 0 -> a.copy(indent = a.indent - 1)
        else -> a
    }

    private fun maybeAutoList(s: Editable, spacePos: Int): Int {
        val ps = paraStart(s, spacePos)
        if (spacePos - ps !in 1..2) return -1
        val attrs = paraAttrsAt(s, ps)
        if (attrs.list != ListKind.NONE || attrs.style == ParaStyle.TITLE) return -1
        val kind = when (s.subSequence(ps, spacePos).toString()) {
            "-", "–", "—" -> ListKind.DASH
            "*", "•" -> ListKind.BULLET
            "1.", "1．", "1、" -> ListKind.NUMBER
            "[]" -> ListKind.CHECK
            else -> return -1
        }
        s.delete(ps, spacePos + 1)
        setParasIn(s, ps, paraEnd(s, ps)) { it.copy(list = kind, checked = false) }
        renumber(s, ps, paraEnd(s, ps))
        return ps
    }

    // =====================================================================
    // 段落工具
    // =====================================================================

    private fun paraSpanAt(s: Spanned, pos: Int): ParaSpan? {
        val spans = s.getSpans(pos, pos, ParaSpan::class.java)
        if (spans.isEmpty()) return null
        var fallback: ParaSpan? = null
        for (sp in spans) {
            val st = s.getSpanStart(sp)
            val en = s.getSpanEnd(sp)
            if (en <= st) continue
            if (pos in st until en) return sp
            if (en == pos && pos >= s.length) fallback = sp
        }
        return fallback
    }

    private fun paraAttrsAt(s: Spanned, pos: Int): ParaAttrs = paraSpanAt(s, pos)?.attrs ?: ParaAttrs.BODY

    private fun countParas(s: CharSequence, a: Int, b: Int): Int {
        var n = 0
        var p = a
        while (p < b) {
            n++
            p = paraEnd(s, p)
        }
        return n
    }

    private fun paraConsistent(s: Spanned, a: Int, b: Int): Boolean {
        val spans = s.getSpans(a, b, ParaSpan::class.java)
        if (spans.isEmpty()) return false
        if (spans.size == 1) {
            val sp = spans[0]
            return s.getSpanStart(sp) == a && s.getSpanEnd(sp) == b && paraEnd(s, a) == b
        }
        spans.sortBy { s.getSpanStart(it) }
        var expect = a
        for (sp in spans) {
            val st = s.getSpanStart(sp)
            val en = s.getSpanEnd(sp)
            if (st != expect || en <= st || en != paraEnd(s, st)) return false
            expect = en
        }
        return expect == b
    }

    /**
     * 重建 [a, b) 内所有段落的 ParaSpan。被删除的旧 span 若超出该范围，
     * 超出部分的段落按其原属性补回，保证相邻段落不受影响。
     */
    private inline fun rebuildParas(s: Editable, a: Int, b: Int, attrsFor: (Int, Int, Int) -> ParaAttrs) {
        val old = s.getSpans(a, b, ParaSpan::class.java)
        var lo = a
        var hi = b
        for (sp in old) {
            val st = s.getSpanStart(sp)
            val en = s.getSpanEnd(sp)
            if (en > st) {
                lo = min(lo, st)
                hi = max(hi, en)
            }
        }
        val restore = ArrayList<Pair<Int, ParaAttrs>>()
        if (lo < a || hi > b) {
            var p = lo
            while (p < hi) {
                if (p < a || p >= b) {
                    val owner = old.firstOrNull { val st = s.getSpanStart(it); val en = s.getSpanEnd(it); en > st && p in st until en }
                    restore += p to (owner?.attrs ?: ParaAttrs.BODY)
                }
                p = paraEnd(s, p)
            }
        }
        for (sp in old) s.removeSpan(sp)
        var i = 0
        var p = a
        while (p < b) {
            val pe = paraEnd(s, p)
            val attrs = if (isAttachmentPara(s, p, pe)) ParaAttrs.BODY else attrsFor(i, p, pe)
            s.setSpan(ParaSpan(attrs, 0, theme), p, pe, PARA_FLAGS)
            p = pe
            i++
        }
        for ((ps, at) in restore) {
            val pe = paraEnd(s, ps)
            for (sp in s.getSpans(ps, pe, ParaSpan::class.java)) s.removeSpan(sp)
            s.setSpan(ParaSpan(at, 0, theme), ps, pe, PARA_FLAGS)
        }
        forceRelayoutBlocks()
    }

    private fun isAttachmentPara(s: CharSequence, ps: Int, pe: Int) = pe - ps == 2 && s[ps] == OBJ

    /** 对 [a, b) 内每个段落应用变换，只替换真正变化的段落 */
    private inline fun setParasIn(s: Editable, a: Int, b: Int, transform: (ParaAttrs) -> ParaAttrs) {
        var p = a
        val end = max(b, a + 1).coerceAtMost(s.length)
        var changed = false
        while (p < end) {
            val pe = paraEnd(s, p)
            if (!isAttachmentPara(s, p, pe)) {
                val sp = paraSpanAt(s, p)
                val cur = sp?.attrs ?: ParaAttrs.BODY
                val na = transform(cur)
                if (sp == null || na != cur || s.getSpanStart(sp) != p || s.getSpanEnd(sp) != pe) {
                    for (o in s.getSpans(p, pe, ParaSpan::class.java)) s.removeSpan(o)
                    s.setSpan(ParaSpan(na, 0, theme), p, pe, PARA_FLAGS)
                    changed = true
                }
            }
            p = pe
        }
        if (changed) forceRelayoutBlocks()
    }

    /** 重新计算 [a, b) 所在列表块的编号；只替换编号变化的段落 */
    private fun renumber(s: Editable, a: Int, b: Int) {
        var bs = paraStart(s, a.coerceIn(0, s.length))
        while (bs > 0) {
            val prev = paraStart(s, bs - 1)
            val at = paraAttrsAt(s, prev)
            if (at.list == ListKind.NONE && at.indent == 0) break
            bs = prev
        }
        val counters = IntArray(ParaAttrs.MAX_INDENT + 1)
        var p = bs
        while (p < s.length) {
            val pe = paraEnd(s, p)
            val sp = paraSpanAt(s, p) ?: break
            val n = Numbering.next(sp.attrs, counters)
            if (n != sp.number) {
                s.removeSpan(sp)
                s.setSpan(ParaSpan(sp.attrs, n, theme), p, pe, PARA_FLAGS)
            }
            if (p >= b && sp.attrs.list == ListKind.NONE && sp.attrs.indent == 0) break
            p = pe
        }
    }

    // =====================================================================
    // 字符样式
    // =====================================================================

    private fun charStylesAt(s: Spanned, ref: Int): HashMap<CharKind, Int> {
        val m = HashMap<CharKind, Int>()
        if (ref < 0 || ref >= s.length || s[ref] == OBJ) return m
        for (sp in s.getSpans(ref, ref + 1, RichCharSpan::class.java)) {
            if (s.getSpanStart(sp) <= ref && s.getSpanEnd(sp) > ref) m[sp.kind] = sp.value
        }
        return m
    }

    /** 光标处的“打字样式”：段首取后一个字符，否则取前一个字符 */
    private fun typingStyleAt(s: Spanned, pos: Int): Map<CharKind, Int> {
        if (s.isEmpty()) return emptyMap()
        val ps = paraStart(s, pos)
        val ref = when {
            pos > ps -> pos - 1
            pos < s.length && s[pos] != '\n' -> pos
            pos > 0 -> pos - 1
            else -> -1
        }
        return charStylesAt(s, ref)
    }

    private fun effectiveTyping(s: Spanned, pos: Int): Map<CharKind, Int> {
        if (typingOverrides.isEmpty()) return typingStyleAt(s, pos)
        val m = HashMap(typingStyleAt(s, pos))
        for ((k, v) in typingOverrides) if (v == null) m.remove(k) else m[k] = v
        return m
    }

    private fun applyTypingStyles(s: Editable, a: Int, b: Int) {
        val desired: Map<CharKind, Int> = if (typingOverrides.isEmpty()) cTyping else {
            val m = HashMap(cTyping)
            for ((k, v) in typingOverrides) if (v == null) m.remove(k) else m[k] = v
            m
        }
        for (kind in CharKind.entries) setCharStyleRange(s, a, b, kind, desired[kind])
    }

    /** 让 [a, b) 的某类字符样式恰好为 value（null = 移除），并与相邻同值区间合并 */
    private fun setCharStyleRange(s: Editable, a: Int, b: Int, kind: CharKind, value: Int?) {
        if (b <= a) return
        val all = s.getSpans(a, b, RichCharSpan::class.java)
        var hasSame = false
        var hasOther = false
        for (sp in all) {
            if (sp.kind != kind) continue
            if (value != null && sp.value == value && s.getSpanStart(sp) <= a && s.getSpanEnd(sp) >= b) hasSame = true
            else hasOther = true
        }
        if (value == null && !hasOther && !hasSame) return
        if (hasSame && !hasOther) return
        for (sp in all) {
            if (sp.kind != kind) continue
            val st = s.getSpanStart(sp)
            val en = s.getSpanEnd(sp)
            s.removeSpan(sp)
            if (st < a) s.setSpan(newCharSpan(kind, sp.value, theme), st, a, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (en > b) s.setSpan(newCharSpan(kind, sp.value, theme), b, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (value == null) return
        var ns = a
        var ne = b
        for (sp in s.getSpans(a, a, RichCharSpan::class.java)) {
            if (sp.kind == kind && sp.value == value && s.getSpanEnd(sp) == a) {
                ns = min(ns, s.getSpanStart(sp))
                s.removeSpan(sp)
            }
        }
        for (sp in s.getSpans(b, b, RichCharSpan::class.java)) {
            if (sp.kind == kind && sp.value == value && s.getSpanStart(sp) == b) {
                ne = max(ne, s.getSpanEnd(sp))
                s.removeSpan(sp)
            }
        }
        s.setSpan(newCharSpan(kind, value, theme), ns, ne, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun rangeHas(s: Spanned, a: Int, b: Int, kind: CharKind, value: Int = -1): Boolean {
        var end = b
        while (end > a && s[end - 1] == '\n') end--
        if (end <= a) return false
        val ranges = s.getSpans(a, end, RichCharSpan::class.java)
            .filter { it.kind == kind && (value < 0 || it.value == value) }
            .map { s.getSpanStart(it) to s.getSpanEnd(it) }
            .sortedBy { it.first }
        if (ranges.isEmpty()) return false
        var covered = a
        for ((st, en) in ranges) {
            if (st > covered) {
                for (i in covered until st) if (s[i] != '\n') return false
            }
            covered = max(covered, en)
            if (covered >= end) return true
        }
        for (i in covered until end) if (s[i] != '\n') return false
        return true
    }

    /** 选区内统一的值（颜色），不统一返回 -1 */
    private fun uniformValue(s: Spanned, a: Int, b: Int, kind: CharKind): Int {
        val v = s.getSpans(a, b, RichCharSpan::class.java).firstOrNull { it.kind == kind }?.value ?: return -1
        return if (rangeHas(s, a, b, kind, v)) v else -1
    }

    // =====================================================================
    // 链接
    // =====================================================================

    private fun autoLink(s: Editable, a: Int, b: Int) {
        val lo = a.coerceIn(0, s.length)
        val hi = b.coerceIn(lo, s.length)
        for (sp in s.getSpans(lo, hi, LinkSpan::class.java)) s.removeSpan(sp)
        EmojiFallback.apply(s, lo, hi)
        if (hi <= lo) return
        val m = URL.matcher(s)
        m.region(lo, hi)
        while (m.find()) {
            var st = m.start()
            var en = m.end()
            while (en > st && s[en - 1] in TRAIL) en--
            if (en - st < 4) continue
            val raw = s.subSequence(st, en).toString()
            val url = if (raw.startsWith("http", true)) raw else "https://$raw"
            s.setSpan(LinkSpan(url, theme), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    // =====================================================================
    // 选区
    // =====================================================================

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (!ready) return
        val t = text ?: return
        val max = t.length - 1
        if (max >= 0 && (selStart > max || selEnd > max)) {
            setSelection(min(selStart, max).coerceAtLeast(0), min(selEnd, max).coerceAtLeast(0))
            return
        }
        if (suppress == 0 && !inEdit && !(selStart == selEnd && selStart == lastChangeEnd)) {
            typingOverrides.clear()
            history.breakNext = true
        }
        scheduleFormatUpdate()
    }

    private var formatPosted = false
    private val formatRunnable = Runnable {
        formatPosted = false
        listener?.onFormatChanged(currentFormat())
    }

    private fun scheduleFormatUpdate() {
        if (formatPosted || !ready) return
        formatPosted = true
        post(formatRunnable)
    }

    /** 规范化选区：兼容反向选择（selectionStart > selectionEnd）与无焦点时的 -1 */
    private fun selRange(s: CharSequence): Pair<Int, Int> {
        val max = (s.length - 1).coerceAtLeast(0)
        val rawA = selectionStart
        val rawB = selectionEnd
        if (rawA < 0 && rawB < 0) return 0 to 0
        val a = rawA.coerceIn(0, max)
        val b = rawB.coerceIn(0, max)
        return if (a <= b) a to b else b to a
    }

    fun currentFormat(): FormatState {
        val s = text ?: return FormatState()
        val (a, b) = selRange(s)
        val pa = paraAttrsAt(s, a)
        return if (a == b) {
            val t = effectiveTyping(s, a)
            FormatState(
                style = pa.style, list = pa.list, quote = pa.quote, indent = pa.indent,
                bold = CharKind.BOLD in t, italic = CharKind.ITALIC in t,
                underline = CharKind.UNDERLINE in t, strike = CharKind.STRIKE in t,
                color = t[CharKind.COLOR] ?: -1, highlight = t[CharKind.HIGHLIGHT] ?: -1,
                hasSelection = false,
            )
        } else {
            FormatState(
                style = pa.style, list = pa.list, quote = pa.quote, indent = pa.indent,
                bold = rangeHas(s, a, b, CharKind.BOLD), italic = rangeHas(s, a, b, CharKind.ITALIC),
                underline = rangeHas(s, a, b, CharKind.UNDERLINE), strike = rangeHas(s, a, b, CharKind.STRIKE),
                color = uniformValue(s, a, b, CharKind.COLOR), highlight = uniformValue(s, a, b, CharKind.HIGHLIGHT),
                hasSelection = true,
            )
        }
    }

    // =====================================================================
    // 格式命令
    // =====================================================================

    private inline fun command(block: (Editable) -> Unit) {
        val s = text ?: return
        if (readOnly) return
        history.checkpoint()
        suppress++
        try {
            block(s)
        } finally {
            suppress--
        }
        listener?.onContentChanged()
        notifyHistory()
        scheduleFormatUpdate()
    }

    private fun selectedParaRange(s: CharSequence): Pair<Int, Int> {
        var (a, b) = selRange(s)
        if (b > a && s[b - 1] == '\n') b--
        return paraStart(s, a) to paraEnd(s, b)
    }

    fun setParaStyle(style: ParaStyle) = command { s ->
        val (a, b) = selectedParaRange(s)
        setParasIn(s, a, b) { it.copy(style = style) }
        renumber(s, a, b)
    }

    fun toggleList(kind: ListKind) = command { s ->
        val (a, b) = selectedParaRange(s)
        var all = true
        var p = a
        while (p < b) {
            if (!isAttachmentPara(s, p, paraEnd(s, p)) && paraAttrsAt(s, p).list != kind) all = false
            p = paraEnd(s, p)
        }
        setParasIn(s, a, b) {
            if (all) it.copy(list = ListKind.NONE, checked = false)
            else it.copy(list = kind, checked = if (kind == ListKind.CHECK) it.checked && it.list == kind else false,
                style = if (it.style == ParaStyle.TITLE) ParaStyle.BODY else it.style)
        }
        renumber(s, a, b)
    }

    fun toggleQuote() = command { s ->
        val (a, b) = selectedParaRange(s)
        val all = paraAttrsAt(s, a).quote
        setParasIn(s, a, b) { it.copy(quote = !all) }
    }

    fun indent(delta: Int) = command { s ->
        val (a, b) = selectedParaRange(s)
        setParasIn(s, a, b) { it.copy(indent = (it.indent + delta).coerceIn(0, ParaAttrs.MAX_INDENT)) }
        renumber(s, a, b)
    }

    /** B / I / U / S */
    fun toggleChar(kind: CharKind) {
        val s = text ?: return
        val (a, b) = selRange(s)
        if (a == b) {
            val cur = effectiveTyping(s, a)
            typingOverrides[kind] = if (kind in cur) null else 0
            lastChangeEnd = a
            scheduleFormatUpdate()
            return
        }
        val has = rangeHas(s, a, b, kind)
        command { e -> setCharStyleRange(e, a, b, kind, if (has) null else 0) }
    }

    /** 文字颜色；index < 0 清除颜色和高亮 */
    fun setColor(index: Int) {
        val s = text ?: return
        val (a, b) = selRange(s)
        if (a == b) {
            if (index < 0) {
                typingOverrides[CharKind.COLOR] = null
                typingOverrides[CharKind.HIGHLIGHT] = null
            } else if (CharKind.HIGHLIGHT in effectiveTyping(s, a)) {
                typingOverrides[CharKind.HIGHLIGHT] = index
            } else typingOverrides[CharKind.COLOR] = index
            lastChangeEnd = a
            scheduleFormatUpdate()
            return
        }
        command { e ->
            if (index < 0) {
                setCharStyleRange(e, a, b, CharKind.COLOR, null)
                setCharStyleRange(e, a, b, CharKind.HIGHLIGHT, null)
            } else if (rangeHas(e, a, b, CharKind.HIGHLIGHT)) {
                setCharStyleRange(e, a, b, CharKind.HIGHLIGHT, index)
            } else setCharStyleRange(e, a, b, CharKind.COLOR, index)
        }
    }

    fun toggleHighlight(index: Int) {
        val s = text ?: return
        val (a, b) = selRange(s)
        if (a == b) {
            val turningOn = CharKind.HIGHLIGHT !in effectiveTyping(s, a)
            typingOverrides[CharKind.HIGHLIGHT] = if (turningOn) index else null
            if (turningOn) typingOverrides[CharKind.COLOR] = null
            lastChangeEnd = a
            scheduleFormatUpdate()
            return
        }
        val has = rangeHas(s, a, b, CharKind.HIGHLIGHT)
        command { e ->
            setCharStyleRange(e, a, b, CharKind.HIGHLIGHT, if (has) null else index)
            if (!has) setCharStyleRange(e, a, b, CharKind.COLOR, null)
        }
    }

    /** 切换光标所在段落为清单（工具栏的清单按钮） */
    fun toggleChecklist() = toggleList(ListKind.CHECK)

    private fun toggleCheckAt(ps: Int) = command { s ->
        val sp = paraSpanAt(s, ps) ?: return@command
        val pe = paraEnd(s, ps)
        s.removeSpan(sp)
        s.setSpan(ParaSpan(sp.attrs.copy(checked = !sp.attrs.checked), sp.number, theme), ps, pe, PARA_FLAGS)
    }

    // =====================================================================
    // 附件
    // =====================================================================

    /** 在光标处插入附件，附件独占一段，光标移到附件之后 */
    fun insertAttachment(att: Attachment) = command { s ->
        var (a, b) = selRange(s)
        if (b > a) s.delete(a, b)
        a = a.coerceAtMost((s.length - 1).coerceAtLeast(0))
        val ps = paraStart(s, a)
        val here = paraAttrsAt(s, a)
        val lead = a > ps
        val ins = (if (lead) "\n" else "") + OBJ + "\n"
        s.insert(a, ins)
        val objPos = a + if (lead) 1 else 0
        val end = a + ins.length
        val pe = paraEnd(s, end)
        rebuildParas(s, ps, pe) { _, p, pEnd ->
            when {
                p == ps -> here
                pEnd - p == 1 -> here.continuation()
                else -> here
            }
        }
        s.setSpan(DocSpannable.attachmentSpan(att, this), objPos, objPos + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        renumber(s, ps, pe)
        setSelection(end.coerceAtMost(s.length - 1))
    }

    fun updateTable(offset: Int, cells: List<List<String>>) = command { s ->
        val old = s.getSpans(offset, offset + 1, TableAttachmentSpan::class.java).firstOrNull() ?: return@command
        s.removeSpan(old)
        s.setSpan(TableAttachmentSpan(cells, this), offset, offset + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        forceRelayoutBlocks()
    }

    /** 按文档先后顺序返回当前所有图片附件的 (字符偏移, 文件名) */
    fun imageAttachments(): List<Pair<Int, String>> {
        val s = text ?: return emptyList()
        return s.getSpans(0, s.length, ImageAttachmentSpan::class.java)
            .map { s.getSpanStart(it) to it.file }
            .filter { it.first >= 0 }
            .sortedBy { it.first }
    }

    fun deleteAttachment(offset: Int) = command { s ->
        if (offset !in 0 until s.length || s[offset] != OBJ) return@command
        val end = if (offset + 1 < s.length - 1 && s[offset + 1] == '\n') offset + 2 else offset + 1
        s.delete(offset, end)
        val ps = paraStart(s, offset.coerceAtMost(s.length - 1))
        val pe = paraEnd(s, ps)
        val keep = paraAttrsAt(s, ps)
        if (!paraConsistent(s, ps, pe)) rebuildParas(s, ps, pe) { _, _, _ -> keep }
        renumber(s, ps, pe)
    }

    // =====================================================================
    // 触摸：勾选框 / 图片 / 表格 / 链接
    // =====================================================================

    private class Hit(val type: Int, val offset: Int, val url: String? = null)

    private var gesture: Hit? = null
    private var downX = 0f
    private var downY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gesture = hitTest(e.x, e.y)
                if (gesture != null) {
                    downX = e.x
                    downY = e.y
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> if (gesture != null) {
                if (abs(e.x - downX) > touchSlop || abs(e.y - downY) > touchSlop) gesture = Hit(0, -1)
                return true
            }
            MotionEvent.ACTION_UP -> gesture?.let { g ->
                gesture = null
                perform(g)
                return true
            }
            MotionEvent.ACTION_CANCEL -> if (gesture != null) {
                gesture = null
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    private fun perform(h: Hit) {
        val s = text ?: return
        when (h.type) {
            HIT_CHECK -> toggleCheckAt(h.offset)
            HIT_IMAGE -> s.getSpans(h.offset, h.offset + 1, ImageAttachmentSpan::class.java).firstOrNull()
                ?.let { listener?.onImageTapped(h.offset, it.file) }
            HIT_TABLE -> s.getSpans(h.offset, h.offset + 1, TableAttachmentSpan::class.java).firstOrNull()
                ?.let { listener?.onTableTapped(h.offset, it.cells) }
            HIT_LINK -> h.url?.let { listener?.onLinkTapped(it) }
        }
    }

    private fun hitTest(x: Float, y: Float): Hit? {
        val l = layout ?: return null
        val s = text ?: return null
        val yy = (y - totalPaddingTop + scrollY).toInt()
        val xx = x - totalPaddingLeft + scrollX
        if (yy < 0 || yy > l.height) return null
        val line = l.getLineForVertical(yy)
        val lineStart = l.getLineStart(line)
        val ps = paraStart(s, lineStart)
        if (ps == lineStart && !readOnly) {
            val sp = paraSpanAt(s, ps)
            if (sp != null && sp.attrs.list == ListKind.CHECK) {
                var left = sp.attrs.indent * theme.indentUnit
                if (sp.attrs.quote) left += theme.quoteMargin
                val right = left + theme.checkDiameter + theme.dp(8f)
                if (xx >= left - theme.dp(10f) && xx <= right) return Hit(HIT_CHECK, ps)
            }
        }
        if (lineStart < s.length && s[lineStart] == OBJ) {
            val left = l.getLineLeft(line)
            val right = l.getLineRight(line)
            if (xx in left..right) {
                if (s.getSpans(lineStart, lineStart + 1, ImageAttachmentSpan::class.java).isNotEmpty()) return Hit(HIT_IMAGE, lineStart)
                if (!readOnly && s.getSpans(lineStart, lineStart + 1, TableAttachmentSpan::class.java).isNotEmpty()) return Hit(HIT_TABLE, lineStart)
            }
        }
        if (!hasFocus() && xx <= l.getLineRight(line)) {
            val off = l.getOffsetForHorizontal(line, xx)
            for (sp in s.getSpans(off, off, LinkSpan::class.java)) {
                val st = s.getSpanStart(sp)
                val en = s.getSpanEnd(sp)
                if (off in st..en) return Hit(HIT_LINK, st, sp.url)
            }
        }
        return null
    }

    // =====================================================================
    // 键盘：段首退格先去掉列表/引用/缩进
    // =====================================================================

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val ic = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(ic, true) {
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength == 1 && afterLength == 0 && backspaceAtParaStart()) return true
                return super.deleteSurroundingText(beforeLength, afterLength)
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_DEL && event.action == KeyEvent.ACTION_DOWN && backspaceAtParaStart()) return true
                return super.sendKeyEvent(event)
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DEL && backspaceAtParaStart()) return true
        return super.onKeyDown(keyCode, event)
    }

    private fun backspaceAtParaStart(): Boolean {
        val s = text ?: return false
        val a = selectionStart
        if (a != selectionEnd || a < 0) return false
        if (paraStart(s, a) != a) return false
        val at = paraAttrsAt(s, a)
        if (!at.hasDecoration) return false
        command { e -> setParasIn(e, a, paraEnd(e, a)) { exitAttrs(it) }; renumber(e, a, paraEnd(e, a)) }
        return true
    }

    // =====================================================================
    // 复制粘贴：应用内复制保留格式，外部内容按纯文本粘贴
    // =====================================================================

    override fun onTextContextMenuItem(id: Int): Boolean {
        val s = text ?: return super.onTextContextMenuItem(id)
        when (id) {
            android.R.id.copy, android.R.id.cut -> {
                val (a, b) = selRange(s)
                if (b > a) clipFragment = DocSpannable.extract(s, a, b)
            }
            android.R.id.paste -> {
                val frag = clipFragment
                val cm = context.getSystemService(ClipboardManager::class.java)
                val item = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                val clip = item?.coerceToText(context)?.toString()
                if (frag != null && clip == frag.text) {
                    pasteFragment(frag)
                    return true
                }
                val html = item?.htmlText?.takeIf { it.isNotBlank() }
                if (html != null) {
                    val imported = runCatching { com.memo.notes.doc.RichTextImporter.fromHtml(html) }.getOrNull()
                    if (imported != null && !imported.isBlank) {
                        pasteFragment(imported)
                        return true
                    }
                }
                return super.onTextContextMenuItem(android.R.id.pasteAsPlainText)
            }
        }
        return super.onTextContextMenuItem(id)
    }

    private fun pasteFragment(frag: NoteDoc) = command { s ->
        val (a, b) = selRange(s)
        val here = paraAttrsAt(s, a)
        s.replace(a, b, frag.text)
        val end = a + frag.text.length
        val ps = paraStart(s, a)
        val pe = paraEnd(s, end)
        rebuildParas(s, ps, pe) { i, _, _ ->
            if (i == 0) here else frag.paras.getOrElse(i) { ParaAttrs.BODY }
        }
        for (r in frag.runs) {
            s.setSpan(newCharSpan(r.kind, r.value, theme), a + r.start, a + r.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        for (att in frag.attachments) {
            val o = a + att.offset
            if (o < s.length && s[o] == OBJ) s.setSpan(DocSpannable.attachmentSpan(att, this), o, o + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        renumber(s, ps, pe)
        autoLink(s, ps, pe)
        setSelection(end.coerceAtMost(s.length - 1))
    }

    // =====================================================================
    // 撤销 / 重做
    // =====================================================================

    private class Snap(val doc: NoteDoc, val selStart: Int, val selEnd: Int)

    private inner class History {
        val undo = ArrayList<Snap>()
        val redo = ArrayList<Snap>()
        var lastEdit = 0L
        var breakNext = true

        fun capture(): Snap {
            val s = text!!
            val (a, b) = selRange(s)
            return Snap(DocSpannable.extract(s), a, b)
        }

        fun onBeforeEdit() {
            val now = SystemClock.uptimeMillis()
            if (breakNext || now - lastEdit > 1000) push(capture())
            breakNext = false
            lastEdit = now
            redo.clear()
        }

        fun checkpoint() {
            push(capture())
            redo.clear()
            breakNext = true
        }

        fun push(s: Snap) {
            undo.add(s)
            if (undo.size > 100) undo.removeAt(0)
        }

        fun reset() {
            undo.clear()
            redo.clear()
            breakNext = true
        }
    }

    val canUndo get() = history.undo.isNotEmpty()
    val canRedo get() = history.redo.isNotEmpty()

    fun undo() {
        if (history.undo.isEmpty()) return
        history.redo.add(history.capture())
        restore(history.undo.removeAt(history.undo.lastIndex))
    }

    fun redo() {
        if (history.redo.isEmpty()) return
        history.undo.add(history.capture())
        restore(history.redo.removeAt(history.redo.lastIndex))
    }

    private fun restore(snap: Snap) {
        suppress++
        try {
            setText(DocSpannable.build(snap.doc, this), TextView.BufferType.EDITABLE)
            val s = text!!
            autoLink(s, 0, s.length)
            val max = s.length - 1
            setSelection(snap.selStart.coerceIn(0, max), snap.selEnd.coerceIn(0, max))
        } finally {
            suppress--
        }
        history.breakNext = true
        typingOverrides.clear()
        listener?.onContentChanged()
        notifyHistory()
        scheduleFormatUpdate()
    }

    private fun notifyHistory() {
        listener?.onHistoryChanged(canUndo, canRedo)
    }

    // =====================================================================
    // 在备忘录中查找
    // =====================================================================

    fun find(query: String): Int {
        val s = text ?: return 0
        for (sp in s.getSpans(0, s.length, FindSpan::class.java)) s.removeSpan(sp)
        findMatches = IntArray(0)
        findLen = query.length
        if (query.isBlank()) return 0
        val out = ArrayList<Int>()
        var i = s.indexOf(query, startIndex = 0, ignoreCase = true)
        while (i >= 0 && i + query.length <= s.length && out.size < 2000) {
            out += i
            s.setSpan(FindSpan(theme.findColor), i, i + query.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            i = s.indexOf(query, startIndex = i + query.length, ignoreCase = true)
        }
        findMatches = out.toIntArray()
        return out.size
    }

    fun focusFindMatch(index: Int) {
        val s = text ?: return
        if (index !in findMatches.indices) return
        for (sp in s.getSpans(0, s.length, FindSpan::class.java)) s.removeSpan(sp)
        findMatches.forEachIndexed { i, off ->
            if (off >= 0 && off + findLen <= s.length) {
                s.setSpan(FindSpan(if (i == index) theme.findCurrentColor else theme.findColor), off, off + findLen, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        val target = findMatches[index]
        if (target in 0..s.length) revealOffset(target)
    }

    fun clearFind() {
        val s = text ?: return
        for (sp in s.getSpans(0, s.length, FindSpan::class.java)) s.removeSpan(sp)
        findMatches = IntArray(0)
    }

    fun revealOffset(off: Int) {
        val l = layout ?: return
        val s = text ?: return
        val line = l.getLineForOffset(off.coerceIn(0, s.length))
        val lineTopInEdit = l.getLineTop(line) + totalPaddingTop
        // 优先平滑滚动外层 NestedScrollView，使命中行舒适停在屏幕上部 1/3 处（避开顶部悬浮查找栏）
        var scroller: androidx.core.widget.NestedScrollView? = null
        var yInScroller = lineTopInEdit
        var cur: android.view.View = this
        while (true) {
            val p = cur.parent as? android.view.View ?: break
            yInScroller += cur.top
            if (p is androidx.core.widget.NestedScrollView) {
                scroller = p
                break
            }
            cur = p
        }
        if (scroller != null && scroller.height > 0) {
            val topSafeOffset = maxOf((scroller.height * 0.34f).toInt(), theme.dp(170f).toInt())
            val targetY = (yInScroller - topSafeOffset).coerceAtLeast(0)
            scroller.smoothScrollTo(0, targetY)
            return
        }
        val pad = theme.dp(120f).toInt()
        requestRectangleOnScreen(Rect(0, lineTopInEdit - pad, width, l.getLineBottom(line) + totalPaddingTop + pad), false)
    }

    fun moveCursorToEnd() {
        val s = text ?: return
        setSelection((s.length - 1).coerceAtLeast(0))
    }

    // 放在所有属性声明之后：Kotlin 按声明顺序初始化
    /** 编辑框高度总是不小于正文（由 EditorColumn 保证），所以从不需要内部滚动，滚动统一交给外层 */
    override fun scrollTo(x: Int, y: Int) {
        super.scrollTo(0, 0)
    }

    init {
        background = null
        gravity = Gravity.TOP or Gravity.START
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        setHorizontallyScrolling(false)
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isSaveEnabled = false
        includeFontPadding = false
        setEditableFactory(object : Editable.Factory() {
            override fun newEditable(source: CharSequence): Editable =
                source as? SpannableStringBuilder ?: SpannableStringBuilder(source)
        })
        applyThemeBasics()
        addTextChangedListener(watcher)
        ready = true
        setDoc(NoteDoc.empty())
    }

    companion object {
        private const val HIT_CHECK = 1
        private const val HIT_IMAGE = 2
        private const val HIT_TABLE = 3
        private const val HIT_LINK = 4

        private val TRAIL = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '\'', '"')

        private val URL: Pattern = Pattern.compile(
            "(?i)(?:https?://|www\\.)[\\x21-\\x7E&&[^<>\"]]+" +
                "|\\b[a-z0-9][a-z0-9-]*(?:\\.[a-z0-9-]+)*\\.(?:com|cn|net|org|io|dev|app|edu|gov|me|co|ai|info|top|xyz|tech)\\b(?:/[\\x21-\\x7E&&[^<>\"]]*)?"
        )

        /** 进程内“富文本剪贴板”：应用内复制粘贴保留格式 */
        private var clipFragment: NoteDoc? = null

        fun paraStart(s: CharSequence, pos: Int): Int =
            if (pos <= 0) 0 else TextUtils.lastIndexOf(s, '\n', pos - 1) + 1

        fun paraEnd(s: CharSequence, pos: Int): Int {
            val i = TextUtils.indexOf(s, '\n', pos.coerceAtLeast(0))
            return if (i < 0) s.length else i + 1
        }
    }
}
