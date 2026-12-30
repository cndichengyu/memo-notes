package com.memo.notes.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.memo.notes.core.AppExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 附件文件：files/attachments/<uuid>.jpg 以及列表缩略图 <uuid>.t.jpg。
 * - 普通图片降采样到长边 ≤ 2560 并纠正 EXIF 方向；
 * - 长截图 / 超长图（长宽比 ≥ 2.2）保留清晰短边宽度（≤ 1440）与最高 16384px 长边，
 *   避免长截图被压糊无法阅读；缩略图自动截取顶部清晰区域。
 */
class AttachmentStore(private val context: Context) {
    val dir: File = File(context.filesDir, "attachments")

    fun ensureDir(): File = dir.apply { if (!exists()) mkdirs() }

    fun file(name: String) = File(dir, name)
    fun thumb(name: String) = File(dir, thumbName(name))

    data class Imported(val file: String, val width: Int, val height: Int)

    suspend fun importImage(uri: Uri): Imported? = withContext(Dispatchers.IO) {
        runCatching {
            ensureDir()
            val cr = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val (targetW, targetH, isLong) = computeImportTarget(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= targetW && bounds.outHeight / (sample * 2) >= targetH) {
                sample *= 2
            }
            val decoded = cr.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return@runCatching null
            val rotation = runCatching { cr.openInputStream(uri)?.use { exifRotation(ExifInterface(it)) } ?: 0 }.getOrDefault(0)
            var bmp = scaleToFit(decoded, targetW, targetH)
            if (bmp !== decoded) decoded.recycle()
            if (rotation != 0) {
                val m = Matrix().apply { postRotate(rotation.toFloat()) }
                val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (r !== bmp) bmp.recycle()
                bmp = r
            }
            val name = UUID.randomUUID().toString() + ".jpg"
            val jpegQuality = if (isLong) 92 else 88
            FileOutputStream(file(name)).use { bmp.compress(Bitmap.CompressFormat.JPEG, jpegQuality, it) }
            val t = buildThumbnail(bmp)
            FileOutputStream(thumb(name)).use { t.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            val result = Imported(name, bmp.width, bmp.height)
            if (t !== bmp) t.recycle()
            bmp.recycle()
            result
        }.getOrNull()
    }

    /** 保存绘图等应用内生成的位图 */
    suspend fun saveBitmap(bmp: Bitmap): Imported = withContext(Dispatchers.IO) {
        ensureDir()
        val name = UUID.randomUUID().toString() + ".png"
        FileOutputStream(file(name)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val t = scaleToMax(bmp, THUMB_DIM)
        FileOutputStream(thumb(name)).use { t.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val result = Imported(name, bmp.width, bmp.height)
        if (t !== bmp) t.recycle()
        result
    }

    /** 保存从 WebDAV 下载的附件字节并自动生成列表/画廊缩略图 */
    fun saveRemoteBytes(name: String, bytes: ByteArray) {
        // 防路径穿越：只允许纯文件名
        val safe = File(name).name
        if (safe.isEmpty() || safe != name || safe.contains("..")) return
        ensureDir()
        val target = file(safe)
        val tmp = File(dir, "$safe.tmp")
        FileOutputStream(tmp).use { it.write(bytes) }
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                val shortSide = min(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (shortSide / (sample * 2) >= THUMB_DIM && max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= THUMB_DIM * 2) {
                    sample *= 2
                }
                val decoded = BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                ) ?: return@runCatching
                val t = buildThumbnail(decoded)
                val fmt = if (safe.endsWith(".png", ignoreCase = true)) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                val q = if (fmt == Bitmap.CompressFormat.PNG) 100 else 82
                FileOutputStream(thumb(safe)).use { t.compress(fmt, q, it) }
                if (t !== decoded) t.recycle()
                decoded.recycle()
            }
        }
    }

    /** 将附件原图无损保存到系统相册（Pictures/MemoNotes），保留原始分辨率与格式 */
    suspend fun saveToGallery(name: String, indexSuffix: Int? = null): Boolean = withContext(AppExecutors.io) {
        val safe = File(name).name
        if (safe.isEmpty() || safe != name || safe.contains("..")) return@withContext false
        val src = file(safe)
        if (!src.isFile || src.length() <= 0L) return@withContext false
        val (ext, mime) = detectImageFormat(src)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val suffix = if (indexSuffix != null) "_%02d".format(Locale.US, indexSuffix) else ""
        val displayName = "MemoNotes_${stamp}${suffix}.$ext"
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Images.Media.MIME_TYPE, mime)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MemoNotes")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching false
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        src.inputStream().use { inp -> inp.copyTo(out, 64 * 1024) }
                    } ?: throw IllegalStateException("openOutputStream returned null")
                    val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                    true
                } catch (t: Throwable) {
                    try { resolver.delete(uri, null, null) } catch (_: Throwable) {}
                    throw t
                }
            } else {
                @Suppress("DEPRECATION")
                val outDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "MemoNotes",
                )
                if (!outDir.exists() && !outDir.mkdirs()) return@runCatching false
                var outFile = File(outDir, displayName)
                var dup = 1
                while (outFile.exists()) {
                    outFile = File(outDir, "MemoNotes_${stamp}${suffix}_$dup.$ext")
                    dup++
                }
                src.inputStream().use { inp ->
                    FileOutputStream(outFile).use { out -> inp.copyTo(out, 64 * 1024) }
                }
                MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf(mime), null)
                true
            }
        }.getOrDefault(false)
    }

    /** 批量保存笔记内多张不重复图片到系统相册，返回 (成功张数, 总张数) */
    suspend fun saveAllToGallery(names: List<String>): Pair<Int, Int> {
        val unique = names.distinct()
        if (unique.isEmpty()) return 0 to 0
        var ok = 0
        unique.forEachIndexed { idx, name ->
            if (saveToGallery(name, indexSuffix = if (unique.size > 1) idx + 1 else null)) ok++
        }
        return ok to unique.size
    }

    /** 按文件头魔数与扩展名识别图片 MIME 类型（供相册保存与系统分享共用） */
    fun mimeTypeOf(file: File): String = detectImageFormat(file).second

    private fun detectImageFormat(file: File): Pair<String, String> {
        val head = ByteArray(12)
        val read = runCatching { file.inputStream().use { it.read(head) } }.getOrDefault(0)
        if (read >= 4) {
            if (head[0] == 0x89.toByte() && head[1] == 0x50.toByte() && head[2] == 0x4E.toByte() && head[3] == 0x47.toByte()) {
                return "png" to "image/png"
            }
            if (head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte()) {
                return "jpg" to "image/jpeg"
            }
            if (read >= 12 &&
                head[0] == 0x52.toByte() && head[1] == 0x49.toByte() && head[2] == 0x46.toByte() && head[3] == 0x46.toByte() &&
                head[8] == 0x57.toByte() && head[9] == 0x45.toByte() && head[10] == 0x42.toByte() && head[11] == 0x50.toByte()
            ) {
                return "webp" to "image/webp"
            }
            if (head[0] == 0x47.toByte() && head[1] == 0x49.toByte() && head[2] == 0x46.toByte() && head[3] == 0x38.toByte()) {
                return "gif" to "image/gif"
            }
        }
        return when (file.extension.lowercase(Locale.US)) {
            "png" -> "png" to "image/png"
            "webp" -> "webp" to "image/webp"
            "gif" -> "gif" to "image/gif"
            else -> "jpg" to "image/jpeg"
        }
    }

    /** 删除不再被任何备忘录引用的附件 */
    fun gc(referenced: Set<String>) {
        val cutoff = System.currentTimeMillis() - 24L * 3600 * 1000
        dir.listFiles()?.forEach { f ->
            val base = if (f.name.contains(".t.")) f.name.replace(".t.", ".") else f.name
            if (base !in referenced && f.lastModified() < cutoff) f.delete()
        }
    }

    private fun exifRotation(exif: ExifInterface): Int = when (
        exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    ) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        else -> 0
    }

    private fun computeImportTarget(srcW: Int, srcH: Int): Triple<Int, Int, Boolean> {
        val longEdge = max(srcW, srcH)
        val shortEdge = min(srcW, srcH).coerceAtLeast(1)
        val isLong = longEdge.toFloat() / shortEdge >= LONG_IMAGE_RATIO
        if (!isLong) {
            if (longEdge <= MAX_DIM) return Triple(srcW, srcH, false)
            val s = MAX_DIM.toFloat() / longEdge
            return Triple((srcW * s).roundToInt().coerceAtLeast(1), (srcH * s).roundToInt().coerceAtLeast(1), false)
        }
        // 长截图 / 超宽全景图：保清晰短边（≤ 1440），限制极端长边（≤ 16384）与总像素（≤ 2000 万）
        var s = 1f
        if (shortEdge > MAX_LONG_SHORT_EDGE) s = min(s, MAX_LONG_SHORT_EDGE.toFloat() / shortEdge)
        if (longEdge > MAX_LONG_EDGE) s = min(s, MAX_LONG_EDGE.toFloat() / longEdge)
        val pixels = srcW.toDouble() * srcH.toDouble() * s * s
        if (pixels > MAX_LONG_PIXELS) {
            s *= sqrt(MAX_LONG_PIXELS / pixels).toFloat()
        }
        return Triple(
            (srcW * s).roundToInt().coerceAtLeast(1),
            (srcH * s).roundToInt().coerceAtLeast(1),
            true,
        )
    }

    private fun scaleToFit(src: Bitmap, maxW: Int, maxH: Int): Bitmap {
        if (src.width <= maxW && src.height <= maxH) return src
        val s = min(maxW.toFloat() / src.width, maxH.toFloat() / src.height)
        return Bitmap.createScaledBitmap(
            src,
            (src.width * s).roundToInt().coerceAtLeast(1),
            (src.height * s).roundToInt().coerceAtLeast(1),
            true,
        )
    }

    /** 为列表/画廊生成清晰缩略图：超长截图优先截取顶部方图，避免压成几十像素宽的模糊细条 */
    private fun buildThumbnail(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val cropped = when {
            h > w * 2 -> Bitmap.createBitmap(src, 0, 0, w, (w * 1.4f).roundToInt().coerceAtMost(h))
            w > h * 2 -> Bitmap.createBitmap(src, ((w - (h * 1.4f).roundToInt().coerceAtMost(w)) / 2).coerceAtLeast(0), 0, (h * 1.4f).roundToInt().coerceAtMost(w), h)
            else -> src
        }
        val scaled = scaleToMax(cropped, THUMB_DIM)
        if (cropped !== src && cropped !== scaled) cropped.recycle()
        return scaled
    }

    private fun scaleToMax(src: Bitmap, maxDim: Int): Bitmap {
        val m = max(src.width, src.height)
        if (m <= maxDim) return src
        val s = maxDim.toFloat() / m
        return Bitmap.createScaledBitmap(src, (src.width * s).roundToInt().coerceAtLeast(1), (src.height * s).roundToInt().coerceAtLeast(1), true)
    }

    companion object {
        const val MAX_DIM = 2560
        const val LONG_IMAGE_RATIO = 2.2f
        const val MAX_LONG_SHORT_EDGE = 1440
        const val MAX_LONG_EDGE = 16384
        const val MAX_LONG_PIXELS = 20_000_000.0
        const val THUMB_DIM = 240
        fun thumbName(name: String): String {
            val dot = name.lastIndexOf('.')
            return if (dot < 0) "$name.t" else name.substring(0, dot) + ".t" + name.substring(dot)
        }
    }
}
