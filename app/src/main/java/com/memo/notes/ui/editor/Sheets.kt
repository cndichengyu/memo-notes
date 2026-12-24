package com.memo.notes.ui.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.input.pointer.pointerInput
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
import com.memo.notes.NotesApp
import com.memo.notes.core.AppExecutors
import com.memo.notes.core.GpuRenderer
import com.memo.notes.editor.ImageCache
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.memo.notes.ui.components.GlassCircle
import com.memo.notes.ui.components.GlassPill
import com.memo.notes.ui.components.Ic
import com.memo.notes.ui.components.IosSheet
import com.memo.notes.ui.components.T
import com.memo.notes.ui.components.pressScale
import com.memo.notes.ui.theme.LocalIos

private val fullScreen = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)

// ============================================================ 图片查看（双指缩放、双击放大）

@Composable
fun ImageViewer(file: String, onDismiss: () -> Unit) {
    val density = LocalDensity.current
    val widthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() } * 2
    val f = remember(file) { NotesApp.instance.attachments.file(file) }
    var bmp by remember(file) { mutableStateOf<ImageBitmap?>(ImageCache.peekImageBitmap(f, null, widthPx)) }
    LaunchedEffect(file) {
        if (bmp == null) ImageCache.getImageBitmap(f, null, widthPx) { b -> if (b != null) bmp = b }?.let { bmp = it }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Dialog(onDismissRequest = onDismiss, properties = fullScreen) {
        val v = LocalView.current
        val ctx = LocalContext.current
        LaunchedEffect(v) {
            GpuRenderer.applyToView(v)
            (v.parent as? DialogWindowProvider)?.window?.let { GpuRenderer.applyToDialogWindow(it, ctx) }
        }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            bmp?.let {
                Image(
                    it, null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 6f)
                                offset = if (scale == 1f) Offset.Zero else offset + pan
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(onDoubleTap = {
                                if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                            })
                        }
                        .graphicsLayer {
                            scaleX = scale; scaleY = scale
                            translationX = offset.x; translationY = offset.y
                        },
                )
            }
            GlassCircle(
                Ic.Xmark, iconSize = 18.dp,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(16.dp),
                onClick = onDismiss,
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

