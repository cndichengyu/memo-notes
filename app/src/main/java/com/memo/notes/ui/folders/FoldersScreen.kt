package com.memo.notes.ui.folders

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.memo.notes.NotesApp
import com.memo.notes.data.Folder
import com.memo.notes.data.FolderRef
import com.memo.notes.data.NotesDb
import com.memo.notes.security.PrivacyLock
import com.memo.notes.sync.SyncState
import com.memo.notes.sync.WebDavSyncManager
import com.memo.notes.ui.LocalIsTop
import com.memo.notes.ui.Navigator
import com.memo.notes.ui.Route
import com.memo.notes.ui.components.AlertButton
import com.memo.notes.ui.components.AlertField
import com.memo.notes.ui.components.FloatingTopBar
import com.memo.notes.ui.components.BottomSearchBar
import com.memo.notes.ui.components.GlassCircle
import com.memo.notes.ui.components.GlassPill
import com.memo.notes.ui.components.GroupedRow
import com.memo.notes.ui.components.Ic
import com.memo.notes.ui.components.Icon
import com.memo.notes.ui.components.IosAlert
import com.memo.notes.ui.components.IosMenu
import com.memo.notes.ui.components.IosProgressBar
import com.memo.notes.ui.components.LargeTitle
import com.memo.notes.ui.components.MenuItem
import com.memo.notes.ui.components.PrivacySetupSheet
import com.memo.notes.ui.components.PrivacyUnlockFlow
import com.memo.notes.ui.components.ProvideLiquidGlassBackdrop
import com.memo.notes.ui.components.SectionHeader
import com.memo.notes.ui.components.SettingsSheet
import com.memo.notes.ui.components.T
import com.memo.notes.ui.components.UpdateSheet
import com.memo.notes.ui.components.WebDavSheet
import com.memo.notes.ui.components.groupShape
import com.memo.notes.ui.components.liquidGlassBackdrop
import com.memo.notes.ui.components.rememberLiquidGlassBackdrop
import com.memo.notes.ui.notes.SearchResults
import com.memo.notes.ui.theme.LocalIos
import com.memo.notes.update.AppUpdateManager
import com.memo.notes.update.UpdateState
import kotlinx.coroutines.launch

private sealed interface FolderDialog {
    data object New : FolderDialog
    data class Rename(val folder: Folder) : FolderDialog
    data class Delete(val folder: Folder) : FolderDialog
}

private enum class VaultAuth { SetPassword, Unlock }

private class FolderRowData(val key: String, val ref: FolderRef, val name: String, val count: Int, val folder: Folder?)

