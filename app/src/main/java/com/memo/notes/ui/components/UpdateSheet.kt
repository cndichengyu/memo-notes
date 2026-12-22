package com.memo.notes.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.memo.notes.ui.theme.LocalIos
import com.memo.notes.update.AppUpdateManager
import com.memo.notes.update.InstallLaunchResult
import com.memo.notes.update.ReleaseInfo
import com.memo.notes.update.UpdateState
import java.io.File
import kotlin.math.roundToInt

private val UPDATE_GREEN = Color(0xFF34C759)

/** 应用内检查更新、查看更新日志、下载 APK 与安装引导面板 */
@Composable
fun UpdateSheet(
    autoCheckOnOpen: Boolean = true,
    onDismiss: () -> Unit,
) {
    val c = LocalIos.current
    val context = LocalContext.current
    val currentVer = remember(context) { AppUpdateManager.currentVersionName(context) }
    val state = AppUpdateManager.state

    var showInstallPermissionAlert by remember { mutableStateOf(false) }
    var installError by remember { mutableStateOf<String?>(null) }
    var autoTriggeredFile by remember { mutableStateOf<String?>(null) }
    var sawDownloading by remember { mutableStateOf(state is UpdateState.Downloading) }

    fun launchInstall(apkFile: File) {
        installError = null
        when (AppUpdateManager.installApk(context, apkFile)) {
            InstallLaunchResult.LAUNCHED -> Unit
            InstallLaunchResult.NEEDS_PERMISSION -> showInstallPermissionAlert = true
            InstallLaunchResult.FAILED -> installError = "无法拉起系统安装器，请点击「浏览器打开」手动安装"
        }
    }

    LaunchedEffect(Unit) {
        if (autoCheckOnOpen && (state is UpdateState.Idle || state is UpdateState.UpToDate || state is UpdateState.Error)) {
            AppUpdateManager.checkForUpdate(context, manual = true)
        }
    }

    LaunchedEffect(state) {
        if (state is UpdateState.Downloading) {
            sawDownloading = true
        } else if (state is UpdateState.ReadyToInstall && sawDownloading) {
            val path = state.apkFile.absolutePath
            if (autoTriggeredFile != path) {
                autoTriggeredFile = path
                launchInstall(state.apkFile)
            }
        }
    }

    val release: ReleaseInfo? = when (state) {
        is UpdateState.Available -> state.release
        is UpdateState.Downloading -> state.release
        is UpdateState.ReadyToInstall -> state.release
        is UpdateState.Error -> state.release
        else -> null
    }

    IosSheet(onDismiss = onDismiss) {
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
            T("应用更新", size = 17.sp, weight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
            GlassCircle(Ic.Xmark, size = 38.dp, iconSize = 17.dp, modifier = Modifier.align(Alignment.CenterEnd), onClick = onDismiss)
        }

        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 500.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 顶部版本状态卡片
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(c.card)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val badgeBg = when (state) {
                        is UpdateState.UpToDate, is UpdateState.ReadyToInstall -> UPDATE_GREEN.copy(alpha = 0.14f)
                        is UpdateState.Error -> c.destructive.copy(alpha = 0.14f)
                        else -> c.tint.copy(alpha = 0.14f)
                    }
                    val badgeTint = when (state) {
                        is UpdateState.UpToDate, is UpdateState.ReadyToInstall -> UPDATE_GREEN
                        is UpdateState.Error -> c.destructive
                        else -> c.tint
                    }
                    val badgeIcon = when (state) {
                        is UpdateState.UpToDate, is UpdateState.ReadyToInstall -> Ic.Check
                        is UpdateState.Downloading -> Ic.Download
                        is UpdateState.Error -> Ic.Xmark
                        else -> Ic.ArrowUpCircle
                    }
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(badgeBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(badgeIcon, badgeTint, 22.dp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        val headline = when (state) {
                            UpdateState.Idle -> "备忘录 v$currentVer"
                            UpdateState.Checking -> "正在检查新版本…"
                            is UpdateState.UpToDate -> "当前已是最新版本"
                            is UpdateState.Available -> "发现新版本 ${state.release.tag}"
                            is UpdateState.Downloading -> "正在下载 ${state.release.tag}"
                            is UpdateState.ReadyToInstall -> "${state.release.tag} 安装包已就绪"
                            is UpdateState.Error -> if (state.release != null) "下载未完成" else "检查更新失败"
                        }
                        val sub = when (state) {
                            UpdateState.Idle -> "支持国内高速节点测速与多线程加速下载"
                            UpdateState.Checking -> "正在多源检测最新版本信息…"
                            is UpdateState.UpToDate -> "已安装版本 v${state.currentVersion}"
                            is UpdateState.Available -> buildReleaseMeta(currentVer, state.release)
                            is UpdateState.Downloading -> buildReleaseMeta(currentVer, state.release)
                            is UpdateState.ReadyToInstall -> buildReleaseMeta(currentVer, state.release)
                            is UpdateState.Error -> state.message
                        }
                        T(
                            headline,
                            size = 16.sp,
                            weight = FontWeight.SemiBold,
                            color = if (state is UpdateState.Error) c.destructive else c.label,
                        )
                        Spacer(Modifier.height(2.dp))
                        T(sub, size = 12.5.sp, color = c.secondary)
                    }
                }

                if (state is UpdateState.Checking) {
                    Spacer(Modifier.height(12.dp))
                    IosProgressBar(progress = null, height = 5.dp)
                }

                if (state is UpdateState.Downloading) {
                    Spacer(Modifier.height(12.dp))
                    if (state.routeLabel.isNotBlank()) {
                        val routeDesc = if (state.downloadedBytes > 0L && state.threads > 1) {
                            "${state.routeLabel} · ${state.threads} 线程高速加速"
                        } else {
                            state.routeLabel
                        }
                        T(routeDesc, size = 11.5.sp, weight = FontWeight.Medium, color = c.tint)
                        Spacer(Modifier.height(4.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val sizeText = when {
                            state.downloadedBytes <= 0L -> "正在连接最快加速节点…"
                            state.totalBytes > 0L -> "${AppUpdateManager.formatBytes(state.downloadedBytes)} / ${AppUpdateManager.formatBytes(state.totalBytes)}"
                            else -> "已下载 ${AppUpdateManager.formatBytes(state.downloadedBytes)}"
                        }
                        T(sizeText, size = 12.sp, color = c.secondary, modifier = Modifier.weight(1f))
                        if (state.downloadedBytes > 0L && state.speedBytesPerSec > 0L) {
                            T("${AppUpdateManager.formatBytes(state.speedBytesPerSec)}/s", size = 12.sp, color = c.secondary)
                            Spacer(Modifier.width(8.dp))
                        }
                        state.progress?.let { p ->
                            T("${(p * 100).roundToInt()}%", size = 12.5.sp, weight = FontWeight.SemiBold, color = c.tint)
                        }
                    }
                    Spacer(Modifier.height(7.dp))
                    IosProgressBar(progress = state.progress, height = 6.dp)
                }
            }

            // 更新日志卡片
            if (release != null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(c.card)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    T(
                        release.title.ifBlank { "更新内容" },
                        size = 14.sp,
                        weight = FontWeight.SemiBold,
                        color = c.label,
                    )
                    T(
                        release.notes,
                        size = 13.5.sp,
                        color = c.secondary,
                    )
                }
            }

            if (state is UpdateState.ReadyToInstall) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(UPDATE_GREEN.copy(alpha = 0.13f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Ic.Check, UPDATE_GREEN, 16.dp)
                    Spacer(Modifier.width(8.dp))
                    T(
                        if (!state.release.apkSha256.isNullOrBlank()) "安装包已下载并通过 SHA-256 完整性校验"
                        else "安装包已下载完成，点击下方按钮立即安装",
                        size = 13.sp,
                        color = UPDATE_GREEN,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            installError?.let { msg ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.destructive.copy(alpha = 0.13f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Ic.Xmark, c.destructive, 16.dp)
                    Spacer(Modifier.width(8.dp))
                    T(msg, size = 13.sp, color = c.destructive, modifier = Modifier.weight(1f))
                }
            }

            if (state is UpdateState.Available) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .pressScale(scale = 0.98f) {
                            AppUpdateManager.ignoreVersion(context, state.release.version)
                            onDismiss()
                        }
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    T("暂不提示此版本", size = 13.5.sp, color = c.secondary)
                }
            }
        }

        // 固定底部操作栏
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (state) {
                UpdateState.Checking -> {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(c.card)
                            .border(0.6.dp, c.separator, CircleShape)
                            .pressScale(scale = 0.97f, onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        T("后台检查", size = 16.sp, weight = FontWeight.Medium)
                    }
                }

                UpdateState.Idle, is UpdateState.UpToDate -> {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(c.card)
                            .border(0.6.dp, c.separator, CircleShape)
                            .pressScale(scale = 0.97f) { AppUpdateManager.openInBrowser(context) },
                        contentAlignment = Alignment.Center,
                    ) {
                        T("历史版本", size = 15.5.sp, weight = FontWeight.Medium)
                    }
                    Box(
                        Modifier
                            .weight(1.25f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(c.tint)
                            .pressScale(scale = 0.97f) { AppUpdateManager.checkForUpdate(context, manual = true) },
                        contentAlignment = Alignment.Center,
                    ) {
                        T("重新检查", size = 16.sp, weight = FontWeight.SemiBold, color = c.onTint)
                    }
                }

                is UpdateState.Available -> {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(c.card)
                            .border(0.6.dp, c.separator, CircleShape)
                            .pressScale(scale = 0.97f) { AppUpdateManager.openInBrowser(context, state.release.htmlUrl) },
                        contentAlignment = Alignment.Center,
                    ) {
                        T("浏览器打开", size = 15.5.sp, weight = FontWeight.Medium)
                    }
                    Box(
                        Modifier
                            .weight(1.35f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(c.tint)
                            .pressScale(scale = 0.97f) { AppUpdateManager.startDownload(context, state.release) },
                        contentAlignment = Alignment.Center,
                    ) {
                        T("高速下载更新", size = 16.sp, weight = FontWeight.SemiBold, color = c.onTint)
                    }
                }

                is UpdateState.Downloading -> {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(c.card)
                            .border(0.6.dp, c.separator, CircleShape)
                            .pressScale(scale = 0.97f) { AppUpdateManager.cancelDownload() },
                        contentAlignment = Alignment.Center,
                    ) {
                        T("取消下载", size = 15.5.sp, weight = FontWeight.Medium, color = c.destructive)
                    }
                    Box(
                        Modifier
                            .weight(1.35f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(c.fill),
                        contentAlignment = Alignment.Center,
                    ) {
                        val btnLabel = when {
                            state.downloadedBytes <= 0L -> "优选节点中…"
                            state.progress != null -> "高速下载 ${(state.progress * 100).roundToInt()}%"
                            else -> "高速下载中…"
                        }
                        T(btnLabel, size = 16.sp, weight = FontWeight.SemiBold, color = c.secondary)
                    }
                }

                is UpdateState.ReadyToInstall -> {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(c.card)
                            .border(0.6.dp, c.separator, CircleShape)
                            .pressScale(scale = 0.97f) { AppUpdateManager.openInBrowser(context, state.release.htmlUrl) },
                        contentAlignment = Alignment.Center,
                    ) {
                        T("浏览器打开", size = 15.5.sp, weight = FontWeight.Medium)
                    }
                    Box(
                        Modifier
                            .weight(1.35f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(c.tint)
                            .pressScale(scale = 0.97f) { launchInstall(state.apkFile) },
                        contentAlignment = Alignment.Center,
                    ) {
                        T("立即安装", size = 16.sp, weight = FontWeight.SemiBold, color = c.onTint)
                    }
                }

                is UpdateState.Error -> {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(c.card)
                            .border(0.6.dp, c.separator, CircleShape)
                            .pressScale(scale = 0.97f) {
                                AppUpdateManager.openInBrowser(context, state.release?.htmlUrl.orEmpty())
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        T("浏览器查看", size = 15.5.sp, weight = FontWeight.Medium)
                    }
                    Box(
                        Modifier
                            .weight(1.35f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(c.tint)
                            .pressScale(scale = 0.97f) {
                                if (state.release != null) {
                                    AppUpdateManager.startDownload(context, state.release)
                                } else {
                                    AppUpdateManager.checkForUpdate(context, manual = true)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        T("重试", size = 16.sp, weight = FontWeight.SemiBold, color = c.onTint)
                    }
                }
            }
        }
    }

    if (showInstallPermissionAlert) {
        IosAlert(
            title = "需要允许安装未知应用",
            message = "系统要求授权「备忘录」安装应用安装包。点击「前往开启」打开开关后返回，即可自动继续安装。",
            onDismiss = { showInstallPermissionAlert = false },
            buttons = listOf(
                AlertButton("取消", AlertButton.Kind.Cancel) { showInstallPermissionAlert = false },
                AlertButton("前往开启", AlertButton.Kind.Primary) {
                    showInstallPermissionAlert = false
                    AppUpdateManager.openInstallPermissionSettings(context)
                },
            ),
        )
    }
}

private fun buildReleaseMeta(currentVer: String, release: ReleaseInfo): String {
    val parts = ArrayList<String>(3)
    parts += "当前 v$currentVer"
    if (release.apkSize > 0L) parts += AppUpdateManager.formatBytes(release.apkSize)
    if (release.publishedDate.isNotBlank()) parts += release.publishedDate
    return parts.joinToString(" · ")
}
