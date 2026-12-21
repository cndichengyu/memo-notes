package com.memo.notes.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.memo.notes.NotesApp
import com.memo.notes.doc.CharKind
import com.memo.notes.doc.ListKind
import com.memo.notes.doc.ParaStyle
import com.memo.notes.editor.FormatState
import com.memo.notes.editor.RichEditText
import com.memo.notes.ui.components.GlassCircle
import com.memo.notes.ui.components.Ic
import com.memo.notes.ui.components.Icon
import com.memo.notes.ui.components.LiquidGlass
import com.memo.notes.ui.components.T
import com.memo.notes.ui.components.pressScale
import com.memo.notes.ui.theme.LocalIos

/** iOS 18 的五种颜色（与编辑器调色板一致） */
fun paletteColors(dark: Boolean): List<Color> = if (dark) listOf(
    Color(0xFFBF5AF2), Color(0xFFFF375F), Color(0xFFFF9F0A), Color(0xFF63E6E2), Color(0xFF0A84FF)
) else listOf(
    Color(0xFFAF52DE), Color(0xFFFF2D55), Color(0xFFF08A24), Color(0xFF00B5AD), Color(0xFF007AFF)
)

/** “Aa” 格式面板：替代键盘位置显示 */
@Composable
fun FormatPanel(state: FormatState, editor: RichEditText?, height: Dp, onClose: () -> Unit) {
    val c = LocalIos.current
    val prefs = NotesApp.instance.prefs
    var showColors by remember { mutableStateOf(false) }
    var lastColor by remember { mutableIntStateOf(prefs.getInt("lastColor", 2)) }
    val colors = paletteColors(c.dark)

    val lg = LiquidGlass.enabled
    val panelShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .height(height)
            .clip(panelShape)
            .background(c.panelBg)
            .then(
                if (lg) {
                    Modifier.border(
                        width = 1.dp,
                        brush = Brush.verticalGradient(
                            0f to Color.White.copy(alpha = if (c.dark) 0.28f else 0.85f),
                            0.2f to Color.White.copy(alpha = 0.04f),
                            1f to Color.Transparent,
                        ),
                        shape = panelShape,
                    )
                } else Modifier
            )
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("格式", size = 20.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
            GlassCircle(Ic.Xmark, size = 34.dp, iconSize = 15.dp, onClick = onClose)
        }
        Spacer(Modifier.height(14.dp))

        // 段落样式
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StyleChip("标题", 22.sp, FontWeight.Bold, null, state.style == ParaStyle.TITLE) { editor?.setParaStyle(ParaStyle.TITLE) }
            StyleChip("小标题", 18.sp, FontWeight.Bold, null, state.style == ParaStyle.HEADING) { editor?.setParaStyle(ParaStyle.HEADING) }
            StyleChip("副标题", 15.sp, FontWeight.Bold, null, state.style == ParaStyle.SUBHEADING) { editor?.setParaStyle(ParaStyle.SUBHEADING) }
            StyleChip("正文", 15.sp, FontWeight.Normal, null, state.style == ParaStyle.BODY) { editor?.setParaStyle(ParaStyle.BODY) }
            StyleChip("等宽", 14.sp, FontWeight.Normal, FontFamily.Monospace, state.style == ParaStyle.MONO) { editor?.setParaStyle(ParaStyle.MONO) }
        }
        Spacer(Modifier.height(12.dp))

        // 字符样式 + 高亮 + 颜色
        Row(verticalAlignment = Alignment.CenterVertically) {
            Segmented(Modifier.weight(1f)) {
                SegText("B", state.bold, weight = FontWeight.Bold) { editor?.toggleChar(CharKind.BOLD) }
                SegDivider()
                SegText("I", state.italic, italic = true) { editor?.toggleChar(CharKind.ITALIC) }
                SegDivider()
                SegText("U", state.underline, underline = true) { editor?.toggleChar(CharKind.UNDERLINE) }
                SegDivider()
                SegText("S", state.strike, strike = true) { editor?.toggleChar(CharKind.STRIKE) }
            }
            Spacer(Modifier.width(10.dp))
            Segmented(Modifier.width(56.dp)) {
                SegIcon(Ic.Highlighter, state.highlight >= 0, if (state.highlight >= 0) colors[state.highlight.coerceIn(0, 4)] else null) {
                    editor?.toggleHighlight(lastColor)
                }
            }
            Spacer(Modifier.width(10.dp))
            val current = when {
                state.highlight >= 0 -> colors[state.highlight.coerceIn(0, 4)]
                state.color >= 0 -> colors[state.color.coerceIn(0, 4)]
                else -> null
            }
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(c.panelButton)
                    .pressScale { showColors = !showColors },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(
                            if (current != null) Brush.linearGradient(listOf(current, current))
                            else Brush.sweepGradient(colors + colors.first())
                        )
                        .border(2.dp, c.panelButton, CircleShape)
                )
            }
        }

        AnimatedVisibility(
            visible = showColors,
            enter = expandVertically(spring(dampingRatio = 0.82f, stiffness = 460f)) + fadeIn(tween(160)),
            exit = shrinkVertically(tween(170)) + fadeOut(tween(130)),
        ) {
            Column {
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.panelButton)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, c.tertiary, CircleShape)
                            .pressScale { editor?.setColor(-1) },
                        contentAlignment = Alignment.Center,
                    ) { Box(Modifier.size(width = 18.dp, height = 1.5.dp).background(c.destructive)) }
                    colors.forEachIndexed { i, col ->
                        val sel = state.color == i || state.highlight == i
                        Box(
                            Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(col)
                                .border(if (sel) 3.dp else 0.dp, if (sel) c.panelButton else Color.Transparent, CircleShape)
                                .pressScale {
                                    lastColor = i
                                    prefs.edit().putInt("lastColor", i).apply()
                                    editor?.setColor(i)
                                },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        // 列表 / 引用 / 缩进
        Row(verticalAlignment = Alignment.CenterVertically) {
            Segmented(Modifier.weight(1f)) {
                SegIcon(Ic.BulletList, state.list == ListKind.BULLET) { editor?.toggleList(ListKind.BULLET) }
                SegDivider()
                SegIcon(Ic.DashList, state.list == ListKind.DASH) { editor?.toggleList(ListKind.DASH) }
                SegDivider()
                SegIcon(Ic.NumberList, state.list == ListKind.NUMBER) { editor?.toggleList(ListKind.NUMBER) }
                SegDivider()
                SegIcon(Ic.Quote, state.quote) { editor?.toggleQuote() }
            }
            Spacer(Modifier.width(10.dp))
            Segmented(Modifier.width(112.dp)) {
                SegIcon(Ic.IndentLeft, false, enabled = state.indent > 0) { editor?.indent(-1) }
                SegDivider()
                SegIcon(Ic.IndentRight, false) { editor?.indent(1) }
            }
        }
    }
}

