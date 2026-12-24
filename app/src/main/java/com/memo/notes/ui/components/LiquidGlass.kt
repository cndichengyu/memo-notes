package com.memo.notes.ui.components

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.memo.notes.NotesApp
import com.memo.notes.ui.theme.LocalIos
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * 原生 Apple iOS 26 风格 Liquid Glass（液态玻璃）光学与弹簧物理引擎。
 *
 * 严格参照 bilalgursen/liquid-glass（MIT License）的着色器与物理常数：
 * 1. 硬件双阶段渲染链（Android 13+）：系统多级高斯模糊 RenderEffect -> AGSL 实时光学折射着色器，
 *    既彻底杜绝大面积玻璃上的文字重影，又保留曲面边缘的锐利向内弯曲、RGB 棱镜色散、菲涅耳与 1.25dp 左上/右下高光棱线。
 * 2. 真实液态果冻物理：
 *    - 按下瞬间 X/Y 异相弹性膨胀（模拟水滴晃动：hoverX zeta=0.42, hoverY zeta=0.34）
 *    - 按住微拖时遵循 iOS 橡皮筋阻尼（resistance=0.55）随手指轻微位移，并保持体积守恒拉伸（拉长同时垂直方向按 1/√sx 收细）
 *    - 松手时带果冻弹性回弹（releaseBounce=0.42）
 * 3. 落点扩散光波（GLOW + LIGHT）：按下时玻璃内部从手指落点迅速亮起，松手后光斑向外扩散（1.0× -> 2.3×）并柔和消散。
 * 4. 胶囊组联动：GlassCapsule 内任一按钮按下时，整条玻璃胶囊随之微胀、微拉并在该按钮位置绽放内发光。
 */
object LiquidGlass {
    private const val PREF_ENABLED = "liquid_glass_enabled"

    var enabled by mutableStateOf(false)
        private set

    val supportsRealtimeRefraction: Boolean get() = Build.VERSION.SDK_INT >= 33

    fun init(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
        enabled = prefs.getBoolean(PREF_ENABLED, false)
    }

    fun updateEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        NotesApp.instance.prefs.edit().putBoolean(PREF_ENABLED, value).apply()
    }
}

/** 承载当前页面底层内容的 GPU 图层，供上方悬浮玻璃控件同帧零拷贝实时折射 */
@Stable
class LiquidGlassBackdrop(
    val layer: GraphicsLayer,
    val scrollSignal: () -> Long,
) {
    @Volatile
    var originX: Float = 0f
    @Volatile
    var originY: Float = 0f
    @Volatile
    var width: Float = 0f
    @Volatile
    var height: Float = 0f
    @Volatile
    var hasRecorded: Boolean = false
    @Volatile
    var contentVersion: Long = 0L
    @Volatile
    var surfaceColor: Color = Color.White
}

/** 单个液态玻璃透镜的 GPU 帧缓存指纹：底层内容与触控光波未变化时直接复用已有 GPU 渲染图层 */
private class LensRenderCache {
    var hasFrame: Boolean = false
    var contentVersion: Long = -1L
    var relX: Float = Float.NaN
    var relY: Float = Float.NaN
    var w: Float = Float.NaN
    var h: Float = Float.NaN
    var dark: Boolean = false
    var surfaceColor: Int = 0
    var frost: Float = Float.NaN
    var press: Float = Float.NaN
    var glow: Float = Float.NaN
    var glowSpread: Float = Float.NaN
    var tx: Float = Float.NaN
    var ty: Float = Float.NaN

    fun matches(
        ver: Long, rx: Float, ry: Float, cw: Float, ch: Float, isDark: Boolean, surfArgb: Int,
        fr: Float, pr: Float, gl: Float, gs: Float, cx: Float, cy: Float,
    ): Boolean {
        if (!hasFrame || contentVersion != ver || dark != isDark || surfaceColor != surfArgb) return false
        return abs(relX - rx) < 0.25f &&
            abs(relY - ry) < 0.25f &&
            abs(w - cw) < 0.5f &&
            abs(h - ch) < 0.5f &&
            abs(frost - fr) < 0.002f &&
            abs(press - pr) < 0.003f &&
            abs(glow - gl) < 0.003f &&
            abs(glowSpread - gs) < 0.004f &&
            (gl <= 0.005f || (abs(tx - cx) < 0.5f && abs(ty - cy) < 0.5f))
    }

