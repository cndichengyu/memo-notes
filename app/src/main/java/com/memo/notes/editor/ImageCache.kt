package com.memo.notes.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.File
import java.util.concurrent.Executors

/**
 * 全局位图缓存：按目标宽度（取 2 的幂桶）降采样解码，后台线程解码、主线程回调。
 * 编辑器和列表缩略图共用。
 */
object ImageCache {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 6).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val inflight = HashMap<String, MutableList<(Bitmap?) -> Unit>>()
    private val executor = Executors.newFixedThreadPool(2) { r -> Thread(r, "img-decode").apply { priority = Thread.NORM_PRIORITY - 1 } }
    private val main = Handler(Looper.getMainLooper())

    private fun bucket(w: Int): Int {
        var b = 64
        while (b < w) b = b shl 1
        return b
    }

    private fun key(file: File, reqWidth: Int) = file.path + "@" + bucket(reqWidth)

    fun peek(file: File, reqWidth: Int): Bitmap? = cache.get(key(file, reqWidth))

    /** 主线程调用；已缓存则直接返回，否则异步加载后回调 */
    fun get(file: File, reqWidth: Int, onLoaded: (Bitmap?) -> Unit): Bitmap? {
        val k = key(file, reqWidth)
        cache.get(k)?.let { return it }
        val waiting = inflight[k]
        if (waiting != null) {
            waiting += onLoaded
            return null
        }
        inflight[k] = mutableListOf(onLoaded)
        val target = bucket(reqWidth)
        executor.execute {
            val bmp = decode(file, target)
            main.post {
                if (bmp != null) cache.put(k, bmp)
                inflight.remove(k)?.forEach { it(bmp) }
            }
        }
        return null
    }

    fun decode(file: File, reqWidth: Int): Bitmap? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0) return@runCatching null
        var sample = 1
        while (o.outWidth / (sample * 2) >= reqWidth) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
}
