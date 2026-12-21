package com.memo.notes.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** WebDAV 云端同步格式 */
enum class WebDavSyncMode(
    val id: String,
    val label: String,
    val shortLabel: String,
    val desc: String,
) {
    NATIVE(
        id = "native",
        label = "原生无损",
        shortLabel = "原生",
        desc = "保留完整富文本、颜色、手绘与置顶状态，适合安卓多设备同步与云盘备份。",
    ),
    MARKDOWN(
        id = "markdown",
        label = "开放 Markdown",
        shortLabel = "Markdown",
        desc = "按文件夹生成标准 .md 文件与 assets/ 图片目录，可与 iPhone / Mac（Obsidian、Taio、1Writer、Typora 等）跨端双向互通。",
    ),
    ;

    companion object {
        fun fromId(id: String?): WebDavSyncMode = entries.firstOrNull { it.id == id } ?: NATIVE
    }
}

/** 常见 WebDAV 服务商快捷预设 */
enum class WebDavPreset(
    val label: String,
    val defaultUrl: String,
    val hint: String,
) {
    JIANGUOYUN(
        label = "坚果云",
        defaultUrl = "https://dav.jianguoyun.com/dav/",
        hint = "坚果云请在网页版「账户信息 → 安全选项 → 第三方应用管理」生成应用密码，不要填登录密码。",
    ),
    NEXTCLOUD(
        label = "Nextcloud",
        defaultUrl = "https://你的域名/remote.php/dav/files/用户名/",
        hint = "将「你的域名」和「用户名」替换为实际 Nextcloud 地址，建议使用应用专用密码。",
    ),
    ALIST(
        label = "Alist / NAS",
        defaultUrl = "http://192.168.1.2:5244/dav/",
        hint = "支持 Alist / OpenList、群晖、飞牛等局域网或公网 WebDAV 地址。",
    ),
    CUSTOM(
        label = "自定义",
        defaultUrl = "https://",
        hint = "填写任意兼容标准 WebDAV（RFC 4918）的服务器地址与账号密码。",
    ),
}

data class WebDavConfig(
    val enabled: Boolean = false,
    val serverUrl: String = "",
    val remoteDir: String = DEFAULT_REMOTE_DIR,
    val username: String = "",
    val password: String = "",
    val autoSync: Boolean = true,
    val syncLockedNotes: Boolean = false,
    val mode: WebDavSyncMode = WebDavSyncMode.NATIVE,
) {
    val isConfigured: Boolean
        get() = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()

    val isActive: Boolean
        get() = enabled && isConfigured

    /** 规范化后的远端根目录 URL（以 `/` 结尾），例如 `https://dav.jianguoyun.com/dav/MemoNotes/` */
    fun normalizedBaseUrl(): String {
        val raw = serverUrl.trim()
        if (raw.isEmpty()) return ""
        val withScheme = if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            raw
        } else {
            "https://$raw"
        }
        return withScheme.trimEnd('/') + "/"
    }

    /** 规范化后的相对子目录段列表，例如 `["MemoNotes"]` */
    fun remoteDirSegments(): List<String> = remoteDir
        .trim()
        .split('/')
        .map { it.trim() }
        .filter { it.isNotEmpty() && it != "." && it != ".." }

    fun rootCollectionUrl(): String {
        val base = normalizedBaseUrl()
        if (base.isEmpty()) return ""
        val segs = remoteDirSegments()
        if (segs.isEmpty()) return base
        return base + segs.joinToString("/") { encodePathSegment(it) } + "/"
    }

    fun childUrl(vararg relativeParts: String, trailingSlash: Boolean = false): String {
        val root = rootCollectionUrl()
        val encoded = relativeParts
            .flatMap { it.split('/') }
            .filter { it.isNotEmpty() }
            .joinToString("/") { encodePathSegment(it) }
        val url = if (encoded.isEmpty()) root else root + encoded
        return if (trailingSlash && !url.endsWith("/")) "$url/" else url
    }

    companion object {
        const val DEFAULT_REMOTE_DIR = "MemoNotes"

        fun encodePathSegment(seg: String): String =
            URLEncoder.encode(seg, Charsets.UTF_8.name()).replace("+", "%20")
    }
}

/**
 * WebDAV 配置与凭据本地持久化：
 * 密码通过 AndroidKeyStore（AES-256-GCM）加密后落盘，避免在 SharedPreferences 中明文留存。
 */