    fun update(
        ver: Long, rx: Float, ry: Float, cw: Float, ch: Float, isDark: Boolean, surfArgb: Int,
        fr: Float, pr: Float, gl: Float, gs: Float, cx: Float, cy: Float,
    ) {
        hasFrame = true
        contentVersion = ver
        relX = rx; relY = ry; w = cw; h = ch
        dark = isDark; surfaceColor = surfArgb
        frost = fr; press = pr; glow = gl; glowSpread = gs; tx = cx; ty = cy
    }
}

val LocalLiquidGlassBackdrop = compositionLocalOf<LiquidGlassBackdrop?> { null }

@Composable
fun rememberLiquidGlassBackdrop(scrollSignal: () -> Long = { 0L }): LiquidGlassBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer, scrollSignal) { LiquidGlassBackdrop(layer, scrollSignal) }
}

/** 包裹页面底层可滚动内容，在 Liquid Glass 开启时同帧录制到 GPU 图层 */
fun Modifier.liquidGlassBackdrop(
    backdrop: LiquidGlassBackdrop,
    surfaceColor: Color,
): Modifier = this
    .onGloballyPositioned { coords ->
        val p = coords.positionOnScreen()
        backdrop.originX = p.x
        backdrop.originY = p.y
        backdrop.width = coords.size.width.toFloat()
        backdrop.height = coords.size.height.toFloat()
    }
    .drawWithContent {
        backdrop.surfaceColor = surfaceColor
        if (LiquidGlass.enabled && LiquidGlass.supportsRealtimeRefraction) {
            val sig = backdrop.scrollSignal()
            if (sig != Long.MIN_VALUE && size.width >= 2f && size.height >= 2f) {
                backdrop.layer.record {
                    drawRect(surfaceColor)
                    this@drawWithContent.drawContent()
                }
                backdrop.hasRecorded = true
                backdrop.contentVersion++
                drawLayer(backdrop.layer)
                return@drawWithContent
            }
        }
        drawContent()
    }

@Composable
fun ProvideLiquidGlassBackdrop(backdrop: LiquidGlassBackdrop, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLiquidGlassBackdrop provides backdrop, content = content)
}

/**
 * 共享给 GlassCapsule 内部子按钮的联动状态：
 * 子按钮按下/松开时向所属胶囊汇报在窗口中的触点坐标，驱动整条胶囊同步膨胀与绽放内发光。
 */
@Stable
class GlassGroupState {
    var pressed by mutableStateOf(false)
    var touchInRoot by mutableStateOf(Offset.Unspecified)
    var pulseTick by mutableIntStateOf(0)
}

val LocalGlassGroup = compositionLocalOf<GlassGroupState?> { null }

/** Apple 橡皮筋阻尼（engine.ts PULL.resistance = 0.55） */
private fun rubberBand(delta: Float, maxReach: Float): Float {
    if (maxReach <= 0f || delta == 0f) return 0f
    val a = abs(delta)
    val r = (a * 0.55f * maxReach) / (a * 0.55f + maxReach)
    return sign(delta) * r
}

/**
 * 统一的液态玻璃表面 + 完整苹果物理动画修饰符：
 * - 支持单个按钮（GlassCircle / GlassPill / TintCircle）、按钮胶囊组（GlassCapsule）、弹出菜单（IosMenuCard，带开启闪光）与搜索栏。
 */
