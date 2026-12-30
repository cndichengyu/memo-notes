package com.memo.notes.editor

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.CharacterStyle
import android.text.style.LeadingMarginSpan
import android.text.style.LineHeightSpan
import android.text.style.MetricAffectingSpan
import android.text.style.ReplacementSpan
import android.text.style.UpdateAppearance
import com.memo.notes.doc.CharKind
import com.memo.notes.doc.ListKind
import com.memo.notes.doc.ParaAttrs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 段落 span 的标志：段落边界 + 高优先级（保证先应用字号，再叠加粗体等字符样式） */
const val PARA_FLAGS = Spanned.SPAN_PARAGRAPH or (200 shl Spanned.SPAN_PRIORITY_SHIFT)

/**
 * 一个段落只挂一个 ParaSpan：
 * 字号/字体（MetricAffectingSpan）+ 缩进与列表符号/勾选框/引用竖线（LeadingMarginSpan）+ 段后间距（LineHeightSpan）。
 * 不可变：属性或编号变化时整体替换，从而触发 DynamicLayout 局部重排与重绘。
 */
class ParaSpan(
    val attrs: ParaAttrs,
    val number: Int,
    private val theme: EditorTheme,
) : MetricAffectingSpan(), LeadingMarginSpan, LineHeightSpan {

    private val margin = theme.leadingMargin(attrs)

    override fun updateMeasureState(tp: TextPaint) = apply(tp)
    override fun updateDrawState(tp: TextPaint) = apply(tp)

    private fun apply(tp: TextPaint) {
        tp.textSize = theme.size(attrs.style)
        tp.typeface = theme.typeface(attrs.style)
    }

    override fun getLeadingMargin(first: Boolean): Int = margin

    override fun drawLeadingMargin(
        c: Canvas, p: Paint, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int,
        text: CharSequence, start: Int, end: Int, first: Boolean, layout: Layout?,
    ) {
        val rtl = dir < 0
        var pos = x + dir * attrs.indent * theme.indentUnit
        if (attrs.quote) {
            val sp = theme.shapePaint
            sp.style = Paint.Style.FILL
            sp.color = theme.quoteBar
            val l = if (rtl) pos - theme.quoteBarWidth else pos
            val r = l + theme.quoteBarWidth
            c.drawRoundRect(l, top.toFloat(), r, bottom.toFloat(), theme.quoteBarWidth / 2, theme.quoteBarWidth / 2, sp)
            pos += dir * theme.quoteMargin
        }
        if (!first || attrs.list == ListKind.NONE) return
        val size = theme.size(attrs.style)
        when (attrs.list) {
            ListKind.CHECK -> drawCheck(c, pos, rtl, baseline, size)
            else -> {
                val mp = theme.markerPaint
                mp.set(p)
                mp.textSize = size
                mp.typeface = theme.typeface(attrs.style)
                mp.color = theme.textColor
                val s = when (attrs.list) {
                    ListKind.BULLET -> "•"
                    ListKind.DASH -> "–"
                    else -> "$number."
                }
                if (rtl) {
                    mp.textAlign = Paint.Align.RIGHT
                    c.drawText(s, pos, baseline.toFloat(), mp)
                } else {
                    mp.textAlign = Paint.Align.LEFT
                    c.drawText(s, pos + (if (attrs.list == ListKind.NUMBER) 0f else size * 0.05f), baseline.toFloat(), mp)
                }
            }
        }
    }

    private fun drawCheck(c: Canvas, pos: Float, rtl: Boolean, baseline: Int, size: Float) {
        val d = theme.checkDiameter
        val r = d / 2f
        val cx = if (rtl) pos - r else pos + r
        val cy = baseline - size * 0.36f
        val sp = theme.shapePaint
        if (attrs.checked) {
            sp.style = Paint.Style.FILL
            sp.color = theme.tint
            c.drawCircle(cx, cy, r, sp)
            sp.style = Paint.Style.STROKE
            sp.strokeWidth = theme.dp(1.9f)
            sp.strokeCap = Paint.Cap.ROUND
            sp.strokeJoin = Paint.Join.ROUND
            sp.color = if (theme.dark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            val path = checkPath
            path.reset()
            path.moveTo(cx - r * 0.42f, cy + r * 0.02f)
            path.lineTo(cx - r * 0.12f, cy + r * 0.32f)
            path.lineTo(cx + r * 0.45f, cy - r * 0.32f)
            c.drawPath(path, sp)
        } else {
            sp.style = Paint.Style.STROKE
            sp.strokeWidth = theme.dp(1.5f)
            sp.color = theme.checkStroke
            c.drawCircle(cx, cy, r - sp.strokeWidth / 2, sp)
        }
    }

    override fun chooseHeight(
        text: CharSequence, start: Int, end: Int, spanstartv: Int, lineHeight: Int,
        fm: Paint.FontMetricsInt,
    ) {
        if (!attrs.style.isHeading) return
        val spanned = text as? Spanned ?: return
        if (end == spanned.getSpanEnd(this)) {
            fm.descent += theme.headingSpacing
            fm.bottom += theme.headingSpacing
        }
    }

    private companion object {
        val checkPath = Path()
    }
}

/** 编辑器自己的字符样式（与粘贴进来的外部 span 区分） */
interface RichCharSpan {
    val kind: CharKind
    val value: Int
}

class BoldSpan : MetricAffectingSpan(), RichCharSpan {
    override val kind get() = CharKind.BOLD
    override val value get() = 0
    override fun updateMeasureState(tp: TextPaint) = apply(tp)
    override fun updateDrawState(tp: TextPaint) = apply(tp)
    private fun apply(tp: TextPaint) {
        val old = tp.typeface ?: Typeface.DEFAULT
        val want = old.style or Typeface.BOLD
        val tf = Typeface.create(old, want)
        if (tf.style and Typeface.BOLD == 0) tp.isFakeBoldText = true
        tp.typeface = tf
    }
}

class ItalicSpan : MetricAffectingSpan(), RichCharSpan {
    override val kind get() = CharKind.ITALIC
    override val value get() = 0
    override fun updateMeasureState(tp: TextPaint) = apply(tp)
    override fun updateDrawState(tp: TextPaint) = apply(tp)
    private fun apply(tp: TextPaint) {
        val old = tp.typeface ?: Typeface.DEFAULT
        val tf = Typeface.create(old, old.style or Typeface.ITALIC)
        if (tf.style and Typeface.ITALIC == 0) tp.textSkewX = -0.22f
        tp.typeface = tf
    }
}

class UnderlineSpan2 : CharacterStyle(), UpdateAppearance, RichCharSpan {
    override val kind get() = CharKind.UNDERLINE
    override val value get() = 0
    override fun updateDrawState(tp: TextPaint) {
        tp.isUnderlineText = true
    }
}

class StrikeSpan : CharacterStyle(), UpdateAppearance, RichCharSpan {
    override val kind get() = CharKind.STRIKE
    override val value get() = 0
    override fun updateDrawState(tp: TextPaint) {
        tp.isStrikeThruText = true
    }
}

class ColorSpan(override val value: Int, private val theme: EditorTheme) : CharacterStyle(), UpdateAppearance, RichCharSpan {
    override val kind get() = CharKind.COLOR
    override fun updateDrawState(tp: TextPaint) {
        tp.color = theme.palette[value.coerceIn(0, theme.palette.lastIndex)]
    }
}

class HighlightSpan(override val value: Int, private val theme: EditorTheme) : CharacterStyle(), UpdateAppearance, RichCharSpan {
    override val kind get() = CharKind.HIGHLIGHT
    override fun updateDrawState(tp: TextPaint) {
        val i = value.coerceIn(0, theme.palette.lastIndex)
        tp.bgColor = theme.highlightBg[i]
        tp.color = theme.palette[i]
    }
}

fun newCharSpan(kind: CharKind, value: Int, theme: EditorTheme): Any = when (kind) {
    CharKind.BOLD -> BoldSpan()
    CharKind.ITALIC -> ItalicSpan()
    CharKind.UNDERLINE -> UnderlineSpan2()
    CharKind.STRIKE -> StrikeSpan()
    CharKind.COLOR -> ColorSpan(value, theme)
    CharKind.HIGHLIGHT -> HighlightSpan(value, theme)
}

/** 自动识别的链接（不持久化，加载时重新识别） */
class LinkSpan(val url: String, private val theme: EditorTheme) : CharacterStyle(), UpdateAppearance {
    override fun updateDrawState(tp: TextPaint) {
        tp.color = theme.linkColor
        tp.isUnderlineText = true
    }
}

/** “在备忘录中查找”的命中高亮（不持久化） */
class FindSpan(color: Int) : BackgroundColorSpan(color)

/** 编辑器给附件 span 提供的上下文 */
interface AttachmentHost {
    val theme: EditorTheme
    /** 可用于附件的内容宽度（px） */
    fun contentWidth(): Int
    fun bitmapFor(span: ImageAttachmentSpan, reqWidth: Int): Bitmap?
}

/** 图片附件：占一个 OBJ 字符，独占一个段落 */
class ImageAttachmentSpan(
    val file: String,
    val imgWidth: Int,
    val imgHeight: Int,
    private val host: AttachmentHost,
) : ReplacementSpan() {

    private val rect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    private var shaderFor: Bitmap? = null

    fun displaySize(): Pair<Int, Int> {
        val avail = host.contentWidth().coerceAtLeast(1)
        val w0 = imgWidth.coerceAtLeast(1)
        val h0 = imgHeight.coerceAtLeast(1)
        // 小图按原尺寸（dp 换算），大图撑满宽度；限制极端长图高度
        val natural = host.theme.dp(w0.toFloat() / 2f).roundToInt()
        val w = min(avail, max(natural, min(avail, host.theme.dp(120f).roundToInt())))
        var h = (w.toFloat() * h0 / w0).roundToInt()
        val maxH = (avail * 2.2f).roundToInt()
        if (h > maxH) h = maxH
        return w to h.coerceAtLeast(1)
    }

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        val (w, h) = displaySize()
        if (fm != null) {
            val pad = host.theme.imageVPad
            fm.ascent = -(h + pad)
            fm.top = fm.ascent
            fm.descent = pad
            fm.bottom = pad
        }
        return w
    }

    override fun draw(
        canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float,
        top: Int, y: Int, bottom: Int, paint: Paint,
    ) {
        val (w, h) = displaySize()
        rect.set(x, (y - h).toFloat(), x + w, y.toFloat())
        val r = host.theme.imageCorner
        val bmp = host.bitmapFor(this, w)
        if (bmp == null) {
            this.paint.shader = null
            this.paint.color = host.theme.placeholder
            canvas.drawRoundRect(rect, r, r, this.paint)
            return
        }
        if (shaderFor !== bmp) {
            this.paint.shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            shaderFor = bmp
        }
        // 超长截图被限制高度时优先顶部对齐，方便直接浏览长截图开头内容；普通图片居中裁剪
        val scale = max(w.toFloat() / bmp.width, h.toFloat() / bmp.height)
        val dx = x + (w - bmp.width * scale) / 2f
        val isTallClipped = bmp.height * scale > h * 1.12f || imgHeight.toFloat() / imgWidth.coerceAtLeast(1) > 2.25f
        val dy = if (isTallClipped) (y - h).toFloat() else (y - h) + (h - bmp.height * scale) / 2f
        matrix.setScale(scale, scale)
        matrix.postTranslate(dx, dy)
        this.paint.shader?.setLocalMatrix(matrix)
        this.paint.color = 0xFFFFFFFF.toInt()
        canvas.drawRoundRect(rect, r, r, this.paint)
    }
}

