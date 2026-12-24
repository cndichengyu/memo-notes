package com.memo.notes.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.memo.notes.core.AppExecutors
import com.memo.notes.core.GpuRenderer
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future

/**
 * 全局多线程 + GPU 硬件位图缓存：
 * - 多核并行解码线程池（[AppExecutors.imageExecutor]），与主线程、业务计算线程彻底隔离；
 * - Compose 列表/画廊缩略图与全屏看图优先解码为 [Bitmap.Config.HARDWARE] 硬件位图（API 28+），
 *   纹理直接驻留 GPU 显存，零 CPU->GPU 拷贝上传、滚动不卡顿、内存占用减半；
 * - 编辑器原生 EditText 的 BitmapShader 路径使用安全 ARGB_8888，兼容放大镜/拖拽截图等软件 Canvas 路径；
 * - 支持带回退路径的纯后台文件探测（不在主线程调用 `File.exists()`）与列表缩略图批量异步预取。
 */
object ImageCache {
    private val maxBytes = (Runtime.getRuntime().maxMemory() / 5).toInt().coerceAtLeast(16 * 1024 * 1024)

    private val bitmapCache = object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }

    private val composeCache = object : LruCache<String, ImageBitmap>(maxBytes / 2) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1)
    }

    private val inflightBmp = HashMap<String, MutableList<(Bitmap?) -> Unit>>()
    private val inflightCompose = HashMap<String, MutableList<(ImageBitmap?) -> Unit>>()
    private val prefetching = ConcurrentHashMap.newKeySet<String>()
    private val main = Handler(Looper.getMainLooper())

    private fun bucket(w: Int): Int {
        var b = 64
        while (b < w) b = b shl 1
        return b
    }

    private fun key(path: String, reqWidth: Int, hw: Boolean): String =
        "$path@${bucket(reqWidth)}:${if (hw) 'h' else 's'}"

    fun peek(file: File, reqWidth: Int): Bitmap? = bitmapCache.get(key(file.path, reqWidth, hw = false))

    /** 主线程无 I/O 快速窥探 Compose GPU 位图缓存 */
    fun peekImageBitmap(primary: File, fallback: File?, reqWidth: Int): ImageBitmap? {
        val hw = GpuRenderer.supportsHardwareBitmaps
        composeCache.get(key(primary.path, reqWidth, hw))?.let { return it }
        if (fallback != null) {
            composeCache.get(key(fallback.path, reqWidth, hw))?.let { return it }
        }
        return null
    }

    /**
     * Compose 专用 GPU 异步解码入口：
     * - 绝不在主线程调用 `File.exists()`，由后台解码线程决定读缩略图还是原图；
     * - API 28+ 优先解码为硬件位图（Bitmap.Config.HARDWARE），渲染直通 GPU。
     */
    fun getImageBitmap(
        primary: File,
        fallback: File?,
        reqWidth: Int,
        onLoaded: (ImageBitmap?) -> Unit,
    ): ImageBitmap? {
        val hw = GpuRenderer.supportsHardwareBitmaps
        peekImageBitmap(primary, fallback, reqWidth)?.let { return it }

        val k = key(primary.path, reqWidth, hw)
        synchronized(inflightCompose) {
            val waiting = inflightCompose[k]
            if (waiting != null) {
                waiting += onLoaded
                return null
            }
            inflightCompose[k] = mutableListOf(onLoaded)
        }
        val target = bucket(reqWidth)
        AppExecutors.imageExecutor.execute {
            val targetFile = if (primary.exists()) primary else (fallback?.takeIf { it.exists() } ?: primary)
            val bmp = decode(targetFile, target, preferHardware = hw)
            val img = bmp?.asImageBitmap()
            if (img != null) {
                composeCache.put(k, img)
                if (targetFile.path != primary.path) {
                    composeCache.put(key(targetFile.path, reqWidth, hw), img)
                }
            }
            main.post {
                val callbacks = synchronized(inflightCompose) { inflightCompose.remove(k) }
                callbacks?.forEach { it(img) }
            }
        }
        return null
    }

    /** 列表/画廊首屏及可视区缩略图多核后台预取，滑动到位时零空白帧 */
    fun prefetchThumbnails(items: List<Pair<File, File?>>, reqWidth: Int) {
        if (items.isEmpty()) return
        val hw = GpuRenderer.supportsHardwareBitmaps
        val target = bucket(reqWidth)
        for ((primary, fallback) in items) {
            val k = key(primary.path, reqWidth, hw)
            if (composeCache.get(k) != null) continue
            if (!prefetching.add(k)) continue
            AppExecutors.imageExecutor.execute {
                try {
                    if (composeCache.get(k) != null) return@execute
                    val f = if (primary.exists()) primary else (fallback?.takeIf { it.exists() } ?: return@execute)
                    val bmp = decode(f, target, preferHardware = hw) ?: return@execute
                    composeCache.put(k, bmp.asImageBitmap())
                } finally {
                    prefetching.remove(k)
                }
            }
        }
    }

    /** 编辑器原生 EditText（BitmapShader）专用：解码安全 ARGB_8888 位图，后台多核解码、主线程回调 */
    fun get(file: File, reqWidth: Int, onLoaded: (Bitmap?) -> Unit): Bitmap? {
        val k = key(file.path, reqWidth, hw = false)
        bitmapCache.get(k)?.let { return it }
        synchronized(inflightBmp) {
            val waiting = inflightBmp[k]
            if (waiting != null) {
                waiting += onLoaded
                return null
            }
            inflightBmp[k] = mutableListOf(onLoaded)
        }
        val target = bucket(reqWidth)
        AppExecutors.imageExecutor.execute {
            val bmp = decode(file, target, preferHardware = false)
            if (bmp != null) bitmapCache.put(k, bmp)
            main.post {
                val callbacks = synchronized(inflightBmp) { inflightBmp.remove(k) }
                callbacks?.forEach { it(bmp) }
            }
        }
        return null
    }

    fun decode(file: File, reqWidth: Int, preferHardware: Boolean = false): Bitmap? = runCatching {
        if (!file.exists()) return@runCatching null
        if (Build.VERSION.SDK_INT >= 28 && preferHardware) {
            val decoded = runCatching {
                val src = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_HARDWARE
                    val srcW = info.size.width
                    val srcH = info.size.height
                    if (srcW > reqWidth && srcW > 0 && srcH > 0) {
                        val targetH = ((srcH.toLong() * reqWidth) / srcW).toInt().coerceAtLeast(1)
                        decoder.setTargetSize(reqWidth, targetH)
                    }
                }
            }.getOrNull()
            if (decoded != null) return@runCatching decoded
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0) return@runCatching null
        var sample = 1
        while (o.outWidth / (sample * 2) >= reqWidth) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = if (preferHardware && Build.VERSION.SDK_INT >= 26) {
                Bitmap.Config.HARDWARE
            } else {
                Bitmap.Config.ARGB_8888
            }
        }
        BitmapFactory.decodeFile(file.path, opts)
            ?: if (preferHardware) {
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            } else null
    }.getOrNull()
}