fun Modifier.liquidGlassSurface(
    shape: Shape,
    cornerRadius: Dp? = null,
    tintColor: Color? = null,
    frostStrength: Float = 0.28f,
    blurRadiusDp: Float = 4.0f,
    elevation: Dp = 10.dp,
    clickable: Boolean = false,
    enabled: Boolean = true,
    normalPressScale: Float = 0.9f,
    swellPressScale: Float = 1.08f,
    enableGelPull: Boolean = true,
    groupState: GlassGroupState? = null,
    openFlash: Boolean = false,
    onClick: (() -> Unit)? = null,
): Modifier = composed {
    val c = LocalIos.current
    val density = LocalDensity.current
    val lg = LiquidGlass.enabled
    val src = remember { MutableInteractionSource() }

    if (!lg) {
        var normalPressed by remember { mutableStateOf(false) }
        LaunchedEffect(src) {
            src.interactions.collect { inter ->
                when (inter) {
                    is PressInteraction.Press -> normalPressed = true
                    is PressInteraction.Release, is PressInteraction.Cancel -> normalPressed = false
                }
            }
        }
        val fallbackScale by animateFloatAsState(
            targetValue = if (clickable && normalPressed) normalPressScale else 1f,
            animationSpec = spring(stiffness = 1200f),
            label = "stdPress",
        )
        val fallbackBg = tintColor ?: c.glass
        return@composed this
            .then(if (clickable) Modifier.graphicsLayer { scaleX = fallbackScale; scaleY = fallbackScale } else Modifier)
            .shadow(
                elevation = elevation,
                shape = shape,
                ambientColor = if (tintColor != null) tintColor.copy(alpha = 0.30f) else Color.Black.copy(alpha = 0.10f),
                spotColor = if (tintColor != null) tintColor.copy(alpha = 0.40f) else Color.Black.copy(alpha = 0.18f),
            )
            .clip(shape)
            .background(fallbackBg)
            .then(if (tintColor == null) Modifier.border(0.5.dp, c.glassBorder, shape) else Modifier)
            .then(
                if (clickable && onClick != null) {
                    Modifier.clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
                } else Modifier
            )
    }

    val backdrop = LocalLiquidGlassBackdrop.current
    val scope = rememberCoroutineScope()
    val dpPx = density.density
    var myOriginX by remember { mutableFloatStateOf(0f) }
    var myOriginY by remember { mutableFloatStateOf(0f) }
    var myWidth by remember { mutableFloatStateOf(0f) }
    var myHeight by remember { mutableFloatStateOf(0f) }

    // —— 实时果冻物理状态：按压膨胀 + X/Y 异相晃动 + 拖拽位移拉伸 + 扩散光波 ——
    var localPressed by remember { mutableStateOf(false) }
    var pulseLatched by remember { mutableStateOf(false) }
    var pulseTrigger by remember { mutableIntStateOf(0) }
    var touchLocal by remember { mutableStateOf(Offset(-1f, -1f)) }

    val pullX = remember { Animatable(0f) }
    val pullY = remember { Animatable(0f) }
    var pulling by remember { mutableStateOf(false) }
    var dragPullX by remember { mutableFloatStateOf(0f) }
    var dragPullY by remember { mutableFloatStateOf(0f) }
    val glowStrength = remember { Animatable(0f) }
    val glowSpread = remember { Animatable(1f) }

    // 快速轻点时至少保持 95ms 的视觉果冻脉冲，避免极短点击来不及呈现液态膨胀与水滴回弹（不影响 onClick 即时触发）
    val groupTick = groupState?.pulseTick ?: 0
    LaunchedEffect(pulseTrigger, groupTick) {
        if (pulseTrigger > 0 || groupTick > 0) {
            pulseLatched = true
            delay(95)
            pulseLatched = false
        }
    }

    val rawPressed = localPressed || (groupState?.pressed == true)
    val isPressedNow = rawPressed || pulseLatched

    // 异相 X/Y 弹簧（保留为 State<Float>，仅在 graphicsLayer / drawBehind 阶段读取，消除动画期间逐帧重组）
    val targetSwell = when {
        !isPressedNow -> 1f
        groupState != null && !clickable -> 1.045f
        !clickable -> swellPressScale.coerceAtMost(1.028f)
        else -> swellPressScale
    }
    val swellXState = animateFloatAsState(
        targetValue = targetSwell,
        animationSpec = spring(dampingRatio = 0.46f, stiffness = 440f),
        label = "lgSwellX",
    )
    val swellYState = animateFloatAsState(
        targetValue = targetSwell,
        animationSpec = spring(dampingRatio = 0.38f, stiffness = 280f),
        label = "lgSwellY",
    )
    val pressAmtState = animateFloatAsState(
        targetValue = if (isPressedNow) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.60f, stiffness = 460f),
        label = "lgPress",
    )

    // 响应按下/松开触发苹果原版扩散光波（GLOW: 迅速亮起 -> 短暂停留 -> 向外扩张至 2.35× 并柔和淡出）
    LaunchedEffect(isPressedNow, groupState?.pulseTick, pulseTrigger) {
        if (isPressedNow) {
            if (groupState != null && groupState.touchInRoot != Offset.Unspecified) {
                touchLocal = Offset(
                    (groupState.touchInRoot.x - myOriginX).coerceIn(0f, myWidth.coerceAtLeast(1f)),
                    (groupState.touchInRoot.y - myOriginY).coerceAtLeast(0f).coerceAtMost(myHeight.coerceAtLeast(1f)),
                )
            }
            glowSpread.snapTo(0.82f)
            launch { glowSpread.animateTo(1.18f, spring(dampingRatio = 0.76f, stiffness = 360f)) }
            glowStrength.animateTo(1f, tween(85))
        } else if (glowStrength.value > 0.01f) {
            delay(50)
            launch { glowSpread.animateTo(2.40f, tween(360)) }
            glowStrength.animateTo(0f, tween(360))
        }
    }

    // 弹出菜单/浮层开启时的原版液态闪光（MORPH_GLOW）
    LaunchedEffect(openFlash) {
        if (openFlash) {
            touchLocal = Offset(myWidth * 0.5f, myHeight * 0.5f)
            glowSpread.snapTo(0.65f)
            glowStrength.snapTo(0.92f)
            launch { glowSpread.animateTo(2.55f, tween(360)) }
            glowStrength.animateTo(0f, tween(360))
        }
    }

    // 监听普通点击交互作为触点同步兜底
    LaunchedEffect(src) {
        src.interactions.collect { inter ->
            when (inter) {
                is PressInteraction.Press -> {
                    touchLocal = inter.pressPosition
                    localPressed = true
                    pulseTrigger++
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    localPressed = false
                }
            }
        }
    }

    // 苹果原版果冻微距拖拽拉扯（PULL）：统一覆盖所有液态玻璃控件（按钮、胶囊组、搜索栏、悬浮菜单等）
    // 放在 graphicsLayer 之前采集未变形坐标，杜绝拖拽反馈抖动，同时不消费事件，不干扰子控件点击/输入/滚动
    val pullMod = if ((enableGelPull || clickable || groupState != null) && enabled) {
        Modifier.pointerInput(enableGelPull, clickable, groupState, dpPx) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touchLocal = down.position
                localPressed = true
                pulseTrigger++
                val startPos = down.position
                val longer = maxOf(size.width, size.height).toFloat().coerceAtLeast(1f)
                val isSmall = longer <= 72f * dpPx
                val isContainer = !clickable && groupState == null
                val maxReach = when {
                    isSmall -> 4f * dpPx + 0.15f * longer
                    isContainer -> min(2.5f * dpPx + 0.025f * longer, 6.5f * dpPx)
                    else -> min(3f * dpPx + 0.04f * longer, 10f * dpPx)
                }
                var pulled = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || !change.pressed) {
                        localPressed = false
                        if (pulled) {
                            val fromX = dragPullX
                            val fromY = dragPullY
                            pulling = false
                            dragPullX = 0f
                            dragPullY = 0f
                            // 松手果冻回弹（PULL.releaseBounce = 0.42）
                            scope.launch {
                                pullX.snapTo(fromX)
                                pullX.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = 340f))
                            }
                            scope.launch {
                                pullY.snapTo(fromY)
                                pullY.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = 340f))
                            }
                        }
                        break
                    }
                    // 内部光斑实时追随手指滑动
                    touchLocal = Offset(
                        change.position.x.coerceIn(0f, size.width.toFloat().coerceAtLeast(1f)),
                        change.position.y.coerceIn(0f, size.height.toFloat().coerceAtLeast(1f)),
                    )
                    val dx = change.position.x - startPos.x
                    val dy = change.position.y - startPos.y
                    val tx = rubberBand(dx, maxReach)
                    val ty = rubberBand(dy, maxReach)
                    pulled = true
                    pulling = true
                    dragPullX = tx
                    dragPullY = ty
                }
            }
        }
    } else Modifier

    val lensLayer = if (LiquidGlass.supportsRealtimeRefraction) rememberGraphicsLayer() else null
    val lensCache = remember { LensRenderCache() }
    val shader = remember {
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching { RuntimeShader(LIQUID_GLASS_AGSL) }.getOrNull()
        } else null
    }

    val cornerPx = cornerRadius?.let { with(density) { it.toPx() } } ?: -1f
    val elevPx = with(density) { elevation.toPx() }
    val blurPx = blurRadiusDp * dpPx
    val glassTint = tintColor ?: if (c.dark) Color(0xFF28282C) else Color(0xFFFFFFFF)
    val effectiveFrost = when {
        tintColor != null -> 0.78f
        c.dark -> (frostStrength * 1.15f).coerceIn(0.20f, 0.64f)
        else -> frostStrength.coerceIn(0.18f, 0.66f)
    }

    // 预构建硬件模糊效果（仅随模糊半径变化重建，避免每帧分配）
    val blurEffect = remember(blurPx) {
        if (Build.VERSION.SDK_INT >= 33 && blurPx >= 1f) {
            runCatching { RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP) }.getOrNull()
        } else null
    }
    val ambShadow = if (tintColor != null) tintColor.copy(alpha = 0.28f) else Color.Black.copy(alpha = if (c.dark) 0.36f else 0.12f)
    val spotShadow = if (tintColor != null) tintColor.copy(alpha = 0.38f) else Color.Black.copy(alpha = if (c.dark) 0.45f else 0.20f)

    this
        .onGloballyPositioned { coords ->
            val p = coords.positionOnScreen()
            myOriginX = p.x
            myOriginY = p.y
            myWidth = coords.size.width.toFloat()
            myHeight = coords.size.height.toFloat()
        }
        .then(pullMod)
        .then(
            if (clickable && onClick != null) {
                Modifier.clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
            } else Modifier
        )
        .graphicsLayer {
            // 将位移、果冻缩放、阴影与圆角裁剪合并至单次 GPU RenderNode 图层
            val px = if (pulling) dragPullX else pullX.value
            val py = if (pulling) dragPullY else pullY.value
            val w = size.width.coerceAtLeast(1f)
            val h = size.height.coerceAtLeast(1f)
            val isSmall = maxOf(w, h) <= 72f * dpPx
            val maxStretch = if (isSmall) 0.18f else 0.10f
            val sxPull = 1f + (abs(px) / w * 0.55f).coerceAtMost(maxStretch)
            val syPull = 1f + (abs(py) / h * 0.55f).coerceAtMost(maxStretch)
            val stretchX = sxPull / sqrt(syPull)
            val stretchY = syPull / sqrt(sxPull)
            translationX = px
            translationY = py
            scaleX = swellXState.value * stretchX
            scaleY = swellYState.value * stretchY
            shadowElevation = elevPx + (2f + 4f * pressAmtState.value) * dpPx
            this.shape = shape
            clip = true
            ambientShadowColor = ambShadow
            spotShadowColor = spotShadow
        }
        .drawBehind {
            val w = size.width
            val h = size.height
            if (w < 2f || h < 2f) return@drawBehind
            val rad = if (cornerPx < 0f) min(w, h) * 0.5f else cornerPx.coerceAtMost(min(w, h) * 0.5f)
            val glowAmt = glowStrength.value
            val glowSpd = glowSpread.value
            val pressAmt = pressAmtState.value

            val curPullX = if (pulling) dragPullX else pullX.value
            val curPullY = if (pulling) dragPullY else pullY.value
            val relX = if (backdrop != null) myOriginX - backdrop.originX + curPullX else 0f
            val relY = if (backdrop != null) myOriginY - backdrop.originY + curPullY else 0f
            val overlapsBackdrop = backdrop != null &&
                backdrop.hasRecorded &&
                relX + w > 0f && relY + h > 0f &&
                relX < backdrop.width && relY < backdrop.height

            if (Build.VERSION.SDK_INT >= 33 &&
                shader != null &&
                lensLayer != null &&
                backdrop != null &&
                overlapsBackdrop
            ) {
                val sig = backdrop.scrollSignal()
                val tx = if (touchLocal.x >= 0f) touchLocal.x else w * 0.5f
                val ty = if (touchLocal.y >= 0f) touchLocal.y else h * 0.5f
                val surf = backdrop.surfaceColor
                val surfArgb = surf.hashCode()
                val contentVer = backdrop.contentVersion

                if (com.memo.notes.core.GpuRenderer.enabled &&
                    lensCache.matches(contentVer, relX, relY, w, h, c.dark, surfArgb, effectiveFrost, pressAmt, glowAmt, glowSpd, tx, ty)
                ) {
                    drawLayer(lensLayer)
                    return@drawBehind
                }

                val ok = runCatching {
                    if (sig == Long.MIN_VALUE) return@runCatching
                    shader.setFloatUniform("uSize", w, h)
                    shader.setFloatUniform("uRadius", rad)
                    shader.setFloatUniform("uDpr", dpPx)
                    shader.setFloatUniform("uDark", if (c.dark) 1f else 0f)
                    shader.setFloatUniform("uTinted", if (tintColor != null) 1f else 0f)
                    shader.setFloatUniform("uTintColor", glassTint.red, glassTint.green, glassTint.blue)
                    shader.setFloatUniform("uSurface", surf.red, surf.green, surf.blue)
                    shader.setFloatUniform("uFrost", effectiveFrost)
                    shader.setFloatUniform("uPress", pressAmt)
                    shader.setFloatUniform("uGlow", glowAmt)
                    shader.setFloatUniform("uGlowSpread", glowSpd)
                    shader.setFloatUniform("uTouch", tx, ty)

                    val refractEffect = RenderEffect.createRuntimeShaderEffect(shader, "uContent")
                    // 双阶段链式 RenderEffect：硬件高斯模糊消除文字重影 -> AGSL 锐利边缘折射、色散、高光与光波
                    val finalEffect = if (blurEffect != null) {
                        RenderEffect.createChainEffect(refractEffect, blurEffect)
                    } else {
                        refractEffect
                    }
                    lensLayer.renderEffect = finalEffect.asComposeRenderEffect()
                    lensLayer.record(size = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1))) {
                        drawRect(surf)
                        translate(left = -relX, top = -relY) {
                            drawLayer(backdrop.layer)
                        }
                    }
                    lensCache.update(contentVer, relX, relY, w, h, c.dark, surfArgb, effectiveFrost, pressAmt, glowAmt, glowSpd, tx, ty)
                    drawLayer(lensLayer)
                }.isSuccess

                if (ok) return@drawBehind
            }

            drawFallbackLiquidGlass(
                size = size,
                radius = rad,
                dpPx = dpPx,
                dark = c.dark,
                tintColor = tintColor,
                frost = effectiveFrost,
                glow = glowAmt,
                glowSpread = glowSpd,
                touch = if (touchLocal.x >= 0f) touchLocal else Offset(w * 0.5f, h * 0.5f),
            )
        }
}

