package com.memo.notes.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.memo.notes.NotesApp
import com.memo.notes.editor.ImageCache
import com.memo.notes.ui.theme.LocalIos
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// ============================================================ 基础

@Composable
fun T(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 17.sp,
    weight: FontWeight = FontWeight.Normal,
    color: Color = LocalIos.current.label,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign = TextAlign.Unspecified,
    family: FontFamily? = null,
    italic: Boolean = false,
    underline: Boolean = false,
    strike: Boolean = false,
) {
    val style = TextStyle(
        color = color,
        fontSize = size,
        fontWeight = weight,
        textAlign = align,
        fontFamily = family ?: com.memo.notes.editor.AppComposeFonts.family(weight, italic),
        fontStyle = if (italic) androidx.compose.ui.text.font.FontStyle.Italic else null,
        textDecoration = when {
            underline && strike -> androidx.compose.ui.text.style.TextDecoration.combine(
                listOf(androidx.compose.ui.text.style.TextDecoration.Underline, androidx.compose.ui.text.style.TextDecoration.LineThrough)
            )
            underline -> androidx.compose.ui.text.style.TextDecoration.Underline
            strike -> androidx.compose.ui.text.style.TextDecoration.LineThrough
            else -> null
        },
    )
    // 含多人表情序列时，交给系统表情绘制（Fluent 没有这类表情）
    val fontVer = com.memo.notes.editor.AppFonts.configVersion
    val rich = remember(text, fontVer) {
        if (com.memo.notes.editor.AppFonts.emojiAvailable && com.memo.notes.editor.EmojiFallback.hasCandidate(text)) {
            com.memo.notes.editor.EmojiFallback.annotate(text)
        } else null
    }
    if (rich != null) BasicText(rich, modifier, style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    else BasicText(text, modifier, style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Icon(icon: ImageVector, tint: Color = LocalIos.current.label, size: Dp = 22.dp, modifier: Modifier = Modifier) {
    Image(icon, contentDescription = null, modifier = modifier.size(size), colorFilter = ColorFilter.tint(tint))
}

/** iOS 式按下缩放（无水波纹），可选支持长按触发 */
@Composable
fun Modifier.pressScale(
    enabled: Boolean = true,
    scale: Float = 0.9f,
    onLongPress: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    if (onLongPress == null) {
        val src = remember { MutableInteractionSource() }
        val pressed by src.collectIsPressedAsState()
        val sState = animateFloatAsState(if (pressed) scale else 1f, spring(stiffness = 1200f), label = "press")
        return this
            .graphicsLayer { val s = sState.value; scaleX = s; scaleY = s }
            .clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
    }
    var pressed by remember { mutableStateOf(false) }
    val curClick by rememberUpdatedState(onClick)
    val curLong by rememberUpdatedState(onLongPress)
    val sState = animateFloatAsState(if (pressed) scale else 1f, spring(stiffness = 1200f), label = "pressLp")
    return this
        .graphicsLayer { val s = sState.value; scaleX = s; scaleY = s }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            detectTapGestures(
                onPress = {
                    pressed = true
                    tryAwaitRelease()
                    pressed = false
                },
                onTap = { curClick() },
                onLongPress = { curLong() },
            )
        }
}

// ============================================================ Liquid Glass 风格按钮

@Composable
fun GlassCircle(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    iconSize: Dp = 22.dp,
    tint: Color = LocalIos.current.label,
    enabled: Boolean = true,
    overlay: ImageVector? = null,
    iconModifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val c = LocalIos.current
    Box(
        modifier
            .size(size)
            .liquidGlassSurface(
                shape = CircleShape,
                frostStrength = 0.22f,
                blurRadiusDp = 2.4f,
                clickable = true,
                enabled = enabled,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, if (enabled) tint else c.tertiary, iconSize, iconModifier)
        if (overlay != null) Icon(overlay, c.glass.copy(alpha = 1f), iconSize)
    }
}

@Composable
fun TintCircle(icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 46.dp, onClick: () -> Unit) {
    val c = LocalIos.current
    Box(
        modifier
            .size(size)
            .liquidGlassSurface(
                shape = CircleShape,
                tintColor = c.tint,
                blurRadiusDp = 2.0f,
                clickable = true,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, c.onTint, 22.dp)
    }
}

@Composable
fun GlassPill(
    text: String,
    modifier: Modifier = Modifier,
    bold: Boolean = false,
    color: Color = LocalIos.current.label,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val c = LocalIos.current
    Box(
        modifier
            .height(46.dp)
            .liquidGlassSurface(
                shape = CircleShape,
                frostStrength = 0.24f,
                blurRadiusDp = 2.6f,
                clickable = true,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        T(text, size = 17.sp, weight = if (bold) FontWeight.SemiBold else FontWeight.Medium, color = if (enabled) color else c.tertiary)
    }
}

@Composable
fun GlassCapsule(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val group = remember { GlassGroupState() }
    CompositionLocalProvider(LocalGlassGroup provides group) {
        Row(
            modifier
                .height(46.dp)
                .liquidGlassSurface(
                    shape = CircleShape,
                    frostStrength = 0.22f,
                    blurRadiusDp = 2.4f,
                    enableGelPull = true,
                    groupState = group,
                )
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
fun CapsuleButton(icon: ImageVector, enabled: Boolean = true, active: Boolean = false, onClick: () -> Unit) {
    val c = LocalIos.current
    val lg = LiquidGlass.enabled
    val group = LocalGlassGroup.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    var originInRoot by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(src, group, enabled, lg) {
        if (!lg || group == null) return@LaunchedEffect
        src.interactions.collect { inter ->
            when (inter) {
                is PressInteraction.Press -> if (enabled) {
                    group.touchInRoot = originInRoot + inter.pressPosition
                    group.pressed = true
                    group.pulseTick++
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    group.pressed = false
                }
            }
        }
    }

    val iconScale by animateFloatAsState(
        targetValue = when {
            !enabled || !pressed -> 1f
            lg -> 1.08f
            else -> 0.9f
        },
        animationSpec = if (lg) spring(dampingRatio = 0.52f, stiffness = 500f) else spring(stiffness = 1200f),
        label = "capBtn",
    )

    Box(
        Modifier
            .size(width = 46.dp, height = 46.dp)
            .onGloballyPositioned { originInRoot = it.positionOnScreen() }
            .clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (lg && enabled && (pressed || active)) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            active -> c.tint.copy(alpha = if (c.dark) 0.24f else 0.16f)
                            c.dark -> Color.White.copy(alpha = 0.14f)
                            else -> Color.Black.copy(alpha = 0.06f)
                        }
                    )
            )
        }
        Icon(
            icon,
            if (!enabled) c.tertiary else if (active) c.tint else c.label,
            22.dp,
            Modifier.graphicsLayer { scaleX = iconScale; scaleY = iconScale },
        )
    }
}

@Composable
fun CapsuleTextButton(text: String, active: Boolean = false, onClick: () -> Unit) {
    val c = LocalIos.current
    val lg = LiquidGlass.enabled
    val group = LocalGlassGroup.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    var originInRoot by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(src, group, lg) {
        if (!lg || group == null) return@LaunchedEffect
        src.interactions.collect { inter ->
            when (inter) {
                is PressInteraction.Press -> {
                    group.touchInRoot = originInRoot + inter.pressPosition
                    group.pressed = true
                    group.pulseTick++
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    group.pressed = false
                }
            }
        }
    }

    val textScale by animateFloatAsState(
        targetValue = if (!pressed) 1f else if (lg) 1.07f else 0.9f,
        animationSpec = if (lg) spring(dampingRatio = 0.52f, stiffness = 500f) else spring(stiffness = 1200f),
        label = "capTxt",
    )

    Box(
        Modifier
            .height(46.dp)
            .widthIn(min = 46.dp)
            .onGloballyPositioned { originInRoot = it.positionOnScreen() }
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        if ((lg && (pressed || active)) || (!lg && active)) {
            Box(
                Modifier
                    .size(width = 40.dp, height = 38.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            active -> c.tint.copy(alpha = if (c.dark) 0.24f else 0.18f)
                            c.dark -> Color.White.copy(alpha = 0.14f)
                            else -> Color.Black.copy(alpha = 0.06f)
                        }
                    )
            )
        }
        T(
            text,
            size = 19.sp,
            weight = FontWeight.Medium,
            color = if (active) c.tint else c.label,
            modifier = Modifier.graphicsLayer { scaleX = textScale; scaleY = textScale },
        )
    }
}

// ============================================================ 标题 / 分组列表

@Composable
fun LargeTitle(text: String, subtitle: String? = null) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 6.dp)) {
        T(text, size = 34.sp, weight = FontWeight.Bold, maxLines = 1)
        if (subtitle != null) T(subtitle, size = 15.sp, color = LocalIos.current.secondary, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
fun SectionHeader(title: String, collapsed: Boolean? = null, onToggle: (() -> Unit)? = null) {
    val c = LocalIos.current
    val rot by animateFloatAsState(if (collapsed == true) -90f else 0f, tween(220), label = "chev")
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onToggle != null) Modifier.clickable(remember { MutableInteractionSource() }, null, onClick = onToggle) else Modifier)
            .padding(start = 20.dp, end = 22.dp, top = 22.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(title, size = 22.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
        if (onToggle != null) Icon(Ic.ChevronDown, c.secondary, 18.dp, Modifier.rotate(rot))
    }
}

fun groupShape(first: Boolean, last: Boolean, r: Dp = 26.dp): Shape = RoundedCornerShape(
    topStart = if (first) r else 0.dp,
    topEnd = if (first) r else 0.dp,
    bottomStart = if (last) r else 0.dp,
    bottomEnd = if (last) r else 0.dp,
)

/** 分组列表中的一行：按下变灰、长按回调（附带按下位置） */
@Composable
fun GroupedRow(
    first: Boolean,
    last: Boolean,
    modifier: Modifier = Modifier,
    separatorStart: Dp = 20.dp,
    background: Color = LocalIos.current.card,
    onClick: (() -> Unit)?,
    onLongPress: ((Offset) -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val c = LocalIos.current
    var pressed by remember { mutableStateOf(false) }
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = modifier
            .fillMaxWidth()
            .background(if (pressed) c.pressed else background)
            .pointerInput(onClick, onLongPress) {
                if (onClick == null && onLongPress == null) return@pointerInput
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = { onClick?.invoke() },
                    onLongPress = if (onLongPress != null) { o -> onLongPress(o) } else null,
                )
            },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
        if (!last) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = separatorStart)
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(c.separator)
            )
        }
    }
}