@Composable
private fun StyleChip(text: String, size: TextUnit, weight: FontWeight, family: FontFamily?, selected: Boolean, onClick: () -> Unit) {
    val c = LocalIos.current
    Box(
        Modifier
            .height(50.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) c.tint else c.panelButton)
            .pressScale(scale = 0.95f, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        T(text, size = size, weight = weight, family = family, color = if (selected) c.onTint else c.label, maxLines = 1)
    }
}

@Composable
private fun Segmented(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    val c = LocalIos.current
    Row(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(c.panelButton),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun RowScope.SegDivider() {
    val c = LocalIos.current
    Box(Modifier.width(0.5.dp).height(24.dp).background(c.separator))
}

@Composable
private fun RowScope.SegText(
    text: String,
    active: Boolean,
    weight: FontWeight = FontWeight.Normal,
    italic: Boolean = false,
    underline: Boolean = false,
    strike: Boolean = false,
    onClick: () -> Unit,
) {
    val c = LocalIos.current
    Box(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .padding(3.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) c.tint else Color.Transparent)
            .pressScale(scale = 0.92f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        T(
            text, size = 19.sp, weight = if (weight == FontWeight.Bold) FontWeight.Bold else FontWeight.Medium,
            italic = italic, underline = underline, strike = strike,
            color = if (active) c.onTint else c.label,
        )
    }
}

@Composable
private fun RowScope.SegIcon(icon: ImageVector, active: Boolean, activeColor: Color? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalIos.current
    Box(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .padding(3.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) (activeColor ?: c.tint) else Color.Transparent)
            .pressScale(enabled, 0.92f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, if (!enabled) c.tertiary else if (active) c.onTint else c.label, 22.dp)
    }
}
