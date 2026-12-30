package com.memo.notes.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.memo.notes.NotesApp
import com.memo.notes.backup.BackupManager
import com.memo.notes.editor.AppFonts
import com.memo.notes.security.PrivacyLock
import com.memo.notes.sync.SyncState
import com.memo.notes.sync.WebDavSyncManager
import com.memo.notes.sync.WebDavSyncMode
import com.memo.notes.ui.theme.LocalIos
import com.memo.notes.update.AppChangelog
import com.memo.notes.update.AppUpdateManager
import com.memo.notes.update.UpdateState
import kotlinx.coroutines.launch

private sealed interface SettingsSubDialog {
    data object Donate : SettingsSubDialog
    data object WebDav : SettingsSubDialog
    data object BackupTransfer : SettingsSubDialog
    data object Update : SettingsSubDialog
    data object SetupPrivacy : SettingsSubDialog
    data object SetNewPassword : SettingsSubDialog
    data object ChangePassword : SettingsSubDialog
    data class VerifyForBio(val target: Boolean) : SettingsSubDialog
    data object VerifyForSwitchToDevice : SettingsSubDialog
    data object ConfirmDisablePrivacy : SettingsSubDialog
    data object VerifyDisablePrivacyPassword : SettingsSubDialog
    data class Notice(val message: String) : SettingsSubDialog
}