/** 回退路径（Android 8–12 或跨窗弹窗）：保留顶部反射、左上/右下 1.25dp 高光、暖色焦散与扩散光波 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFallbackLiquidGlass(
    size: Size,
    radius: Float,
    dpPx: Float,
    dark: Boolean,
    tintColor: Color?,
    frost: Float,
    glow: Float,
    glowSpread: Float,
    touch: Offset,
) {
    val cr = CornerRadius(radius, radius)
    val baseTop = when {
        tintColor != null -> tintColor.copy(alpha = 0.94f)
        dark -> Color(0xD82A2A2E)
        else -> Color(0xDCFFFFFF)
    }
    val baseBot = when {
        tintColor != null -> tintColor.copy(alpha = 0.86f)
        dark -> Color(0xC41D1D20)
        else -> Color(0xC8F4F4F8)
    }
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(baseTop, baseBot)),
        cornerRadius = cr,
    )
    drawRoundRect(
        brush = Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (dark) 0.16f else 0.58f),
            0.42f to Color.White.copy(alpha = 0.02f),
            1f to Color.Transparent,
        ),
        cornerRadius = cr,
    )
    drawRoundRect(
        brush = Brush.verticalGradient(
            0.55f to Color.Transparent,
            1f to Color(0xFFFFEBD9).copy(alpha = if (dark) 0.08f else 0.22f),
        ),
        cornerRadius = cr,
    )
    if (glow > 0.01f) {
        val glowR = (hypot(size.width, size.height) * 0.62f * glowSpread).coerceAtLeast(38f * dpPx)
        drawRoundRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = (if (dark) 0.26f else 0.48f) * glow),
                    Color.Transparent,
                ),
                center = touch,
                radius = glowR,
            ),
            cornerRadius = cr,
        )
    }
    drawRoundRect(
        brush = Brush.linearGradient(
            0f to Color.White.copy(alpha = if (dark) 0.44f else 0.94f),
            0.35f to Color.White.copy(alpha = if (dark) 0.08f else 0.18f),
            0.65f to Color.White.copy(alpha = if (dark) 0.06f else 0.16f),
            1f to Color.White.copy(alpha = if (dark) 0.30f else 0.74f),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        ),
        cornerRadius = cr,
        style = Stroke(width = 1.25f * dpPx),
    )
    if (!dark && tintColor == null && frost < 0.7f) {
        drawRoundRect(
            color = Color.Black.copy(alpha = 0.07f),
            cornerRadius = cr,
            style = Stroke(width = 0.5f * dpPx),
        )
    }
}

/**
 * 严格依据 bilalgursen/liquid-glass（MIT）光学公式编写的高效 AGSL 实时折射着色器。
 * 搭配上游系统硬件高斯模糊 RenderEffect，仅需 3 次纹理采样实现无重影丝滑磨砂 + 边缘锐利折射与 RGB 棱镜色散。
 */
