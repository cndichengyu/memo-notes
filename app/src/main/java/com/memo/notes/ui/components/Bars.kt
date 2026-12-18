package com.memo.notes.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.memo.notes.ui.theme.LocalIos

/**
 * 顶部浮动栏：内容从下方滚过，滚动后出现渐隐背景和小标题（类似 iOS 的滚动边缘效果）。
 */
@Composable
fun BoxScope.FloatingTopBar(
    scrolled: Boolean,
    smallTitle: String?,
    background: Color = LocalIos.current.groupedBg,
    left: @Composable RowScope.() -> Unit = {},
    right: @Composable RowScope.() -> Unit = {},
) {
    val lg = LiquidGlass.enabled
    AnimatedVisibility(scrolled, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(
                    if (lg) {
                        // Liquid Glass 模式下保持状态栏区清晰，同时让滚动内容在玻璃按钮下方透出并产生实时折射
                        Brush.verticalGradient(
                            0f to background,
                            0.36f to background.copy(alpha = 0.90f),
                            0.72f to background.copy(alpha = 0.35f),
                            1f to background.copy(alpha = 0f),
                        )
                    } else {
                        Brush.verticalGradient(0f to background, 0.72f to background.copy(alpha = 0.92f), 1f to background.copy(alpha = 0f))
                    }
                )
                .statusBarsPadding()
                .height(78.dp)
        )
    }
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .height(50.dp),
    ) {
        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically, content = left)
        if (smallTitle != null) {
            AnimatedVisibility(scrolled, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.Center)) {
                T(smallTitle, size = 17.sp, weight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(horizontal = 110.dp))
            }
        }
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically, content = right)
    }
}

@Composable
fun HSpace(w: Int) = Spacer(Modifier.padding(start = w.dp))
