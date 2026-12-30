package com.memo.notes.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.memo.notes.NotesApp
import com.memo.notes.backup.BackupManager
import com.memo.notes.sync.SyncState
import com.memo.notes.sync.WebDavConfig
import com.memo.notes.sync.WebDavException
import com.memo.notes.sync.WebDavPreset
import com.memo.notes.sync.WebDavSyncManager
import com.memo.notes.sync.WebDavSyncMode
import com.memo.notes.ui.theme.LocalIos
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val SYNC_GREEN = Color(0xFF34C759)

/** 格式化最近同步时间 */
fun formatSyncTime(at: Long): String {
    if (at <= 0L) return ""
    val diff = System.currentTimeMillis() - at
    return when {
        diff < 60_000L -> "刚刚"
        diff < 3600_000L -> "${diff / 60_000L} 分钟前"
        diff < 24L * 3600_000L -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(at))
        else -> SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(at))
    }
}

/** WebDAV 云同步配置与状态面板 */
@Composable
fun WebDavSheet(onDismiss: () -> Unit) {
    val c = LocalIos.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved = WebDavSyncManager.config
    val syncState = WebDavSyncManager.state

    var selectedPreset by remember {
        mutableStateOf(
            when {
                saved.serverUrl.contains("jianguoyun.com", ignoreCase = true) -> WebDavPreset.JIANGUOYUN
                saved.serverUrl.contains("remote.php/dav", ignoreCase = true) -> WebDavPreset.NEXTCLOUD
                saved.serverUrl.startsWith("http://", ignoreCase = true) -> WebDavPreset.ALIST
                saved.serverUrl.isNotBlank() -> WebDavPreset.CUSTOM
                else -> WebDavPreset.JIANGUOYUN
            }
        )
    }
    var serverUrl by remember { mutableStateOf(saved.serverUrl.ifBlank { selectedPreset.defaultUrl }) }
    var remoteDir by remember { mutableStateOf(saved.remoteDir.ifBlank { WebDavConfig.DEFAULT_REMOTE_DIR }) }
    var username by remember { mutableStateOf(saved.username) }
    var password by remember { mutableStateOf(saved.password) }
    var enabled by remember { mutableStateOf(if (saved.isConfigured) saved.enabled else true) }
    var autoSync by remember { mutableStateOf(saved.autoSync) }
    var syncLocked by remember { mutableStateOf(saved.syncLockedNotes) }
    var syncMode by remember { mutableStateOf(saved.mode) }
    var showPassword by remember { mutableStateOf(false) }

    var testing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }

    fun draftConfig(forceEnable: Boolean = enabled) = WebDavConfig(
        enabled = forceEnable,
        serverUrl = serverUrl.trim(),
        remoteDir = remoteDir.trim().ifBlank { WebDavConfig.DEFAULT_REMOTE_DIR },
        username = username.trim(),
        password = password,
        autoSync = autoSync,
        syncLockedNotes = syncLocked,
        mode = syncMode,
    )

    fun runTest() {
        if (testing || WebDavSyncManager.isSyncing) return
        testing = true
        feedback = null
        scope.launch {
            val res = WebDavSyncManager.testConnection(draftConfig(forceEnable = true))
            testing = false
            feedback = res.fold(
                onSuccess = { true to it },
                onFailure = { false to ((it as? WebDavException)?.userMessage ?: (it.message ?: "连接失败")) },
            )
        }
    }

    fun saveAndSync() {
        if (testing || WebDavSyncManager.isSyncing) return
        val cfg = draftConfig(forceEnable = enabled)
        if (cfg.serverUrl.isBlank() || cfg.username.isBlank() || cfg.password.isBlank()) {
            feedback = false to "请完整填写服务器地址、账号和密码"
            return
        }
        feedback = null
        WebDavSyncManager.saveConfig(context, cfg)
        if (!cfg.enabled) {
            feedback = true to "配置已保存（同步已暂停）"
            return
        }
        scope.launch {
            val res = WebDavSyncManager.syncNow(silent = false)
            feedback = res.fold(
                onSuccess = { true to it },
                onFailure = { false to ((it as? WebDavException)?.userMessage ?: (it.message ?: "同步失败")) },
            )
        }
    }

    IosSheet(onDismiss = onDismiss) {
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
            T("WebDAV 云同步", size = 17.sp, weight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
            GlassCircle(Ic.Xmark, size = 38.dp, iconSize = 17.dp, modifier = Modifier.align(Alignment.CenterEnd), onClick = onDismiss)
        }

        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 490.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 实时同步状态卡片
            if (saved.isConfigured || syncState !is SyncState.Idle) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(c.card)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val dotColor = when (syncState) {
                            is SyncState.Syncing -> c.tint
                            is SyncState.Success -> SYNC_GREEN
                            is SyncState.Error -> c.destructive
                            SyncState.Idle -> c.tertiary
                        }
                        Box(Modifier.size(9.dp).clip(CircleShape).background(dotColor))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            val title = when (syncState) {
                                is SyncState.Syncing -> syncState.stage
                                is SyncState.Success -> syncState.summary
                                is SyncState.Error -> "同步失败"
                                SyncState.Idle -> if (saved.enabled) "已就绪" else "同步已暂停"
                            }
                            val sub = when (syncState) {
                                is SyncState.Syncing -> if (syncState.total > 0) {
                                    "已完成 ${syncState.completed} / ${syncState.total} 项"
                                } else {
                                    "正在通过 WebDAV 增量合并…"
                                }
                                is SyncState.Success -> "${saved.mode.label} · 上次同步：${formatSyncTime(syncState.at)}"
                                is SyncState.Error -> syncState.message
                                SyncState.Idle -> if (WebDavSyncManager.lastSyncedAt > 0L) "${saved.mode.label} · 上次同步：${formatSyncTime(WebDavSyncManager.lastSyncedAt)}" else "点击下方「保存并同步」开始首次同步"
                            }
                            T(title, size = 15.sp, weight = FontWeight.SemiBold, color = if (syncState is SyncState.Error) c.destructive else c.label)
                            Spacer(Modifier.height(2.dp))
                            T(sub, size = 12.sp, color = c.secondary)
                        }
                        if (syncState is SyncState.Syncing && syncState.progress != null) {
                            Spacer(Modifier.width(8.dp))
                            T(
                                "${(syncState.progress * 100).roundToInt()}%",
                                size = 13.sp,
                                weight = FontWeight.SemiBold,
                                color = c.tint,
                            )
                        }
                    }
                    if (syncState is SyncState.Syncing) {
                        Spacer(Modifier.height(10.dp))
                        IosProgressBar(progress = syncState.progress, height = 6.dp)
                    }
                }
            }

            // 同步格式切换（原生无损 vs 开放 Markdown 跨端互通）
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                T("同步格式", size = 13.sp, weight = FontWeight.Medium, color = c.secondary, modifier = Modifier.padding(start = 6.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WebDavSyncMode.entries.forEach { mode ->
                        val active = syncMode == mode
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (active) c.tint.copy(alpha = if (c.dark) 0.22f else 0.13f) else c.card)
                                .border(
                                    width = if (active) 1.2.dp else 0.5.dp,
                                    color = if (active) c.tint else c.separator,
                                    shape = RoundedCornerShape(16.dp),
                                )
                                .pressScale(scale = 0.97f) {
                                    syncMode = mode
                                    feedback = null
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                T(
                                    mode.label,
                                    size = 14.sp,
                                    weight = FontWeight.SemiBold,
                                    color = if (active) c.tint else c.label,
                                    modifier = Modifier.weight(1f),
                                )
                                if (active) {
                                    Icon(Ic.Check, c.tint, 14.dp)
                                }
                            }
                            Spacer(Modifier.height(3.dp))
                            T(
                                if (mode == WebDavSyncMode.NATIVE) "保留完整富文本与手绘" else "兼容 iPhone / Mac 跨端",
                                size = 11.5.sp,
                                color = c.secondary,
                                maxLines = 1,
                            )
                        }
                    }
                }
                val dirPreview = remoteDir.trim().trim('/').ifBlank { WebDavConfig.DEFAULT_REMOTE_DIR }
                T(
                    if (syncMode == WebDavSyncMode.MARKDOWN) {
                        "${syncMode.desc} 云端目录：/$dirPreview/文件夹/笔记.md 与 /$dirPreview/assets/。"
                    } else {
                        syncMode.desc
                    },
                    size = 12.sp,
                    color = c.secondary,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }

            // 常用服务商预设
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                T("快捷预设", size = 13.sp, weight = FontWeight.Medium, color = c.secondary, modifier = Modifier.padding(start = 6.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WebDavPreset.entries.forEach { preset ->
                        val active = selectedPreset == preset
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(if (active) c.tint.copy(alpha = if (c.dark) 0.24f else 0.16f) else c.card)
                                .border(
                                    width = if (active) 1.dp else 0.5.dp,
                                    color = if (active) c.tint else c.separator,
                                    shape = CircleShape,
                                )
                                .pressScale(scale = 0.96f) {
                                    selectedPreset = preset
                                    serverUrl = preset.defaultUrl
                                    feedback = null
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            T(
                                preset.label,
                                size = 13.sp,
                                weight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) c.tint else c.label,
                            )
                        }
                    }
                }
                T(selectedPreset.hint, size = 12.sp, color = c.secondary, modifier = Modifier.padding(horizontal = 6.dp))
            }

            // 服务器与账号表单
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                WebDavTextField(
                    label = "服务器地址",
                    value = serverUrl,
                    onValueChange = { serverUrl = it; feedback = null },
                    placeholder = "https://dav.jianguoyun.com/dav/",
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                )
                if (serverUrl.trim().startsWith("http://", ignoreCase = true)) {
                    T(
                        "当前为 HTTP 明文地址，仅建议用于局域网 NAS；公网网盘请使用 HTTPS。",
                        size = 12.sp,
                        color = c.tint,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
                WebDavTextField(
                    label = "同步目录",
                    value = remoteDir,
                    onValueChange = { remoteDir = it; feedback = null },
                    placeholder = WebDavConfig.DEFAULT_REMOTE_DIR,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                )
                WebDavTextField(
                    label = "账号",
                    value = username,
                    onValueChange = { username = it; feedback = null },
                    placeholder = "邮箱或 WebDAV 用户名",
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                )
                WebDavPasswordField(
                    label = "密码 / 应用密码",
                    value = password,
                    visible = showPassword,
                    onToggleVisible = { showPassword = !showPassword },
                    onValueChange = { password = it; feedback = null },
                    placeholder = "坚果云请填写第三方应用密码",
                    onDone = ::saveAndSync,
                )
            }

            // 同步选项开关
            Box(Modifier.clip(RoundedCornerShape(20.dp))) {
                Column {
                    GroupedRow(
                        first = true, last = false,
                        modifier = Modifier.heightIn(min = 54.dp),
                        onClick = { enabled = !enabled },
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            T("开启 WebDAV 同步", size = 15.sp)
                            T("关闭后暂停联网，仅保留本机数据", size = 12.sp, color = c.secondary)
                        }
                        Spacer(Modifier.width(10.dp))
                        IosSwitch(checked = enabled, onCheckedChange = { enabled = it })
                    }
                    GroupedRow(
                        first = false, last = false,
                        modifier = Modifier.heightIn(min = 54.dp),
                        onClick = { autoSync = !autoSync },
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            T("自动同步", size = 15.sp)
                            T("启动应用或编辑保存后自动增量同步", size = 12.sp, color = c.secondary)
                        }
                        Spacer(Modifier.width(10.dp))
                        IosSwitch(checked = autoSync, onCheckedChange = { autoSync = it })
                    }
                    GroupedRow(
                        first = false, last = true,
                        modifier = Modifier.heightIn(min = 54.dp),
                        onClick = { syncLocked = !syncLocked },
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            T("同步隐私笔记", size = 15.sp)
                            T(
                                if (syncMode == WebDavSyncMode.MARKDOWN) "Markdown 模式以明文 .md 存储，建议保持关闭"
                                else "默认关闭；关闭时隐私笔记仅留在本机",
                                size = 12.sp,
                                color = c.secondary,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        IosSwitch(checked = syncLocked, onCheckedChange = { syncLocked = it })
                    }
                }
            }

            // 操作反馈提示
            feedback?.let { (ok, msg) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background((if (ok) SYNC_GREEN else c.destructive).copy(alpha = 0.13f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (ok) Ic.Check else Ic.Xmark, if (ok) SYNC_GREEN else c.destructive, 16.dp)
                    Spacer(Modifier.width(8.dp))
                    T(msg, size = 13.sp, color = if (ok) SYNC_GREEN else c.destructive, modifier = Modifier.weight(1f))
                }
            }

            // 云端定期快照备份 + 一键从 WebDAV 还原数据
            if (saved.isConfigured) {
                val bkCfg = BackupManager.config
                val davBusy = testing || WebDavSyncManager.isSyncing || BackupManager.cloudBusy
                Box(Modifier.clip(RoundedCornerShape(20.dp))) {
                    Column {
                        GroupedRow(
                            first = true, last = false,
                            modifier = Modifier.heightIn(min = 56.dp),
                            onClick = { BackupManager.updateConfig(context) { it.copy(cloudAutoEnabled = !it.cloudAutoEnabled) } },
                        ) {
                            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                T("云端定期自动备份快照", size = 15.sp)
                                T(
                                    if (BackupManager.lastCloudAt > 0L) "已备份：${formatSyncTime(BackupManager.lastCloudAt)}（${bkCfg.cloudInterval.label}）"
                                    else "定期在 /${saved.remoteDir}/backups/ 留存独立快照，防误删丢失",
                                    size = 12.sp,
                                    color = c.secondary,
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            IosSwitch(
                                checked = bkCfg.cloudAutoEnabled,
                                onCheckedChange = { on -> BackupManager.updateConfig(context) { it.copy(cloudAutoEnabled = on) } },
                            )
                        }
                        GroupedRow(
                            first = false, last = false,
                            modifier = Modifier.heightIn(min = 52.dp),
                            onClick = if (davBusy) null else ({
                                feedback = null
                                scope.launch {
                                    val res = BackupManager.runCloudBackupNow(NotesApp.instance)
                                    feedback = res.fold(
                                        onSuccess = { true to it.summary },
                                        onFailure = { e -> false to ((e as? WebDavException)?.userMessage ?: (e.message ?: "云端备份失败")) },
                                    )
                                }
                            }),
                        ) {
                            Icon(Ic.Backup, if (davBusy) c.secondary else c.tint, 19.dp)
                            Spacer(Modifier.width(10.dp))
                            T(
                                if (BackupManager.cloudBusy) "正在上传云端快照…" else "立即创建云端备份快照",
                                size = 15.sp,
                                color = if (davBusy) c.secondary else c.tint,
                            )
                        }
                        GroupedRow(
                            first = false, last = true,
                            modifier = Modifier.heightIn(min = 54.dp),
                            onClick = if (davBusy) null else ({ confirmRestore = true }),
                        ) {
                            Icon(Ic.Restore, if (davBusy) c.secondary else c.tint, 19.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                T("从 WebDAV 还原数据", size = 15.sp, color = if (davBusy) c.secondary else c.label)
                                T("强制从云端拉回全部文件夹、备忘录与图片到本地", size = 12.sp, color = c.secondary)
                            }
                            Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                        }
                    }
                }
            }

            if (saved.isConfigured) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .pressScale(enabled = !(testing || WebDavSyncManager.isSyncing), scale = 0.98f) { confirmDisconnect = true }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    T("断开并清除同步配置", size = 14.sp, color = c.destructive)
                }
            }

            Spacer(Modifier.height(2.dp))
        }

        // 固定底部操作栏：测试连接 + 保存并立即同步（无论表单怎么滚动都始终可见可点）
        val busy = testing || WebDavSyncManager.isSyncing
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(c.card)
                    .border(0.6.dp, c.separator, CircleShape)
                    .pressScale(enabled = !busy, scale = 0.97f, onClick = ::runTest),
                contentAlignment = Alignment.Center,
            ) {
                T(
                    if (testing) "测试中…" else "测试连接",
                    size = 16.sp,
                    weight = FontWeight.Medium,
                    color = if (busy) c.secondary else c.label,
                )
            }
            Box(
                Modifier
                    .weight(1.35f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(if (busy) c.fill else c.tint)
                    .pressScale(enabled = !busy, scale = 0.97f, onClick = ::saveAndSync),
                contentAlignment = Alignment.Center,
            ) {
                T(
                    when {
                        syncState is SyncState.Syncing -> {
                            val pct = syncState.progress?.let { " ${(it * 100).roundToInt()}%" }.orEmpty()
                            "正在同步$pct"
                        }
                        enabled -> "保存并立即同步"
                        else -> "保存配置"
                    },
                    size = 16.sp,
                    weight = FontWeight.SemiBold,
                    color = if (busy) c.secondary else c.onTint,
                )
            }
        }
    }

    if (confirmRestore) {
        IosAlert(
            title = "从 WebDAV 还原数据？",
            message = "将从云端 /${saved.remoteDir}/（${saved.mode.label}）拉取全部备忘录与图片附件。\n\n「合并还原」保留本机其他笔记；「云端覆盖本机」将清空本机普通笔记并以云端数据为准。",
            onDismiss = { confirmRestore = false },
            buttons = listOf(
                AlertButton("合并还原（推荐）", AlertButton.Kind.Primary) {
                    confirmRestore = false
                    feedback = null
                    scope.launch {
                        val res = WebDavSyncManager.restoreFromCloud(replaceLocal = false)
                        feedback = res.fold(
                            onSuccess = { true to it },
                            onFailure = { e -> false to ((e as? WebDavException)?.userMessage ?: (e.message ?: "从云端还原失败")) },
                        )
                    }
                },
                AlertButton("云端覆盖本机", AlertButton.Kind.Destructive) {
                    confirmRestore = false
                    feedback = null
                    scope.launch {
                        val res = WebDavSyncManager.restoreFromCloud(replaceLocal = true)
                        feedback = res.fold(
                            onSuccess = { true to it },
                            onFailure = { e -> false to ((e as? WebDavException)?.userMessage ?: (e.message ?: "从云端还原失败")) },
                        )
                    }
                },
                AlertButton("取消", AlertButton.Kind.Cancel) { confirmRestore = false },
            ),
        )
    }

    if (confirmDisconnect) {
        IosAlert(
            title = "断开 WebDAV 同步？",
            message = "本机备忘录与云盘中已同步的文件均会保留，仅清除本机保存的服务器地址与密码。",
            onDismiss = { confirmDisconnect = false },
            buttons = listOf(
                AlertButton("取消", AlertButton.Kind.Cancel) { confirmDisconnect = false },
                AlertButton("断开", AlertButton.Kind.Destructive) {
                    confirmDisconnect = false
                    WebDavSyncManager.disconnect(context)
                    onDismiss()
                },
            ),
        )
    }
}

@Composable
private fun WebDavTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    keyboardType: KeyboardType,
    imeAction: ImeAction,
) {
    val c = LocalIos.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.card)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        T(label, size = 11.5.sp, color = c.secondary)
        Spacer(Modifier.height(3.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) T(placeholder, size = 15.sp, color = c.tertiary)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    fontSize = 15.sp,
                    color = c.label,
                    fontFamily = com.memo.notes.editor.AppComposeFonts.family(null),
                ),
                cursorBrush = SolidColor(c.tint),
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun WebDavPasswordField(
    label: String,
    value: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onDone: () -> Unit,
) {
    val c = LocalIos.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.card)
            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            T(label, size = 11.5.sp, color = c.secondary)
            Spacer(Modifier.height(3.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) T(placeholder, size = 15.sp, color = c.tertiary)
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = 15.sp,
                        color = c.label,
                        fontFamily = com.memo.notes.editor.AppComposeFonts.family(null),
                    ),
                    cursorBrush = SolidColor(c.tint),
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onDone() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .clickable(remember { MutableInteractionSource() }, null, onClick = onToggleVisible),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (visible) Ic.EyeOff else Ic.Eye, c.secondary, 18.dp)
        }
    }
}