// ============================================================ 左右滑动操作

class SwipeAction(val icon: ImageVector, val label: String, val color: Color, val onClick: () -> Unit)

@Composable
fun SwipeRow(
    key: Any,
    openKey: MutableState<Any?>,
    leading: List<SwipeAction>,
    trailing: List<SwipeAction>,
    shape: Shape,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val actionW = with(density) { 74.dp.toPx() }
    var x by remember(key) { mutableFloatStateOf(0f) }
    var rowW by remember { mutableIntStateOf(1) }
    val scope = rememberCoroutineScope()
    var anim by remember { mutableStateOf<Job?>(null) }
    val canSwipe = enabled && (leading.isNotEmpty() || trailing.isNotEmpty())
    fun animateTo(target: Float, then: (() -> Unit)? = null) {
        anim?.cancel()
        anim = scope.launch {
            animate(x, target, animationSpec = spring(dampingRatio = 0.86f, stiffness = 500f)) { v, _ -> x = v }
            then?.invoke()
        }
    }
    LaunchedEffect(openKey.value, canSwipe) {
        if ((!canSwipe || openKey.value != key) && x != 0f) animateTo(0f)
    }
    val maxRight = if (leading.isEmpty()) 0f else rowW.toFloat()
    val maxLeft = if (trailing.isEmpty()) 0f else -rowW.toFloat()
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .onSizeChanged { rowW = it.width.coerceAtLeast(1) }
            .clipToBounds()
    ) {
        if (x > 0.5f && leading.isNotEmpty()) {
            Row(Modifier.matchParentSize()) {
                val w = with(density) { (x / leading.size).toDp() }
                leading.forEach { a -> ActionCell(a, w) { animateTo(0f); a.onClick() } }
            }
        }
        if (x < -0.5f && trailing.isNotEmpty()) {
            Row(Modifier.matchParentSize(), horizontalArrangement = Arrangement.End) {
                val w = with(density) { (-x / trailing.size).toDp() }
                trailing.asReversed().forEach { a -> ActionCell(a, w) { animateTo(0f); a.onClick() } }
            }
        }
        Box(
            Modifier
                .graphicsLayer { translationX = x }
                .draggable(
                    state = rememberDraggableState { d ->
                        anim?.cancel()
                        x = (x + d).coerceIn(maxLeft, maxRight)
                    },
                    orientation = Orientation.Horizontal,
                    enabled = canSwipe,
                    onDragStarted = { openKey.value = key },
                    onDragStopped = { v ->
                        when {
                            x > rowW * 0.55f && leading.isNotEmpty() -> animateTo(0f) { leading.first().onClick() }
                            x < -rowW * 0.55f && trailing.isNotEmpty() -> animateTo(maxLeft) { trailing.first().onClick(); x = 0f }
                            x > 0 && (x > actionW * 0.5f * leading.size || v > 800f) -> animateTo(actionW * leading.size)
                            x < 0 && (-x > actionW * 0.5f * trailing.size || v < -800f) -> animateTo(-actionW * trailing.size)
                            else -> animateTo(0f)
                        }
                    },
                )
        ) {
            content()
        }
    }
}

