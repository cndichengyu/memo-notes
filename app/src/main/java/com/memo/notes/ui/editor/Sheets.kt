package com.memo.notes.ui.editor

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import com.memo.notes.NotesApp
import com.memo.notes.core.AppExecutors
import com.memo.notes.core.GpuRenderer
import com.memo.notes.editor.ImageCache
import com.memo.notes.security.PrivacyLock
import com.memo.notes.ui.Haptics
import com.memo.notes.ui.components.GlassCircle
import com.memo.notes.ui.components.GlassPill
import com.memo.notes.ui.components.Ic
import com.memo.notes.ui.components.Icon
import com.memo.notes.ui.components.ProvideLiquidGlassBackdrop
import com.memo.notes.ui.components.T
import com.memo.notes.ui.components.liquidGlassBackdrop
import com.memo.notes.ui.components.liquidGlassSurface
import com.memo.notes.ui.components.pressScale
import com.memo.notes.ui.components.rememberLiquidGlassBackdrop
import com.memo.notes.ui.theme.DarkColors
import com.memo.notes.ui.theme.LocalIos
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private val fullScreen = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)

// ============================================================ 图片查看（双指缩放、双击定点放大、多图切换、保存相册与分享）

internal fun shareAttachmentImage(context: Context, fileName: String, locked: Boolean) {
    val f = NotesApp.instance.attachments.file(fileName)
    if (!f.isFile) {
        Toast.makeText(context, "图片文件不存在", Toast.LENGTH_SHORT).show()
        return
    }
    if (locked) PrivacyLock.suppressAutoLockBriefly()
    val mime = NotesApp.instance.attachments.mimeTypeOf(f)
    val uri = runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    }.getOrNull() ?: return
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(f.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(Intent.createChooser(send, "分享图片"))
    }.onFailure {
        Toast.makeText(context, "无法调起系统分享", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun ImageViewer(
    files: List<String>,
    initialIndex: Int = 0,
    locked: Boolean = false,
    onDismiss: () -> Unit,
) {
    if (files.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val density = LocalDensity.current
    val widthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() } * 2
    val scope = rememberCoroutineScope()
    val safeInitial = initialIndex.coerceIn(0, files.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial) { files.size }
    var controlsVisible by remember { mutableStateOf(true) }
    var currentZoomed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var savingAll by remember { mutableStateOf(false) }
    var savedFile by remember { mutableStateOf<String?>(null) }
    var bannerMsg by remember { mutableStateOf<String?>(null) }
    var bannerOk by remember { mutableStateOf(true) }
    var backdropTick by remember { mutableLongStateOf(0L) }
    var pendingSaveAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    LaunchedEffect(pagerState.currentPage) {
        currentZoomed = false
        backdropTick++
    }
    LaunchedEffect(savedFile) {
        if (savedFile != null) {
            delay(2000)
            savedFile = null
        }
    }
    LaunchedEffect(bannerMsg) {
        if (bannerMsg != null) {
            delay(2200)
            bannerMsg = null
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = fullScreen) {
        val v = LocalView.current
        val ctx = LocalContext.current
        LaunchedEffect(v, locked) {
            GpuRenderer.applyToView(v)
            (v.parent as? DialogWindowProvider)?.window?.let { w ->
                GpuRenderer.applyToDialogWindow(w, ctx)
                WindowCompat.getInsetsController(w, v).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
                if (locked) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }

        val requestStoragePerm = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            val next = pendingSaveAction
            pendingSaveAction = null
            if (granted) {
                next?.invoke()
            } else {
                bannerOk = false
                bannerMsg = "需要存储权限才能保存图片到相册"
            }
        }

        fun runWithStoragePermission(action: () -> Unit) {
            if (Build.VERSION.SDK_INT >= 29 ||
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            ) {
                action()
            } else {
                if (locked) PrivacyLock.suppressAutoLockBriefly()
                pendingSaveAction = action
                requestStoragePerm.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }

        val currentFile = files[pagerState.currentPage.coerceIn(0, files.lastIndex)]
        val isCurrentSaved = savedFile == currentFile

        fun saveCurrentImage() {
            if (saving || savingAll) return
            val target = currentFile
            saving = true
            scope.launch {
                val ok = NotesApp.instance.attachments.saveToGallery(target)
                saving = false
                if (ok) {
                    Haptics.tick(ctx)
                    savedFile = target
                    bannerOk = true
                    bannerMsg = "已保存到系统相册"
                } else {
                    bannerOk = false
                    bannerMsg = "保存图片失败"
                }
            }
        }

        fun saveAllImages() {
            if (saving || savingAll) return
            savingAll = true
            scope.launch {
                val (ok, total) = NotesApp.instance.attachments.saveAllToGallery(files)
                savingAll = false
                if (ok > 0) {
                    Haptics.tick(ctx)
                    savedFile = currentFile
                    bannerOk = true
                    bannerMsg = if (ok == total) "已保存全部 $ok 张图片到相册" else "已保存 $ok/$total 张图片到相册"
                } else {
                    bannerOk = false
                    bannerMsg = "保存图片失败"
                }
            }
        }

        val backdrop = rememberLiquidGlassBackdrop { (pagerState.currentPage.toLong() shl 32) xor backdropTick }

        // 全屏看图始终使用深色磨砂/液态玻璃控件，贴合纯黑沉浸画布
        CompositionLocalProvider(LocalIos provides DarkColors) {
            ProvideLiquidGlassBackdrop(backdrop) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    Box(Modifier.fillMaxSize().liquidGlassBackdrop(backdrop, Color.Black)) {
                        if (files.size == 1) {
                            ZoomableImagePage(
                                file = files[0],
                                widthPx = widthPx,
                                isCurrent = true,
                                onToggleControls = { controlsVisible = !controlsVisible },
                                onZoomChanged = { currentZoomed = it },
                                onTransformTick = { backdropTick++ },
                            )
                        } else {
                            HorizontalPager(
                                state = pagerState,
                                userScrollEnabled = !currentZoomed,
                                beyondViewportPageCount = 1,
                                modifier = Modifier.fillMaxSize(),
                            ) { page ->
                                val isCur = page == pagerState.currentPage
                                ZoomableImagePage(
                                    file = files[page],
                                    widthPx = widthPx,
                                    isCurrent = isCur,
                                    onToggleControls = { controlsVisible = !controlsVisible },
                                    onZoomChanged = { if (isCur) currentZoomed = it },
                                    onTransformTick = { backdropTick++ },
                                )
                            }
                        }
                    }

                    // 顶部悬浮栏：关闭按钮、多图页码、批量保存全部
                    AnimatedVisibility(
                        visible = controlsVisible,
                        enter = fadeIn(tween(180)) + slideInVertically(tween(200)) { -it / 2 },
                        exit = fadeOut(tween(150)) + slideOutVertically(tween(160)) { -it / 2 },
                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Black.copy(alpha = 0.56f), Color.Transparent),
                                    ),
                                )
                                .statusBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                        ) {
                            GlassCircle(
                                Ic.Xmark,
                                iconSize = 18.dp,
                                tint = Color.White,
                                modifier = Modifier.align(Alignment.CenterStart),
                                onClick = onDismiss,
                            )

                            if (files.size > 1) {
                                Box(
                                    Modifier
                                        .align(Alignment.Center)
                                        .height(34.dp)
                                        .liquidGlassSurface(
                                            shape = CircleShape,
                                            frostStrength = 0.24f,
                                            blurRadiusDp = 2.4f,
                                        )
                                        .padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    T(
                                        text = "${pagerState.currentPage + 1} / ${files.size}",
                                        size = 14.sp,
                                        weight = FontWeight.SemiBold,
                                        color = Color.White,
                                        maxLines = 1,
                                    )
                                }

                                GlassPill(
                                    text = if (savingAll) "保存中…" else "保存全部",
                                    color = Color.White,
                                    enabled = !savingAll && !saving,
                                    modifier = Modifier.align(Alignment.CenterEnd),
                                    onClick = { runWithStoragePermission(::saveAllImages) },
                                )
                            }
                        }
                    }

                    // 内置轻提示胶囊（位于底部操作栏上方，避免系统 Toast 遮挡按钮）
                    AnimatedVisibility(
                        visible = bannerMsg != null,
                        enter = fadeIn(tween(160)) + slideInVertically(tween(180)) { it / 2 },
                        exit = fadeOut(tween(180)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 82.dp),
                    ) {
                        bannerMsg?.let { msg ->
                            Row(
                                Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xE6222226))
                                    .border(0.5.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (bannerOk) {
                                    Icon(Ic.Check, DarkColors.tint, 16.dp)
                                }
                                T(msg, size = 14.sp, weight = FontWeight.Medium, color = Color.White, maxLines = 1)
                            }
                        }
                    }

                    // 底部悬浮操作栏：一键保存图片到相册 + 分享原图
                    AnimatedVisibility(
                        visible = controlsVisible,
                        enter = fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 2 },
                        exit = fadeOut(tween(150)) + slideOutVertically(tween(160)) { it / 2 },
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f)),
                                    ),
                                )
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ViewerActionPill(
                                    icon = if (isCurrentSaved) Ic.Check else Ic.Download,
                                    label = when {
                                        saving -> "保存中…"
                                        isCurrentSaved -> "已保存"
                                        else -> "保存图片"
                                    },
                                    tint = if (isCurrentSaved) DarkColors.tint else Color.White,
                                    enabled = !saving && !savingAll,
                                    onClick = { runWithStoragePermission(::saveCurrentImage) },
                                )
                                ViewerActionPill(
                                    icon = Ic.Share,
                                    label = "分享",
                                    tint = Color.White,
                                    enabled = !savingAll,
                                    onClick = { shareAttachmentImage(ctx, currentFile, locked) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerActionPill(
    icon: ImageVector,
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .height(46.dp)
            .liquidGlassSurface(
                shape = CircleShape,
                frostStrength = 0.24f,
                blurRadiusDp = 2.6f,
                clickable = true,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, if (enabled) tint else DarkColors.tertiary, 19.dp)
        T(
            text = label,
            size = 15.5.sp,
            weight = FontWeight.SemiBold,
            color = if (enabled) tint else DarkColors.tertiary,
            maxLines = 1,
        )
    }
}

@Composable
private fun ZoomableImagePage(
    file: String,
    widthPx: Int,
    isCurrent: Boolean,
    onToggleControls: () -> Unit,
    onZoomChanged: (Boolean) -> Unit,
    onTransformTick: () -> Unit,
) {
    val f = remember(file) { NotesApp.instance.attachments.file(file) }
    var bmp by remember(file) { mutableStateOf<ImageBitmap?>(ImageCache.peekImageBitmap(f, null, widthPx)) }
    LaunchedEffect(file) {
        if (bmp == null) {
            ImageCache.getImageBitmap(f, null, widthPx) { b ->
                if (b != null) {
                    bmp = b
                    onTransformTick()
                }
            }?.let {
                bmp = it
                onTransformTick()
            }
        }
    }
    var scale by remember(file) { mutableFloatStateOf(1f) }
    var offset by remember(file) { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(isCurrent) {
        if (!isCurrent && (scale != 1f || offset != Offset.Zero)) {
            scale = 1f
            offset = Offset.Zero
        }
    }
    LaunchedEffect(scale, isCurrent) {
        if (isCurrent) onZoomChanged(scale > 1.01f)
    }

    fun clampOffset(raw: Offset, s: Float): Offset {
        val img = bmp
        if (s <= 1.01f || viewport.width <= 0 || viewport.height <= 0 || img == null) return Offset.Zero
        val imgAspect = img.width.toFloat() / img.height.coerceAtLeast(1)
        val vpAspect = viewport.width.toFloat() / viewport.height.coerceAtLeast(1)
        val fitW = if (imgAspect > vpAspect) viewport.width.toFloat() else viewport.height.toFloat() * imgAspect
        val fitH = if (imgAspect > vpAspect) viewport.width.toFloat() / imgAspect else viewport.height.toFloat()
        val maxX = ((fitW * s - viewport.width) * 0.5f).coerceAtLeast(0f)
        val maxY = ((fitH * s - viewport.height) * 0.5f).coerceAtLeast(0f)
        return Offset(raw.x.coerceIn(-maxX, maxX), raw.y.coerceIn(-maxY, maxY))
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { viewport = it }
            .pointerInput(file, viewport) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var pastSlop = false
                    var zoomAccum = 1f
                    var panAccum = Offset.Zero
                    val touchSlop = viewConfiguration.touchSlop
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val multiTouch = pressed.size >= 2
                        if (!pastSlop) {
                            zoomAccum *= zoomChange
                            panAccum += panChange
                            val centroidSize = event.calculateCentroidSize(useCurrent = false)
                            val zoomMotion = abs(1f - zoomAccum) * centroidSize
                            val panMotion = panAccum.getDistance()
                            if (multiTouch || (scale > 1.01f && panMotion > touchSlop) || zoomMotion > touchSlop) {
                                pastSlop = true
                            }
                        }
                        if (pastSlop && (multiTouch || scale > 1.01f)) {
                            val nextScale = (scale * zoomChange).coerceIn(1f, 6f)
                            val nextOffset = if (nextScale <= 1.01f) Offset.Zero else clampOffset(offset + panChange, nextScale)
                            scale = nextScale
                            offset = nextOffset
                            onTransformTick()
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(file, viewport) {
                detectTapGestures(
                    onTap = { onToggleControls() },
                    onDoubleTap = { tap ->
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val target = 2.5f
                            val center = Offset(viewport.width * 0.5f, viewport.height * 0.5f)
                            val desired = (center - tap) * (target - 1f)
                            scale = target
                            offset = clampOffset(desired, target)
                        }
                        onTransformTick()
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        bmp?.let {
            Image(
                it,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
        }
    }
}

// ============================================================ 表格编辑

@Composable
fun TableEditor(initial: List<List<String>>, onDismiss: () -> Unit, onSave: (List<List<String>>) -> Unit, onDelete: () -> Unit) {
    val c = LocalIos.current
    val rows = remember { mutableStateListOf<List<String>>().apply { addAll(initial) } }
    var cols by remember { mutableIntStateOf(initial.maxOfOrNull { it.size } ?: 1) }
    fun set(r: Int, col: Int, v: String) {
        val row = rows[r].toMutableList()
        while (row.size < cols) row.add("")
        row[col] = v
        rows[r] = row
    }
    Dialog(onDismissRequest = { onSave(rows.toList()) }, properties = fullScreen) {
        Column(
            Modifier
                .fillMaxSize()
                .background(c.groupedBg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassPill("删除表格", onClick = onDelete)
                Spacer(Modifier.weight(1f))
                T("表格", size = 17.sp, weight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                GlassPill("完成", bold = true) { onSave(rows.toList()) }
            }
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                Column(Modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, c.separator, RoundedCornerShape(10.dp))) {
                    rows.forEachIndexed { r, row ->
                        Row {
                            for (col in 0 until cols) {
                                val v = row.getOrElse(col) { "" }
                                Box(
                                    Modifier
                                        .width(132.dp)
                                        .heightIn(min = 46.dp)
                                        .background(if (r == 0) c.fill else c.card)
                                        .border(0.5.dp, c.separator)
                                        .padding(horizontal = 10.dp, vertical = 12.dp),
                                ) {
                                    BasicTextField(
                                        value = v,
                                        onValueChange = { set(r, col, it) },
                                        textStyle = TextStyle(
                                            fontSize = 16.sp, color = c.label,
                                            fontFamily = com.memo.notes.editor.AppComposeFonts.family(if (r == 0) FontWeight.SemiBold else null),
                                            fontWeight = if (r == 0) FontWeight.SemiBold else FontWeight.Normal,
                                        ),
                                        cursorBrush = SolidColor(c.tint),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlassPill("添加行") { rows.add(List(cols) { "" }) }
                GlassPill("添加列") { cols += 1; for (i in rows.indices) rows[i] = rows[i] + "" }
                if (rows.size > 1) GlassPill("删除行") { rows.removeAt(rows.lastIndex) }
                if (cols > 1) GlassPill("删除列") { cols -= 1; for (i in rows.indices) rows[i] = rows[i].take(cols) }
            }
        }
    }
}

// ============================================================ 手绘（GPU 增量图层缓存 + 后台多线程栅格化）

private class Stroke2(
    val color: Color,
    val width: Float,
    val points: MutableList<Offset>,
) {
    /** 增量维护贝塞尔平滑路径，拖拽时 O(1) 追加，避免每帧从零重建全部笔画 */
    val path: Path = Path().apply {
        val first = points.firstOrNull()
        if (first != null) {
            moveTo(first.x, first.y)
            lineTo(first.x + 0.1f, first.y)
        }
    }

    fun appendPoint(pt: Offset) {
        val prev = points.lastOrNull()
        points.add(pt)
        if (prev == null) {
            path.moveTo(pt.x, pt.y)
            path.lineTo(pt.x + 0.1f, pt.y)
        } else {
            val midX = (prev.x + pt.x) * 0.5f
            val midY = (prev.y + pt.y) * 0.5f
            path.quadraticTo(prev.x, prev.y, midX, midY)
        }
    }

    fun finishPath() {
        val last = points.lastOrNull() ?: return
        if (points.size > 1) path.lineTo(last.x, last.y)
    }
}

@Composable
fun SketchScreen(onDismiss: () -> Unit, onDone: (Bitmap) -> Unit) {
    val c = LocalIos.current
    val scope = rememberCoroutineScope()
    val strokes = remember { mutableStateListOf<Stroke2>() }
    val redo = remember { mutableStateListOf<Stroke2>() }
    var current by remember { mutableStateOf<Stroke2?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var committedVersion by remember { mutableIntStateOf(0) }
    var cachedVersion by remember { mutableIntStateOf(-1) }
    var cachedSize by remember { mutableStateOf(IntSize.Zero) }
    var rendering by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val committedLayer = rememberGraphicsLayer()
    val ink = if (c.dark) Color.White else Color.Black
    val colors = listOf(ink) + paletteColors(c.dark)
    var color by remember { mutableStateOf(ink) }
    var eraser by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val penW = with(density) { 3.dp.toPx() }
    val eraseW = with(density) { 26.dp.toPx() }
    LaunchedEffect(c.dark) {
        if (c.dark && color == Color.Black) color = Color.White
        else if (!c.dark && color == Color.White) color = Color.Black
        committedVersion++
    }
    val paper = c.editorBg

    suspend fun renderAsync(): Bitmap? {
        if (strokes.isEmpty() || size.width == 0) return null
        val snapshot = strokes.map { s -> Triple(s.color, s.width, s.points.toList()) }
        val targetW = size.width
        val targetH = size.height.toFloat()
        val pad = with(density) { 24.dp.toPx() }
        val paperArgb = paper.toArgb()
        return withContext(AppExecutors.cpu) {
            var minY = Float.MAX_VALUE
            var maxY = 0f
            snapshot.forEach { (_, _, pts) -> pts.forEach { minY = minOf(minY, it.y); maxY = maxOf(maxY, it.y) } }
            val top = (minY - pad).coerceAtLeast(0f)
            val bottom = (maxY + pad).coerceAtMost(targetH)
            val h = (bottom - top).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(targetW, h, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            cv.drawColor(paperArgb)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            }
            cv.translate(0f, -top)
            for ((col, w, pts) in snapshot) {
                p.color = if (col == Color.Transparent) paperArgb else col.toArgb()
                p.strokeWidth = w
                if (pts.size == 1) {
                    cv.drawPoint(pts[0].x, pts[0].y, p)
                } else if (pts.size > 1) {
                    val path = android.graphics.Path()
                    path.moveTo(pts[0].x, pts[0].y)
                    for (i in 1 until pts.size) {
                        val prev = pts[i - 1]
                        val pt = pts[i]
                        path.quadTo(prev.x, prev.y, (prev.x + pt.x) * 0.5f, (prev.y + pt.y) * 0.5f)
                    }
                    path.lineTo(pts.last().x, pts.last().y)
                    cv.drawPath(path, p)
                }
            }
            bmp
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = fullScreen) {
        val v = LocalView.current
        val ctx = LocalContext.current
        LaunchedEffect(v) {
            GpuRenderer.applyToView(v)
            (v.parent as? DialogWindowProvider)?.window?.let { GpuRenderer.applyToDialogWindow(it, ctx) }
        }
        Box(Modifier.fillMaxSize().background(paper)) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .onSizeChanged { size = it }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { o ->
                                val s = Stroke2(if (eraser) Color.Transparent else color, if (eraser) eraseW else penW, mutableListOf(o))
                                current = s
                                redo.clear()
                                tick++
                            },
                            onDrag = { ch, _ ->
                                current?.appendPoint(ch.position)
                                tick++
                            },
                            onDragEnd = {
                                current?.let {
                                    it.finishPath()
                                    strokes.add(it)
                                    committedVersion++
                                }
                                current = null
                            },
                            onDragCancel = {
                                current?.let {
                                    it.finishPath()
                                    strokes.add(it)
                                    committedVersion++
                                }
                                current = null
                            },
                        )
                    }
            ) {
                @Suppress("UNUSED_EXPRESSION") tick
                val curSize = IntSize(this.size.width.toInt(), this.size.height.toInt())
                // 已落笔笔画仅在落笔 / 撤销 / 重做 / 尺寸变更时录制一次到 GPU GraphicsLayer，绘制实时笔画时零重绘开销
                if (curSize.width > 0 && curSize.height > 0) {
                    if (cachedVersion != committedVersion || cachedSize != curSize) {
                        committedLayer.record(size = curSize) {
                            drawRect(paper)
                            for (s in strokes) {
                                drawPath(
                                    s.path,
                                    color = if (s.color == Color.Transparent) paper else s.color,
                                    style = Stroke(width = s.width, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                )
                            }
                        }
                        cachedVersion = committedVersion
                        cachedSize = curSize
                    }
                    drawLayer(committedLayer)
                }
                val active = current
                if (active != null) {
                    drawPath(
                        active.path,
                        color = if (active.color == Color.Transparent) paper else active.color,
                        style = Stroke(width = active.width, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassPill("取消", onClick = onDismiss)
                Spacer(Modifier.weight(1f))
                GlassCircle(Ic.Undo, enabled = strokes.isNotEmpty()) {
                    if (strokes.isNotEmpty()) {
                        redo.add(strokes.removeAt(strokes.lastIndex))
                        committedVersion++
                    }
                }
                Spacer(Modifier.width(8.dp))
                GlassCircle(Ic.Redo, enabled = redo.isNotEmpty()) {
                    if (redo.isNotEmpty()) {
                        strokes.add(redo.removeAt(redo.lastIndex))
                        committedVersion++
                    }
                }
                Spacer(Modifier.width(8.dp))
                GlassPill("完成", bold = true, enabled = !rendering) {
                    if (rendering) return@GlassPill
                    if (strokes.isEmpty()) {
                        onDismiss()
                        return@GlassPill
                    }
                    rendering = true
                    scope.launch {
                        val b = renderAsync()
                        rendering = false
                        if (b != null) onDone(b) else onDismiss()
                    }
                }
            }
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(16.dp)
                    .clip(CircleShape)
                    .background(c.glass)
                    .border(0.5.dp, c.glassBorder, CircleShape)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                colors.forEach { col ->
                    val sel = !eraser && color == col
                    Box(
                        Modifier
                            .size(if (sel) 32.dp else 28.dp)
                            .clip(CircleShape)
                            .background(col)
                            .border(if (sel) 3.dp else 1.dp, if (sel) c.tint else c.separator, CircleShape)
                            .pressScale { color = col; eraser = false }
                    )
                }
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(if (eraser) c.tint else Color.Transparent)
                        .pressScale { eraser = !eraser },
                    contentAlignment = Alignment.Center,
                ) { com.memo.notes.ui.components.Icon(Ic.Eraser, if (eraser) c.onTint else c.label, 22.dp) }
            }
        }
    }
}

