package com.memo.notes.ui

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings

/**
 * 线性马达清脆震感工具：
 * - 优先使用 Android 11+ 的硬件原语 [VibrationEffect.Composition.PRIMITIVE_CLICK] / [PRIMITIVE_TICK]，
 *   瞬态短、制动干脆，彻底避开部分系统默认震动拖尾偏「肉」的问题；
 * - Android 10 回退到 [VibrationEffect.EFFECT_CLICK] / [EFFECT_DOUBLE_CLICK]；
 * - Android 8/9 回退到 10ms 高振幅短脉冲；
 * - 遵守系统「触感反馈」开关，无马达或模拟器环境静默安全跳过。
 */
object Haptics {
    private fun vibrator(context: Context): Vibrator? {
        val v = if (Build.VERSION.SDK_INT >= 31) {
            (context.applicationContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.applicationContext.getSystemService(Vibrator::class.java)
        }
        return if (v != null && v.hasVibrator()) v else null
    }

    private fun systemHapticsEnabled(context: Context): Boolean {
        return runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
        }.getOrDefault(true)
    }

    private fun play(
        context: Context,
        effect: VibrationEffect,
        cancelPrevious: Boolean = false,
        hardwareFeedback: Boolean = false,
    ) {
        if (Build.VERSION.SDK_INT < 33 && !systemHapticsEnabled(context)) return
        val v = vibrator(context) ?: return
        runCatching {
            if (cancelPrevious) v.cancel()
            if (Build.VERSION.SDK_INT >= 33) {
                val usage = if (hardwareFeedback) {
                    VibrationAttributes.USAGE_HARDWARE_FEEDBACK
                } else {
                    VibrationAttributes.USAGE_TOUCH
                }
                val attrs = VibrationAttributes.Builder()
                    .setUsage(usage)
                    .build()
                v.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                val audio = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                v.vibrate(effect, audio)
            }
        }
    }

    private fun supports(v: Vibrator, vararg primitives: Int): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        return runCatching { v.areAllPrimitivesSupported(*primitives) }.getOrDefault(false)
    }

    /** 指纹 / 人脸解锁成功：单次干脆利落的机械轻击，及时收尾不拖泥带水 */
    fun biometricUnlock(context: Context) {
        val v = vibrator(context) ?: return
        val effect = when {
            Build.VERSION.SDK_INT >= 30 && supports(v, VibrationEffect.Composition.PRIMITIVE_CLICK) ->
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1.0f)
                    .compose()
            Build.VERSION.SDK_INT >= 29 ->
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            else ->
                VibrationEffect.createOneShot(10L, 255)
        }
        play(context, effect, cancelPrevious = true, hardwareFeedback = true)
    }

    /** 密码解锁成功：短促「咔嗒」两段开锁触感 */
    fun passwordUnlock(context: Context) {
        val v = vibrator(context) ?: return
        val effect = when {
            Build.VERSION.SDK_INT >= 30 && supports(
                v,
                VibrationEffect.Composition.PRIMITIVE_TICK,
                VibrationEffect.Composition.PRIMITIVE_CLICK,
            ) ->
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.65f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1.0f, 40)
                    .compose()
            Build.VERSION.SDK_INT >= 30 && supports(v, VibrationEffect.Composition.PRIMITIVE_CLICK) ->
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1.0f)
                    .compose()
            Build.VERSION.SDK_INT >= 29 ->
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            else ->
                VibrationEffect.createOneShot(10L, 255)
        }
        play(context, effect, cancelPrevious = true, hardwareFeedback = true)
    }

    /** 指纹不匹配或密码错误：两次紧促短击，清脆否定反馈 */
    fun authFailed(context: Context) {
        val v = vibrator(context) ?: return
        val effect = when {
            Build.VERSION.SDK_INT >= 30 && supports(v, VibrationEffect.Composition.PRIMITIVE_CLICK) ->
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.9f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1.0f, 50)
                    .compose()
            Build.VERSION.SDK_INT >= 29 ->
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
            else ->
                VibrationEffect.createWaveform(longArrayOf(0L, 10L, 48L, 14L), intArrayOf(0, 220, 0, 255), -1)
        }
        play(context, effect, cancelPrevious = true, hardwareFeedback = true)
    }

    /** 手动锁定隐私笔记：干脆合锁轻击 */
    fun lock(context: Context) {
        val v = vibrator(context) ?: return
        val effect = when {
            Build.VERSION.SDK_INT >= 30 && supports(v, VibrationEffect.Composition.PRIMITIVE_CLICK) ->
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.72f)
                    .compose()
            Build.VERSION.SDK_INT >= 29 ->
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            else ->
                VibrationEffect.createOneShot(8L, 210)
        }
        play(context, effect, cancelPrevious = false, hardwareFeedback = true)
    }

    /** 开关切换等轻触微震 */
    fun tick(context: Context) {
        val v = vibrator(context) ?: return
        val effect = when {
            Build.VERSION.SDK_INT >= 30 && supports(v, VibrationEffect.Composition.PRIMITIVE_TICK) ->
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.55f)
                    .compose()
            Build.VERSION.SDK_INT >= 29 ->
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            else ->
                VibrationEffect.createOneShot(6L, 180)
        }
        play(context, effect, cancelPrevious = false)
    }
}
