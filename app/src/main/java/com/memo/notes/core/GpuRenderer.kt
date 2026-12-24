package com.memo.notes.core

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.View
import android.view.Window
import android.view.WindowManager

/**
 * 原生 Android GPU 硬件加速与高刷新率（90Hz / 120Hz / 144Hz）引擎（全局默认开启）：
 * 1. 全链路硬件加速窗口标志（FLAG_HARDWARE_ACCELERATED）与硬件位图（API 28+ Bitmap.Config.HARDWARE）；
 * 2. 完整适配多代 Android 原生高刷 API：
 *    - API 23+：遍历当前物理分辨率下的 [Display.getSupportedModes]，通过 `preferredDisplayModeId` 与 `preferredRefreshRate` 锁定最高刷新率档位；
 *    - API 31+：同步读取 [Display.Mode.getAlternativeRefreshRates]，识别 LTPO 可变刷新率屏幕上的 120Hz / 144Hz 档位；
 *    - API 35+：启用 `Window.setFrameRateBoostOnTouchEnabled(true)`（触控瞬时拉升至峰值高刷）、
 *      关闭激进帧率降频 `Window.setFrameRatePowerSavingsBalanced(false)`，
 *      并为根视图及原生滚动编辑器视图显式声明 `View.setRequestedFrameRate(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH)`；
 * 3. 通过 [DisplayManager.DisplayListener] 响应折叠屏展开、系统切换刷新率或外接屏幕，动态重新协商峰值高刷。
 */
object GpuRenderer {
    /** 全局默认开启 GPU 硬件加速与高刷渲染管线 */
    const val enabled: Boolean = true

    /** 当前设备支持 API 28+ 硬件位图直通 GPU 显存 */
    val supportsHardwareBitmaps: Boolean
        get() = Build.VERSION.SDK_INT >= 28

    /** 将 GPU 硬件加速与原生 120Hz/高刷 API 应用到 Activity 窗口 */
    fun applyToWindow(activity: Activity) {
        val window = activity.window ?: return
        window.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        applyRefreshRate(activity, window)
        applyToView(window.decorView)
    }

    /** 为关键渲染视图（根视图、弹窗内容、原生编辑滚动容器等）显式声明 Android 15+ 高帧率偏好 */
    fun applyToView(view: View) {
        if (Build.VERSION.SDK_INT >= 35) {
            try {
                view.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
            } catch (_: Throwable) {
            }
        }
    }

    /** 为独立 Dialog 窗口（底部弹窗、手绘画板、全屏看图等）同步启用硬件加速与峰值高刷 */
    fun applyToDialogWindow(window: Window, context: Context) {
        window.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val display = if (Build.VERSION.SDK_INT >= 30) {
            try { window.decorView.display } catch (_: Throwable) { null }
        } else null
        applyRefreshRateToWindow(display ?: dm?.getDisplay(Display.DEFAULT_DISPLAY), window)
        applyToView(window.decorView)
    }

    /** 注册显示模式监听（折叠屏/系统切换刷新率时自动重新锁定最高刷新率），返回注销句柄 */
    fun registerDisplayListener(activity: Activity): AutoCloseable? {
        val dm = activity.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return null
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                val curId = resolveDisplay(activity)?.displayId ?: Display.DEFAULT_DISPLAY
                if (displayId == curId && !activity.isFinishing && !activity.isDestroyed) {
                    applyToWindow(activity)
                }
            }
        }
        dm.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        return AutoCloseable {
            try {
                dm.unregisterDisplayListener(listener)
            } catch (_: Throwable) {
            }
        }
    }

    private fun resolveDisplay(activity: Activity): Display? {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                activity.display?.let { return it }
            } catch (_: Throwable) {
            }
        }
        val dm = activity.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        dm?.getDisplay(Display.DEFAULT_DISPLAY)?.let { return it }
        @Suppress("DEPRECATION")
        return activity.windowManager?.defaultDisplay
    }

    private fun modePeakRefreshRate(mode: Display.Mode): Float {
        var peak = mode.refreshRate
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                for (alt in mode.alternativeRefreshRates) {
                    if (alt > peak) peak = alt
                }
            } catch (_: Throwable) {
            }
        }
        return peak
    }

    private fun applyRefreshRate(activity: Activity, window: Window) {
        applyRefreshRateToWindow(resolveDisplay(activity), window)
    }

    private fun applyRefreshRateToWindow(display: Display?, window: Window) {
        try {
            if (display == null) return
            val currentMode = display.mode
            val sameResModes = display.supportedModes.filter {
                it.physicalWidth == currentMode.physicalWidth &&
                    it.physicalHeight == currentMode.physicalHeight
            }
            val bestMode = sameResModes.maxWithOrNull(
                compareBy<Display.Mode> { modePeakRefreshRate(it) }.thenBy { it.refreshRate }
            ) ?: currentMode
            val targetHz = modePeakRefreshRate(bestMode).coerceAtLeast(bestMode.refreshRate)

            val lp = window.attributes
            var changed = false
            if (lp.preferredDisplayModeId != bestMode.modeId) {
                lp.preferredDisplayModeId = bestMode.modeId
                changed = true
            }
            if (lp.preferredRefreshRate != targetHz) {
                lp.preferredRefreshRate = targetHz
                changed = true
            }
            if (Build.VERSION.SDK_INT >= 35) {
                try {
                    window.isFrameRatePowerSavingsBalanced = false
                    window.frameRateBoostOnTouchEnabled = true
                } catch (_: Throwable) {
                }
                try {
                    lp.isFrameRatePowerSavingsBalanced = false
                    lp.frameRateBoostOnTouchEnabled = true
                    changed = true
                } catch (_: Throwable) {
                }
            }
            if (changed) {
                window.attributes = lp
            }
        } catch (_: Throwable) {
        }
    }
}
