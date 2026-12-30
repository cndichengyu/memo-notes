package com.memo.notes.editor

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.util.TypedValue
import com.memo.notes.doc.ListKind
import com.memo.notes.doc.ParaAttrs
import com.memo.notes.doc.ParaStyle
import kotlin.math.ceil

/** 编辑器排版参数（尺寸按 iOS 备忘录的 pt 值换算为 sp/dp）。 */
class EditorTheme(context: Context, val dark: Boolean, val fontVersion: Int = AppFonts.configVersion) {
    private val dm = context.resources.displayMetrics

    fun dp(v: Float): Float = v * dm.density
    fun sp(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, dm)

    val bodySize = sp(17f)
    private val titleSize = sp(28f)
    private val headingSize = sp(22f)
    private val subheadingSize = sp(17f)
    private val monoSize = sp(15f)

    // 浅色模式不用纯黑：参考截图里苹果备忘录正文笔画实测约 #303032；安卓的思源黑体比苹方粗，纯黑显得发闷
    val textColor = if (dark) 0xFFFFFFFF.toInt() else 0xFF303032.toInt()
    val secondaryColor = if (dark) 0xFF8D8D93.toInt() else 0xFF8A8A8E.toInt()
    val tint = if (dark) 0xFFFFD426.toInt() else 0xFFE3A80F.toInt()
    val linkColor = if (dark) 0xFFFFD426.toInt() else 0xFFB57F00.toInt()
    val checkStroke = if (dark) 0xFF5A5A5E.toInt() else 0xFFC4C4C7.toInt()
    val quoteBar = if (dark) 0xFF5A5A5E.toInt() else 0xFFCBCBD0.toInt()
    val placeholder = if (dark) 0xFF2C2C2E.toInt() else 0xFFEFEFF2.toInt()
    val tableBorder = if (dark) 0xFF48484A.toInt() else 0xFFD1D1D6.toInt()
    val tableHeaderBg = if (dark) 0xFF1C1C1E.toInt() else 0xFFF7F7F8.toInt()
    // 搜索命中高亮：普通命中柔和淡金底，当前聚焦项醒目暖橙金底，便于上一处/下一处快速扫视
    val findColor = if (dark) 0x7AFFE066.toInt() else 0x80FFE066.toInt()
    val findCurrentColor = if (dark) 0xFFFF9F0A.toInt() else 0xFFFFB300.toInt()

    /** iOS 18 备忘录的 5 种文字颜色：紫、粉、橙、薄荷、蓝 */
    val palette: IntArray = if (dark) intArrayOf(
        0xFFBF5AF2.toInt(), 0xFFFF375F.toInt(), 0xFFFF9F0A.toInt(), 0xFF63E6E2.toInt(), 0xFF0A84FF.toInt()
    ) else intArrayOf(
        0xFFAF52DE.toInt(), 0xFFFF2D55.toInt(), 0xFFF08A24.toInt(), 0xFF00B5AD.toInt(), 0xFF007AFF.toInt()
    )

    /** 高亮背景：同色系浅底 */
    val highlightBg: IntArray = IntArray(palette.size) { i ->
        val c = palette[i]
        val a = if (dark) 0x48 else 0x2A
        (a shl 24) or (c and 0x00FFFFFF)
    }

    val indentUnit = dp(26f)
    val quoteMargin = dp(14f)
    val quoteBarWidth = dp(3f)
    val checkDiameter = dp(21f)
    val imageCorner = dp(10f)
    val imageVPad = dp(6f).toInt()
    val headingSpacing = dp(5f).toInt()

    val regular: Typeface = AppFonts.typeface(400)
    private val bold: Typeface = AppFonts.typeface(700)
    private val mono: Typeface = AppFonts.typeface(400, mono = true)

    fun size(style: ParaStyle): Float = when (style) {
        ParaStyle.TITLE -> titleSize
        ParaStyle.HEADING -> headingSize
        ParaStyle.SUBHEADING -> subheadingSize
        ParaStyle.BODY -> bodySize
        ParaStyle.MONO -> monoSize
    }

    fun typeface(style: ParaStyle): Typeface = when (style) {
        ParaStyle.TITLE, ParaStyle.HEADING, ParaStyle.SUBHEADING -> bold
        ParaStyle.MONO -> mono
        ParaStyle.BODY -> regular
    }

    /** 画列表符号用的画笔（只在 UI 线程使用） */
    val markerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val marginCache = HashMap<Long, Int>()

    /** 段落左侧总缩进：缩进级别 + 引用竖线 + 列表符号位 */
    fun leadingMargin(a: ParaAttrs): Int {
        val key = (a.style.ordinal.toLong() shl 32) or (a.list.ordinal.toLong() shl 16) or
            ((if (a.quote) 1L else 0L) shl 8) or a.indent.toLong()
        return marginCache.getOrPut(key) {
            var m = a.indent * indentUnit
            if (a.quote) m += quoteMargin
            m += listMarkerWidth(a)
            ceil(m).toInt()
        }
    }

    fun listMarkerWidth(a: ParaAttrs): Float {
        val size = size(a.style)
        return when (a.list) {
            ListKind.NONE -> 0f
            ListKind.CHECK -> checkDiameter + dp(10f)
            ListKind.NUMBER -> {
                markerPaint.textSize = size
                markerPaint.typeface = typeface(a.style)
                markerPaint.measureText("00.") + dp(7f)
            }
            ListKind.BULLET, ListKind.DASH -> size * 1.15f
        }
    }
}