/** 表格附件：在正文中直接绘制网格，点按后在表格编辑面板中修改 */
class TableAttachmentSpan(
    val cells: List<List<String>>,
    private val host: AttachmentHost,
) : ReplacementSpan() {

    private val cellPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var cachedWidth = -1
    private var cachedDark: Boolean? = null
    private var layouts: List<List<StaticLayout>> = emptyList()
    private var rowHeights = IntArray(0)
    private val pad get() = host.theme.dp(8f)

    private val rows get() = cells.size
    private val cols get() = cells.maxOfOrNull { it.size } ?: 0

    private fun ensureLayout(width: Int) {
        val t = host.theme
        if (width == cachedWidth && t.dark == cachedDark) return
        cachedWidth = width
        cachedDark = t.dark
        cellPaint.textSize = t.bodySize * 0.94f
        cellPaint.color = t.textColor
        cellPaint.typeface = t.regular
        val colW = if (cols == 0) 0 else width / cols
        val inner = (colW - 2 * pad).roundToInt().coerceAtLeast(1)
        rowHeights = IntArray(rows)
        layouts = cells.mapIndexed { r, row ->
            (0 until cols).map { c ->
                val s = row.getOrElse(c) { "" }
                cellPaint.isFakeBoldText = r == 0
                StaticLayout.Builder.obtain(s, 0, s.length, TextPaint(cellPaint), inner)
                    .setIncludePad(false)
                    .build()
            }.also { ls ->
                val h = ls.maxOfOrNull { it.height } ?: 0
                rowHeights[r] = max(h, (cellPaint.textSize * 1.3f).roundToInt()) + (2 * pad).roundToInt()
            }
        }
    }

    private fun totalHeight(): Int = rowHeights.sum()

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        val w = host.contentWidth().coerceAtLeast(1)
        ensureLayout(w)
        if (fm != null) {
            val p = host.theme.imageVPad
            fm.ascent = -(totalHeight() + p)
            fm.top = fm.ascent
            fm.descent = p
            fm.bottom = p
        }
        return w
    }

    override fun draw(
        canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float,
        top: Int, y: Int, bottom: Int, paint: Paint,
    ) {
        val w = host.contentWidth().coerceAtLeast(1)
        ensureLayout(w)
        val t = host.theme
        val h = totalHeight()
        val top0 = (y - h).toFloat()
        val colW = if (cols == 0) 0f else w.toFloat() / cols
        // 表头底色
        if (rows > 0) {
            linePaint.style = Paint.Style.FILL
            linePaint.color = t.tableHeaderBg
            canvas.drawRect(x, top0, x + w, top0 + rowHeights[0], linePaint)
        }
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = t.dp(1f)
        linePaint.color = t.tableBorder
        var yy = top0
        for (r in 0 until rows) {
            val rowLayouts = layouts.getOrNull(r) ?: continue
            for (c in 0 until cols) {
                val l = rowLayouts.getOrNull(c) ?: continue
                canvas.save()
                canvas.translate(x + c * colW + pad, yy + pad)
                l.draw(canvas)
                canvas.restore()
            }
            yy += rowHeights[r]
            if (r < rows - 1) canvas.drawLine(x, yy, x + w, yy, linePaint)
        }
        for (c in 1 until cols) {
            val xx = x + c * colW
            canvas.drawLine(xx, top0, xx, top0 + h, linePaint)
        }
        canvas.drawRoundRect(x + 0.5f, top0 + 0.5f, x + w - 0.5f, top0 + h - 0.5f, t.dp(6f), t.dp(6f), linePaint)
    }
}
