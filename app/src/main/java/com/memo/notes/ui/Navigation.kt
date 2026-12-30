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
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.memo.notes.core.GpuRenderer
import com.memo.notes.data.FolderRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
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
    data class Editor(
        val noteId: Long?,
        val folderId: Long,
        val initialLocked: Boolean = false,
        val initialFindQuery: String? = null,
        val token: Long = seq.incrementAndGet(),
    ) : Route {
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
 * 栈内条目：每个页面持有独立的水平位移进度，避免全局 progress 在出栈/入栈瞬间重置，
 * 导致绘制阶段先于下一帧重组读到归零进度而闪回一帧旧页面。
 */
internal class NavEntry(
    val route: Route,
    initialOffset: Float = 0f,
) {
    /** 0f = 正常停留在屏幕内；1f = 完全移出屏幕右侧 */
    val offset = Animatable(initialOffset)
}

/**
 * 轻量导航栈：iOS 式推入/弹出动画，支持 Android 预测性返回手势跟手拖动。
 * 栈顶和下一层都保持组合，返回手势开始时下层页面可立即显示。
 */
class Navigator {
    internal val entries = mutableStateListOf(NavEntry(Route.Folders))
    internal var busy by mutableStateOf(false)
    internal lateinit var scope: CoroutineScope
    internal var onRemoved: (Route) -> Unit = {}

    val top: Route get() = entries.last().route

    fun push(r: Route) {
        if (busy) return
        val entry = NavEntry(r, initialOffset = 1f)
        busy = true
        entries.add(entry)
        scope.launch {
            try {
                entry.offset.animateTo(0f, tween(420, easing = iosEase))
            } finally {
                busy = false
            }
        }
    }

    fun pop() {
        if (busy || entries.size <= 1) return
        val entry = entries.last()
        busy = true
        scope.launch {
            try {
                entry.offset.animateTo(1f, tween(300, easing = iosEase))
                finishPop(entry)
            } finally {
                busy = false
            }
        }
    }

    /** 替换栈顶（比如在编辑页里点“新建备忘录”） */
    fun replaceTop(r: Route) {
        if (busy) return
        if (entries.size <= 1) {
            push(r); return
        }
        val old = entries.removeAt(entries.lastIndex)
        onRemoved(old.route)
        entries.add(NavEntry(r, initialOffset = 0f))
    }

    /** 接收外部分享或桌面小组件直达指定备忘录（忽略瞬时转场锁，支持冷启动与热启动） */
    fun openSharedNote(r: Route.Editor) {
        val topRoute = entries.lastOrNull()?.route
        if (topRoute is Route.Editor) {
            val old = entries.removeAt(entries.lastIndex)
            onRemoved(old.route)
            entries.add(NavEntry(r, initialOffset = 0f))
            busy = false
        } else {
            entries.add(NavEntry(r, initialOffset = 0f))
            busy = false
        }
    }

    /** 桌面小组件点击文件夹顶栏直达对应文件夹列表 */
    fun openFolder(r: Route.Notes) {
        val oldRoutes = entries.drop(1).map { it.route }
        while (entries.size > 1) entries.removeAt(entries.lastIndex)
        oldRoutes.forEach(onRemoved)
        entries.add(NavEntry(r, initialOffset = 0f))
        busy = false
    }

    internal fun finishPop(entry: NavEntry) {
        if (entries.size > 1 && entries.last() === entry) {
            // 不重置 entry.offset：下一帧重组真正移除该页前，它仍保持在屏幕外（offset = 1f）
            entries.removeAt(entries.lastIndex)
            onRemoved(entry.route)
        }
        busy = false
    }
}

@Composable
fun NavHost(nav: Navigator, content: @Composable (Route) -> Unit) {
    val holder = rememberSaveableStateHolder()
    nav.scope = rememberCoroutineScope()
    nav.onRemoved = { holder.removeState(it.key) }

    PredictiveBackHandler(enabled = nav.entries.size > 1) { events ->
        if (nav.busy) {
            events.collect {}
            return@PredictiveBackHandler
        }
        val entry = nav.entries.lastOrNull() ?: run {
            events.collect {}
            return@PredictiveBackHandler
        }
        nav.busy = true
        try {
            events.collect { e -> entry.offset.snapTo(e.progress * 0.9f) }
            entry.offset.animateTo(1f, tween(220, easing = iosEase))
            nav.finishPop(entry)
        } catch (e: CancellationException) {
            // 取消返回手势时当前协程已被取消，需在 nav.scope 上把页面弹回原位并解除 busy
            if (nav.entries.lastOrNull() === entry && nav.scope.isActive) {
                nav.scope.launch {
                    try {
                        entry.offset.animateTo(0f, tween(220, easing = iosEase))
                    } finally {
                        nav.busy = false
                    }
                }
            } else {
                nav.busy = false
            }
            throw e
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        // 注意：动画进度只在 graphicsLayer（绘制阶段）读取，过渡期间页面不会每帧重组
        val visible = nav.entries.takeLast(2)
        val topEntry = visible.last()
        for (entry in visible) {
            key(entry.route.key) {
                val isTop = entry === topEntry
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val pv = topEntry.offset.value
                            val animating = pv > 0.001f && pv < 0.999f
                            // 转场进行时提升为 GPU 离屏纹理合成，静止后立即释放显存
                            compositingStrategy = if (animating && GpuRenderer.enabled) {
                                CompositingStrategy.Offscreen
                            } else {
                                CompositingStrategy.Auto
                            }
                            if (isTop) {
                                translationX = w * pv
                                alpha = if (pv >= 1f) 0f else 1f
                            } else {
                                translationX = -0.28f * w * (1f - pv)
                                alpha = if (pv <= 0f) 0f else 1f
                            }
                        }
                ) {
                    CompositionLocalProvider(LocalIsTop provides isTop) {
                        holder.SaveableStateProvider(entry.route.key) { content(entry.route) }
                    }
                    if (!isTop) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = (1f - topEntry.offset.value).coerceIn(0f, 1f) }
                                .background(Color.Black.copy(alpha = 0.12f))
                        )
                    }
                }
                if (isTop && visible.size > 1) {
                    // 推入页左侧阴影
                    Box(
                        Modifier
                            .graphicsLayer {
                                val pv = topEntry.offset.value
                                translationX = w * pv - 16.dp.toPx()
                                alpha = if (pv > 0f && pv < 1f) ((1f - pv) * 5f).coerceIn(0f, 1f) else 0f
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
