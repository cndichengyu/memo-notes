package com.memo.notes.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** 仿 SF Symbols 线性图标（24×24 视口，描边 1.8） */
object Ic {
    private fun icon(name: String, stroke: Float = 1.8f, fill: Boolean = false, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = if (fill) SolidColor(Color.Black) else null,
                stroke = if (fill) null else SolidColor(Color.Black),
                strokeLineWidth = stroke,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }.build()

    private class Part(val fill: Boolean, val block: PathBuilder.() -> Unit)
    private fun stroked(block: PathBuilder.() -> Unit) = Part(false, block)
    private fun filled(block: PathBuilder.() -> Unit) = Part(true, block)

    private fun multi(name: String, vararg parts: Part, stroke: Float = 1.8f): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            for (part in parts) {
                val fill = part.fill
                val block = part.block
                path(
                    fill = if (fill) SolidColor(Color.Black) else null,
                    stroke = if (fill) null else SolidColor(Color.Black),
                    strokeLineWidth = stroke,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                    pathBuilder = block,
                )
            }
        }.build()

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, true, true, cx + r, cy)
        arcTo(r, r, 0f, true, true, cx - r, cy)
        close()
    }

    val ChevronLeft = icon("chevronLeft", 2.3f) { moveTo(15f, 4.5f); lineTo(7.5f, 12f); lineTo(15f, 19.5f) }
    val ChevronRight = icon("chevronRight", 2.2f) { moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f) }
    val ChevronDown = icon("chevronDown", 2.2f) { moveTo(5f, 9f); lineTo(12f, 16f); lineTo(19f, 9f) }
    val ChevronUp = icon("chevronUp", 2.2f) { moveTo(5f, 15f); lineTo(12f, 8f); lineTo(19f, 15f) }

    val Folder = icon("folder", 1.7f) {
        moveTo(3f, 6.5f)
        arcTo(1.8f, 1.8f, 0f, false, true, 4.8f, 4.7f)
        lineTo(9.2f, 4.7f)
        lineTo(11.2f, 6.7f)
        lineTo(19.2f, 6.7f)
        arcTo(1.8f, 1.8f, 0f, false, true, 21f, 8.5f)
        lineTo(21f, 17.7f)
        arcTo(1.8f, 1.8f, 0f, false, true, 19.2f, 19.5f)
        lineTo(4.8f, 19.5f)
        arcTo(1.8f, 1.8f, 0f, false, true, 3f, 17.7f)
        close()
        moveTo(3f, 9.6f)
        lineTo(21f, 9.6f)
    }

    val FolderPlus = multi(
        "folderPlus",
        stroked {
            moveTo(13f, 19.5f)
            lineTo(4.8f, 19.5f)
            arcTo(1.8f, 1.8f, 0f, false, true, 3f, 17.7f)
            lineTo(3f, 6.5f)
            arcTo(1.8f, 1.8f, 0f, false, true, 4.8f, 4.7f)
            lineTo(9.2f, 4.7f)
            lineTo(11.2f, 6.7f)
            lineTo(13f, 6.7f)
            moveTo(3f, 9.6f)
            lineTo(12.5f, 9.6f)
            moveTo(21f, 12.5f)
            lineTo(21f, 17.7f)
            arcTo(1.8f, 1.8f, 0f, false, true, 19.2f, 19.5f)
            lineTo(17.5f, 19.5f)
        },
        filled { circle(18f, 7f, 5f) },
    )

    /** 文件夹加号里的白色十字（叠加绘制） */
    val PlusSmall = icon("plusSmall", 1.8f) { moveTo(18f, 4.6f); lineTo(18f, 9.4f); moveTo(15.6f, 7f); lineTo(20.4f, 7f) }

    val Trash = icon("trash", 1.7f) {
        moveTo(3.8f, 6f); lineTo(20.2f, 6f)
        moveTo(9f, 6f); lineTo(9f, 4.2f); lineTo(15f, 4.2f); lineTo(15f, 6f)
        moveTo(5.6f, 6f); lineTo(6.6f, 19.6f)
        arcTo(1.2f, 1.2f, 0f, false, false, 7.8f, 20.6f)
        lineTo(16.2f, 20.6f)
        arcTo(1.2f, 1.2f, 0f, false, false, 17.4f, 19.6f)
        lineTo(18.4f, 6f)
        moveTo(10f, 9.5f); lineTo(10.3f, 17.2f)
        moveTo(14f, 9.5f); lineTo(13.7f, 17.2f)
    }

    val Compose = icon("compose", 1.8f) {
        moveTo(11.5f, 4f)
        lineTo(6f, 4f)
        arcTo(2f, 2f, 0f, false, false, 4f, 6f)
        lineTo(4f, 18f)
        arcTo(2f, 2f, 0f, false, false, 6f, 20f)
        lineTo(18f, 20f)
        arcTo(2f, 2f, 0f, false, false, 20f, 18f)
        lineTo(20f, 12.5f)
        moveTo(18.2f, 3.3f)
        lineTo(20.7f, 5.8f)
        lineTo(12.2f, 14.3f)
        lineTo(9f, 15f)
        lineTo(9.7f, 11.8f)
        close()
    }

    val Search = icon("search", 2.1f) {
        circle(10.5f, 10.5f, 6.3f)
        moveTo(15.2f, 15.2f); lineTo(20.2f, 20.2f)
    }

    val Ellipsis = icon("ellipsis", fill = true) {
        circle(5.5f, 12f, 1.7f); circle(12f, 12f, 1.7f); circle(18.5f, 12f, 1.7f)
    }

    val Share = icon("share", 1.8f) {
        moveTo(12f, 3.5f); lineTo(12f, 14.5f)
        moveTo(8.2f, 7.2f); lineTo(12f, 3.4f); lineTo(15.8f, 7.2f)
        moveTo(8.5f, 10f); lineTo(6.5f, 10f)
        arcTo(1.5f, 1.5f, 0f, false, false, 5f, 11.5f)
        lineTo(5f, 19f)
        arcTo(1.5f, 1.5f, 0f, false, false, 6.5f, 20.5f)
        lineTo(17.5f, 20.5f)
        arcTo(1.5f, 1.5f, 0f, false, false, 19f, 19f)
        lineTo(19f, 11.5f)
        arcTo(1.5f, 1.5f, 0f, false, false, 17.5f, 10f)
        lineTo(15.5f, 10f)
    }

    val Undo = icon("undo", 1.9f) {
        moveTo(8.5f, 14.5f); lineTo(4f, 10f); lineTo(8.5f, 5.5f)
        moveTo(4.2f, 10f); lineTo(14.5f, 10f)
        arcTo(5f, 5f, 0f, false, true, 14.5f, 20f)
        lineTo(11f, 20f)
    }

    val Redo = icon("redo", 1.9f) {
        moveTo(15.5f, 14.5f); lineTo(20f, 10f); lineTo(15.5f, 5.5f)
        moveTo(19.8f, 10f); lineTo(9.5f, 10f)
        arcTo(5f, 5f, 0f, false, false, 9.5f, 20f)
        lineTo(13f, 20f)
    }

    val Check = icon("check", 2.4f) { moveTo(5f, 12.5f); lineTo(9.8f, 17.2f); lineTo(19f, 7.2f) }

    val Xmark = icon("xmark", 2.1f) { moveTo(6.5f, 6.5f); lineTo(17.5f, 17.5f); moveTo(17.5f, 6.5f); lineTo(6.5f, 17.5f) }

    val Checklist = multi(
        "checklist",
        stroked {
            circle(5.5f, 6.5f, 2.3f)
            circle(5.5f, 17.5f, 2.3f)
            moveTo(10.5f, 6.5f); lineTo(20.5f, 6.5f)
            moveTo(10.5f, 17.5f); lineTo(20.5f, 17.5f)
            moveTo(4.5f, 6.6f); lineTo(5.3f, 7.4f); lineTo(6.6f, 5.7f)
        },
        stroke = 1.7f,
    )

    val Paperclip = icon("paperclip", 1.8f) {
        moveTo(19.5f, 11.3f)
        lineTo(12.2f, 18.6f)
        arcTo(4.6f, 4.6f, 0f, false, true, 5.7f, 12.1f)
        lineTo(13.2f, 4.6f)
        arcTo(3.1f, 3.1f, 0f, false, true, 17.6f, 9f)
        lineTo(10.2f, 16.4f)
        arcTo(1.55f, 1.55f, 0f, false, true, 8f, 14.2f)
        lineTo(14.6f, 7.6f)
    }

    val Table = icon("table", 1.7f) {
        moveTo(5.5f, 4f); lineTo(18.5f, 4f)
        arcTo(1.5f, 1.5f, 0f, false, true, 20f, 5.5f)
        lineTo(20f, 18.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 18.5f, 20f)
        lineTo(5.5f, 20f)
        arcTo(1.5f, 1.5f, 0f, false, true, 4f, 18.5f)
        lineTo(4f, 5.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 5.5f, 4f)
        close()
        moveTo(4f, 9.3f); lineTo(20f, 9.3f)
        moveTo(4f, 14.6f); lineTo(20f, 14.6f)
        moveTo(12f, 4f); lineTo(12f, 20f)
    }

    val Pen = icon("pen", 1.7f) {
        moveTo(15.6f, 4.6f)
        lineTo(19.4f, 8.4f)
        lineTo(9f, 18.8f)
        lineTo(4.4f, 19.6f)
        lineTo(5.2f, 15f)
        close()
        moveTo(13.4f, 6.8f); lineTo(17.2f, 10.6f)
    }

    val Pin = icon("pin", 1.7f) {
        moveTo(9f, 3.8f); lineTo(15f, 3.8f)
        moveTo(10f, 3.8f); lineTo(10f, 9.5f); lineTo(7f, 13.5f); lineTo(17f, 13.5f); lineTo(14f, 9.5f); lineTo(14f, 3.8f)
        moveTo(12f, 13.5f); lineTo(12f, 20.5f)
    }

    val PinFill = icon("pinFill", fill = true) {
        moveTo(9f, 3f); lineTo(15f, 3f); lineTo(15f, 4.6f); lineTo(14.2f, 4.6f); lineTo(14.2f, 9.2f)
        lineTo(17.6f, 13.8f); lineTo(12.8f, 13.8f); lineTo(12f, 21f); lineTo(11.2f, 13.8f); lineTo(6.4f, 13.8f)
        lineTo(9.8f, 9.2f); lineTo(9.8f, 4.6f); lineTo(9f, 4.6f); close()
    }

    val Gallery = icon("gallery", 1.7f) {
        moveTo(4f, 4f); lineTo(10.5f, 4f); lineTo(10.5f, 10.5f); lineTo(4f, 10.5f); close()
        moveTo(13.5f, 4f); lineTo(20f, 4f); lineTo(20f, 10.5f); lineTo(13.5f, 10.5f); close()
        moveTo(4f, 13.5f); lineTo(10.5f, 13.5f); lineTo(10.5f, 20f); lineTo(4f, 20f); close()
        moveTo(13.5f, 13.5f); lineTo(20f, 13.5f); lineTo(20f, 20f); lineTo(13.5f, 20f); close()
    }

    val ListIcon = icon("list", 1.8f) {
        moveTo(4f, 6.5f); lineTo(20f, 6.5f)
        moveTo(4f, 12f); lineTo(20f, 12f)
        moveTo(4f, 17.5f); lineTo(20f, 17.5f)
    }

    val SelectCircle = icon("select", 1.7f) {
        circle(12f, 12f, 8.5f)
        moveTo(8.2f, 12.2f); lineTo(10.9f, 14.9f); lineTo(15.9f, 9.4f)
    }

    val Sort = icon("sort", 1.8f) {
        moveTo(7.5f, 19f); lineTo(7.5f, 5f); moveTo(4f, 8.5f); lineTo(7.5f, 5f); lineTo(11f, 8.5f)
        moveTo(16.5f, 5f); lineTo(16.5f, 19f); moveTo(13f, 15.5f); lineTo(16.5f, 19f); lineTo(20f, 15.5f)
    }

    val MoveFolder = icon("moveFolder", 1.7f) {
        moveTo(3f, 6.5f)
        arcTo(1.8f, 1.8f, 0f, false, true, 4.8f, 4.7f)
        lineTo(9.2f, 4.7f)
        lineTo(11.2f, 6.7f)
        lineTo(19.2f, 6.7f)
        arcTo(1.8f, 1.8f, 0f, false, true, 21f, 8.5f)
        lineTo(21f, 17.7f)
        arcTo(1.8f, 1.8f, 0f, false, true, 19.2f, 19.5f)
        lineTo(4.8f, 19.5f)
        arcTo(1.8f, 1.8f, 0f, false, true, 3f, 17.7f)
        close()
        moveTo(9f, 13f); lineTo(15f, 13f); moveTo(12.8f, 10.8f); lineTo(15f, 13f); lineTo(12.8f, 15.2f)
    }

    val Restore = icon("restore", 1.8f) {
        moveTo(4.5f, 12f)
        arcTo(7.5f, 7.5f, 0f, true, true, 7f, 17.6f)
        moveTo(4.5f, 7.5f); lineTo(4.5f, 12f); lineTo(9f, 12f)
    }

    val Magnify = Search

    val BulletList = multi(
        "bullets",
        filled { circle(5f, 6.5f, 1.5f); circle(5f, 12f, 1.5f); circle(5f, 17.5f, 1.5f) },
        stroked { moveTo(9.5f, 6.5f); lineTo(20.5f, 6.5f); moveTo(9.5f, 12f); lineTo(20.5f, 12f); moveTo(9.5f, 17.5f); lineTo(20.5f, 17.5f) },
    )

    val DashList = icon("dashes", 1.8f) {
        moveTo(3.5f, 6.5f); lineTo(6.5f, 6.5f); moveTo(3.5f, 12f); lineTo(6.5f, 12f); moveTo(3.5f, 17.5f); lineTo(6.5f, 17.5f)
        moveTo(9.5f, 6.5f); lineTo(20.5f, 6.5f); moveTo(9.5f, 12f); lineTo(20.5f, 12f); moveTo(9.5f, 17.5f); lineTo(20.5f, 17.5f)
    }

    val NumberList = icon("numbers", 1.6f) {
        moveTo(4f, 5.2f); lineTo(5.3f, 4.4f); lineTo(5.3f, 9f)
        moveTo(3.8f, 13f)
        arcTo(1.4f, 1.4f, 0f, false, true, 6.6f, 13.2f)
        lineTo(3.8f, 16.6f); lineTo(6.7f, 16.6f)
        moveTo(9.5f, 6.5f); lineTo(20.5f, 6.5f); moveTo(9.5f, 12f); lineTo(20.5f, 12f); moveTo(9.5f, 17.5f); lineTo(20.5f, 17.5f)
    }

    val Quote = multi(
        "quote",
        filled { moveTo(3.5f, 4.5f); lineTo(5.6f, 4.5f); lineTo(5.6f, 19.5f); lineTo(3.5f, 19.5f); close() },
        stroked { moveTo(9.5f, 6.5f); lineTo(20.5f, 6.5f); moveTo(9.5f, 12f); lineTo(20.5f, 12f); moveTo(9.5f, 17.5f); lineTo(17f, 17.5f) },
    )

    val IndentRight = icon("indent", 1.8f) {
        moveTo(3.5f, 4.5f); lineTo(20.5f, 4.5f)
        moveTo(11f, 9.5f); lineTo(20.5f, 9.5f)
        moveTo(11f, 14.5f); lineTo(20.5f, 14.5f)
        moveTo(3.5f, 19.5f); lineTo(20.5f, 19.5f)
        moveTo(3.5f, 9f); lineTo(6.5f, 12f); lineTo(3.5f, 15f)
    }

    val IndentLeft = icon("outdent", 1.8f) {
        moveTo(3.5f, 4.5f); lineTo(20.5f, 4.5f)
        moveTo(11f, 9.5f); lineTo(20.5f, 9.5f)
        moveTo(11f, 14.5f); lineTo(20.5f, 14.5f)
        moveTo(3.5f, 19.5f); lineTo(20.5f, 19.5f)
        moveTo(6.5f, 9f); lineTo(3.5f, 12f); lineTo(6.5f, 15f)
    }

    val Highlighter = icon("highlighter", 1.7f) {
        moveTo(14.5f, 4f); lineTo(20f, 9.5f); lineTo(11f, 18.5f); lineTo(5.5f, 13f); close()
        moveTo(5.5f, 13f); lineTo(4f, 18.6f); lineTo(6.5f, 20f); lineTo(11f, 18.5f)
        moveTo(3f, 21f); lineTo(8f, 21f)
    }

    val Camera = icon("camera", 1.7f) {
        moveTo(4.5f, 7.5f); lineTo(7.8f, 7.5f); lineTo(9.3f, 5f); lineTo(14.7f, 5f); lineTo(16.2f, 7.5f); lineTo(19.5f, 7.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 21f, 9f)
        lineTo(21f, 18f)
        arcTo(1.5f, 1.5f, 0f, false, true, 19.5f, 19.5f)
        lineTo(4.5f, 19.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 3f, 18f)
        lineTo(3f, 9f)
        arcTo(1.5f, 1.5f, 0f, false, true, 4.5f, 7.5f)
        close()
        circle(12f, 13f, 3.6f)
    }

    val Photo = icon("photo", 1.7f) {
        moveTo(5f, 4.5f); lineTo(19f, 4.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 20.5f, 6f)
        lineTo(20.5f, 18f)
        arcTo(1.5f, 1.5f, 0f, false, true, 19f, 19.5f)
        lineTo(5f, 19.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 3.5f, 18f)
        lineTo(3.5f, 6f)
        arcTo(1.5f, 1.5f, 0f, false, true, 5f, 4.5f)
        close()
        moveTo(3.5f, 16f); lineTo(8.5f, 11f); lineTo(13f, 15.5f); lineTo(15.5f, 13f); lineTo(20.5f, 18f)
        circle(15.5f, 8.6f, 1.4f)
    }

    val Eraser = icon("eraser", 1.7f) {
        moveTo(14f, 4.5f); lineTo(20f, 10.5f); lineTo(11f, 19.5f); lineTo(6f, 19.5f); lineTo(3.5f, 17f); close()
        moveTo(8.8f, 9.7f); lineTo(14.8f, 15.7f)
        moveTo(11f, 19.5f); lineTo(20.5f, 19.5f)
    }

    val Lock = icon("lock", 1.8f) {
        moveTo(6.5f, 10.5f)
        lineTo(17.5f, 10.5f)
        arcTo(2f, 2f, 0f, false, true, 19.5f, 12.5f)
        lineTo(19.5f, 18.5f)
        arcTo(2f, 2f, 0f, false, true, 17.5f, 20.5f)
        lineTo(6.5f, 20.5f)
        arcTo(2f, 2f, 0f, false, true, 4.5f, 18.5f)
        lineTo(4.5f, 12.5f)
        arcTo(2f, 2f, 0f, false, true, 6.5f, 10.5f)
        close()
        moveTo(8f, 10.5f)
        lineTo(8f, 7.5f)
        arcTo(4f, 4f, 0f, false, true, 16f, 7.5f)
        lineTo(16f, 10.5f)
        moveTo(12f, 14.2f)
        lineTo(12f, 16.8f)
    }

    val Unlock = icon("unlock", 1.8f) {
        moveTo(6.5f, 10.5f)
        lineTo(17.5f, 10.5f)
        arcTo(2f, 2f, 0f, false, true, 19.5f, 12.5f)
        lineTo(19.5f, 18.5f)
        arcTo(2f, 2f, 0f, false, true, 17.5f, 20.5f)
        lineTo(6.5f, 20.5f)
        arcTo(2f, 2f, 0f, false, true, 4.5f, 18.5f)
        lineTo(4.5f, 12.5f)
        arcTo(2f, 2f, 0f, false, true, 6.5f, 10.5f)
        close()
        moveTo(8f, 10.5f)
        lineTo(8f, 7.5f)
        arcTo(4f, 4f, 0f, false, true, 15.6f, 5.8f)
        moveTo(12f, 14.2f)
        lineTo(12f, 16.8f)
    }

    val Settings = icon("settings", 1.8f) {
        moveTo(4f, 7f); lineTo(9f, 7f)
        circle(11.5f, 7f, 2.3f)
        moveTo(14f, 7f); lineTo(20f, 7f)
        moveTo(4f, 17f); lineTo(12f, 17f)
        circle(14.5f, 17f, 2.3f)
        moveTo(17f, 17f); lineTo(20f, 17f)
    }

    val ShieldLock = icon("shieldLock", 1.8f) {
        moveTo(12f, 3.2f)
        lineTo(19.5f, 6.2f)
        lineTo(19.5f, 12f)
        arcTo(8.5f, 8.5f, 0f, false, true, 12f, 20.8f)
        arcTo(8.5f, 8.5f, 0f, false, true, 4.5f, 12f)
        lineTo(4.5f, 6.2f)
        close()
        moveTo(9.2f, 12.2f); lineTo(11.1f, 14.1f); lineTo(15.2f, 10f)
    }

    val Eye = icon("eye", 1.8f) {
        moveTo(2.8f, 12f)
        arcTo(10.5f, 8.5f, 0f, false, true, 21.2f, 12f)
        arcTo(10.5f, 8.5f, 0f, false, true, 2.8f, 12f)
        close()
        circle(12f, 12f, 2.8f)
    }

    val EyeOff = icon("eyeOff", 1.8f) {
        moveTo(3.5f, 3.5f); lineTo(20.5f, 20.5f)
        moveTo(9.8f, 9.8f); arcTo(3f, 3f, 0f, false, false, 14.2f, 14.2f)
        moveTo(6.2f, 6.5f); arcTo(10.5f, 8.5f, 0f, false, false, 2.8f, 12f)
        arcTo(10.5f, 8.5f, 0f, false, false, 17.5f, 17.6f)
        moveTo(10.2f, 5.2f); arcTo(10.5f, 8.5f, 0f, false, true, 21.2f, 12f)
        arcTo(10.5f, 8.5f, 0f, false, true, 19.6f, 14.8f)
    }

    val Cloud = icon("cloud", 1.8f) {
        moveTo(7.2f, 18.2f)
        lineTo(17.2f, 18.2f)
        arcTo(3.8f, 3.8f, 0f, false, false, 17.8f, 10.7f)
        arcTo(5.2f, 5.2f, 0f, false, false, 7.8f, 9.2f)
        arcTo(4.4f, 4.4f, 0f, false, false, 7.2f, 18.2f)
        close()
    }

    val Sync = icon("sync", 1.8f) {
        moveTo(19f, 8.2f)
        arcTo(7.4f, 7.4f, 0f, false, false, 6.2f, 7.4f)
        moveTo(19f, 4.2f); lineTo(19f, 8.4f); lineTo(14.8f, 8.4f)
        moveTo(5f, 15.8f)
        arcTo(7.4f, 7.4f, 0f, false, false, 17.8f, 16.6f)
        moveTo(5f, 19.8f); lineTo(5f, 15.6f); lineTo(9.2f, 15.6f)
    }

    val ArrowUpCircle = icon("arrowUpCircle", 1.8f) {
        circle(12f, 12f, 8.8f)
        moveTo(12f, 16f); lineTo(12f, 8.2f)
        moveTo(8.5f, 11.5f); lineTo(12f, 8f); lineTo(15.5f, 11.5f)
    }

    val Download = icon("download", 1.8f) {
        moveTo(12f, 4f); lineTo(12f, 15f)
        moveTo(8.2f, 11.4f); lineTo(12f, 15.2f); lineTo(15.8f, 11.4f)
        moveTo(4.8f, 16.5f); lineTo(4.8f, 18.2f)
        arcTo(1.8f, 1.8f, 0f, false, false, 6.6f, 20f)
        lineTo(17.4f, 20f)
        arcTo(1.8f, 1.8f, 0f, false, false, 19.2f, 18.2f)
        lineTo(19.2f, 16.5f)
    }

    /** 全屏看图：长图适配屏幕宽度（左右展开箭头） */
    val FitWidth = icon("fitWidth", 1.8f) {
        moveTo(3.5f, 6f); lineTo(3.5f, 18f)
        moveTo(20.5f, 6f); lineTo(20.5f, 18f)
        moveTo(7f, 12f); lineTo(17f, 12f)
        moveTo(9.8f, 9.2f); lineTo(7f, 12f); lineTo(9.8f, 14.8f)
        moveTo(14.2f, 9.2f); lineTo(17f, 12f); lineTo(14.2f, 14.8f)
    }

    /** 备份与迁移（时间回溯 / 备份胶囊） */
    val Backup = icon("backup", 1.8f) {
        moveTo(4.5f, 12f)
        arcTo(7.5f, 7.5f, 0f, true, true, 6.9f, 17.5f)
        moveTo(4.5f, 7.2f); lineTo(4.5f, 12f); lineTo(9.2f, 12f)
        moveTo(12f, 8.2f); lineTo(12f, 12.2f); lineTo(15f, 13.8f)
    }

    /** 导入文件图标 */
    val ImportFile = icon("importFile", 1.8f) {
        moveTo(6f, 3.5f); lineTo(14f, 3.5f); lineTo(18.5f, 8f); lineTo(18.5f, 19f)
        arcTo(1.5f, 1.5f, 0f, false, true, 17f, 20.5f)
        lineTo(6f, 20.5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 4.5f, 19f)
        lineTo(4.5f, 5f)
        arcTo(1.5f, 1.5f, 0f, false, true, 6f, 3.5f)
        close()
        moveTo(11.5f, 10f); lineTo(11.5f, 16.5f)
        moveTo(8.8f, 13.8f); lineTo(11.5f, 16.5f); lineTo(14.2f, 13.8f)
    }

    /** iPadOS 备忘录侧栏展开/收起图标（sidebar.left） */
    val Sidebar = icon("sidebar", 1.7f) {
        moveTo(4.8f, 5f)
        lineTo(19.2f, 5f)
        arcTo(1.8f, 1.8f, 0f, false, true, 21f, 6.8f)
        lineTo(21f, 17.2f)
        arcTo(1.8f, 1.8f, 0f, false, true, 19.2f, 19f)
        lineTo(4.8f, 19f)
        arcTo(1.8f, 1.8f, 0f, false, true, 3f, 17.2f)
        lineTo(3f, 6.8f)
        arcTo(1.8f, 1.8f, 0f, false, true, 4.8f, 5f)
        close()
        moveTo(9.2f, 5f); lineTo(9.2f, 19f)
        moveTo(5.6f, 8.8f); lineTo(7.1f, 8.8f)
        moveTo(5.6f, 11.8f); lineTo(7.1f, 11.8f)
        moveTo(5.6f, 14.8f); lineTo(7.1f, 14.8f)
    }
}
