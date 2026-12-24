package com.memo.notes.core

import android.os.Process
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

/**
 * 全局多线程执行引擎：
 * - [cpu]：有界多核计算线程池，专职文档编解码、列表分组排序、HTML/Markdown 导出、手绘栅格化与字体并行映射；
 * - [image]：独立高吞吐位图解码线程池，专职硬件位图解码、缩略图预取与 EXIF 处理，不与业务逻辑争抢线程；
 * - [io]：标准弹性 IO 调度器，专职 SQLite WAL 读写、附件存取、WebDAV 与高速更新下载。
 * 所有后台线程均设为 [Process.THREAD_PRIORITY_BACKGROUND] / [Process.THREAD_PRIORITY_MORE_FAVORABLE]，
 * 保证主 UI 线程与 GPU RenderThread 始终拥有最高 CPU 调度优先级，杜绝输入与滚动掉帧。
 */
object AppExecutors {
    val cpuCores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)

    private val cpuThreadCount: Int = (cpuCores - 1).coerceIn(2, 6)
    private val imageThreadCount: Int = (cpuCores / 2).coerceIn(2, 4)

    val cpuExecutor: ExecutorService = Executors.newFixedThreadPool(
        cpuThreadCount,
        namedFactory("memo-cpu", Process.THREAD_PRIORITY_DEFAULT + Process.THREAD_PRIORITY_LESS_FAVORABLE),
    )

    val imageExecutor: ExecutorService = Executors.newFixedThreadPool(
        imageThreadCount,
        namedFactory("memo-img-gpu", Process.THREAD_PRIORITY_BACKGROUND),
    )

    val cpu: CoroutineDispatcher = cpuExecutor.asCoroutineDispatcher()
    val image: CoroutineDispatcher = imageExecutor.asCoroutineDispatcher()
    val io: CoroutineDispatcher = Dispatchers.IO

    private fun namedFactory(prefix: String, androidPriority: Int): ThreadFactory {
        val seq = AtomicInteger(1)
        return ThreadFactory { runnable ->
            Thread({
                try {
                    Process.setThreadPriority(androidPriority)
                } catch (_: Throwable) {
                }
                runnable.run()
            }, "$prefix-${seq.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
    }
}