@Composable
private fun ActionCell(a: SwipeAction, width: Dp, onClick: () -> Unit) {
    Box(
        Modifier
            .width(width)
            .fillMaxHeight()
            .background(a.color)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (width > 40.dp) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(a.icon, Color.White, 22.dp)
                T(a.label, size = 13.sp, color = Color.White, weight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

// ============================================================ 弹出菜单（仿 iOS 上下文菜单）

class MenuItem(
    val title: String,
    val icon: ImageVector? = null,
    val destructive: Boolean = false,
    val checked: Boolean = false,
    val onClick: () -> Unit,
)

/** 菜单内容卡片（供弹窗与窗内浮层共用）；Liquid Glass 下复现 Apple 按钮锚点液态绽放 + 硬件高斯磨砂 */
@Composable
private fun IosMenuCard(
    items: List<MenuItem?>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    transformOrigin: TransformOrigin = TransformOrigin.Center,
    visible: Boolean = true,
    onExitFinished: (() -> Unit)? = null,
) {
    val c = LocalIos.current
    val lg = LiquidGlass.enabled
    val scaleXAnim = remember { Animatable(if (lg) 0.42f else 0.85f) }
    val scaleYAnim = remember { Animatable(if (lg) 0.30f else 0.85f) }
    val alphaAnim = remember { Animatable(0f) }
    LaunchedEffect(visible) {
        if (visible) {
            if (lg) {
                launch { scaleXAnim.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 460f)) }
                launch { scaleYAnim.animateTo(1f, spring(dampingRatio = 0.64f, stiffness = 360f)) }
                alphaAnim.animateTo(1f, tween(140))
            } else {
                launch { scaleXAnim.animateTo(1f, spring(dampingRatio = 0.75f, stiffness = 700f)) }
                launch { scaleYAnim.animateTo(1f, spring(dampingRatio = 0.75f, stiffness = 700f)) }
                alphaAnim.animateTo(1f, tween(110))
            }
        } else {
            val sxTarget = if (lg) 0.52f else 0.88f
            val syTarget = if (lg) 0.38f else 0.88f
            launch { scaleXAnim.animateTo(sxTarget, tween(150, easing = FastOutSlowInEasing)) }
            launch { scaleYAnim.animateTo(syTarget, tween(150, easing = FastOutSlowInEasing)) }
            alphaAnim.animateTo(0f, tween(135, easing = FastOutSlowInEasing))
            onExitFinished?.invoke()
        }
    }
    Column(
        modifier
            .graphicsLayer {
                this.transformOrigin = transformOrigin
                scaleX = scaleXAnim.value
                scaleY = scaleYAnim.value
                alpha = alphaAnim.value
            }
            .width(254.dp)
            .then(
                if (lg) {
                    Modifier.liquidGlassSurface(
                        shape = RoundedCornerShape(22.dp),
                        cornerRadius = 22.dp,
                        frostStrength = 0.50f,
                        blurRadiusDp = 14.0f,
                        elevation = 20.dp,
                        swellPressScale = 1.018f,
                        enableGelPull = true,
                        openFlash = true,
                    )
                } else {
                    Modifier
                        .shadow(24.dp, RoundedCornerShape(22.dp), ambientColor = Color.Black.copy(alpha = 0.2f), spotColor = Color.Black.copy(alpha = 0.25f))
                        .clip(RoundedCornerShape(22.dp))
                        .background(c.menuBg)
                }
            )
            .verticalScroll(rememberScrollState())
            .padding(vertical = if (lg) 4.dp else 0.dp)
    ) {
        items.forEachIndexed { i, item ->
            if (item == null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (lg) 12.dp else 0.dp, vertical = if (lg) 4.dp else 0.dp)
                        .height(if (lg) 5.dp else 8.dp)
                        .clip(if (lg) RoundedCornerShape(3.dp) else RoundedCornerShape(0.dp))
                        .background(
                            if (lg) {
                                if (c.dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)
                            } else c.fill
                        )
                )
            } else {
                if (i > 0 && items[i - 1] != null) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (lg) 14.dp else 0.dp)
                            .height(0.5.dp)
                            .background(c.separator.copy(alpha = if (lg) 0.65f else 1f))
                    )
                }
                var pressed by remember { mutableStateOf(false) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (lg) {
                                Modifier
                                    .padding(horizontal = 6.dp, vertical = 1.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (pressed) (if (c.dark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.08f))
                                        else Color.Transparent
                                    )
                            } else {
                                Modifier.background(if (pressed) c.pressed else Color.Transparent)
                            }
                        )
                        .pointerInput(item) {
                            detectTapGestures(
                                onPress = { pressed = true; tryAwaitRelease(); pressed = false },
                                onTap = { onDismiss(); item.onClick() },
                            )
                        }
                        .padding(horizontal = if (lg) 12.dp else 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(22.dp)) {
                        if (item.checked) Icon(Ic.Check, c.label, 16.dp)
                    }
                    T(item.title, size = 17.sp, color = if (item.destructive) c.destructive else c.label, modifier = Modifier.weight(1f), maxLines = 1)
                    if (item.icon != null) Icon(item.icon, if (item.destructive) c.destructive else c.label, 20.dp)
                }
            }
        }
    }
}

