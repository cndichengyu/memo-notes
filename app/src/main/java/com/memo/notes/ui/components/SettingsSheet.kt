package com.memo.notes.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.memo.notes.editor.AppFonts
import com.memo.notes.security.PrivacyLock
import com.memo.notes.ui.theme.LocalIos

private sealed interface SettingsSubDialog {
    data object SetupPrivacy : SettingsSubDialog
    data object SetNewPassword : SettingsSubDialog
    data object ChangePassword : SettingsSubDialog
    data class VerifyForBio(val target: Boolean) : SettingsSubDialog
    data object VerifyForSwitchToDevice : SettingsSubDialog
    data class Notice(val message: String) : SettingsSubDialog
}

/** 首页设置面板：文字字体 / 表情样式实时切换 + 隐私笔记解锁方式管理 */
@Composable
fun SettingsSheet(onDismiss: () -> Unit) {
    val c = LocalIos.current
    val context = LocalContext.current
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
                                T("支持手机开屏指纹/人脸或独立隐私密码", size = 12.sp, color = c.secondary)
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
                            last = !unlocked,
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
                                last = true,
                                modifier = Modifier.heightIn(min = 54.dp),
                                onClick = { PrivacyLock.lockAll() },
                            ) {
                                Icon(Ic.Lock, c.destructive, 22.dp)
                                Spacer(Modifier.width(12.dp))
                                T("立即锁定隐私笔记", size = 16.sp, color = c.destructive, modifier = Modifier.weight(1f))
                            }
                        }
                    } else {
                        val showBioRow = bioSupported
                        val showSwitchDevice = deviceLockSupported
                        val showLockNow = unlocked
                        GroupedRow(
                            first = true,
                            last = !showBioRow && !showSwitchDevice && !showLockNow,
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
                                last = !showSwitchDevice && !showLockNow,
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
                                last = !showLockNow,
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
                                last = true,
                                modifier = Modifier.heightIn(min = 54.dp),
                                onClick = { PrivacyLock.lockAll() },
                            ) {
                                Icon(Ic.Lock, c.destructive, 22.dp)
                                Spacer(Modifier.width(12.dp))
                                T("立即锁定隐私笔记", size = 16.sp, color = c.destructive, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }

    when (val s = sub) {
        null -> Unit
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
