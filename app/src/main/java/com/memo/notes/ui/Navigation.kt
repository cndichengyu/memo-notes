package com.memo.notes.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.memo.notes.data.FolderRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException

@Immutable
sealed interface Route {
    val key: String

    @Immutable
    data object Folders : Route {
        override val key = "folders"
    }

    @Immutable
    data class Notes(val ref: FolderRef, val title: String) : Route {
        override val key = "notes:" + ref.key
    }

    @Immutable
    data class Editor(val noteId: Long?, val folderId: Long, val token: Long = seq.incrementAndGet()) : Route {
        override val key = "editor:$token"
    }

    companion object {
        private val seq = AtomicLong()
    }
}

/** 当前页是否在栈顶（不在栈顶的页面不应拦截返回键） */
val LocalIsTop = compositionLocalOf { true }

private val iosEase = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f)

/**
 * 轻量导航栈：iOS 式推入/弹出动画，支持 Android 预测性返回手势跟手拖动。
 * 栈顶和下一层都保持组合，返回手势开始时下层页面可立即显示。
 */
class Navigator {
    val stack = mutableStateListOf<Route>(Route.Folders)
    internal val progress = Animatable(0f)
    internal var busy by mutableStateOf(false)
    internal lateinit var scope: CoroutineScope
    internal var onRemoved: (Route) -> Unit = {}

    val top: Route get() = stack.last()

    fun push(r: Route) {
        if (busy) return
        scope.launch {
            busy = true
            progress.snapTo(1f)
            stack.add(r)
            progress.animateTo(0f, tween(420, easing = iosEase))
            busy = false
        }
    }

    fun pop() {
        if (busy || stack.size <= 1) return
        scope.launch {
            busy = true
            progress.animateTo(1f, tween(300, easing = iosEase))
            finishPop()
        }
    }

    /** 替换栈顶（比如在编辑页里点“新建备忘录”） */
    fun replaceTop(r: Route) {
        if (stack.size <= 1) {
            push(r); return
        }
        val old = stack.removeAt(stack.lastIndex)
        onRemoved(old)
        stack.add(r)
    }

    internal suspend fun finishPop() {
        val r = stack.removeAt(stack.lastIndex)
        progress.snapTo(0f)
        busy = false
        onRemoved(r)
    }
}

@Composable
fun NavHost(nav: Navigator, content: @Composable (Route) -> Unit) {
    val holder = rememberSaveableStateHolder()
    nav.scope = rememberCoroutineScope()
    nav.onRemoved = { holder.removeState(it.key) }

    PredictiveBackHandler(enabled = nav.stack.size > 1 && !nav.busy) { events ->
        nav.busy = true
        try {
            events.collect { e -> nav.progress.snapTo(e.progress * 0.9f) }
            nav.progress.animateTo(1f, tween(220, easing = iosEase))
            nav.finishPop()
        } catch (e: CancellationException) {
            nav.progress.animateTo(0f, tween(220, easing = iosEase))
            nav.busy = false
            throw e
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        // 注意：动画进度只在 graphicsLayer（绘制阶段）读取，过渡期间页面不会每帧重组
        val visible = nav.stack.takeLast(2)
        for (r in visible) {
            key(r.key) {
                val isTop = r == nav.stack.last()
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val pv = nav.progress.value
                            if (isTop) {
                                translationX = w * pv
                            } else {
                                translationX = -0.28f * w * (1f - pv)
                                alpha = if (pv <= 0f) 0f else 1f
                            }
                        }
                ) {
                    CompositionLocalProvider(LocalIsTop provides isTop) {
                        holder.SaveableStateProvider(r.key) { content(r) }
                    }
                    if (!isTop) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = 1f - nav.progress.value }
                                .background(Color.Black.copy(alpha = 0.12f))
                        )
                    }
                }
                if (isTop && visible.size > 1) {
                    // 推入页左侧阴影
                    Box(
                        Modifier
                            .graphicsLayer {
                                val pv = nav.progress.value
                                translationX = w * pv - 16.dp.toPx()
                                alpha = if (pv > 0f) 1f else 0f
                            }
                            .width(16.dp)
                            .fillMaxHeight()
                            .align(Alignment.TopStart)
                            .background(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.08f))))
                    )
                }
            }
        }
    }
}
