package com.memo.notes.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** iOS 系统色（浅色 / 深色）+ 备忘录黄色主题色 */
@Immutable
data class IosColors(
    val dark: Boolean,
    val groupedBg: Color,
    val card: Color,
    val editorBg: Color,
    val label: Color,
    val secondary: Color,
    val tertiary: Color,
    val separator: Color,
    val tint: Color,
    val onTint: Color,
    val pressed: Color,
    val glass: Color,
    val glassBorder: Color,
    val fill: Color,
    val panelBg: Color,
    val panelButton: Color,
    val menuBg: Color,
    val destructive: Color,
    val purple: Color,
    val dim: Color,
)

val LightColors = IosColors(
    dark = false,
    groupedBg = Color(0xFFF2F2F7),
    card = Color(0xFFFFFFFF),
    editorBg = Color(0xFFFFFFFF),
    label = Color(0xFF303032), // 与编辑器正文一致，不用纯黑
    secondary = Color(0xFF8A8A8E),
    tertiary = Color(0xFFC4C4C7),
    separator = Color(0xFFC6C6C8),
    tint = Color(0xFFE3A80F),
    onTint = Color(0xFFFFFFFF),
    pressed = Color(0xFFD1D1D6),
    glass = Color(0xF7FFFFFF),
    glassBorder = Color(0x14000000),
    fill = Color(0x1F767680),
    panelBg = Color(0xFFF2F2F7),
    panelButton = Color(0xFFFFFFFF),
    menuBg = Color(0xFAF6F6F6),
    destructive = Color(0xFFFF3B30),
    purple = Color(0xFF5E5CE6),
    dim = Color(0x33000000),
)

val DarkColors = IosColors(
    dark = true,
    groupedBg = Color(0xFF000000),
    card = Color(0xFF1C1C1E),
    editorBg = Color(0xFF000000),
    label = Color(0xFFFFFFFF),
    secondary = Color(0xFF8D8D93),
    tertiary = Color(0xFF5A5A5E),
    separator = Color(0xFF38383A),
    tint = Color(0xFFFFD426),
    onTint = Color(0xFF000000),
    pressed = Color(0xFF3A3A3C),
    glass = Color(0xF22C2C2E),
    glassBorder = Color(0x1FFFFFFF),
    fill = Color(0x3D767680),
    panelBg = Color(0xFF1C1C1E),
    panelButton = Color(0xFF2C2C2E),
    menuBg = Color(0xFA2C2C2E),
    destructive = Color(0xFFFF453A),
    purple = Color(0xFF5E5CE6),
    dim = Color(0x66000000),
)

val LocalIos = staticCompositionLocalOf { LightColors }

@Composable
fun MemoTheme(content: @Composable () -> Unit) {
    val c = if (isSystemInDarkTheme()) DarkColors else LightColors
    CompositionLocalProvider(
        LocalIos provides c,
        LocalTextSelectionColors provides TextSelectionColors(c.tint, c.tint.copy(alpha = 0.35f)),
        content = content,
    )
}
