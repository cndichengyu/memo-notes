package com.memo.notes.security

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.util.Base64
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.memo.notes.ui.Haptics
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.WeakHashMap
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * 隐私笔记本地锁，支持两种保护方式（参考 iOS 备忘录）：
 * 1. [LockMode.DEVICE_CREDENTIAL]：直接调用手机系统开屏验证（指纹 / 人脸 / 锁屏密码），无需记忆额外密码；
 * 2. [LockMode.PASSWORD]：使用独立隐私密码（16 字节随机盐 + PBKDF2WithHmacSHA256 100,000 次迭代），
 *    同时可选开启系统指纹 / 人脸快速解锁。
 *
 * 生物识别同时允许 BIOMETRIC_STRONG 与 BIOMETRIC_WEAK，兼容安卓机型常见的指纹与人脸解锁。
 * 解锁状态仅存于内存，退到后台或手动点击锁定时立即重新上锁；查看隐私内容期间自动开启 FLAG_SECURE。
 */
enum class LockMode { NONE, DEVICE_CREDENTIAL, PASSWORD }

object PrivacyLock {
    private const val PREFS = "settings"
    private const val KEY_MODE = "privacy_mode"
    private const val KEY_HASH = "privacy_hash"
    private const val KEY_SALT = "privacy_salt"
    private const val KEY_HINT = "privacy_hint"
    private const val KEY_BIOMETRIC = "privacy_biometric"
    private const val ITERATIONS = 100_000
    private const val KEY_BITS = 256
    const val MIN_PASSWORD_LEN = 4

    var mode by mutableStateOf(LockMode.NONE)
        private set

    val isConfigured: Boolean get() = mode != LockMode.NONE

    /** 是否已设置独立隐私密码 */
    val hasPassword: Boolean get() = mode == LockMode.PASSWORD

    /** 是否采用手机系统锁屏（指纹/人脸/锁屏密码）解锁 */
    val usesDeviceLock: Boolean get() = mode == LockMode.DEVICE_CREDENTIAL

    var unlocked by mutableStateOf(false)
        private set

    var biometricEnabled by mutableStateOf(false)
        private set

    var passwordHint by mutableStateOf("")
        private set