internal object WebDavPrefs {
    private const val PREFS_NAME = "webdav_sync"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_URL = "server_url"
    private const val KEY_DIR = "remote_dir"
    private const val KEY_USER = "username"
    private const val KEY_PASS_ENC = "password_enc"
    private const val KEY_PASS_IV = "password_iv"
    private const val KEY_PASS_FALLBACK = "password_fb"
    private const val KEY_AUTO = "auto_sync"
    private const val KEY_SYNC_LOCKED = "sync_locked"
    private const val KEY_MODE = "sync_mode"
    private const val KEY_LAST_SYNC = "last_sync_at"
    private const val KEY_LAST_SUMMARY = "last_sync_summary"
    private const val KEYSTORE_ALIAS = "memo_webdav_cred_v1"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): WebDavConfig {
        val p = prefs(context)
        val pass = decryptPassword(
            p.getString(KEY_PASS_ENC, null),
            p.getString(KEY_PASS_IV, null),
            p.getString(KEY_PASS_FALLBACK, null),
        )
        return WebDavConfig(
            enabled = p.getBoolean(KEY_ENABLED, false),
            serverUrl = p.getString(KEY_URL, "").orEmpty(),
            remoteDir = p.getString(KEY_DIR, WebDavConfig.DEFAULT_REMOTE_DIR)
                .orEmpty().ifBlank { WebDavConfig.DEFAULT_REMOTE_DIR },
            username = p.getString(KEY_USER, "").orEmpty(),
            password = pass,
            autoSync = p.getBoolean(KEY_AUTO, true),
            syncLockedNotes = p.getBoolean(KEY_SYNC_LOCKED, false),
            mode = WebDavSyncMode.fromId(p.getString(KEY_MODE, null)),
        )
    }

    fun save(context: Context, cfg: WebDavConfig) {
        val ed = prefs(context).edit()
            .putBoolean(KEY_ENABLED, cfg.enabled)
            .putString(KEY_URL, cfg.serverUrl.trim())
            .putString(KEY_DIR, cfg.remoteDir.trim().ifBlank { WebDavConfig.DEFAULT_REMOTE_DIR })
            .putString(KEY_USER, cfg.username.trim())
            .putBoolean(KEY_AUTO, cfg.autoSync)
            .putBoolean(KEY_SYNC_LOCKED, cfg.syncLockedNotes)
            .putString(KEY_MODE, cfg.mode.id)
        if (cfg.password.isEmpty()) {
            ed.remove(KEY_PASS_ENC).remove(KEY_PASS_IV).remove(KEY_PASS_FALLBACK)
        } else {
            val enc = encryptPassword(cfg.password)
            if (enc != null) {
                ed.putString(KEY_PASS_ENC, enc.first)
                    .putString(KEY_PASS_IV, enc.second)
                    .remove(KEY_PASS_FALLBACK)
            } else {
                ed.putString(KEY_PASS_FALLBACK, Base64.encodeToString(cfg.password.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                    .remove(KEY_PASS_ENC).remove(KEY_PASS_IV)
            }
        }
        ed.apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }

    fun loadLastSyncAt(context: Context): Long = prefs(context).getLong(KEY_LAST_SYNC, 0L)
    fun loadLastSummary(context: Context): String = prefs(context).getString(KEY_LAST_SUMMARY, "").orEmpty()

    fun saveLastSync(context: Context, timestamp: Long, summary: String) {
        prefs(context).edit()
            .putLong(KEY_LAST_SYNC, timestamp)
            .putString(KEY_LAST_SUMMARY, summary)
            .apply()
    }

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return@runCatching it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        gen.generateKey()
    }.getOrNull()

    private fun encryptPassword(plain: String): Pair<String, String>? = runCatching {
        val key = getOrCreateKey() ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        Base64.encodeToString(ct, Base64.NO_WRAP) to Base64.encodeToString(iv, Base64.NO_WRAP)
    }.getOrNull()

    private fun decryptPassword(enc: String?, iv: String?, fallback: String?): String {
        if (!enc.isNullOrEmpty() && !iv.isNullOrEmpty()) {
            val dec = runCatching {
                val key = getOrCreateKey() ?: return@runCatching null
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
                String(cipher.doFinal(Base64.decode(enc, Base64.NO_WRAP)), Charsets.UTF_8)
            }.getOrNull()
            if (dec != null) return dec
        }
        if (!fallback.isNullOrEmpty()) {
            return runCatching { String(Base64.decode(fallback, Base64.NO_WRAP), Charsets.UTF_8) }.getOrDefault("")
        }
        return ""
    }
}