/** 首页设置面板：文字字体 / 表情样式实时切换 + 隐私笔记解锁方式管理 */
@Composable
fun SettingsSheet(onDismiss: () -> Unit) {
    val c = LocalIos.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val supportsCustom = AppFonts.supportsCustomFonts
    val useSysFont = AppFonts.useSystemFont
    val useSysEmoji = AppFonts.useSystemEmoji
    val configured = PrivacyLock.isConfigured
    val usesDevice = PrivacyLock.usesDeviceLock
    val bioSupported = remember(context) { PrivacyLock.canUseBiometrics(context) }
    val deviceLockSupported = remember(context) { PrivacyLock.canUseDeviceLock(context) }
    val bioEnabled = PrivacyLock.biometricEnabled
    val unlocked = PrivacyLock.unlocked

    var sub by remember { mutableStateOf<SettingsSubDialog?>(null) }

    IosSheet(onDismiss = onDismiss) {
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
            T("设置", size = 17.sp, weight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
            GlassCircle(Ic.Xmark, size = 38.dp, iconSize = 17.dp, modifier = Modifier.align(Alignment.CenterEnd), onClick = onDismiss)
        }
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            // 实时效果预览卡片
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(c.card)
                    .padding(horizontal = 18.dp, vertical = 14.dp),
            ) {
                T("排版预览", size = 12.sp, color = c.secondary)
                Spacer(Modifier.height(4.dp))
                T("备忘录 Memo 2026 😀❤️🎉👍🏻📝", size = 18.sp, weight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                T("切换字体与表情后会立即生效，无需重启应用。", size = 13.sp, color = c.secondary)
            }

            Spacer(Modifier.height(12.dp))

            // 苹果风格「请开发者喝杯咖啡」入口卡片
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressScale(scale = 0.98f) { sub = SettingsSubDialog.Donate }
                    .clip(RoundedCornerShape(20.dp))
                    .background(c.card)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(if (c.dark) Color(0xFF332619) else Color(0xFFFFF3E4)),
                    contentAlignment = Alignment.Center,
                ) {
                    T("☕", size = 21.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    T("请开发者喝杯咖啡", size = 16.sp, weight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    T("微信 / 支付宝随心赞赏，助力持续打磨", size = 12.5.sp, color = c.secondary)
                }
                Icon(Ic.ChevronRight, c.tertiary, 15.dp)
            }

            // 外观质感（Liquid Glass）
            SettingsSectionLabel("外观质感")
            Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                val lgOn = LiquidGlass.enabled
                val lgRealtime = LiquidGlass.supportsRealtimeRefraction
                GroupedRow(
                    first = true, last = true,
                    modifier = Modifier.heightIn(min = 58.dp),
                    onClick = { LiquidGlass.updateEnabled(!lgOn) },
                ) {
                    Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                        T("Liquid Glass 液态玻璃", size = 16.sp)
                        T(
                            if (lgRealtime) "开启苹果风格实时光学折射、棱镜高光与弹性膨胀"
                            else "开启苹果风格液态高光与弹性膨胀（Android 13+ 支持实时折射）",
                            size = 12.sp,
                            color = c.secondary,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    IosSwitch(checked = lgOn, onCheckedChange = { LiquidGlass.updateEnabled(it) })
                }
            }

            // 云端同步与备份迁移（WebDAV + 本地定期备份 + MD/TXT/JSON 导入导出）
            SettingsSectionLabel("同步、备份与迁移")
            Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                val davCfg = WebDavSyncManager.config
                val davState = WebDavSyncManager.state
                val showQuickSync = davCfg.isActive
                val bkCfg = BackupManager.config
                Column {
                    GroupedRow(
                        first = true,
                        last = false,
                        modifier = Modifier.heightIn(min = 58.dp),
                        onClick = { sub = SettingsSubDialog.WebDav },
                    ) {
                        Icon(Ic.Cloud, c.tint, 22.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                T("WebDAV 同步与还原", size = 16.sp, modifier = Modifier.weight(1f))
                                if (davState is SyncState.Syncing && davState.progress != null) {
                                    T(
                                        "${(davState.progress * 100).roundToInt()}%",
                                        size = 12.sp,
                                        weight = FontWeight.SemiBold,
                                        color = c.tint,
                                    )
                                } else if (davCfg.isConfigured && davCfg.mode == WebDavSyncMode.MARKDOWN) {
                                    Box(
                                        Modifier
                                            .clip(CircleShape)
                                            .background(c.tint.copy(alpha = 0.14f))
                                            .padding(horizontal = 7.dp, vertical = 2.dp),
                                    ) {
                                        T("Markdown", size = 10.5.sp, weight = FontWeight.SemiBold, color = c.tint)
                                    }
                                }
                            }
                            val subtitle = when {
                                !davCfg.isConfigured -> "支持坚果云、Nextcloud、Alist 同步、云端还原与定期备份"
                                !davCfg.enabled -> "已暂停（点击重新开启、还原或编辑配置）"
                                davState is SyncState.Syncing -> davState.stage
                                davState is SyncState.Error -> "同步失败：${davState.message}"
                                davState is SyncState.Success -> "${davState.summary} · ${formatSyncTime(davState.at)}"
                                else -> "已配置：${davCfg.remoteDir}"
                            }
                            T(
                                subtitle,
                                size = 12.sp,
                                color = if (davState is SyncState.Error && davCfg.enabled) c.destructive else c.secondary,
                                maxLines = 1,
                            )
                            if (davState is SyncState.Syncing) {
                                Spacer(Modifier.height(6.dp))
                                IosProgressBar(progress = davState.progress, height = 4.dp)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                    }
                    if (showQuickSync) {
                        val busy = WebDavSyncManager.isSyncing
                        GroupedRow(
                            first = false,
                            last = false,
                            modifier = Modifier.heightIn(min = 52.dp),
                            onClick = if (busy) null else ({ WebDavSyncManager.launchSync() }),
                        ) {
                            Icon(Ic.Sync, if (busy) c.secondary else c.tint, 20.dp)
                            Spacer(Modifier.width(12.dp))
                            T(
                                when {
                                    davState is SyncState.Syncing -> {
                                        val pct = davState.progress?.let { " ${(it * 100).roundToInt()}%" }.orEmpty()
                                        "正在同步$pct"
                                    }
                                    else -> "立即同步"
                                },
                                size = 16.sp,
                                color = if (busy) c.secondary else c.tint,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    GroupedRow(
                        first = false,
                        last = true,
                        modifier = Modifier.heightIn(min = 58.dp),
                        onClick = { sub = SettingsSubDialog.BackupTransfer },
                    ) {
                        Icon(Ic.Backup, c.tint, 22.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            T("备份与导入导出", size = 16.sp)
                            val bkSub = buildList {
                                add("MD / TXT / JSON")
                                if (bkCfg.localAutoEnabled) add("本地${bkCfg.localInterval.label}自动备份")
                                if (bkCfg.cloudAutoEnabled && davCfg.isConfigured) add("云端${bkCfg.cloudInterval.label}快照")
                                if (!bkCfg.localAutoEnabled && !bkCfg.cloudAutoEnabled) add("本地/云端定期备份与还原")
                            }.joinToString(" · ")
                            T(bkSub, size = 12.sp, color = c.secondary, maxLines = 1)
                        }
                        Spacer(Modifier.width(8.dp))
                        Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                    }
                }
            }

            // 文字字体
            SettingsSectionLabel("文字字体")
            Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                Column {
                    OptionRow(
                        title = "内置字体",
                        subtitle = "HarmonyOS Sans + Inter",
                        selected = supportsCustom && !useSysFont,
                        enabled = supportsCustom,
                        first = true,
                        last = false,
                        onClick = { AppFonts.updateSystemFont(false) },
                    )
                    OptionRow(
                        title = "系统自带字体",
                        subtitle = if (supportsCustom) "跟随手机系统默认字体" else "当前系统版本仅支持系统字体",
                        selected = !supportsCustom || useSysFont,
                        enabled = true,
                        first = false,
                        last = true,
                        onClick = { AppFonts.updateSystemFont(true) },
                    )
                }
            }

            // 表情样式
            SettingsSectionLabel("表情样式")
            Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                Column {
                    OptionRow(
                        title = "内置清爽渐变表情",
                        subtitle = "Fluent Emoji Color 矢量高清渲染",
                        selected = supportsCustom && !useSysEmoji,
                        enabled = supportsCustom,
                        first = true,
                        last = false,
                        onClick = { AppFonts.updateSystemEmoji(false) },
                    )
                    OptionRow(
                        title = "系统自带表情",
                        subtitle = "使用设备原生 Emoji 样式",
                        selected = !supportsCustom || useSysEmoji,
                        enabled = true,
                        first = false,
                        last = true,
                        onClick = { AppFonts.updateSystemEmoji(true) },
                    )
                }
            }

            // 隐私笔记
            SettingsSectionLabel("隐私笔记")
            Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                Column {
                    if (!configured) {
                        GroupedRow(
                            first = true, last = true,
                            modifier = Modifier.heightIn(min = 56.dp),
                            onClick = { sub = SettingsSubDialog.SetupPrivacy },
                        ) {
                            Icon(Ic.Lock, c.tint, 22.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                                T("开启隐私笔记保护", size = 16.sp)
                                T("未开启时首页隐藏入口；支持指纹/人脸或独立密码", size = 12.sp, color = c.secondary)
                            }
                            Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                        }
                    } else if (usesDevice) {
                        GroupedRow(
                            first = true,
                            last = false,
                            modifier = Modifier.heightIn(min = 56.dp),
                            onClick = null,
                        ) {
                            Icon(Ic.ShieldLock, c.tint, 22.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                                T("手机开屏解锁", size = 16.sp)
                                T("使用本机指纹、人脸或锁屏密码验证", size = 12.sp, color = c.secondary)
                            }
                            Icon(Ic.Check, c.tint, 18.dp)
                        }
                        GroupedRow(
                            first = false,
                            last = false,
                            modifier = Modifier.heightIn(min = 54.dp),
                            onClick = {
                                PrivacyLock.authenticateDeviceLock(
                                    context = context,
                                    title = "验证身份",
                                    subtitle = "验证后可切换为独立隐私密码",
                                    unlockSession = false,
                                    onSuccess = { sub = SettingsSubDialog.SetNewPassword },
                                    onError = { msg -> if (!msg.isNullOrBlank()) sub = SettingsSubDialog.Notice(msg) },
                                )
                            },
                        ) {
                            Icon(Ic.Lock, c.label, 22.dp)
                            Spacer(Modifier.width(12.dp))
                            T("改用独立隐私密码", size = 16.sp, modifier = Modifier.weight(1f))
                            Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                        }
                        if (unlocked) {
                            GroupedRow(
                                first = false,
                                last = false,
                                modifier = Modifier.heightIn(min = 54.dp),
                                onClick = { PrivacyLock.lockAll() },
                            ) {
                                Icon(Ic.Lock, c.tint, 22.dp)
                                Spacer(Modifier.width(12.dp))
                                T("立即锁定隐私笔记", size = 16.sp, modifier = Modifier.weight(1f))
                            }
                        }
                        GroupedRow(
                            first = false,
                            last = true,
                            modifier = Modifier.heightIn(min = 54.dp),
                            onClick = { sub = SettingsSubDialog.ConfirmDisablePrivacy },
                        ) {
                            Icon(Ic.EyeOff, c.destructive, 20.dp)
                            Spacer(Modifier.width(12.dp))
                            T("关闭并隐藏隐私笔记", size = 16.sp, color = c.destructive, modifier = Modifier.weight(1f))
                        }
                    } else {
                        val showBioRow = bioSupported
                        val showSwitchDevice = deviceLockSupported
                        val showLockNow = unlocked
                        GroupedRow(
                            first = true,
                            last = false,
                            modifier = Modifier.heightIn(min = 54.dp),
                            onClick = { sub = SettingsSubDialog.ChangePassword },
                        ) {
                            Icon(Ic.Lock, c.tint, 22.dp)
                            Spacer(Modifier.width(12.dp))
                            T("修改隐私密码", size = 16.sp, modifier = Modifier.weight(1f))
                            Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                        }
                        if (showBioRow) {
                            GroupedRow(
                                first = false,
                                last = false,
                                modifier = Modifier.heightIn(min = 54.dp),
                                onClick = {
                                    val next = !bioEnabled
                                    if (PrivacyLock.unlocked) PrivacyLock.setBiometricEnabled(context, next)
                                    else sub = SettingsSubDialog.VerifyForBio(next)
                                },
                            ) {
                                Icon(Ic.ShieldLock, c.tint, 22.dp)
                                Spacer(Modifier.width(12.dp))
                                T("指纹 / 人脸解锁", size = 16.sp, modifier = Modifier.weight(1f))
                                IosSwitch(
                                    checked = bioEnabled,
                                    onCheckedChange = { next ->
                                        if (PrivacyLock.unlocked) PrivacyLock.setBiometricEnabled(context, next)
                                        else sub = SettingsSubDialog.VerifyForBio(next)
                                    },
                                )
                            }
                        }
                        if (showSwitchDevice) {
                            GroupedRow(
                                first = false,
                                last = false,
                                modifier = Modifier.heightIn(min = 54.dp),
                                onClick = { sub = SettingsSubDialog.VerifyForSwitchToDevice },
                            ) {
                                Icon(Ic.ShieldLock, c.label, 22.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                                    T("改用手机开屏解锁", size = 16.sp)
                                    T("直接调用系统指纹、人脸或锁屏密码", size = 12.sp, color = c.secondary)
                                }
                                Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                            }
                        }
                        if (showLockNow) {
                            GroupedRow(
                                first = false,
                                last = false,
                                modifier = Modifier.heightIn(min = 54.dp),
                                onClick = { PrivacyLock.lockAll() },
                            ) {
                                Icon(Ic.Lock, c.tint, 22.dp)
                                Spacer(Modifier.width(12.dp))
                                T("立即锁定隐私笔记", size = 16.sp, modifier = Modifier.weight(1f))
                            }
                        }
                        GroupedRow(
                            first = false,
                            last = true,
                            modifier = Modifier.heightIn(min = 54.dp),
                            onClick = { sub = SettingsSubDialog.ConfirmDisablePrivacy },
                        ) {
                            Icon(Ic.EyeOff, c.destructive, 20.dp)
                            Spacer(Modifier.width(12.dp))
                            T("关闭并隐藏隐私笔记", size = 16.sp, color = c.destructive, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            // 应用更新
            SettingsSectionLabel("应用更新")
            Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                val curVer = remember(context) { AppUpdateManager.currentVersionName(context) }
                val updState = AppUpdateManager.state
                val autoUpd = AppUpdateManager.autoCheckEnabled
                Column {
                    GroupedRow(
                        first = true,
                        last = false,
                        modifier = Modifier.heightIn(min = 58.dp),
                        onClick = { sub = SettingsSubDialog.Update },
                    ) {
                        Icon(Ic.ArrowUpCircle, c.tint, 22.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                T("检查更新", size = 16.sp, modifier = Modifier.weight(1f))
                                if (updState is UpdateState.Available || updState is UpdateState.ReadyToInstall) {
                                    Box(
                                        Modifier
                                            .clip(CircleShape)
                                            .background(c.tint.copy(alpha = 0.16f))
                                            .padding(horizontal = 7.dp, vertical = 2.dp),
                                    ) {
                                        T("NEW", size = 10.5.sp, weight = FontWeight.SemiBold, color = c.tint)
                                    }
                                } else if (updState is UpdateState.Downloading && updState.progress != null) {
                                    T(
                                        "${(updState.progress * 100).roundToInt()}%",
                                        size = 12.sp,
                                        weight = FontWeight.SemiBold,
                                        color = c.tint,
                                    )
                                }
                            }
                            val updSub = when (updState) {
                                UpdateState.Idle -> "当前版本 v$curVer · 支持国内高速更新"
                                UpdateState.Checking -> "正在多源检查最新版本…"
                                is UpdateState.UpToDate -> "当前已是最新版本（v${updState.currentVersion}）"
                                is UpdateState.Available -> "发现新版本 ${updState.release.tag}（点击高速下载）"
                                is UpdateState.Downloading -> "正在高速下载 ${updState.release.tag}…"
                                is UpdateState.ReadyToInstall -> "${updState.release.tag} 已下载，点击立即安装"
                                is UpdateState.Error -> "检查失败：${updState.message}"
                            }
                            T(
                                updSub,
                                size = 12.sp,
                                color = when (updState) {
                                    is UpdateState.Available, is UpdateState.ReadyToInstall -> c.tint
                                    is UpdateState.Error -> c.destructive
                                    else -> c.secondary
                                },
                                maxLines = 1,
                            )
                            if (updState is UpdateState.Downloading) {
                                Spacer(Modifier.height(6.dp))
                                IosProgressBar(progress = updState.progress, height = 4.dp)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                    }
                    GroupedRow(
                        first = false,
                        last = false,
                        modifier = Modifier.heightIn(min = 54.dp),
                        onClick = {
                            onDismiss()
                            AppChangelog.openCurrentPreview(context)
                        },
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            T("查看本版更新内容", size = 16.sp)
                            T("回顾 v$curVer 新特性与请喝咖啡入口", size = 12.sp, color = c.secondary)
                        }
                        Spacer(Modifier.width(8.dp))
                        Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                    }
                    GroupedRow(
                        first = false,
                        last = true,
                        modifier = Modifier.heightIn(min = 56.dp),
                        onClick = { AppUpdateManager.updateAutoCheck(context, !autoUpd) },
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            T("启动时自动检查更新", size = 16.sp)
                            T("默认关闭以保持完全离线；开启后自动检测新版本", size = 12.sp, color = c.secondary)
                        }
                        Spacer(Modifier.width(10.dp))
                        IosSwitch(
                            checked = autoUpd,
                            onCheckedChange = { AppUpdateManager.updateAutoCheck(context, it) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }

    when (val s = sub) {
        null -> Unit
        SettingsSubDialog.Donate -> DonateCoffeeSheet(onDismiss = { sub = null })
        SettingsSubDialog.WebDav -> WebDavSheet(onDismiss = { sub = null })
        SettingsSubDialog.BackupTransfer -> BackupTransferSheet(
            onDismiss = { sub = null },
            onOpenWebDav = { sub = SettingsSubDialog.WebDav },
        )
        SettingsSubDialog.Update -> UpdateSheet(onDismiss = { sub = null })
        SettingsSubDialog.SetupPrivacy -> PrivacySetupSheet(
            onDismiss = { sub = null },
            onConfigured = { sub = null },
        )
        SettingsSubDialog.SetNewPassword -> SetPasswordSheet(
            changing = false,
            onDismiss = { sub = null },
            onSaved = { sub = null },
        )
        SettingsSubDialog.ChangePassword -> SetPasswordSheet(
            changing = true,
            onDismiss = { sub = null },
            onSaved = { sub = null },
        )
        is SettingsSubDialog.VerifyForBio -> UnlockSheet(
            title = "验证隐私密码",
            autoPromptBiometric = false,
            onDismiss = { sub = null },
            onUnlocked = {
                PrivacyLock.setBiometricEnabled(context, s.target)
                sub = null
            },
        )
        SettingsSubDialog.VerifyForSwitchToDevice -> UnlockSheet(
            title = "验证当前隐私密码",
            autoPromptBiometric = false,
            onDismiss = { sub = null },
            onUnlocked = {
                sub = null
                PrivacyLock.authenticateDeviceLock(
                    context = context,
                    title = "切换为手机开屏解锁",
                    subtitle = "验证指纹、人脸或锁屏密码以完成切换",
                    onSuccess = { PrivacyLock.enableDeviceLock(context) },
                    onError = { msg -> if (!msg.isNullOrBlank()) sub = SettingsSubDialog.Notice(msg) },
                )
            },
        )
        SettingsSubDialog.ConfirmDisablePrivacy -> IosAlert(
            title = "关闭并隐藏隐私笔记？",
            message = "关闭后首页将隐藏「隐私笔记」入口，已锁定的备忘录将解除锁定并放回原文件夹。操作前需先验证身份。",
            onDismiss = { sub = null },
            buttons = listOf(
                AlertButton("取消", AlertButton.Kind.Cancel) { sub = null },
                AlertButton("继续验证", AlertButton.Kind.Destructive) {
                    sub = null
                    if (PrivacyLock.usesDeviceLock) {
                        PrivacyLock.authenticateDeviceLock(
                            context = context,
                            title = "关闭隐私笔记保护",
                            subtitle = "验证手机指纹、人脸或锁屏密码",
                            unlockSession = false,
                            onSuccess = {
                                scope.launch {
                                    NotesApp.instance.repo.unlockAllLockedNotes()
                                    PrivacyLock.disable(context)
                                }
                            },
                            onError = { msg -> if (!msg.isNullOrBlank()) sub = SettingsSubDialog.Notice(msg) },
                        )
                    } else {
                        sub = SettingsSubDialog.VerifyDisablePrivacyPassword
                    }
                },
            ),
        )
        SettingsSubDialog.VerifyDisablePrivacyPassword -> UnlockSheet(
            title = "验证密码以关闭保护",
            autoPromptBiometric = true,
            onDismiss = { sub = null },
            onUnlocked = {
                sub = null
                scope.launch {
                    NotesApp.instance.repo.unlockAllLockedNotes()
                    PrivacyLock.disable(context)
                }
            },
        )
        is SettingsSubDialog.Notice -> IosAlert(
            title = "提示",
            message = s.message,
            onDismiss = { sub = null },
            buttons = listOf(AlertButton("知道了", AlertButton.Kind.Primary) { sub = null }),
        )
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    T(
        text,
        size = 13.sp,
        weight = FontWeight.Medium,
        color = LocalIos.current.secondary,
        modifier = Modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp),
    )
}

@Composable
private fun OptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
) {
    val c = LocalIos.current
    GroupedRow(
        first = first,
        last = last,
        modifier = Modifier.heightIn(min = 56.dp),
        onClick = if (enabled) onClick else null,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            T(title, size = 16.sp, color = if (enabled) c.label else c.secondary)
            T(subtitle, size = 12.sp, color = c.secondary)
        }
        if (selected) {
            Icon(Ic.Check, c.tint, 18.dp)
        }
    }
}