/** items 中的 null 表示分组粗分隔线 */
@Composable
fun IosMenu(
    anchor: IntOffset,
    onDismiss: () -> Unit,
    items: List<MenuItem?>,
    alignEnd: Boolean = false,
    transformOrigin: TransformOrigin? = null,
) {
    var flippedUp by remember { mutableStateOf(false) }
    Popup(
        popupPositionProvider = remember(anchor, alignEnd) {
            object : PopupPositionProvider {
                override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                    var px = anchorBounds.left + anchor.x - if (alignEnd) popupContentSize.width else 0
                    var py = anchorBounds.top + anchor.y
                    val flip = py + popupContentSize.height > windowSize.height - 40
                    flippedUp = flip
                    if (flip) py = (anchorBounds.top + anchor.y - popupContentSize.height).coerceAtLeast(40)
                    px = px.coerceIn(24, (windowSize.width - popupContentSize.width - 24).coerceAtLeast(24))
                    return IntOffset(px, py)
                }
            }
        },
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        val origin = transformOrigin ?: TransformOrigin(
            pivotFractionX = if (alignEnd) 0.90f else 0.14f,
            pivotFractionY = if (flippedUp) 0.95f else 0.05f,
        )
        IosMenuCard(items = items, onDismiss = onDismiss, transformOrigin = origin)
    }
}