@Composable
fun FoldersScreen(
    nav: Navigator,
    embedded: Boolean = false,
    selectedRef: FolderRef? = null,
    showBottomBar: Boolean = true,
    onSelectFolder: ((FolderRef, String) -> Unit)? = null,
    onCompose: (() -> Unit)? = null,
    onOpenSearchNote: ((Long, Long, String?) -> Unit)? = null,
) {
    val c = LocalIos.current
    val repo = NotesApp.instance.repo
    val state by repo.folders.collectAsStateWithLifecycle(initialValue = null)
    var editing by rememberSaveable { mutableStateOf(false) }
    var collapsed by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<FolderDialog?>(null) }
    var menu by remember { mutableStateOf<Pair<Long, IntOffset>?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showWebDav by remember { mutableStateOf(false) }
    var showUpdate by remember { mutableStateOf(false) }
    var vaultAuth by remember { mutableStateOf<VaultAuth?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val isTop = LocalIsTop.current
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 40 } }

    BackHandler(enabled = isTop && (searching || editing)) {
        if (searching) {
            searching = false
            query = ""
        } else editing = false
    }

    LaunchedEffect(isTop) {
        if (!isTop) menu = null
    }

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val backdrop = rememberLiquidGlassBackdrop {
        (listState.firstVisibleItemIndex.toLong() shl 32) xor
            listState.firstVisibleItemScrollOffset.toLong() xor
            (if (searching) 1L else 0L) xor
            (query.length.toLong() shl 20)
    }

    val davActive = WebDavSyncManager.config.isActive
    val davState = WebDavSyncManager.state
    val davBusy = davState is SyncState.Syncing

    ProvideLiquidGlassBackdrop(backdrop) {
    Box(Modifier.fillMaxSize().background(c.groupedBg)) {
        Box(Modifier.fillMaxSize().liquidGlassBackdrop(backdrop, c.groupedBg)) {
        if (searching || query.isNotBlank()) {
            SearchResults(
                query = query,
                ref = FolderRef.All,
                nav = nav,
                padding = PaddingValues(top = statusTop + 8.dp, bottom = navBottom + 90.dp),
                onOpenNote = onOpenSearchNote,
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = statusTop + 62.dp, bottom = navBottom + (if (showBottomBar) 96.dp else 24.dp)),
            ) {
                item(key = "title") { LargeTitle("文件夹") }
                item(key = "sync_progress") {
                    var lastSyncing by remember { mutableStateOf<SyncState.Syncing?>(null) }
                    if (davState is SyncState.Syncing) lastSyncing = davState
                    AnimatedVisibility(
                        visible = davState is SyncState.Syncing,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        val syncing = (davState as? SyncState.Syncing) ?: lastSyncing
                        if (syncing != null) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(c.card)
                                    .clickable { showWebDav = true }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SpinningSyncIcon(spinning = true, tint = c.tint, size = 16.dp)
                                    Spacer(Modifier.width(8.dp))
                                    T(
                                        syncing.stage,
                                        size = 13.5.sp,
                                        weight = FontWeight.Medium,
                                        maxLines = 1,
                                        modifier = Modifier.weight(1f),
                                    )
                                    syncing.progress?.let { p ->
                                        Spacer(Modifier.width(8.dp))
                                        T(
                                            "${(p * 100).roundToInt()}%",
                                            size = 12.5.sp,
                                            weight = FontWeight.SemiBold,
                                            color = c.tint,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                IosProgressBar(progress = syncing.progress, height = 5.dp)
                            }
                        }
                    }
                }
                item(key = "update_banner") {
                    val bannerRel = AppUpdateManager.homeBannerRelease
                    val updState = AppUpdateManager.state
                    var lastBanner by remember { mutableStateOf(bannerRel) }
                    if (bannerRel != null) lastBanner = bannerRel
                    AnimatedVisibility(
                        visible = bannerRel != null,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        val rel = bannerRel ?: lastBanner
                        if (rel != null) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(c.card)
                                    .clickable { showUpdate = true }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Ic.ArrowUpCircle, c.tint, 18.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        val titleText = when (updState) {
                                            is UpdateState.Downloading -> "正在下载 ${rel.tag}"
                                            is UpdateState.ReadyToInstall -> "${rel.tag} 已就绪，点击安装"
                                            else -> "发现新版本 ${rel.tag}"
                                        }
                                        val subText = when (updState) {
                                            is UpdateState.Downloading -> updState.progress?.let { "已下载 ${(it * 100).roundToInt()}%" } ?: "正在下载安装包…"
                                            is UpdateState.ReadyToInstall -> "点击立即安装更新"
                                            else -> "点击查看更新日志并下载安装"
                                        }
                                        T(titleText, size = 14.sp, weight = FontWeight.SemiBold, maxLines = 1)
                                        T(subText, size = 12.sp, color = c.secondary, maxLines = 1)
                                    }
                                    if (updState !is UpdateState.Downloading) {
                                        Box(
                                            Modifier
                                                .size(28.dp)
                                                .clip(CircleShape)
                                                .clickable { AppUpdateManager.dismissHomeBanner() },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Ic.Xmark, c.tertiary, 14.dp)
                                        }
                                    }
                                }
                                if (updState is UpdateState.Downloading) {
                                    Spacer(Modifier.height(8.dp))
                                    IosProgressBar(progress = updState.progress, height = 5.dp)
                                }
                            }
                        }
                    }
                }
                item(key = "hdr") { SectionHeader("我的手机", collapsed) { collapsed = !collapsed } }
                val s = state
                if (!collapsed && s != null) {
                    val rows = buildList {
                        add(FolderRowData("all", FolderRef.All, if (embedded) "全部备忘录" else "我的手机全部备忘录", s.total, null))
                        s.folders.forEach { add(FolderRowData("f${it.id}", FolderRef.Id(it.id), it.name, it.count, it)) }
                        if (s.trash > 0) add(FolderRowData("trash", FolderRef.Trash, "最近删除", s.trash, null))
                    }
                    itemsIndexed(rows, key = { _, r -> r.key }) { i, r ->
                        val first = i == 0
                        val last = i == rows.lastIndex
                        val userFolder = r.folder != null && r.folder.id != NotesDb.DEFAULT_FOLDER_ID
                        val isRowSelected = embedded && selectedRef == r.ref
                        val rowBg = if (isRowSelected) c.tint.copy(alpha = if (c.dark) 0.24f else 0.16f) else c.card
                        Box(Modifier.padding(horizontal = 16.dp).clip(groupShape(first, last))) {
                            GroupedRow(
                                first = first, last = last,
                                modifier = Modifier.heightIn(min = 54.dp),
                                separatorStart = if (editing && userFolder) 100.dp else 64.dp,
                                background = rowBg,
                                onClick = {
                                    if (editing && userFolder) dialog = FolderDialog.Rename(r.folder)
                                    else {
                                        val displayTitle = if (r.ref == FolderRef.All) "全部备忘录" else r.name
                                        if (onSelectFolder != null) onSelectFolder(r.ref, displayTitle)
                                        else nav.push(Route.Notes(r.ref, displayTitle))
                                    }
                                },
                                onLongPress = if (userFolder) { o -> menu = r.folder.id to IntOffset(o.x.toInt(), o.y.toInt()) } else null,
                            ) {
                                AnimatedVisibility(editing && userFolder, enter = expandHorizontally(), exit = shrinkHorizontally()) {
                                    Box(Modifier.padding(end = 14.dp)) {
                                        Box(
                                            Modifier
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(c.destructive)
                                                .clickable { r.folder?.let { dialog = FolderDialog.Delete(it) } },
                                            contentAlignment = Alignment.Center,
                                        ) { Box(Modifier.size(width = 11.dp, height = 2.dp).background(Color.White)) }
                                    }
                                }
                                Icon(if (r.ref == FolderRef.Trash) Ic.Trash else Ic.Folder, c.tint, 28.dp)
                                Spacer(Modifier.width(16.dp))
                                T(r.name, size = 17.sp, maxLines = 1, modifier = Modifier.weight(1f))
                                T(r.count.toString(), size = 17.sp, color = c.secondary)
                                Spacer(Modifier.width(10.dp))
                                Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                            }
                            if (menu?.first == r.folder?.id && r.folder != null) {
                                IosMenu(
                                    anchor = menu!!.second,
                                    onDismiss = { menu = null },
                                    items = listOf(
                                        MenuItem("重新命名", Ic.Compose) { dialog = FolderDialog.Rename(r.folder) },
                                        MenuItem("删除", Ic.Trash, destructive = true) { dialog = FolderDialog.Delete(r.folder) },
                                    ),
                                )
                            }
                        }
                    }
                }
                if (s != null && (PrivacyLock.isConfigured || s.locked > 0)) {
                    item(key = "privacy_gap") { Spacer(Modifier.height(18.dp)) }
                    item(key = "privacy_vault") {
                        val isVaultSel = embedded && selectedRef == FolderRef.Locked
                        val vaultBg = if (isVaultSel) c.tint.copy(alpha = if (c.dark) 0.24f else 0.16f) else c.card
                        Box(Modifier.padding(horizontal = 16.dp).clip(groupShape(first = true, last = true))) {
                            GroupedRow(
                                first = true, last = true,
                                modifier = Modifier.heightIn(min = 56.dp),
                                background = vaultBg,
                                onClick = {
                                    when {
                                        !PrivacyLock.isConfigured -> vaultAuth = VaultAuth.SetPassword
                                        !PrivacyLock.unlocked -> vaultAuth = VaultAuth.Unlock
                                        onSelectFolder != null -> onSelectFolder(FolderRef.Locked, "隐私笔记")
                                        else -> nav.push(Route.Notes(FolderRef.Locked, "隐私笔记"))
                                    }
                                },
                            ) {
                                Icon(if (PrivacyLock.unlocked) Ic.Unlock else Ic.Lock, c.tint, 26.dp)
                                Spacer(Modifier.width(16.dp))
                                T("隐私笔记", size = 17.sp, maxLines = 1, modifier = Modifier.weight(1f))
                                T(s.locked.toString(), size = 16.sp, color = c.secondary)
                                Spacer(Modifier.width(10.dp))
                                Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                            }
                        }
                    }
                }
            }
        }
        }

        if (!searching) {
            FloatingTopBar(
                scrolled = scrolled,
                smallTitle = "文件夹",
                left = {
                    Box {
                        GlassCircle(Ic.Settings) { showSettings = true }
                        if (AppUpdateManager.hasUnignoredUpdate) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 4.dp, end = 4.dp)
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(c.destructive)
                            )
                        }
                    }
                    if (davActive) {
                        Spacer(Modifier.width(10.dp))
                        SpinningSyncButton(
                            spinning = davBusy,
                            tint = when (davState) {
                                is SyncState.Error -> c.destructive
                                is SyncState.Syncing -> c.tint
                                else -> c.label
                            },
                        ) { if (!davBusy) WebDavSyncManager.launchSync() }
                    }
                },
                right = {
                    GlassCircle(Ic.FolderPlus, iconSize = 24.dp, overlay = Ic.PlusSmall) { dialog = FolderDialog.New }
                    Spacer(Modifier.width(10.dp))
                    GlassPill(if (editing) "完成" else "编辑", bold = editing) { editing = !editing }
                },
            )
        }

        if (showBottomBar) {
            BottomSearchBar(
                query = query,
                onQuery = { query = it },
                active = searching,
                onActive = { searching = it },
                modifier = Modifier.align(Alignment.BottomCenter).imePadding().navigationBarsPadding(),
            ) {
                GlassCircle(Ic.Compose, size = 50.dp) {
                    if (onCompose != null) onCompose()
                    else nav.push(Route.Editor(null, NotesDb.DEFAULT_FOLDER_ID))
                }
            }
        }
    }
    }

    when (val d = dialog) {
        null -> Unit
        FolderDialog.New, is FolderDialog.Rename -> {
            val renaming = d as? FolderDialog.Rename
            var name by remember(d) { mutableStateOf(renaming?.folder?.name ?: "") }
            var taken by remember(d) { mutableStateOf(false) }
            IosAlert(
                title = if (renaming != null) "重新命名文件夹" else "新建文件夹",
                message = if (taken) "该名称已被使用，请换一个名称。" else "请输入此文件夹的名称。",
                field = AlertField(name, "名称") { name = it; taken = false },
                onDismiss = { dialog = null },
                buttons = listOf(
                    AlertButton("取消", AlertButton.Kind.Cancel) { dialog = null },
                    AlertButton("存储", AlertButton.Kind.Primary, enabled = name.isNotBlank()) {
                        val n = name.trim()
                        scope.launch {
                            if (repo.folderNameTaken(n, renaming?.folder?.id)) {
                                taken = true
                            } else {
                                if (renaming != null) repo.renameFolder(renaming.folder.id, n) else repo.createFolder(n)
                                dialog = null
                            }
                        }
                    },
                ),
            )
        }
        is FolderDialog.Delete -> IosAlert(
            title = "删除文件夹“${d.folder.name}”？",
            message = "此文件夹及其中的 ${d.folder.count} 个备忘录将被删除，备忘录会移到“最近删除”。",
            onDismiss = { dialog = null },
            buttons = listOf(
                AlertButton("取消", AlertButton.Kind.Cancel) { dialog = null },
                AlertButton("删除", AlertButton.Kind.Destructive) {
                    scope.launch { repo.deleteFolder(d.folder.id) }
                    dialog = null
                },
            ),
        )
    }

    if (showSettings) {
        SettingsSheet(onDismiss = { showSettings = false })
    }

    if (showWebDav) {
        WebDavSheet(onDismiss = { showWebDav = false })
    }

    if (showUpdate) {
        UpdateSheet(autoCheckOnOpen = false, onDismiss = { showUpdate = false })
    }

    when (vaultAuth) {
        null -> Unit
        VaultAuth.SetPassword -> PrivacySetupSheet(
            onDismiss = { vaultAuth = null },
            onConfigured = {
                vaultAuth = null
                if (onSelectFolder != null) onSelectFolder(FolderRef.Locked, "隐私笔记")
                else nav.push(Route.Notes(FolderRef.Locked, "隐私笔记"))
            },
        )
        VaultAuth.Unlock -> PrivacyUnlockFlow(
            title = "解锁隐私笔记",
            onDismiss = { vaultAuth = null },
            onUnlocked = {
                vaultAuth = null
                if (onSelectFolder != null) onSelectFolder(FolderRef.Locked, "隐私笔记")
                else nav.push(Route.Notes(FolderRef.Locked, "隐私笔记"))
            },
        )
    }
}

/** 独立旋转动画作用域 + GPU graphicsLayer 读取旋转角，避免 WebDAV 同步时整页 120Hz 重组 */
@Composable
private fun SpinningSyncIcon(spinning: Boolean, tint: Color, size: androidx.compose.ui.unit.Dp) {
    val rotState = if (spinning) {
        val inf = rememberInfiniteTransition(label = "syncSpinIcon")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
            label = "syncRotIcon",
        )
    } else null
    Icon(
        icon = Ic.Sync,
        tint = tint,
        size = size,
        modifier = if (rotState != null) Modifier.graphicsLayer { rotationZ = rotState.value } else Modifier,
    )
}

@Composable
private fun SpinningSyncButton(spinning: Boolean, tint: Color, onClick: () -> Unit) {
    val rotState = if (spinning) {
        val inf = rememberInfiniteTransition(label = "syncSpinBtn")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
            label = "syncRotBtn",
        )
    } else null
    GlassCircle(
        icon = Ic.Sync,
        tint = tint,
        iconModifier = if (rotState != null) Modifier.graphicsLayer { rotationZ = rotState.value } else Modifier,
        onClick = onClick,
    )
}
