package com.memo.notes.update

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class ChangeHighlight(
    val title: String,
    val detail: String,
)

data class PostUpdateInfo(
    val version: String,
    val versionCode: Long,
    val headline: String,
    val highlights: List<ChangeHighlight>,
    val isManualPreview: Boolean = false,
)

/**
 * 版本更新后弹窗控制器：
 * - 每次应用版本升级（无论是应用内高速 OTA 升级、官网安装包覆盖升级，还是从旧版本首次升级上来）后首次打开，
 *   自动弹出一次「更新内容 + 请开发者喝杯咖啡 ☕」弹窗，关闭后记录当前版本已读，不再重复打扰；
 * - 优先使用应用内 OTA 升级前缓存的新版更新日志，离线覆盖安装时无缝回退至随包内置的结构化更新说明；
 * - 全新首次安装（无历史数据）默认静默记录当前版本号，不误弹「已更新」提示；随时可在「设置 → 应用更新」重温。
 */
object AppChangelog {
    private const val PREFS = "settings"
    private const val KEY_LAST_SEEN_CODE = "changelog_last_seen_code"
    private const val KEY_LAST_SEEN_NAME = "changelog_last_seen_name"
    private const val KEY_OTA_VER = "changelog_ota_ver"
    private const val KEY_OTA_CODE = "changelog_ota_code"
    private const val KEY_OTA_TITLE = "changelog_ota_title"
    private const val KEY_OTA_NOTES = "changelog_ota_notes"

    private const val BUILTIN_VERSION = "1.7.0"
    private const val BUILTIN_HEADLINE = "GPU 高帧率渲染加速、多线程引擎与更新提醒"
    private val BUILTIN_HIGHLIGHTS = listOf(
        ChangeHighlight(
            title = "GPU 硬件渲染与 120Hz 原生高刷适配",
            detail = "全局自动启用硬件加速与 Android 原生高刷接口（支持 90/120/144Hz 与触控高刷拉升）；页面转场采用 GPU 离屏纹理合成，列表滑动、左滑操作与手绘画板增量图层流畅不掉帧。",
        ),
        ChangeHighlight(
            title = "Liquid Glass 着色器帧缓存与硬件位图",
            detail = "液态玻璃新增 GPU 透镜帧缓存与零重组动画读取，图片与画廊缩略图采用 API 28+ GPU 硬件位图多核解码并支持首屏异步预取。",
        ),
        ChangeHighlight(
            title = "全链路多线程调度，消除主线程卡顿",
            detail = "字体并行映射、WebDAV 密钥异步加载、日期零分配分组、单事务批量管理与多选分享全面迁至多核后台线程池，操作跟手丝滑。",
        ),
        ChangeHighlight(
            title = "更新后自动展示更新内容与赞赏支持",
            detail = "每次升级后首次打开自动弹窗展示本次更新亮点与请喝咖啡入口，随时也可在「设置 → 应用更新」回顾本版更新说明。",
        ),
    )

    var pendingSheet by mutableStateOf<PostUpdateInfo?>(null)
        private set