/**
 * 窗内浮层菜单：不新建 Android PopupWindow，避免在编辑态抢走 EditText 焦点或触发输入法反复显隐。
 * 支持展开与收起双向液态绽放/回缩过渡。
 */
@Composable
fun BoxScope.IosInlineMenu(
    visible: Boolean,
    alignment: Alignment,
    modifier: Modifier = Modifier,
    transformOrigin: TransformOrigin = TransformOrigin.Center,
    onDismiss: () -> Unit,
    items: List<MenuItem?>,
) {
    var mounted by remember { mutableStateOf(visible) }
    LaunchedEffect(visible) {
        if (visible) mounted = true
    }
    if (!mounted) return
    Box(
        Modifier
            .fillMaxSize()
            .then(if (visible) Modifier.pointerInput(Unit) { detectTapGestures { onDismiss() } } else Modifier)
    ) {
        IosMenuCard(
            items = items,
            onDismiss = onDismiss,
            transformOrigin = transformOrigin,
            visible = visible,
            onExitFinished = { if (!visible) mounted = false },
            modifier = Modifier
                .align(alignment)
                .then(modifier)
                .then(if (visible) Modifier.pointerInput(Unit) { detectTapGestures { } } else Modifier),
        )
    }
}

// ============================================================ 弹窗（iOS 26 样式）

