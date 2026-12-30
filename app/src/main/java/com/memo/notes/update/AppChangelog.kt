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

    private const val BUILTIN_VERSION = "1.9.0"
    private const val BUILTIN_HEADLINE = "长截图双击贴合屏幕、搜索上下跳转高亮、全格式导入导出与本地/云端定期自动备份"
    private val BUILTIN_HIGHLIGHTS = listOf(
        ChangeHighlight(
            title = "长截图高清保留与双击精准贴合屏幕",
            detail = "导入长截图不再压糊（保留原清晰宽度，支持最高 16384px 高清分片解码），全屏双击直接平滑放大至左右贴合屏幕宽度并支持惯性滑动浏览，底部新增一键「满宽 / 全览」按钮。",
        ),
        ChangeHighlight(
            title = "搜索高亮与「上一个 / 下一个」精准定位",
            detail = "备忘录内查找新增「上一个 / 下一个」按钮与当前焦点高亮；从全局搜索点击命中笔记自动展开查找栏高亮全部关键词并平滑滚至首处命中。",
        ),
        ChangeHighlight(
            title = "支持 MD / TXT / JSON 全格式导入导出",
            detail = "新增全库导出为无损 JSON 备份、Markdown ZIP（含图片）与纯文本 TXT ZIP，单篇笔记亦可直接导出；支持多选导入 .md / .txt / .json / .zip，兼容常见第三方便签导出数据迁移。",
        ),
        ChangeHighlight(
            title = "WebDAV 云端还原与本地/云端定期自动备份",
            detail = "支持直接从 WebDAV 同步目录一键合并/覆盖还原；新增本地定期自动备份更新（支持自定义目录与公共 Documents 防卸载丢失）、云端独立定期历史快照与连续输入 10 秒保底自动保存。",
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