    /** 在应用内下载就绪或拉起安装器前缓存即将安装版本的更新日志，供升级后首次启动离线展示 */
    fun recordPendingOtaRelease(context: Context, release: ReleaseInfo) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_OTA_VER, AppUpdateManager.normalizeVersion(release.version))
            .putLong(KEY_OTA_CODE, release.versionCode.toLong())
            .putString(KEY_OTA_TITLE, release.title)
            .putString(KEY_OTA_NOTES, release.notes)
            .apply()
    }

    /** 启动时检测是否刚刚完成了版本升级 */
    fun checkOnAppStart(context: Context) {
        val ctx = context.applicationContext
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val curCode = AppUpdateManager.currentVersionCode(ctx)
        val curName = AppUpdateManager.normalizeVersion(AppUpdateManager.currentVersionName(ctx))
        val lastCode = p.getLong(KEY_LAST_SEEN_CODE, 0L)
        val lastName = p.getString(KEY_LAST_SEEN_NAME, "").orEmpty()
        val seeded = p.getBoolean("seeded", false)

        val upgradedTracked = lastCode > 0L && (
            curCode > lastCode ||
                (lastName.isNotBlank() && AppUpdateManager.compareVersions(curName, lastName) > 0)
            )
        // 从 v1.6.1 或更早未记录 lastCode 的版本升级上来时，seeded 必为 true
        val upgradedLegacy = lastCode == 0L && seeded

        when {
            upgradedTracked || upgradedLegacy -> {
                pendingSheet = buildInfo(ctx, curName, curCode, manualPreview = false)
            }
            lastCode == 0L -> {
                // 等待启动 IO 核对数据库中是否已有历史笔记，再判定全新安装或老版本升级
            }
        }
    }

    /** 启动 IO 校验历史数据：全新安装则静默登记版本，已有旧笔记则补弹更新内容与赞赏弹窗 */
    fun finishInitialCheck(context: Context, hadExistingNotes: Boolean) {
        val ctx = context.applicationContext
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getLong(KEY_LAST_SEEN_CODE, 0L) > 0L || pendingSheet != null) return
        val curCode = AppUpdateManager.currentVersionCode(ctx)
        val curName = AppUpdateManager.normalizeVersion(AppUpdateManager.currentVersionName(ctx))
        if (hadExistingNotes) {
            pendingSheet = buildInfo(ctx, curName, curCode, manualPreview = false)
        } else {
            p.edit()
                .putLong(KEY_LAST_SEEN_CODE, curCode)
                .putString(KEY_LAST_SEEN_NAME, curName)
                .apply()
        }
    }

    /** 手动打开本版更新说明与请喝咖啡弹窗（供「设置 → 应用更新」回顾） */
    fun openCurrentPreview(context: Context) {
        val ctx = context.applicationContext
        val curCode = AppUpdateManager.currentVersionCode(ctx)
        val curName = AppUpdateManager.normalizeVersion(AppUpdateManager.currentVersionName(ctx))
        pendingSheet = buildInfo(ctx, curName, curCode, manualPreview = true)
    }

    /** 关闭弹窗并标记当前版本已读 */
    fun markSeen(context: Context) {
        val ctx = context.applicationContext
        val curCode = AppUpdateManager.currentVersionCode(ctx)
        val curName = AppUpdateManager.normalizeVersion(AppUpdateManager.currentVersionName(ctx))
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_SEEN_CODE, curCode)
            .putString(KEY_LAST_SEEN_NAME, curName)
            .remove(KEY_OTA_VER)
            .remove(KEY_OTA_CODE)
            .remove(KEY_OTA_TITLE)
            .remove(KEY_OTA_NOTES)
            .apply()
        pendingSheet = null
    }

    private fun buildInfo(
        context: Context,
        curName: String,
        curCode: Long,
        manualPreview: Boolean,
    ): PostUpdateInfo {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val otaVer = p.getString(KEY_OTA_VER, "").orEmpty()
        val otaCode = p.getLong(KEY_OTA_CODE, 0L)
        val otaTitle = p.getString(KEY_OTA_TITLE, "").orEmpty()
        val otaNotes = p.getString(KEY_OTA_NOTES, "").orEmpty()

        val otaMatches = otaNotes.isNotBlank() && (
            (otaCode > 0L && otaCode == curCode) ||
                (otaVer.isNotBlank() && AppUpdateManager.compareVersions(otaVer, curName) == 0)
            )
        if (otaMatches) {
            val parsed = parseNotesToHighlights(otaNotes)
            if (parsed.isNotEmpty()) {
                val cleanTitle = otaTitle
                    .replace(Regex("^v?\\d+\\.\\d+(?:\\.\\d+)?\\s*[·\\-—:：]?\\s*"), "")
                    .trim()
                    .ifBlank { "已成功升级至最新版本" }
                return PostUpdateInfo(
                    version = curName,
                    versionCode = curCode,
                    headline = cleanTitle,
                    highlights = parsed,
                    isManualPreview = manualPreview,
                )
            }
        }

        if (AppUpdateManager.compareVersions(curName, BUILTIN_VERSION) == 0) {
            return PostUpdateInfo(
                version = curName,
                versionCode = curCode,
                headline = BUILTIN_HEADLINE,
                highlights = BUILTIN_HIGHLIGHTS,
                isManualPreview = manualPreview,
            )
        }

        return PostUpdateInfo(
            version = curName,
            versionCode = curCode,
            headline = "备忘录已更新至 v$curName",
            highlights = listOf(
                ChangeHighlight("体验与性能持续打磨", "包含本次版本的界面优化、流畅度提升与稳定性改进。"),
            ),
            isManualPreview = manualPreview,
        )
    }

    private fun parseNotesToHighlights(notes: String): List<ChangeHighlight> {
        val out = ArrayList<ChangeHighlight>()
        for (raw in notes.lines()) {
            val line = raw.trim().removePrefix("•").removePrefix("-").removePrefix("*").trim()
            if (line.isEmpty()) continue
            val colonIdx = line.indexOf('：').takeIf { it in 2..28 } ?: line.indexOf(':').takeIf { it in 2..28 }
            if (colonIdx != null) {
                val t = line.substring(0, colonIdx).trim()
                val d = line.substring(colonIdx + 1).trim()
                if (t.isNotEmpty() && d.isNotEmpty()) {
                    out += ChangeHighlight(t, d)
                    continue
                }
            }
            out += ChangeHighlight(title = "", detail = line)
        }
        return out
    }
}