class AlertButton(val text: String, val kind: Kind = Kind.Normal, val enabled: Boolean = true, val onClick: () -> Unit) {
    enum class Kind { Normal, Cancel, Primary, Destructive }
}

class AlertField(val value: String, val placeholder: String, val onChange: (String) -> Unit)

@Composable
fun IosAlert(title: String, message: String? = null, field: AlertField? = null, buttons: List<AlertButton>, onDismiss: () -> Unit) {
    val c = LocalIos.current
    val lg = LiquidGlass.enabled
    val scale = remember { Animatable(if (lg) 0.86f else 1f) }
    val alpha = remember { Animatable(if (lg) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (lg) {
            launch { scale.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 460f)) }
            alpha.animateTo(1f, tween(130))
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val alertShape = RoundedCornerShape(34.dp)
        Column(
            Modifier
                .width(300.dp)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                    this.alpha = alpha.value
                }
                .shadow(30.dp, alertShape)
                .clip(alertShape)
                .background(
                    if (lg) {
                        if (c.dark) Color(0xEB26262A) else Color(0xF2FAFAFC)
                    } else {
                        if (c.dark) Color(0xFF2C2C2E) else Color(0xFFF9F9F9)
                    }
                )
                .then(
                    if (lg) {
                        Modifier.border(
                            width = 1.15.dp,
                            brush = Brush.linearGradient(
                                listOf(
                                    Color.White.copy(alpha = if (c.dark) 0.36f else 0.92f),
                                    Color.White.copy(alpha = if (c.dark) 0.06f else 0.24f),
                                    Color.White.copy(alpha = if (c.dark) 0.24f else 0.72f),
                                )
                            ),
                            shape = alertShape,
                        )
                    } else Modifier
                )
                .padding(start = 18.dp, end = 18.dp, top = 22.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            T(title, size = 17.sp, weight = FontWeight.SemiBold, align = TextAlign.Center)
            if (message != null) {
                T(message, size = 14.sp, color = c.label.copy(alpha = 0.8f), align = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
            }
            if (field != null) {
                val fr = remember { FocusRequester() }
                LaunchedEffect(Unit) { fr.requestFocus() }
                Box(
                    Modifier
                        .padding(top = 16.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.fill)
                        .padding(horizontal = 12.dp, vertical = 11.dp)
                ) {
                    if (field.value.isEmpty()) T(field.placeholder, size = 17.sp, color = c.secondary)
                    BasicTextField(
                        value = field.value,
                        onValueChange = field.onChange,
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 17.sp, color = c.label, fontFamily = com.memo.notes.editor.AppComposeFonts.family(null)),
                        cursorBrush = SolidColor(c.tint),
                        modifier = Modifier.fillMaxWidth().focusRequester(fr),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            buttons.firstOrNull { it.kind == AlertButton.Kind.Primary && it.enabled }?.onClick?.invoke()
                        }),
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            val vertical = buttons.size > 2
            if (vertical) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons.forEach { AlertCapsule(it, Modifier.fillMaxWidth()) } }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { buttons.forEach { AlertCapsule(it, Modifier.weight(1f)) } }
            }
        }
    }
}

