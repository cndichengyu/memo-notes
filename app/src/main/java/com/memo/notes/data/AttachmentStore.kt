package com.memo.notes.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 附件文件：files/attachments/<uuid>.jpg 以及列表缩略图 <uuid>.t.jpg。
 * 导入时统一降采样到长边 ≤ 2560 并纠正 EXIF 方向，避免编辑器解码超大图。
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
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_DIM) sample *= 2
            val decoded = cr.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return@runCatching null
            val rotation = runCatching { cr.openInputStream(uri)?.use { exifRotation(ExifInterface(it)) } ?: 0 }.getOrDefault(0)
            var bmp = scaleToMax(decoded, MAX_DIM)
            if (bmp !== decoded) decoded.recycle()
            if (rotation != 0) {
                val m = Matrix().apply { postRotate(rotation.toFloat()) }
                val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (r !== bmp) bmp.recycle()
                bmp = r
            }
            val name = UUID.randomUUID().toString() + ".jpg"
            FileOutputStream(file(name)).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            val t = scaleToMax(bmp, THUMB_DIM)
            FileOutputStream(thumb(name)).use { t.compress(Bitmap.CompressFormat.JPEG, 80, it) }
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
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= THUMB_DIM) sample *= 2
                val decoded = BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                ) ?: return@runCatching
                val t = scaleToMax(decoded, THUMB_DIM)
                val fmt = if (safe.endsWith(".png", ignoreCase = true)) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                val q = if (fmt == Bitmap.CompressFormat.PNG) 100 else 80
                FileOutputStream(thumb(safe)).use { t.compress(fmt, q, it) }
                if (t !== decoded) t.recycle()
                decoded.recycle()
            }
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

    private fun scaleToMax(src: Bitmap, maxDim: Int): Bitmap {
        val m = max(src.width, src.height)
        if (m <= maxDim) return src
        val s = maxDim.toFloat() / m
        return Bitmap.createScaledBitmap(src, (src.width * s).roundToInt().coerceAtLeast(1), (src.height * s).roundToInt().coerceAtLeast(1), true)
    }

    companion object {
        const val MAX_DIM = 2560
        const val THUMB_DIM = 240
        fun thumbName(name: String): String {
            val dot = name.lastIndexOf('.')
            return if (dot < 0) "$name.t" else name.substring(0, dot) + ".t" + name.substring(dot)
        }
    }
}
