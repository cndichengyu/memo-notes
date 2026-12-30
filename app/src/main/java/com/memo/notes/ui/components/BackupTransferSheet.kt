package com.memo.notes.ui.components

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import com.memo.notes.NotesApp
import com.memo.notes.backup.BackupInterval
import com.memo.notes.backup.BackupManager
import com.memo.notes.backup.CloudBackupEntry
import com.memo.notes.backup.DataTransfer
import com.memo.notes.backup.LocalBackupEntry
import com.memo.notes.sync.WebDavException
import com.memo.notes.sync.WebDavSyncManager
import com.memo.notes.ui.Haptics
import com.memo.notes.ui.theme.LocalIos
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val OK_GREEN = Color(0xFF34C759)

private sealed interface BackupConfirm {
    data class RestoreLocal(val entry: LocalBackupEntry) : BackupConfirm
    data class RestoreCloudSnap(val entry: CloudBackupEntry) : BackupConfirm
    data object RestoreWebDavLive : BackupConfirm
}

/** 备份、还原与全格式导入导出面板（MD / TXT / JSON、本地定期自动备份、WebDAV 还原与云端快照） */
@Composable
fun BackupTransferSheet(
    onDismiss: () -> Unit,
    onOpenWebDav: (() -> Unit)? = null,
) {
    val c = LocalIos.current
    val context = LocalContext.current
    val app = NotesApp.instance
    val scope = rememberCoroutineScope()

    val cfg = BackupManager.config
    val davCfg = WebDavSyncManager.config
    val localBusy = BackupManager.localBusy
    val cloudBusy = BackupManager.cloudBusy
    val davBusy = WebDavSyncManager.isSyncing

    var transferBusy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var localList by remember { mutableStateOf<List<LocalBackupEntry>>(emptyList()) }
    var cloudList by remember { mutableStateOf<List<CloudBackupEntry>?>(null) }
    var loadingCloudList by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<BackupConfirm?>(null) }

    fun refreshLocalList() {
        scope.launch {
            localList = BackupManager.listLocalBackups(context)
        }
    }

    fun refreshCloudList() {
        if (!davCfg.isConfigured || loadingCloudList) return
        loadingCloudList = true
        scope.launch {
            val res = BackupManager.listCloudBackups()
            loadingCloudList = false
            res.fold(
                onSuccess = { cloudList = it },
                onFailure = { e ->
                    feedback = false to ((e as? WebDavException)?.userMessage ?: (e.message ?: "读取云端快照失败"))
                },
            )
        }
    }

    LaunchedEffect(cfg.localTreeUri, BackupManager.lastLocalAt) {
        refreshLocalList()
    }

    // SAF 导出启动器
    val exportJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        transferBusy = true
        feedback = null
        scope.launch {
            val res = runCatching { DataTransfer.exportJsonToUri(app, uri, includeLocked = cfg.includeLocked) }
            transferBusy = false
            res.fold(
                onSuccess = {
                    Haptics.tick(context)
                    feedback = true to it.summary
                },
                onFailure = { feedback = false to "导出失败：${it.message ?: "未知错误"}" },
            )
        }
    }

    val exportMdLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        transferBusy = true
        feedback = null
        scope.launch {
            val res = runCatching { DataTransfer.exportMarkdownZipToUri(app, uri, includeLocked = cfg.includeLocked) }
            transferBusy = false
            res.fold(
                onSuccess = {
                    Haptics.tick(context)
                    feedback = true to it.summary
                },
                onFailure = { feedback = false to "导出失败：${it.message ?: "未知错误"}" },
            )
        }
    }

    val exportTxtLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        transferBusy = true
        feedback = null
        scope.launch {
            val res = runCatching { DataTransfer.exportTxtZipToUri(app, uri, includeLocked = cfg.includeLocked) }
            transferBusy = false
            res.fold(
                onSuccess = {
                    Haptics.tick(context)
                    feedback = true to it.summary
                },
                onFailure = { feedback = false to "导出失败：${it.message ?: "未知错误"}" },
            )
        }
    }

    // SAF 多选导入（支持 .md / .txt / .json / .zip）
    val importFilesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        transferBusy = true
        feedback = null
        scope.launch {
            val res = runCatching { DataTransfer.importFromUris(app, uris, replaceOnBackup = false) }
            transferBusy = false
            res.fold(
                onSuccess = {
                    if (it.notes > 0) Haptics.tick(context)
                    feedback = (it.notes > 0) to it.summary
                },
                onFailure = { feedback = false to "导入失败：${it.message ?: "文件无法解析"}" },
            )
        }
    }

    // SAF 自定义本地备份目录
    val pickBackupDirLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        BackupManager.setLocalBackupFolder(context, treeUri)
        Haptics.tick(context)
        feedback = true to "已设置本地备份目录并开启定期备份"
        refreshLocalList()
    }

    val anyBusy = transferBusy || localBusy || cloudBusy || davBusy

    IosSheet(onDismiss = onDismiss) {
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
            T("备份与导入导出", size = 17.sp, weight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
            GlassCircle(Ic.Xmark, size = 38.dp, iconSize = 17.dp, modifier = Modifier.align(Alignment.CenterEnd), onClick = onDismiss)
        }

        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 实时自动保存状态说明卡
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(c.card)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(OK_GREEN))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    T("实时自动保存已开启", size = 14.5.sp, weight = FontWeight.SemiBold)
                    T("编辑停顿 0.6 秒、连续输入每 10 秒及切换后台自动落盘，不丢草稿。", size = 12.sp, color = c.secondary)
                }
            }

            // 操作反馈横幅
            feedback?.let { (ok, msg) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background((if (ok) OK_GREEN else c.destructive).copy(alpha = 0.13f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (ok) Ic.Check else Ic.Xmark, if (ok) OK_GREEN else c.destructive, 16.dp)
                    Spacer(Modifier.width(8.dp))
                    T(msg, size = 13.sp, color = if (ok) OK_GREEN else c.destructive, modifier = Modifier.weight(1f))
                }
            }

            if (anyBusy) {
                IosProgressBar(progress = null, height = 4.dp)
            }

            // 1. 数据导入与导出（MD / TXT / JSON）
            BackupSectionLabel("数据导入与导出（MD / TXT / JSON）")
            Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                Column {
                    GroupedRow(
                        first = true, last = false,
                        modifier = Modifier.heightIn(min = 58.dp),
                        onClick = if (anyBusy) null else ({
                            runCatching {
                                importFilesLauncher.launch(arrayOf("text/*", "application/json", "application/zip", "*/*"))
                            }.onFailure {
                                Toast.makeText(context, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
                            }
                        }),
                    ) {
                        Icon(Ic.ImportFile, c.tint, 22.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            T("导入 MD / TXT / JSON / ZIP", size = 15.5.sp, weight = FontWeight.Medium)
                            T("支持多选文件与第三方便签导出的 JSON / Markdown 批量迁移", size = 12.sp, color = c.secondary)
                        }
                        Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                    }
                    GroupedRow(
                        first = false, last = false,
                        modifier = Modifier.heightIn(min = 56.dp),
                        onClick = if (anyBusy) null else ({
                            runCatching {
                                exportJsonLauncher.launch(DataTransfer.suggestedFileName("MemoNotes_完整备份", "json"))
                            }
                        }),
                    ) {
                        Icon(Ic.Download, c.tint, 21.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            T("导出完整 JSON 备份（.json）", size = 15.5.sp)
                            T("无损保留文件夹、富文本样式、图片与时间戳，方便跨机迁移", size = 12.sp, color = c.secondary)
                        }
                        Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                    }
                    GroupedRow(
                        first = false, last = false,
                        modifier = Modifier.heightIn(min = 56.dp),
                        onClick = if (anyBusy) null else ({
                            runCatching {
                                exportMdLauncher.launch(DataTransfer.suggestedFileName("MemoNotes_Markdown", "zip"))
                            }
                        }),
                    ) {
                        Icon(Ic.Share, c.tint, 20.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            T("导出全部 Markdown（.zip）", size = 15.5.sp)
                            T("按文件夹分目录打包 .md 与 assets/ 图片，兼容 Obsidian 等", size = 12.sp, color = c.secondary)
                        }
                        Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                    }
                    GroupedRow(
                        first = false, last = true,
                        modifier = Modifier.heightIn(min = 56.dp),
                        onClick = if (anyBusy) null else ({
                            runCatching {
                                exportTxtLauncher.launch(DataTransfer.suggestedFileName("MemoNotes_TXT", "zip"))
                            }
                        }),
                    ) {
                        Icon(Ic.ListIcon, c.tint, 20.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            T("导出全部纯文本 TXT（.zip）", size = 15.5.sp)
                            T("纯净通用 .txt 文本，任意设备与软件均可直接阅读", size = 12.sp, color = c.secondary)
                        }
                        Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                    }
                }
            }

            // 2. 本地定期自动备份更新（防云端丢失）
            BackupSectionLabel("本地定期自动备份（防云端意外丢失）")
            Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                Column {
                    GroupedRow(
                        first = true, last = false,
                        modifier = Modifier.heightIn(min = 58.dp),
                        onClick = { BackupManager.updateConfig(context) { it.copy(localAutoEnabled = !it.localAutoEnabled) } },
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            T("开启本地定期自动备份", size = 15.5.sp)
                            T(
                                if (BackupManager.lastLocalAt > 0L) {
                                    "上次备份：${formatBackupTime(BackupManager.lastLocalAt)} · ${BackupManager.lastLocalSummary}"
                                } else {
                                    "定时自动生成滚动快照并更新最新副本，离线可随时恢复"
                                },
                                size = 12.sp,
                                color = c.secondary,
                                maxLines = 2,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        IosSwitch(
                            checked = cfg.localAutoEnabled,
                            onCheckedChange = { on -> BackupManager.updateConfig(context) { it.copy(localAutoEnabled = on) } },
                        )
                    }
                    // 备份频率 + 保留份数选择器
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(c.card)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        T("本地备份周期", size = 12.sp, color = c.secondary)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BackupInterval.entries.forEach { iv ->
                                ChoiceChip(
                                    label = iv.label,
                                    selected = cfg.localInterval == iv,
                                    onClick = { BackupManager.updateConfig(context) { it.copy(localInterval = iv) } },
                                )
                            }
                        }
                        T("自动保留最近份数", size = 12.sp, color = c.secondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(3, 5, 10).forEach { cnt ->
                                ChoiceChip(
                                    label = "最近 $cnt 份",
                                    selected = cfg.localKeepCount == cnt,
                                    onClick = { BackupManager.updateConfig(context) { it.copy(localKeepCount = cnt) } },
                                )
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.separator))
                    GroupedRow(
                        first = false, last = false,
                        modifier = Modifier.heightIn(min = 56.dp),
                        onClick = if (anyBusy) null else ({
                            runCatching { pickBackupDirLauncher.launch(null) }
                                .onFailure { Toast.makeText(context, "无法打开目录选择器", Toast.LENGTH_SHORT).show() }
                        }),
                    ) {
                        Icon(Ic.Folder, c.tint, 21.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            T("本地备份目录", size = 15.5.sp)
                            T(
                                if (cfg.localTreeLabel.isNotBlank()) "自定义目录：${cfg.localTreeLabel}"
                                else "默认：Documents/MemoNotes/Backups 与应用本地快照（卸载不丢）",
                                size = 12.sp,
                                color = c.secondary,
                                maxLines = 2,
                            )
                        }
                        Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                    }
                    if (cfg.localTreeUri.isNotBlank()) {
                        GroupedRow(
                            first = false, last = false,
                            modifier = Modifier.heightIn(min = 48.dp),
                            onClick = {
                                BackupManager.clearLocalBackupFolder(context)
                                refreshLocalList()
                            },
                        ) {
                            T("恢复使用默认备份目录", size = 14.5.sp, color = c.secondary)
                        }
                    }
                    GroupedRow(
                        first = false, last = true,
                        modifier = Modifier.heightIn(min = 52.dp),
                        onClick = if (anyBusy) null else ({
                            feedback = null
                            scope.launch {
                                val res = BackupManager.runLocalBackupNow(app)
                                res.fold(
                                    onSuccess = {
                                        Haptics.tick(context)
                                        feedback = true to it.summary
                                        refreshLocalList()
                                    },
                                    onFailure = { feedback = false to "本地备份失败：${it.message ?: "未知错误"}" },
                                )
                            }
                        }),
                    ) {
                        Icon(Ic.Backup, if (anyBusy) c.secondary else c.tint, 20.dp)
                        Spacer(Modifier.width(12.dp))
                        T(
                            if (localBusy) "正在更新本地备份…" else "立即备份到本地",
                            size = 15.5.sp,
                            weight = FontWeight.Medium,
                            color = if (anyBusy) c.secondary else c.tint,
                        )
                    }
                }
            }

            // 本机历史快照列表（点击一键还原）
            if (localList.isNotEmpty()) {
                BackupSectionLabel("本地备份快照（点击还原 · 共 ${localList.size} 份）")
                Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                    Column {
                        localList.take(8).forEachIndexed { idx, item ->
                            GroupedRow(
                                first = idx == 0,
                                last = idx == minOf(localList.size, 8) - 1,
                                modifier = Modifier.heightIn(min = 54.dp),
                                onClick = if (anyBusy) null else ({ confirm = BackupConfirm.RestoreLocal(item) }),
                            ) {
                                Icon(Ic.Restore, c.tint, 19.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                    T(formatBackupTime(item.lastModified), size = 15.sp, weight = FontWeight.Medium)
                                    T(
                                        "${item.locationLabel} · ${BackupManager.formatBytes(item.sizeBytes)} · ${item.name}",
                                        size = 11.5.sp,
                                        color = c.secondary,
                                        maxLines = 1,
                                    )
                                }
                                T("还原", size = 14.sp, weight = FontWeight.SemiBold, color = c.tint)
                            }
                        }
                    }
                }
            }

            // 3. WebDAV 云端还原与定期自动备份快照
            BackupSectionLabel("WebDAV 云端还原与定期快照备份")
            Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                if (!davCfg.isConfigured) {
                    GroupedRow(
                        first = true, last = true,
                        modifier = Modifier.heightIn(min = 58.dp),
                        onClick = onOpenWebDav,
                    ) {
                        Icon(Ic.Cloud, c.tint, 22.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            T("尚未配置 WebDAV 网盘", size = 15.5.sp)
                            T("配置坚果云 / Nextcloud / Alist 后即可云端还原与定期自动备份", size = 12.sp, color = c.secondary)
                        }
                        if (onOpenWebDav != null) Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                    }
                } else {
                    Column {
                        GroupedRow(
                            first = true, last = false,
                            modifier = Modifier.heightIn(min = 58.dp),
                            onClick = { BackupManager.updateConfig(context) { it.copy(cloudAutoEnabled = !it.cloudAutoEnabled) } },
                        ) {
                            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                                T("开启云端定期自动备份快照", size = 15.5.sp)
                                T(
                                    if (BackupManager.lastCloudAt > 0L) {
                                        "上次快照：${formatBackupTime(BackupManager.lastCloudAt)} · ${BackupManager.lastCloudSummary}"
                                    } else {
                                        "定期在 WebDAV /${davCfg.remoteDir}/backups/ 独立留存历史快照，防误删同步"
                                    },
                                    size = 12.sp,
                                    color = c.secondary,
                                    maxLines = 2,
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            IosSwitch(
                                checked = cfg.cloudAutoEnabled,
                                onCheckedChange = { on -> BackupManager.updateConfig(context) { it.copy(cloudAutoEnabled = on) } },
                            )
                        }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(c.card)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            T("云端备份周期", size = 12.sp, color = c.secondary)
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                BackupInterval.entries.forEach { iv ->
                                    ChoiceChip(
                                        label = iv.label,
                                        selected = cfg.cloudInterval == iv,
                                        onClick = { BackupManager.updateConfig(context) { it.copy(cloudInterval = iv) } },
                                    )
                                }
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.separator))
                        GroupedRow(
                            first = false, last = false,
                            modifier = Modifier.heightIn(min = 52.dp),
                            onClick = if (anyBusy) null else ({
                                feedback = null
                                scope.launch {
                                    val res = BackupManager.runCloudBackupNow(app)
                                    res.fold(
                                        onSuccess = {
                                            Haptics.tick(context)
                                            feedback = true to it.summary
                                            refreshCloudList()
                                        },
                                        onFailure = { e ->
                                            feedback = false to ((e as? WebDavException)?.userMessage ?: (e.message ?: "云端备份失败"))
                                        },
                                    )
                                }
                            }),
                        ) {
                            Icon(Ic.Cloud, if (anyBusy) c.secondary else c.tint, 20.dp)
                            Spacer(Modifier.width(12.dp))
                            T(
                                if (cloudBusy) "正在上传云端快照…" else "立即创建云端备份快照",
                                size = 15.5.sp,
                                weight = FontWeight.Medium,
                                color = if (anyBusy) c.secondary else c.tint,
                            )
                        }
                        GroupedRow(
                            first = false, last = false,
                            modifier = Modifier.heightIn(min = 56.dp),
                            onClick = if (anyBusy) null else ({ confirm = BackupConfirm.RestoreWebDavLive }),
                        ) {
                            Icon(Ic.Restore, if (anyBusy) c.secondary else c.tint, 20.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                T("从 WebDAV 同步目录还原数据", size = 15.5.sp, color = if (anyBusy) c.secondary else c.label)
                                T("强制从云端 ${davCfg.mode.label} 目录拉回全部备忘录与图片", size = 12.sp, color = c.secondary)
                            }
                            Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                        }
                        GroupedRow(
                            first = false, last = true,
                            modifier = Modifier.heightIn(min = 52.dp),
                            onClick = if (anyBusy || loadingCloudList) null else ::refreshCloudList,
                        ) {
                            Icon(Ic.Backup, if (loadingCloudList) c.secondary else c.tint, 20.dp)
                            Spacer(Modifier.width(12.dp))
                            T(
                                when {
                                    loadingCloudList -> "正在读取云端历史快照…"
                                    cloudList != null -> "刷新云端历史快照（共 ${cloudList!!.size} 份）"
                                    else -> "查看并还原云端历史快照"
                                },
                                size = 15.5.sp,
                                color = if (loadingCloudList) c.secondary else c.tint,
                            )
                        }
                    }
                }
            }

            // 云端历史快照列表
            val snaps = cloudList
            if (snaps != null) {
                if (snaps.isEmpty()) {
                    T(
                        "云端 /${davCfg.remoteDir}/backups/ 暂无历史快照，可先点击上方「立即创建云端备份快照」。",
                        size = 12.5.sp,
                        color = c.secondary,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                } else {
                    BackupSectionLabel("云端历史快照（点击还原 · 共 ${snaps.size} 份）")
                    Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                        Column {
                            snaps.take(10).forEachIndexed { idx, item ->
                                GroupedRow(
                                    first = idx == 0,
                                    last = idx == minOf(snaps.size, 10) - 1,
                                    modifier = Modifier.heightIn(min = 54.dp),
                                    onClick = if (anyBusy) null else ({ confirm = BackupConfirm.RestoreCloudSnap(item) }),
                                ) {
                                    Icon(Ic.Cloud, c.tint, 19.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                        T(formatBackupTime(item.lastModified), size = 15.sp, weight = FontWeight.Medium)
                                        T(
                                            "${BackupManager.formatBytes(item.sizeBytes)} · ${item.name}",
                                            size = 11.5.sp,
                                            color = c.secondary,
                                            maxLines = 1,
                                        )
                                    }
                                    T("还原", size = 14.sp, weight = FontWeight.SemiBold, color = c.tint)
                                }
                            }
                        }
                    }
                }
            }

            // 备份安全选项
            BackupSectionLabel("备份隐私选项")
            Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                GroupedRow(
                    first = true, last = true,
                    modifier = Modifier.heightIn(min = 56.dp),
                    onClick = { BackupManager.updateConfig(context) { it.copy(includeLocked = !it.includeLocked) } },
                ) {
                    Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                        T("备份与导出时包含隐私笔记", size = 15.5.sp)
                        T("默认关闭以防敏感内容明文导出；开启后本地备份与导出将包含锁定笔记", size = 12.sp, color = c.secondary)
                    }
                    Spacer(Modifier.width(10.dp))
                    IosSwitch(
                        checked = cfg.includeLocked,
                        onCheckedChange = { on -> BackupManager.updateConfig(context) { it.copy(includeLocked = on) } },
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }

    when (val dlg = confirm) {
        null -> Unit
        is BackupConfirm.RestoreLocal -> IosAlert(
            title = "还原本地备份快照？",
            message = "文件：${dlg.entry.name}\n时间：${formatBackupTime(dlg.entry.lastModified)}\n\n「合并还原」会保留本机已有其他笔记；「覆盖还原」会清空现有普通笔记并完整恢复为此快照状态。",
            onDismiss = { confirm = null },
            buttons = listOf(
                AlertButton("合并还原（推荐）", AlertButton.Kind.Primary) {
                    confirm = null
                    transferBusy = true
                    feedback = null
                    scope.launch {
                        val res = BackupManager.restoreLocalBackup(app, dlg.entry, replaceAll = false)
                        transferBusy = false
                        res.fold(
                            onSuccess = { Haptics.tick(context); feedback = true to it.summary },
                            onFailure = { feedback = false to "还原失败：${it.message ?: "文件损坏"}" },
                        )
                    }
                },
                AlertButton("覆盖还原", AlertButton.Kind.Destructive) {
                    confirm = null
                    transferBusy = true
                    feedback = null
                    scope.launch {
                        val res = BackupManager.restoreLocalBackup(app, dlg.entry, replaceAll = true)
                        transferBusy = false
                        res.fold(
                            onSuccess = { Haptics.tick(context); feedback = true to it.summary },
                            onFailure = { feedback = false to "覆盖还原失败：${it.message ?: "文件损坏"}" },
                        )
                    }
                },
                AlertButton("取消", AlertButton.Kind.Cancel) { confirm = null },
            ),
        )

        is BackupConfirm.RestoreCloudSnap -> IosAlert(
            title = "还原云端历史快照？",
            message = "快照：${dlg.entry.name}\n时间：${formatBackupTime(dlg.entry.lastModified)}\n\n可选择安全合并到本机，或完整覆盖当前数据。",
            onDismiss = { confirm = null },
            buttons = listOf(
                AlertButton("合并还原（推荐）", AlertButton.Kind.Primary) {
                    confirm = null
                    transferBusy = true
                    feedback = null
                    scope.launch {
                        val res = BackupManager.restoreCloudSnapshot(app, dlg.entry, replaceAll = false)
                        transferBusy = false
                        res.fold(
                            onSuccess = { Haptics.tick(context); feedback = true to it.summary },
                            onFailure = { e -> feedback = false to ((e as? WebDavException)?.userMessage ?: (e.message ?: "还原失败")) },
                        )
                    }
                },
                AlertButton("覆盖还原", AlertButton.Kind.Destructive) {
                    confirm = null
                    transferBusy = true
                    feedback = null
                    scope.launch {
                        val res = BackupManager.restoreCloudSnapshot(app, dlg.entry, replaceAll = true)
                        transferBusy = false
                        res.fold(
                            onSuccess = { Haptics.tick(context); feedback = true to it.summary },
                            onFailure = { e -> feedback = false to ((e as? WebDavException)?.userMessage ?: (e.message ?: "覆盖还原失败")) },
                        )
                    }
                },
                AlertButton("取消", AlertButton.Kind.Cancel) { confirm = null },
            ),
        )

        BackupConfirm.RestoreWebDavLive -> IosAlert(
            title = "从 WebDAV 同步目录还原？",
            message = "将从 /${davCfg.remoteDir}/（${davCfg.mode.label}）拉取云端全部备忘录与图片附件。\n\n「合并还原」保留本机其他笔记；「云端覆盖本机」将清空本机普通笔记并以云端数据为准。",
            onDismiss = { confirm = null },
            buttons = listOf(
                AlertButton("合并还原（推荐）", AlertButton.Kind.Primary) {
                    confirm = null
                    feedback = null
                    scope.launch {
                        val res = WebDavSyncManager.restoreFromCloud(replaceLocal = false)
                        res.fold(
                            onSuccess = { Haptics.tick(context); feedback = true to it },
                            onFailure = { e -> feedback = false to ((e as? WebDavException)?.userMessage ?: (e.message ?: "还原失败")) },
                        )
                    }
                },
                AlertButton("云端覆盖本机", AlertButton.Kind.Destructive) {
                    confirm = null
                    feedback = null
                    scope.launch {
                        val res = WebDavSyncManager.restoreFromCloud(replaceLocal = true)
                        res.fold(
                            onSuccess = { Haptics.tick(context); feedback = true to it },
                            onFailure = { e -> feedback = false to ((e as? WebDavException)?.userMessage ?: (e.message ?: "还原失败")) },
                        )
                    }
                },
                AlertButton("取消", AlertButton.Kind.Cancel) { confirm = null },
            ),
        )
    }
}

@Composable
private fun BackupSectionLabel(text: String) {
    T(
        text,
        size = 13.sp,
        weight = FontWeight.Medium,
        color = LocalIos.current.secondary,
        modifier = Modifier.padding(start = 8.dp, top = 4.dp),
    )
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = LocalIos.current
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (selected) c.tint.copy(alpha = if (c.dark) 0.24f else 0.16f) else c.groupedBg)
            .border(
                width = if (selected) 1.dp else 0.5.dp,
                color = if (selected) c.tint else c.separator,
                shape = CircleShape,
            )
            .pressScale(scale = 0.96f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        T(
            label,
            size = 12.5.sp,
            weight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) c.tint else c.label,
        )
    }
}

private fun formatBackupTime(at: Long): String {
    if (at <= 0L) return "未知时间"
    return SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(at))
}