@Composable
private fun AlertCapsule(b: AlertButton, modifier: Modifier) {
    val c = LocalIos.current
    val bg = when (b.kind) {
        AlertButton.Kind.Primary -> if (b.enabled) c.tint else c.fill
        else -> c.fill
    }
    val fg = when (b.kind) {
        AlertButton.Kind.Primary -> if (b.enabled) c.onTint else c.secondary
        AlertButton.Kind.Destructive -> c.destructive
        else -> c.label
    }
    val lg = LiquidGlass.enabled
    if (lg) {
        val primary = b.kind == AlertButton.Kind.Primary && b.enabled
        Box(
            modifier
                .height(48.dp)
                .liquidGlassSurface(
                    shape = CircleShape,
                    tintColor = if (primary) c.tint else null,
                    frostStrength = 0.34f,
                    blurRadiusDp = 3.0f,
                    elevation = 6.dp,
                    clickable = true,
                    enabled = b.enabled,
                    swellPressScale = 1.05f,
                    onClick = b.onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            T(b.text, size = 17.sp, weight = if (b.kind == AlertButton.Kind.Primary) FontWeight.SemiBold else FontWeight.Medium, color = fg)
        }
    } else {
        Box(
            modifier
                .height(48.dp)
                .pressScale(b.enabled, 0.96f, onClick = b.onClick)
                .clip(CircleShape)
                .background(bg),
            contentAlignment = Alignment.Center,
        ) {
            T(b.text, size = 17.sp, weight = if (b.kind == AlertButton.Kind.Primary) FontWeight.SemiBold else FontWeight.Medium, color = fg)
        }
    }
}

/** 底部弹出面板 */
@Composable
fun IosSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalIos.current
    val lg = LiquidGlass.enabled
    val offset = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        offset.animateTo(
            0f,
            if (lg) spring(dampingRatio = 0.84f, stiffness = 440f) else spring(dampingRatio = 0.9f, stiffness = 500f),
        )
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val dialogView = LocalView.current
        val dialogCtx = LocalContext.current
        LaunchedEffect(dialogView) {
            com.memo.notes.core.GpuRenderer.applyToView(dialogView)
            (dialogView.parent as? DialogWindowProvider)?.window?.let {
                com.memo.notes.core.GpuRenderer.applyToDialogWindow(it, dialogCtx)
            }
        }
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { onDismiss() } },
            contentAlignment = Alignment.BottomCenter,
        ) {
            val wide = maxWidth >= 600.dp
            val sheetShape = if (wide) RoundedCornerShape(28.dp) else RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
            Column(
                Modifier
                    .then(
                        if (wide) Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp)
                        else Modifier.fillMaxWidth()
                    )
                    .graphicsLayer { translationY = size.height * offset.value }
                    .clip(sheetShape)
                    .background(if (c.dark) Color(0xFF121214) else c.groupedBg)
                    .then(
                        when {
                            lg -> Modifier.border(
                                width = 1.dp,
                                brush = Brush.verticalGradient(
                                    0f to Color.White.copy(alpha = if (c.dark) 0.32f else 0.88f),
                                    0.18f to Color.White.copy(alpha = if (c.dark) 0.06f else 0.14f),
                                    1f to Color.Transparent,
                                ),
                                shape = sheetShape,
                            )
                            c.dark -> Modifier.border(0.5.dp, c.glassBorder, sheetShape)
                            else -> Modifier
                        }
                    )
                    .pointerInput(Unit) { detectTapGestures { } }
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp),
                content = content,
            )
        }
    }
}

// ============================================================ 底部搜索栏

@Composable
fun BottomSearchBar(
    query: String,
    onQuery: (String) -> Unit,
    active: Boolean,
    onActive: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    val c = LocalIos.current
    val focus = LocalFocusManager.current
    val fr = remember { FocusRequester() }
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .height(50.dp)
                .liquidGlassSurface(
                    shape = CircleShape,
                    frostStrength = 0.36f,
                    blurRadiusDp = 5.0f,
                    swellPressScale = 1.025f,
                    enableGelPull = true,
                )
                .clickable(remember { MutableInteractionSource() }, null) { fr.requestFocus() }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ic.Search, c.label, 20.dp)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) T("搜索", size = 17.sp, color = c.secondary)
                BasicTextField(
                    value = query,
                    onValueChange = { next ->
                        onQuery(next)
                        if (next.isNotEmpty() && !active) onActive(true)
                    },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 17.sp, color = c.label, fontFamily = com.memo.notes.editor.AppComposeFonts.family(null)),
                    cursorBrush = SolidColor(c.tint),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (query.isNotBlank() && !active) onActive(true)
                        focus.clearFocus()
                    }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(fr)
                        .onFocusChanged { if (it.isFocused) onActive(true) },
                )
            }
            if (query.isNotEmpty()) {
                Box(
                    Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(c.secondary.copy(alpha = 0.6f))
                        .clickable { onQuery("") },
                    contentAlignment = Alignment.Center,
                ) { Icon(Ic.Xmark, c.card, 12.dp) }
            }
        }
        Spacer(Modifier.width(12.dp))
        if (active) {
            GlassCircle(Ic.Xmark, size = 50.dp) {
                onQuery("")
                focus.clearFocus()
                onActive(false)
            }
        } else trailing?.invoke()
    }
}

