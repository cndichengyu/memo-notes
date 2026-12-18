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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.memo.notes.NotesApp
import com.memo.notes.editor.ImageCache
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
    var bmp by remember(file) { mutableStateOf<ImageBitmap?>(ImageCache.peek(f, widthPx)?.asImageBitmap()) }
    LaunchedEffect(file) {
        if (bmp == null) ImageCache.get(f, widthPx) { b -> if (b != null) bmp = b.asImageBitmap() }?.let { bmp = it.asImageBitmap() }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Dialog(onDismissRequest = onDismiss, properties = fullScreen) {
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

// ============================================================ 手绘（笔画矢量记录，完成后栅格化为图片附件）

private class Stroke2(val color: Color, val width: Float, val points: MutableList<Offset>)

@Composable
fun SketchScreen(onDismiss: () -> Unit, onDone: (Bitmap) -> Unit) {
    val c = LocalIos.current
    val strokes = remember { mutableStateListOf<Stroke2>() }
    val redo = remember { mutableStateListOf<Stroke2>() }
    var current by remember { mutableStateOf<Stroke2?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var size by remember { mutableStateOf(IntSize.Zero) }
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
    }
    val paper = c.editorBg

    fun render(): Bitmap? {
        if (strokes.isEmpty() || size.width == 0) return null
        var minY = Float.MAX_VALUE
        var maxY = 0f
        strokes.forEach { s -> s.points.forEach { minY = minOf(minY, it.y); maxY = maxOf(maxY, it.y) } }
        val pad = with(density) { 24.dp.toPx() }
        val top = (minY - pad).coerceAtLeast(0f)
        val bottom = (maxY + pad).coerceAtMost(size.height.toFloat())
        val h = (bottom - top).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(size.width, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawColor(paper.toArgb())
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        cv.translate(0f, -top)
        for (s in strokes) {
            p.color = (if (s.color == Color.Transparent) paper else s.color).toArgb()
            p.strokeWidth = s.width
            val path = android.graphics.Path()
            s.points.forEachIndexed { i, o -> if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
            if (s.points.size == 1) cv.drawPoint(s.points[0].x, s.points[0].y, p) else cv.drawPath(path, p)
        }
        return bmp
    }

    Dialog(onDismissRequest = onDismiss, properties = fullScreen) {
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
                            },
                            onDrag = { ch, _ ->
                                current?.points?.add(ch.position)
                                tick++
                            },
                            onDragEnd = { current?.let { strokes.add(it) }; current = null },
                            onDragCancel = { current?.let { strokes.add(it) }; current = null },
                        )
                    }
            ) {
                @Suppress("UNUSED_EXPRESSION") tick
                val all = if (current != null) strokes + current!! else strokes
                for (s in all) {
                    val path = Path()
                    s.points.forEachIndexed { i, o -> if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
                    if (s.points.size == 1) path.lineTo(s.points[0].x + 0.1f, s.points[0].y)
                    drawPath(
                        path,
                        color = if (s.color == Color.Transparent) paper else s.color,
                        style = Stroke(width = s.width, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassPill("取消", onClick = onDismiss)
                Spacer(Modifier.weight(1f))
                GlassCircle(Ic.Undo, enabled = strokes.isNotEmpty()) { if (strokes.isNotEmpty()) redo.add(strokes.removeAt(strokes.lastIndex)) }
                Spacer(Modifier.width(8.dp))
                GlassCircle(Ic.Redo, enabled = redo.isNotEmpty()) { if (redo.isNotEmpty()) strokes.add(redo.removeAt(redo.lastIndex)) }
                Spacer(Modifier.width(8.dp))
                GlassPill("完成", bold = true) {
                    val b = render()
                    if (b != null) onDone(b) else onDismiss()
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