    private var suppressUntilElapsed = 0L
    private val secureCounts = WeakHashMap<Window, Int>()

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val hasHash = !p.getString(KEY_HASH, null).isNullOrEmpty() && !p.getString(KEY_SALT, null).isNullOrEmpty()
        val savedMode = p.getString(KEY_MODE, null)
        mode = when (savedMode) {
            LockMode.DEVICE_CREDENTIAL.name -> LockMode.DEVICE_CREDENTIAL
            LockMode.PASSWORD.name -> if (hasHash) LockMode.PASSWORD else LockMode.NONE
            else -> if (hasHash) LockMode.PASSWORD else LockMode.NONE
        }
        biometricEnabled = mode == LockMode.PASSWORD && p.getBoolean(KEY_BIOMETRIC, false)
        passwordHint = if (mode == LockMode.PASSWORD) p.getString(KEY_HINT, "").orEmpty() else ""
        unlocked = false
    }

    /** 启用“直接使用手机开屏指纹 / 人脸 / 锁屏密码”模式，并立即进入已解锁状态 */
    fun enableDeviceLock(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, LockMode.DEVICE_CREDENTIAL.name)
            .remove(KEY_HASH)
            .remove(KEY_SALT)
            .remove(KEY_HINT)
            .putBoolean(KEY_BIOMETRIC, true)
            .apply()
        mode = LockMode.DEVICE_CREDENTIAL
        passwordHint = ""
        biometricEnabled = true
        unlocked = true
    }

    /** 设置或修改独立隐私密码，成功后自动进入已解锁状态 */
    fun setPassword(context: Context, password: String, hint: String, enableBiometric: Boolean) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = derive(password, salt)
        val cleanHint = hint.trim()
        val bio = enableBiometric && canUseBiometrics(context)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, LockMode.PASSWORD.name)
            .putString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .putString(KEY_HINT, cleanHint)
            .putBoolean(KEY_BIOMETRIC, bio)
            .apply()
        mode = LockMode.PASSWORD
        passwordHint = cleanHint
        biometricEnabled = bio
        unlocked = true
    }

    /** 校验独立密码（不改变解锁状态，供修改密码、切换模式等场景复用） */
    fun checkPassword(context: Context, password: String): Boolean {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saltStr = p.getString(KEY_SALT, null) ?: return false
        val hashStr = p.getString(KEY_HASH, null) ?: return false
        val salt = runCatching { Base64.decode(saltStr, Base64.NO_WRAP) }.getOrNull() ?: return false
        val expected = runCatching { Base64.decode(hashStr, Base64.NO_WRAP) }.getOrNull() ?: return false
        val actual = derive(password, salt)
        return MessageDigest.isEqual(actual, expected)
    }

    /** 用独立密码解锁会话 */
    fun unlockWithPassword(context: Context, password: String): Boolean {
        val ok = checkPassword(context, password)
        if (ok) unlocked = true
        return ok
    }

    fun setBiometricEnabled(context: Context, enabled: Boolean) {
        val next = enabled && mode == LockMode.PASSWORD && canUseBiometrics(context)
        biometricEnabled = next
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BIOMETRIC, next).apply()
    }

    fun lockAll() {
        val wasUnlocked = unlocked
        unlocked = false
        suppressUntilElapsed = 0L
        if (wasUnlocked) Haptics.lock(com.memo.notes.NotesApp.instance)
    }

    /** 关闭隐私笔记保护并清除本机锁配置（调用前须先完成身份验证并解除已锁定笔记） */
    fun disable(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_MODE)
            .remove(KEY_HASH)
            .remove(KEY_SALT)
            .remove(KEY_HINT)
            .remove(KEY_BIOMETRIC)
            .apply()
        mode = LockMode.NONE
        passwordHint = ""
        biometricEnabled = false
        unlocked = false
        suppressUntilElapsed = 0L
    }

    /**
     * 在编辑隐私笔记期间临时打开系统相册/相机前调用，避免短时切去系统选择器时误触发退后台自动锁定。
     * 超过 2 分钟仍未返回时依然会自动上锁。
     */
    fun suppressAutoLockBriefly() {
        suppressUntilElapsed = SystemClock.elapsedRealtime() + 120_000L
    }

    fun onAppStop() {
        if (!unlocked) return
        val now = SystemClock.elapsedRealtime()
        if (now < suppressUntilElapsed) {
            suppressUntilElapsed = 0L
            return
        }
        unlocked = false
    }

    fun onAppResume() {
        suppressUntilElapsed = 0L
    }

    private fun derive(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /** 设备是否已录入可用的系统指纹或人脸（同时兼容 STRONG 与 WEAK，覆盖 2D/3D 人脸与屏下指纹） */
    fun canUseBiometrics(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val bm = context.getSystemService(BiometricManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= 30) {
            val auth = BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
            bm.canAuthenticate(auth) == BiometricManager.BIOMETRIC_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
        }
    }

    /** 设备是否已开启系统开屏锁（指纹 / 人脸 / PIN / 图案 / 锁屏密码） */
    fun canUseDeviceLock(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        if (Build.VERSION.SDK_INT >= 30) {
            val bm = context.getSystemService(BiometricManager::class.java)
            if (bm != null) {
                val auth = BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
                if (bm.canAuthenticate(auth) == BiometricManager.BIOMETRIC_SUCCESS) return true
            }
        }
        val km = context.getSystemService(KeyguardManager::class.java)
        return km?.isDeviceSecure == true
    }

    /**
     * 调用安卓系统开屏验证（指纹 / 人脸 / 锁屏密码）。
     * 用于“使用手机锁屏解锁”模式的首次开启与日常解锁。
     */
    fun authenticateDeviceLock(
        context: Context,
        title: String = "验证身份",
        subtitle: String = "使用手机指纹、人脸或锁屏密码解锁隐私笔记",
        unlockSession: Boolean = true,
        onSuccess: () -> Unit,
        onError: (String?) -> Unit = {},
    ) {
        if (Build.VERSION.SDK_INT < 29 || !canUseDeviceLock(context)) {
            onError("请先在手机系统设置中开启指纹、人脸或锁屏密码")
            return
        }
        if (!unlockSession && unlocked) suppressAutoLockBriefly()
        val cancel = CancellationSignal()
        val executor = context.mainExecutor
        val builder = BiometricPrompt.Builder(context)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setConfirmationRequired(false)
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }
        runCatching {
            builder.build().authenticate(cancel, executor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    Haptics.biometricUnlock(context)
                    if (unlockSession) unlocked = true
                    onSuccess()
                }

                override fun onAuthenticationFailed() {
                    Haptics.authFailed(context)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                    ) {
                        onError(null)
                    } else {
                        Haptics.authFailed(context)
                        onError(errString.toString())
                    }
                }
            })
        }.onFailure {
            onError("无法调起系统解锁，请检查手机锁屏设置")
        }
    }

    /**
     * 唤起系统指纹 / 人脸验证（用于“独立密码”模式下的生物识别快捷解锁）。
     * 显式允许 BIOMETRIC_STRONG | BIOMETRIC_WEAK，并关闭二次确认以支持人脸快速直通。
     */
    fun authenticateBiometric(
        context: Context,
        title: String = "解锁隐私笔记",
        subtitle: String = "使用指纹或人脸快速解锁",
        onSuccess: () -> Unit,
        onError: (String?) -> Unit = {},
    ) {
        if (Build.VERSION.SDK_INT < 29 || !canUseBiometrics(context)) {
            onError("当前设备未录入指纹或人脸")
            return
        }
        val cancel = CancellationSignal()
        val executor = context.mainExecutor
        val builder = BiometricPrompt.Builder(context)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setConfirmationRequired(false)
            .setNegativeButton("使用隐私密码", executor) { _, _ -> onError(null) }
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
            )
        }
        runCatching {
            builder.build().authenticate(cancel, executor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    Haptics.biometricUnlock(context)
                    unlocked = true
                    onSuccess()
                }

                override fun onAuthenticationFailed() {
                    Haptics.authFailed(context)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                    ) {
                        onError(null)
                    } else {
                        Haptics.authFailed(context)
                        onError(errString.toString())
                    }
                }
            })
        }.onFailure {
            onError("无法调起指纹或人脸验证，请使用密码解锁")
        }
    }

    internal fun acquireSecure(window: Window) {
        val count = (secureCounts[window] ?: 0) + 1
        secureCounts[window] = count
        if (count == 1) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    internal fun releaseSecure(window: Window) {
        val count = ((secureCounts[window] ?: 0) - 1).coerceAtLeast(0)
        if (count == 0) {
            secureCounts.remove(window)
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            secureCounts[window] = count
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** 隐私界面显示期间开启 FLAG_SECURE，引用计数防止嵌套页面出栈时误清除 */
@Composable
fun SecureWindowEffect(enabled: Boolean) {
    val context = LocalContext.current
    DisposableEffect(context, enabled) {
        val window = if (enabled) context.findActivity()?.window else null
        if (window != null) PrivacyLock.acquireSecure(window)
        onDispose {
            if (window != null) PrivacyLock.releaseSecure(window)
        }
    }
}