// ============================================================ 缩略图

@Composable
fun Thumb(name: String, modifier: Modifier = Modifier, reqWidth: Int = 160) {
    val c = LocalIos.current
    val store = NotesApp.instance.attachments
    // 不在主线程执行 File.exists()，交由多核位图线程池异步判定缩略图/原图并解码 GPU 硬件位图
    val primary = remember(name, reqWidth) {
        if (reqWidth <= com.memo.notes.data.AttachmentStore.THUMB_DIM) store.thumb(name) else store.file(name)
    }
    val fallback = remember(name, reqWidth) {
        if (reqWidth <= com.memo.notes.data.AttachmentStore.THUMB_DIM) store.file(name) else null
    }
    var bmp by remember(primary, reqWidth) {
        mutableStateOf<ImageBitmap?>(ImageCache.peekImageBitmap(primary, fallback, reqWidth))
    }
    LaunchedEffect(primary, reqWidth) {
        if (bmp == null) {
            ImageCache.getImageBitmap(primary, fallback, reqWidth) { b -> if (b != null) bmp = b }
                ?.let { bmp = it }
        }
    }
    Box(modifier.clip(RoundedCornerShape(7.dp)).background(c.fill)) {
        bmp?.let { Image(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
    }
}

@Composable
fun IosProgressBar(
    progress: Float?,
    modifier: Modifier = Modifier,
    height: Dp = 5.dp,
    trackColor: Color = LocalIos.current.fill,
    fillColor: Color = LocalIos.current.tint,
) {
    val clamped = progress?.coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = clamped ?: 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "iosProgress",
    )
    val sweep = if (clamped == null) {
        val inf = rememberInfiniteTransition(label = "iosProgressInf")
        inf.animateFloat(
            initialValue = -0.35f,
            targetValue = 1.15f,
            animationSpec = infiniteRepeatable(tween(1150, easing = LinearEasing), RepeatMode.Restart),
            label = "iosProgressSweep",
        ).value
    } else 0f

    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
    ) {
        val r = size.height / 2f
        val cr = CornerRadius(r, r)
        drawRoundRect(color = trackColor, cornerRadius = cr)
        if (clamped != null) {
            val w = (size.width * animated).coerceAtLeast(if (animated > 0.005f) size.height else 0f)
            if (w > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        0f to fillColor.copy(alpha = 0.88f),
                        1f to fillColor,
                        startX = 0f,
                        endX = w,
                    ),
                    size = Size(w, size.height),
                    cornerRadius = cr,
                )
            }
        } else {
            val segW = size.width * 0.36f
            val startX = (sweep * size.width).coerceIn(-segW, size.width)
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    0f to fillColor.copy(alpha = 0.15f),
                    0.5f to fillColor,
                    1f to fillColor.copy(alpha = 0.15f),
                    startX = startX,
                    endX = startX + segW,
                ),
                topLeft = Offset(startX, 0f),
                size = Size(segW, size.height),
                cornerRadius = cr,
            )
        }
    }
}

@Composable
fun BoxScope.EmptyHint(text: String) {
    T(text, size = 17.sp, color = LocalIos.current.secondary, modifier = Modifier.align(Alignment.Center))
}

fun Modifier.onTapOutside(onTap: () -> Unit) = pointerInput(Unit) { detectTapGestures { onTap() } }

@Suppress("unused")
private fun Float.near(o: Float) = abs(this - o) < 0.5f
