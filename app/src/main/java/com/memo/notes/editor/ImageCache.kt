package com.memo.notes.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Rect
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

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

    /**
     * 全屏看图专用结果：
     * - 普通图片返回单张硬件位图（1 个切片）；
     * - 超长截图自动通过 [BitmapRegionDecoder] 切成若干张高度 ≤ 2048px 的无损横向切片，
     *   既彻底突破 GPU 单张纹理高度上限（4096/8192）防黑屏崩溃，又保证放大至屏幕宽度时文字清晰锐利。
     */
    data class ViewerImage(
        val width: Int,
        val height: Int,
        val tiles: List<ImageBitmap>,
    )

    private const val MAX_SINGLE_TEXTURE = 4096
    private const val MAX_TILE_HEIGHT = 2048
    private const val MAX_VIEWER_PIXELS = 18_000_000.0

    private val viewerCache = object : LruCache<String, ViewerImage>(maxBytes / 2) {
        override fun sizeOf(key: String, value: ViewerImage): Int =
            value.tiles.sumOf { (it.width * it.height * 4).coerceAtLeast(1) }.coerceAtLeast(1)
    }

    private val inflightViewer = HashMap<String, MutableList<(ViewerImage?) -> Unit>>()

    fun peekViewerImage(file: File, reqWidth: Int): ViewerImage? =
        viewerCache.get("${file.path}@v${bucket(reqWidth)}")

    /** 异步解码全屏看图资源（普通图单张硬件位图，超长截图高清无缝分片） */
    fun getViewerImage(file: File, reqWidth: Int, onLoaded: (ViewerImage?) -> Unit): ViewerImage? {
        val k = "${file.path}@v${bucket(reqWidth)}"
        viewerCache.get(k)?.let { return it }
        synchronized(inflightViewer) {
            val waiting = inflightViewer[k]
            if (waiting != null) {
                waiting += onLoaded
                return null
            }
            inflightViewer[k] = mutableListOf(onLoaded)
        }
        val targetW = bucket(reqWidth)
        AppExecutors.imageExecutor.execute {
            val img = decodeViewerImage(file, targetW)
            if (img != null) viewerCache.put(k, img)
            main.post {
                val callbacks = synchronized(inflightViewer) { inflightViewer.remove(k) }
                callbacks?.forEach { it(img) }
            }
        }
        return null
    }

    private fun decodeViewerImage(file: File, reqWidth: Int): ViewerImage? = runCatching {
        if (!file.exists()) return@runCatching null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        val srcW = o.outWidth
        val srcH = o.outHeight
        if (srcW <= 0 || srcH <= 0) return@runCatching null

        // 若单张解码后的宽高均不超过安全纹理上限，直接走单张硬件位图高速通道
        val desiredW = min(srcW, reqWidth)
        val desiredH = ((srcH.toLong() * desiredW) / srcW).toInt().coerceAtLeast(1)
        if (desiredW <= MAX_SINGLE_TEXTURE && desiredH <= MAX_SINGLE_TEXTURE) {
            val bmp = decode(file, desiredW, preferHardware = GpuRenderer.supportsHardwareBitmaps) ?: return@runCatching null
            return@runCatching ViewerImage(srcW, srcH, listOf(bmp.asImageBitmap()))
        }

        // 超长图：按像素预算确定清晰宽度，并用 BitmapRegionDecoder 切成多段安全高度的横向切片
        var targetW = min(srcW, reqWidth)
        val estPixels = targetW.toDouble() * (srcH.toDouble() * targetW / srcW)
        if (estPixels > MAX_VIEWER_PIXELS) {
            targetW = (targetW * sqrt(MAX_VIEWER_PIXELS / estPixels)).roundToInt().coerceAtLeast(540)
        }
        var sample = 1
        while (srcW / (sample * 2) >= targetW) sample *= 2

        val decoder = runCatching {
            if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(file.path)
            else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(file.path, false)
        }.getOrNull()

        if (decoder != null) {
            try {
                val srcSliceH = (MAX_TILE_HEIGHT * sample).coerceAtLeast(1024)
                val tiles = ArrayList<ImageBitmap>()
                var y = 0
                while (y < srcH) {
                    val bottom = min(y + srcSliceH, srcH)
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = if (GpuRenderer.supportsHardwareBitmaps) {
                            Bitmap.Config.HARDWARE
                        } else {
                            Bitmap.Config.ARGB_8888
                        }
                    }
                    val region = Rect(0, y, srcW, bottom)
                    val piece = runCatching { decoder.decodeRegion(region, opts) }.getOrNull()
                        ?: decoder.decodeRegion(region, BitmapFactory.Options().apply { inSampleSize = sample })
                    if (piece != null) tiles += piece.asImageBitmap()
                    y = bottom
                }
                if (tiles.isNotEmpty()) {
                    return@runCatching ViewerImage(srcW, srcH, tiles)
                }
            } finally {
                runCatching { decoder.recycle() }
            }
        }

        // 兜底：若格式不支持区域解码，降采样至安全纹理上限内单张展示
        val safeW = ((srcW.toLong() * MAX_SINGLE_TEXTURE) / max(srcW, srcH)).toInt().coerceAtLeast(1)
        val bmp = decode(file, min(desiredW, safeW), preferHardware = GpuRenderer.supportsHardwareBitmaps) ?: return@runCatching null
        ViewerImage(srcW, srcH, listOf(bmp.asImageBitmap()))
    }.getOrNull()

    /** 编辑器原生 EditText（BitmapShader）专用：解码安全 ARGB_8888 位图，超长图仅解顶部区域避免超纹理上限 */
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
            val bmp = decodeForEditor(file, target)
            if (bmp != null) bitmapCache.put(k, bmp)
            main.post {
                val callbacks = synchronized(inflightBmp) { inflightBmp.remove(k) }
                callbacks?.forEach { it(bmp) }
            }
        }
        return null
    }

    /** 编辑器内联图解码：超长截图只解码顶部可见 2.4 倍宽区域，保证编辑区卡片清晰且绝不触发大图纹理限制 */
    private fun decodeForEditor(file: File, reqWidth: Int): Bitmap? = runCatching {
        if (!file.exists()) return@runCatching null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        val srcW = o.outWidth
        val srcH = o.outHeight
        if (srcW <= 0 || srcH <= 0) return@runCatching null

        val maxClipSrcH = (srcW * 2.4f).roundToInt().coerceAtLeast(1)
        if (srcH > maxClipSrcH && srcH > MAX_SINGLE_TEXTURE / 2) {
            val decoder = runCatching {
                if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(file.path)
                else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(file.path, false)
            }.getOrNull()
            if (decoder != null) {
                try {
                    var sample = 1
                    while (srcW / (sample * 2) >= reqWidth) sample *= 2
                    val clipH = min(srcH, maxClipSrcH)
                    val bmp = decoder.decodeRegion(
                        Rect(0, 0, srcW, clipH),
                        BitmapFactory.Options().apply {
                            inSampleSize = sample
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        },
                    )
                    if (bmp != null) return@runCatching bmp
                } finally {
                    runCatching { decoder.recycle() }
                }
            }
        }
        decode(file, reqWidth, preferHardware = false)
    }.getOrNull()

    fun decode(file: File, reqWidth: Int, preferHardware: Boolean = false): Bitmap? = runCatching {
        if (!file.exists()) return@runCatching null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        val srcW = o.outWidth
        val srcH = o.outHeight
        if (srcW <= 0 || srcH <= 0) return@runCatching null

        // 确保单张位图宽高均不超过安全 GPU 纹理上限
        val maxWForHeight = if (srcH > MAX_SINGLE_TEXTURE) {
            ((srcW.toLong() * MAX_SINGLE_TEXTURE) / srcH).toInt().coerceAtLeast(1)
        } else srcW
        val targetW = minOf(srcW, reqWidth, MAX_SINGLE_TEXTURE, maxWForHeight).coerceAtLeast(1)
        val targetH = ((srcH.toLong() * targetW) / srcW).toInt().coerceIn(1, MAX_SINGLE_TEXTURE)

        if (Build.VERSION.SDK_INT >= 28 && preferHardware) {
            val decoded = runCatching {
                val src = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_HARDWARE
                    if (targetW < srcW || targetH < srcH) {
                        decoder.setTargetSize(targetW, targetH)
                    }
                }
            }.getOrNull()
            if (decoded != null) return@runCatching decoded
        }
        var sample = 1
        while (srcW / (sample * 2) >= targetW && srcH / (sample * 2) >= targetH) sample *= 2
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