private const val LIQUID_GLASS_AGSL = """
uniform shader uContent;
uniform float2 uSize;
uniform float uRadius;
uniform float uDpr;
uniform float uDark;
uniform float uTinted;
uniform float3 uTintColor;
uniform float3 uSurface;
uniform float uFrost;
uniform float uPress;
uniform float uGlow;
uniform float uGlowSpread;
uniform float2 uTouch;

float roundRectSdf(float2 p, float2 halfBox, float r) {
    float2 q = abs(p) - halfBox + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

float bevelHeight(float d, float bevel) {
    float t = pow(clamp(-d / max(bevel, 1.0), 0.0, 1.0), 0.7142857);
    return sqrt(max(1.0 - (1.0 - t) * (1.0 - t), 0.0));
}

float3 dimSrgb(float3 k) {
    return pow(clamp(k, 0.0, 1.0), float3(0.45454545));
}

float dimSrgb1(float k) {
    return pow(clamp(k, 0.0, 1.0), 0.45454545);
}

float3 sampleClamped(float2 px) {
    float2 p = clamp(px, float2(0.5), uSize - float2(0.5));
    float4 c = uContent.eval(p);
    return c.rgb + (1.0 - c.a) * uSurface;
}

half4 main(float2 fragCoord) {
    float2 center = uSize * 0.5;
    float minDim = min(uSize.x, uSize.y);
    float refH = min(minDim, 130.0 * uDpr);
    float unit = max(refH / 120.0, 0.01);

    float2 local = (fragCoord - center) / unit;
    float2 halfBox = center / unit;
    float r = min(uRadius / unit, min(halfBox.x, halfBox.y) - 0.5);
    float dist = roundRectSdf(local, halfBox, r);

    float devicePx = 1.0 / unit;
    float mask = 1.0 - smoothstep(-devicePx, devicePx, dist);
    if (mask <= 0.001) {
        return half4(0.0);
    }

    // 斜角宽度（engine.ts: lerp(50.4, 62.0, press)）
    float rawBevel = mix(50.4, 62.0, uPress);
    float bevel = min(rawBevel, max(r * 1.25, 16.0));
    float edgeBand = 0.35;
    float edge = 1.0 - smoothstep(0.0, bevel * edgeBand, -dist);

    // 高度场与法线
    float e = 1.25;
    float h = bevelHeight(dist, bevel);
    float dx = roundRectSdf(local + float2(e, 0.0), halfBox, r);
    float dy = roundRectSdf(local + float2(0.0, e), halfBox, r);
    float2 gradH = float2(bevelHeight(dx, bevel) - h, bevelHeight(dy, bevel) - h) / e;
    float3 normal = normalize(float3(-gradH * 42.0, 1.0));
    float depth = clamp(1.0 - h, 0.0, 1.0);
    float2 dir = normalize(float2(dx - dist, dy - dist) + float2(1e-5));

    // 边缘向内折射 + 中心微距放大 + RGB 棱镜色散（平坦内区跳过昂贵 pow 计算）
    float refractAmt = mix(34.0, 26.0, uPress);
    float2 bend = edge > 0.001 ? (-dir * refractAmt * pow(edge, 1.6)) : float2(0.0);
    float mag = 0.032;
    float2 magLocal = local / (1.0 + mag * h);
    float2 basePx = center + (magLocal + bend) * unit;

    float3 glass;
    if (uTinted > 0.5) {
        float3 bg = sampleClamped(basePx);
        glass = mix(bg, uTintColor, 1.0 - edge * 0.24);
    } else {
        float split = 0.052;
        float2 bendPx = bend * unit;
        float3 refracted;
        if (edge > 0.05) {
            float3 cr = sampleClamped(center + magLocal * unit + bendPx * (1.0 + split));
            float3 cg = sampleClamped(basePx);
            float3 cb = sampleClamped(center + magLocal * unit + bendPx * (1.0 - split));
            refracted = float3(cr.r, cg.g, cb.b);
        } else {
            refracted = sampleClamped(basePx);
        }
        // Apple Vibrancy 色彩提亮
        float luma = dot(refracted, float3(0.2126, 0.7152, 0.0722));
        refracted = max(mix(float3(luma), refracted, 1.26), float3(0.0));
        // 中心柔和雾感保清晰，边缘曲面大幅变薄透出晶莹折射
        float edgeThinFrost = uFrost * (1.0 - edge * 0.68);
        glass = mix(refracted, uTintColor, edgeThinFrost);
        if (uDark < 0.5) {
            glass = mix(glass, float3(1.0), 0.14 * (1.0 - edge * 0.55));
        }
    }

    // 顶部柔和镜面反射
    float ny = local.y / max(halfBox.y, 1.0);
    float nx = local.x / max(halfBox.x, 1.0);
    float topRefl = (1.0 - smoothstep(-0.05, 0.75, ny)) * (1.0 - nx * 0.12) * 0.16 + 0.012;
    if (uDark < 0.5) {
        glass *= dimSrgb(1.0 - float3(0.36, 0.36, 0.28) * topRefl * 0.20);
    } else {
        glass += float3(0.065, 0.065, 0.075) * (1.0 - smoothstep(-0.2, 0.65, ny));
    }

    // 内部三层斜角立体阴影
    float up = clamp(-dir.y, 0.0, 1.0);
    float right = clamp(dir.x, 0.0, 1.0);
    float left = clamp(-dir.x, 0.0, 1.0);
    float down = clamp(dir.y, 0.0, 1.0);
    float innerStr = uDark > 0.5 ? 0.055 : 0.032;
    float innerBand = smoothstep(bevel * -0.19, bevel * -0.024, dist);
    glass *= dimSrgb1(1.0 - innerBand * (up + left * 0.6 + right * 0.3 + down * 0.15) * innerStr * 1.9);
    float deepBand = smoothstep(bevel * -0.73, bevel * -0.13, dist);
    glass *= dimSrgb1(1.0 - deepBand * left * innerStr * 1.6);
    float hx = (dist + bevel * 0.45) / max(bevel * 0.26, 1.0);
    float ring = exp(-hx * hx);
    glass *= dimSrgb1(1.0 - ring * (right * 0.9 + up * 0.5 + left * 0.4 + down * 0.3) * innerStr * 1.2);

    // 菲涅耳边缘反射 + 棚拍边缘光
    float fresnel = pow(clamp(1.0 - normal.z, 0.0, 1.0), 6.0);
    float rimW = max(devicePx * 1.15, 1.0);
    float rimLine = 1.0 - smoothstep(0.0, rimW * 1.6, abs(dist + rimW * 1.5));
    float fall = exp(-(local.y / 30.0) * (local.y / 30.0));
    float studio = right * right * fall * 0.85 + down * down * 0.22 + left * left * 0.55;
    float rimStrength = uDark > 0.5 ? 0.44 : 0.55;
    glass += float3(1.0) * (rimLine * studio * rimStrength + fresnel * right * 0.16);

    // 底部暖色焦散
    float causticAmt = uDark > 0.5 ? 0.055 : 0.09;
    glass += float3(1.0, 0.92, 0.86) * smoothstep(0.70, 0.98, depth) * down * causticAmt;

    // Apple iOS Bezel 1.25dp 左上主光 + 右下回光高光棱线
    float toLight = abs(dir.x + dir.y);
    float bezelAlong = max(-dist, 0.0) / (1.25 * uDpr / unit * sqrt(max(1.0, toLight)));
    if (bezelAlong < 1.0) {
        float shine = (uDark > 0.5 ? 0.56 : 0.92) * pow(min(1.0, toLight), 1.5) * (1.0 - pow(bezelAlong, 1.5));
        glass = mix(glass, float3(1.0), clamp(shine, 0.0, 1.0));
    }

    // 浅色白底上的极细玻璃界线
    if (uDark < 0.5 && uTinted < 0.5) {
        float outlineLine = smoothstep(-0.75 * devicePx, 0.0, dist);
        glass = mix(glass, float3(0.0), outlineLine * 0.06);
    }

    // 扩散光波（GLOW + LIGHT，按压亮起、松手向外扩散淡出）
    if (uGlow > 0.005) {
        float2 tLocal = (uTouch - center) / unit;
        float baseR = clamp(max(halfBox.x, halfBox.y) * 1.45, 38.0, 190.0) * max(uGlowSpread, 0.5);
        float dTouch = length(local - tLocal);
        float whiteLight = (uDark > 0.5 ? 0.28 : 0.44) * uGlow * max(1.0 - dTouch / baseR, 0.0);
        float glowGauss = 0.72 * uGlow * exp(-dot(local - tLocal, local - tLocal) / max(baseR * baseR * 0.45, 1.0));
        float gL = max(dot(glass, float3(0.2126, 0.7152, 0.0722)), 0.005);
        glass *= pow(gL, 1.0 / (1.0 + glowGauss)) / gL;
        glass = mix(glass, float3(1.0), clamp(whiteLight, 0.0, 0.78));
    }

    float3 clamped = clamp(glass, 0.0, 1.0);
    return half4(half3(clamped * mask), half(mask));
}
"""
