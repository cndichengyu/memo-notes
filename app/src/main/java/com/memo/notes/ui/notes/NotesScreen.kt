package com.memo.notes.ui.notes

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.memo.notes.NotesApp
import com.memo.notes.core.AppExecutors
import com.memo.notes.data.AttachmentStore
import com.memo.notes.data.FolderRef
import com.memo.notes.data.NoteSummary
import com.memo.notes.data.NotesDb
import com.memo.notes.data.SortOrder
import com.memo.notes.doc.DocCodec
import com.memo.notes.doc.MarkdownCodec
import com.memo.notes.doc.NoteDoc
import com.memo.notes.editor.AppFonts
import com.memo.notes.editor.DocSpannable
import com.memo.notes.editor.ImageCache
import com.memo.notes.security.PrivacyLock
import com.memo.notes.security.SecureWindowEffect
import com.memo.notes.ui.Dates
import com.memo.notes.ui.Haptics
import com.memo.notes.ui.LocalIsTop
import com.memo.notes.ui.Navigator
import com.memo.notes.ui.Route
import com.memo.notes.ui.components.AlertButton
import com.memo.notes.ui.components.BottomSearchBar
import com.memo.notes.ui.components.FloatingTopBar
import com.memo.notes.ui.components.GlassCircle
import com.memo.notes.ui.components.GlassPill
import com.memo.notes.ui.components.GroupedRow
import com.memo.notes.ui.components.Ic
import com.memo.notes.ui.components.Icon
import com.memo.notes.ui.components.IosAlert
import com.memo.notes.ui.components.IosInlineMenu
import com.memo.notes.ui.components.IosSheet
import com.memo.notes.ui.components.LargeTitle
import com.memo.notes.ui.components.LockedPlaceholder
import com.memo.notes.ui.components.MenuItem
import com.memo.notes.ui.components.PrivacySetupSheet
import com.memo.notes.ui.components.PrivacyUnlockFlow
import com.memo.notes.ui.components.ProvideLiquidGlassBackdrop
import com.memo.notes.ui.components.SectionHeader
import com.memo.notes.ui.components.SwipeAction
import com.memo.notes.ui.components.SwipeRow
import com.memo.notes.ui.components.T
import com.memo.notes.ui.components.Thumb
import com.memo.notes.ui.components.groupShape
import com.memo.notes.ui.components.liquidGlassBackdrop
import com.memo.notes.ui.components.rememberLiquidGlassBackdrop
import com.memo.notes.ui.components.pressScale
import com.memo.notes.ui.theme.LocalIos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private sealed interface Confirm {
    data class DeleteForever(val ids: List<Long>) : Confirm
    data object EmptyTrash : Confirm
    data class Deleted(val id: Long) : Confirm
}

@Composable
fun NotesScreen(
    route: Route.Notes,
    nav: Navigator,
    embedded: Boolean = false,
    activeNoteId: Long? = null,
    showSidebarToggle: Boolean = false,
    onToggleSidebar: (() -> Unit)? = null,
    onBackToFolders: (() -> Unit)? = null,
    onOpenNote: ((NoteSummary) -> Unit)? = null,
    onOpenSearchNote: ((Long, Long, String?) -> Unit)? = null,
    onComposeNote: ((Long, Boolean) -> Unit)? = null,
) {
    val c = LocalIos.current
    val app = NotesApp.instance
    val repo = app.repo
    val ref = route.ref
    val trash = ref == FolderRef.Trash
    val isLockedVault = ref == FolderRef.Locked
    val unlocked = PrivacyLock.unlocked
    val vaultLocked = isLockedVault && !unlocked
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val isTop = LocalIsTop.current

    SecureWindowEffect(enabled = isLockedVault && unlocked)

    var sort by remember { mutableStateOf(SortOrder.entries.getOrElse(app.prefs.getInt("sort", 0)) { SortOrder.MODIFIED }) }
    var gallery by remember { mutableStateOf(app.prefs.getBoolean("gallery", false)) }
    val notes by remember(ref, sort) { repo.notes(ref, sort) }.collectAsStateWithLifecycle(initialValue = null)
    val folders by repo.folders.collectAsStateWithLifecycle(initialValue = null)
    val title = (ref as? FolderRef.Id)?.let { id -> folders?.folders?.firstOrNull { it.id == id.id }?.name } ?: route.title

    var selecting by rememberSaveable { mutableStateOf(false) }
    val selected = remember { mutableStateMapOf<Long, Boolean>() }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var topMenu by remember { mutableStateOf(false) }
    var batchMenu by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<List<Long>?>(null) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    var showUnlock by remember { mutableStateOf(false) }
    var pendingLockNoteIds by remember { mutableStateOf<List<Long>?>(null) }
    val openKey = remember { mutableStateOf<Any?>(null) }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val scrolled by remember {
        derivedStateOf {
            if (gallery && !trash) gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 60
            else listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 60
        }
    }

    BackHandler(enabled = isTop && (topMenu || batchMenu || searching || selecting)) {
        when {
            topMenu -> topMenu = false
            batchMenu -> batchMenu = false
            searching -> { searching = false; query = "" }
            else -> { selecting = false; selected.clear() }
        }
    }

    LaunchedEffect(isTop) {
        if (!isTop) {
            topMenu = false
            batchMenu = false
        }
    }

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val newFolderId = (ref as? FolderRef.Id)?.id ?: NotesDb.DEFAULT_FOLDER_ID

    // 在多核后台计算线程完成日期分组，避免主线程每次重组重新计算 Calendar 分桶
    val sections by produceState<List<Pair<String, List<NoteSummary>>>>(
        initialValue = remember(notes, sort, trash) {
            val l = notes
            if (l != null && l.size <= 40) groupNotes(l, sort, trash) else emptyList()
        },
        notes, sort, trash,
    ) {
        val l = notes
        if (l == null) {
            value = emptyList()
            return@produceState
        }
        value = withContext(AppExecutors.cpu) { groupNotes(l, sort, trash) }
    }

    // 多核后台预取首屏缩略图到 GPU 硬件位图缓存，列表/画廊滑动瞬间出图
    LaunchedEffect(notes, gallery, unlocked) {
        val l = notes ?: return@LaunchedEffect
        val reqW = if (gallery && !trash) 600 else 160
        val store = app.attachments
        val batch = l.asSequence()
            .filter { !(it.locked && !unlocked) && it.thumb != null }
            .take(24)
            .map { n ->
                val name = n.thumb!!
                if (reqW <= AttachmentStore.THUMB_DIM) store.thumb(name) to store.file(name)
                else store.file(name) to null
            }
            .toList()
        if (batch.isNotEmpty()) ImageCache.prefetchThumbnails(batch, reqW)
    }

    fun exitSelecting() {
        selecting = false
        batchMenu = false
        selected.clear()
    }

    fun enterSelect(id: Long) {
        Haptics.tick(context)
        openKey.value = null
        topMenu = false
        batchMenu = false
        selecting = true
        selected[id] = true
    }

    fun open(n: NoteSummary) {
        if (selecting) {
            Haptics.tick(context)
            if (selected.containsKey(n.id)) selected.remove(n.id) else selected[n.id] = true
        } else if (onOpenNote != null) {
            onOpenNote(n)
        } else nav.push(Route.Editor(n.id, n.folderId))
    }

    val actions = remember(trash) {
        NoteActions(
            pin = { n -> scope.launch { repo.setPinned(n.id, !n.pinned) } },
            toggleLock = { n ->
                if (n.locked) {
                    scope.launch { repo.setLocked(n.id, false) }
                } else if (PrivacyLock.isConfigured) {
                    scope.launch { repo.setLocked(n.id, true) }
                } else {
                    pendingLockNoteIds = listOf(n.id)
                }
            },
            trash = { n -> scope.launch { repo.trash(n.id) } },
            move = { n -> moving = listOf(n.id) },
            share = { n -> scope.launch { shareNote(context, n.id) } },
            restore = { n -> scope.launch { repo.restore(n.id) } },
            deleteForever = { n -> confirm = Confirm.DeleteForever(listOf(n.id)) },
        )
    }

    val backdrop = rememberLiquidGlassBackdrop {
        val a = (listState.firstVisibleItemIndex.toLong() shl 32) xor listState.firstVisibleItemScrollOffset.toLong()
        val b = (gridState.firstVisibleItemIndex.toLong() shl 32) xor gridState.firstVisibleItemScrollOffset.toLong()
        a xor b xor (if (gallery) 1L else 0L) xor (if (searching) 2L else 0L) xor (query.length.toLong() shl 16)
    }

    ProvideLiquidGlassBackdrop(backdrop) {
    Box(Modifier.fillMaxSize().background(c.groupedBg)) {
        val list = notes
        if (vaultLocked) {
            Box(Modifier.fillMaxSize().liquidGlassBackdrop(backdrop, c.groupedBg)) {
                LockedPlaceholder(
                    title = "隐私笔记已锁定",
                    subtitle = if (PrivacyLock.usesDeviceLock) "验证手机指纹、人脸或锁屏密码以查看隐私笔记" else "输入隐私密码或验证指纹/人脸以查看隐私笔记",
                    buttonText = "解锁隐私笔记",
                    onUnlockClick = { showUnlock = true },
                )
            }
            FloatingTopBar(
                scrolled = false,
                smallTitle = null,
                left = {
                    when {
                        showSidebarToggle && onToggleSidebar != null -> GlassCircle(Ic.Sidebar) { onToggleSidebar() }
                        onBackToFolders != null -> GlassCircle(Ic.ChevronLeft) { onBackToFolders() }
                        !embedded -> GlassCircle(Ic.ChevronLeft) { nav.pop() }
                    }
                },
            )
        } else {
        Box(Modifier.fillMaxSize().liquidGlassBackdrop(backdrop, c.groupedBg)) {
        when {
            searching && query.isNotBlank() ->
                SearchResults(
                    query = query,
                    ref = ref,
                    nav = nav,
                    padding = PaddingValues(top = statusTop + 8.dp, bottom = navBottom + 90.dp),
                    onOpenNote = onOpenSearchNote ?: onOpenNote?.let { cb ->
                        { id, fid, _ ->
                            val match = list.orEmpty().firstOrNull { it.id == id }
                            if (match != null) cb(match)
                            else cb(NoteSummary(id, fid, "", "", 0L, 0L, false, null, null, null, false))
                        }
                    },
                )
            gallery && !trash && list != null -> GalleryGrid(
                title = title, notes = list, sort = sort, gridState = gridState,
                topPad = statusTop + 62.dp, bottomPad = navBottom + 96.dp,
                onOpen = ::open, onLongPress = { n -> enterSelect(n.id) },
                selecting = selecting, selected = selected,
                activeNoteId = if (embedded) activeNoteId else null,
                unlocked = unlocked,
            )
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = statusTop + 62.dp, bottom = navBottom + 96.dp),
            ) {
                item(key = "title") { LargeTitle(title, list?.let { "${it.size} 个备忘录" }) }
                if (trash && list != null && list.isNotEmpty()) {
                    item(key = "trashnote") {
                        T(
                            "备忘录在删除后会在这里保留最多 30 天，之后将被永久删除。",
                            size = 13.sp, color = c.secondary,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 2.dp),
                        )
                    }
                }
                if (list != null && list.isEmpty()) {
                    item(key = "empty") {
                        Box(Modifier.fillMaxWidth().height(360.dp), contentAlignment = Alignment.Center) {
                            T(if (isLockedVault) "无隐私笔记" else "无备忘录", size = 17.sp, color = c.secondary)
                        }
                    }
                }
                if (list != null) {
                    for ((header, rows) in sections) {
                        item(key = "h:$header") { SectionHeader(header) }
                        itemsIndexed(rows, key = { _, n -> n.id }) { i, n ->
                            NoteRow(
                                n = n, first = i == 0, last = i == rows.lastIndex,
                                sort = sort, trash = trash, showFolder = ref == FolderRef.All || isLockedVault,
                                selecting = selecting, isSelected = selected.containsKey(n.id),
                                active = embedded && !selecting && activeNoteId == n.id,
                                openKey = openKey, actions = actions,
                                onOpen = { open(n) },
                                onLongPress = { enterSelect(n.id) },
                                unlocked = unlocked,
                            )
                        }
                    }
                }
            }
        }
        }

        if (!(searching && query.isNotBlank())) {
            val allIds = remember(list) { list.orEmpty().map { it.id } }
            val allSelected = allIds.isNotEmpty() && selected.size == allIds.size
            FloatingTopBar(
                scrolled = scrolled || selecting,
                smallTitle = if (selecting) {
                    if (selected.isEmpty()) "选择备忘录" else "已选 ${selected.size} 项"
                } else title,
                left = {
                    if (selecting) {
                        GlassPill(
                            text = if (allSelected) "取消全选" else "全选",
                            enabled = allIds.isNotEmpty(),
                        ) {
                            Haptics.tick(context)
                            if (allSelected) {
                                selected.clear()
                            } else {
                                selected.clear()
                                allIds.forEach { selected[it] = true }
                            }
                        }
                    } else {
                        when {
                            showSidebarToggle && onToggleSidebar != null -> GlassCircle(Ic.Sidebar) { onToggleSidebar() }
                            onBackToFolders != null -> GlassCircle(Ic.ChevronLeft) { onBackToFolders() }
                            !embedded -> GlassCircle(Ic.ChevronLeft) { nav.pop() }
                        }
                    }
                },
                right = {
                    if (selecting) {
                        GlassPill("完成", bold = true) { exitSelecting() }
                    } else {
                        if (isLockedVault) {
                            GlassCircle(Ic.Unlock, tint = c.tint) {
                                exitSelecting()
                                searching = false; query = ""
                                PrivacyLock.lockAll()
                            }
                            Spacer(Modifier.width(10.dp))
                        }
                        GlassCircle(Ic.Ellipsis) { topMenu = !topMenu }
                    }
                },
            )
        }

        AnimatedContent(
            targetState = selecting,
            transitionSpec = {
                (fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 2 }) togetherWith
                    (fadeOut(tween(140)) + slideOutVertically(tween(180)) { it / 2 })
            },
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            label = "bottomBarMode",
        ) { isSelMode ->
            if (isSelMode) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = if (trash) Arrangement.SpaceBetween else Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ids = selected.keys.toList()
                    val hasSel = ids.isNotEmpty()
                    if (trash) {
                        GlassPill(
                            text = if (ids.isEmpty()) "全部恢复" else "恢复",
                            enabled = !list.isNullOrEmpty(),
                        ) {
                            val targets = ids.ifEmpty { list.orEmpty().map { it.id } }
                            scope.launch { repo.restoreAll(targets) }
                            exitSelecting()
                        }
                        GlassPill(
                            text = if (ids.isEmpty()) "全部删除" else "删除",
                            color = c.destructive,
                            enabled = !list.isNullOrEmpty(),
                        ) {
                            confirm = if (ids.isEmpty()) Confirm.EmptyTrash else Confirm.DeleteForever(ids)
                        }
                    } else {
                        GlassPill(
                            text = "移动",
                            enabled = hasSel,
                            modifier = Modifier.weight(1f),
                        ) {
                            if (hasSel) moving = ids
                        }
                        GlassPill(
                            text = "分享",
                            enabled = hasSel,
                            modifier = Modifier.weight(1f),
                        ) {
                            if (hasSel) {
                                val orderedIds = list.orEmpty().filter { selected.containsKey(it.id) }.map { it.id }.ifEmpty { ids }
                                scope.launch { shareNotes(context, orderedIds) }
                            }
                        }
                        GlassPill(
                            text = "删除",
                            color = c.destructive,
                            enabled = hasSel,
                            modifier = Modifier.weight(1f),
                        ) {
                            if (hasSel) {
                                scope.launch { repo.trashAll(ids) }
                                exitSelecting()
                            }
                        }
                        GlassCircle(Ic.Ellipsis, enabled = hasSel) {
                            if (hasSel) batchMenu = !batchMenu
                        }
                    }
                }
            } else {
                BottomSearchBar(
                    query = query,
                    onQuery = { query = it },
                    active = searching,
                    onActive = { searching = it },
                    modifier = Modifier.imePadding().navigationBarsPadding(),
                ) {
                    if (!trash) GlassCircle(Ic.Compose, size = 50.dp) {
                        if (onComposeNote != null) onComposeNote(newFolderId, isLockedVault)
                        else nav.push(Route.Editor(null, newFolderId, initialLocked = isLockedVault))
                    }
                }
            }
        }

        val selectedNotes = remember(list, selected.size, batchMenu) {
            if (!selecting || selected.isEmpty()) emptyList()
            else list.orEmpty().filter { selected.containsKey(it.id) }
        }
        val allSelPinned = selectedNotes.isNotEmpty() && selectedNotes.all { it.pinned }
        val allSelLocked = selectedNotes.isNotEmpty() && selectedNotes.all { it.locked }
        IosInlineMenu(
            visible = batchMenu && selecting && !trash && selectedNotes.isNotEmpty(),
            alignment = Alignment.BottomEnd,
            transformOrigin = TransformOrigin(0.92f, 1f),
            modifier = Modifier.navigationBarsPadding().padding(bottom = 68.dp, end = 16.dp),
            onDismiss = { batchMenu = false },
            items = listOf(
                MenuItem(
                    title = if (allSelPinned) "取消置顶" else "置顶备忘录",
                    icon = Ic.Pin,
                ) {
                    val targets = selected.keys.toList()
                    val pinTarget = !allSelPinned
                    scope.launch { repo.setPinnedAll(targets, pinTarget) }
                    exitSelecting()
                },
                MenuItem(
                    title = if (allSelLocked) "移出隐私笔记" else "移入隐私笔记",
                    icon = if (allSelLocked) Ic.Unlock else Ic.Lock,
                ) {
                    val targets = selected.keys.toList()
                    if (allSelLocked) {
                        scope.launch { repo.setLockedAll(targets, false) }
                        exitSelecting()
                    } else if (PrivacyLock.isConfigured) {
                        scope.launch { repo.setLockedAll(targets, true) }
                        exitSelecting()
                    } else {
                        batchMenu = false
                        pendingLockNoteIds = targets
                    }
                },
            ),
        )

        IosInlineMenu(
            visible = topMenu,
            alignment = Alignment.TopEnd,
            transformOrigin = TransformOrigin(0.92f, 0f),
            modifier = Modifier.statusBarsPadding().padding(top = 62.dp, end = 16.dp),
            onDismiss = { topMenu = false },
            items = if (trash) listOf(
                MenuItem("选择备忘录", Ic.SelectCircle) { selecting = true },
                MenuItem("全部删除", Ic.Trash, destructive = true) { confirm = Confirm.EmptyTrash },
            ) else listOf(
                if (gallery) MenuItem("以列表显示", Ic.ListIcon) { gallery = false; app.prefs.edit().putBoolean("gallery", false).apply() }
                else MenuItem("以画廊显示", Ic.Gallery) { gallery = true; app.prefs.edit().putBoolean("gallery", true).apply() },
                MenuItem("选择备忘录", Ic.SelectCircle) { selecting = true },
                null,
                MenuItem("按编辑日期排序", checked = sort == SortOrder.MODIFIED) { sort = SortOrder.MODIFIED; app.prefs.edit().putInt("sort", 0).apply() },
                MenuItem("按创建日期排序", checked = sort == SortOrder.CREATED) { sort = SortOrder.CREATED; app.prefs.edit().putInt("sort", 1).apply() },
                MenuItem("按标题排序", checked = sort == SortOrder.TITLE) { sort = SortOrder.TITLE; app.prefs.edit().putInt("sort", 2).apply() },
            ),
        )
        }
    }
    }

    if (showUnlock) {
        PrivacyUnlockFlow(
            title = "解锁隐私笔记",
            onDismiss = { showUnlock = false },
            onUnlocked = { showUnlock = false },
        )
    }

    pendingLockNoteIds?.let { noteIds ->
        PrivacySetupSheet(
            onDismiss = { pendingLockNoteIds = null },
            onConfigured = {
                pendingLockNoteIds = null
                scope.launch { repo.setLockedAll(noteIds, true) }
                exitSelecting()
            },
        )
    }

    moving?.let { ids ->
        MoveSheet(
            currentFolder = (ref as? FolderRef.Id)?.id,
            onDismiss = { moving = null },
            onPick = { fid ->
                scope.launch { repo.moveAll(ids, fid) }
                moving = null
                selecting = false; selected.clear()
            },
        )
    }

    when (val d = confirm) {
        null -> Unit
        is Confirm.DeleteForever -> IosAlert(
            title = if (d.ids.size == 1) "永久删除此备忘录？" else "永久删除 ${d.ids.size} 个备忘录？",
            message = "此操作不能撤销。",
            onDismiss = { confirm = null },
            buttons = listOf(
                AlertButton("取消", AlertButton.Kind.Cancel) { confirm = null },
                AlertButton("删除", AlertButton.Kind.Destructive) {
                    scope.launch { repo.deleteForeverAll(d.ids) }
                    confirm = null; selecting = false; selected.clear()
                },
            ),
        )
        Confirm.EmptyTrash -> IosAlert(
            title = "删除全部备忘录？",
            message = "“最近删除”中的所有备忘录将被永久删除，此操作不能撤销。",
            onDismiss = { confirm = null },
            buttons = listOf(
                AlertButton("取消", AlertButton.Kind.Cancel) { confirm = null },
                AlertButton("全部删除", AlertButton.Kind.Destructive) {
                    scope.launch { repo.emptyTrash() }
                    confirm = null; selecting = false; selected.clear()
                },
            ),
        )
        is Confirm.Deleted -> Unit
    }
}

class NoteActions(
    val pin: (NoteSummary) -> Unit,
    val toggleLock: (NoteSummary) -> Unit,
    val trash: (NoteSummary) -> Unit,
    val move: (NoteSummary) -> Unit,
    val share: (NoteSummary) -> Unit,
    val restore: (NoteSummary) -> Unit,
    val deleteForever: (NoteSummary) -> Unit,
)

/** 置顶在前，其余按日期分组；按标题排序时不分组 */
fun groupNotes(list: List<NoteSummary>, sort: SortOrder, trash: Boolean): List<Pair<String, List<NoteSummary>>> {
    val out = LinkedHashMap<String, MutableList<NoteSummary>>()
    val now = System.currentTimeMillis()
    for (n in list) {
        val key = when {
            trash -> Dates.section(n.deleted ?: n.modified, now)
            n.pinned -> "置顶"
            sort == SortOrder.TITLE -> "备忘录"
            sort == SortOrder.CREATED -> Dates.section(n.created, now)
            else -> Dates.section(n.modified, now)
        }
        out.getOrPut(key) { ArrayList() } += n
    }
    return out.map { it.key to it.value }
}

@Composable
fun NoteRow(
    n: NoteSummary,
    first: Boolean,
    last: Boolean,
    sort: SortOrder,
    trash: Boolean,
    showFolder: Boolean,
    selecting: Boolean,
    isSelected: Boolean,
    active: Boolean = false,
    openKey: MutableState<Any?>,
    actions: NoteActions,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    highlight: String? = null,
    interactiveActions: Boolean = true,
    unlocked: Boolean = PrivacyLock.unlocked,
) {
    val c = LocalIos.current
    val concealed = n.locked && !unlocked
    val shape = groupShape(first, last)
    val rowBg = if (active) c.tint.copy(alpha = if (c.dark) 0.24f else 0.16f) else c.card
    val leading = if (trash || selecting || !interactiveActions) emptyList() else listOf(
        SwipeAction(Ic.PinFill, if (n.pinned) "取消置顶" else "置顶", c.tint) { actions.pin(n) }
    )
    val trailing = when {
        selecting || !interactiveActions -> emptyList()
        trash -> listOf(
            SwipeAction(Ic.Trash, "删除", c.destructive) { actions.deleteForever(n) },
            SwipeAction(Ic.Restore, "恢复", c.purple) { actions.restore(n) },
        )
        else -> listOf(
            SwipeAction(Ic.Trash, "删除", c.destructive) { actions.trash(n) },
            SwipeAction(Ic.MoveFolder, "移动", c.purple) { actions.move(n) },
        )
    }
    Box(Modifier.padding(horizontal = 16.dp)) {
        SwipeRow(key = n.id, openKey = openKey, leading = leading, trailing = trailing, shape = shape, enabled = interactiveActions && !selecting) {
            GroupedRow(
                first = first, last = last,
                separatorStart = if (selecting) 56.dp else 20.dp,
                background = rowBg,
                onClick = onOpen,
                onLongPress = if (selecting || !interactiveActions) null else ({ _ -> onLongPress() }),
            ) {
                if (selecting) {
                    Box(
                        Modifier
                            .padding(end = 14.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .then(
                                if (isSelected) Modifier.background(c.tint)
                                else Modifier.border(1.5.dp, c.tertiary, CircleShape)
                            ),
                        contentAlignment = Alignment.Center,
                    ) { if (isSelected) Icon(Ic.Check, c.onTint, 14.dp) }
                }
                Column(Modifier.weight(1f).padding(vertical = 11.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (n.locked) {
                            Icon(if (concealed) Ic.Lock else Ic.Unlock, c.tint, 15.dp)
                            Spacer(Modifier.width(5.dp))
                        }
                        Box(Modifier.weight(1f)) {
                            HighlightText(
                                text = if (concealed) "隐私备忘录" else n.title.ifEmpty { "新备忘录" },
                                query = if (concealed) null else highlight,
                                size = 17.sp, weight = FontWeight.SemiBold, color = c.label,
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val ts = when {
                            trash -> n.modified
                            sort == SortOrder.CREATED -> n.created
                            else -> n.modified
                        }
                        T(Dates.rowLabel(ts), size = 15.sp, color = c.secondary)
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f)) {
                            HighlightText(
                                text = if (concealed) "已锁定" else n.snippet.ifEmpty { "无附加文本" },
                                query = if (concealed) null else highlight,
                                size = 15.sp, weight = FontWeight.Normal, color = c.secondary,
                            )
                        }
                    }
                    if (showFolder && n.folderName != null) {
                        Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Ic.Folder, c.secondary, 14.dp)
                            Spacer(Modifier.width(4.dp))
                            T(n.folderName, size = 13.sp, color = c.secondary, maxLines = 1)
                        }
                    }
                }
                if (!concealed && n.thumb != null) {
                    Spacer(Modifier.width(10.dp))
                    Thumb(n.thumb, Modifier.size(48.dp))
                }
            }
        }
    }
}

/** 搜索命中的文字加底色 */
@Composable
fun HighlightText(text: String, query: String?, size: androidx.compose.ui.unit.TextUnit, weight: FontWeight, color: androidx.compose.ui.graphics.Color) {
    val c = LocalIos.current
    val fontVer = AppFonts.configVersion
    val annotated: AnnotatedString = remember(text, query, c, fontVer) {
        buildAnnotatedString {
            append(if (AppFonts.emojiAvailable) com.memo.notes.editor.EmojiFallback.annotate(text) else AnnotatedString(text))
            if (!query.isNullOrBlank()) {
                val q = query.trim()
                if (q.isNotEmpty()) {
                    var i = text.indexOf(q, startIndex = 0, ignoreCase = true)
                    while (i >= 0 && i + q.length <= text.length) {
                        addStyle(SpanStyle(background = c.tint.copy(alpha = 0.35f)), i, i + q.length)
                        i = text.indexOf(q, startIndex = i + q.length, ignoreCase = true)
                    }
                }
            }
        }
    }
    androidx.compose.foundation.text.BasicText(
        annotated,
        style = TextStyle(fontSize = size, fontWeight = weight, color = color, fontFamily = com.memo.notes.editor.AppComposeFonts.family(weight)),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

// ============================================================ 搜索结果

@Composable
fun SearchResults(
    query: String,
    ref: FolderRef,
    nav: Navigator,
    padding: PaddingValues,
    onOpenNote: ((Long, Long, String?) -> Unit)? = null,
) {
    val c = LocalIos.current
    val repo = NotesApp.instance.repo
    val unlocked = PrivacyLock.unlocked
    val results by produceState<List<NoteSummary>?>(null, query, ref, unlocked) {
        if (query.isBlank()) { value = emptyList(); return@produceState }
        delay(120)
        repo.searchFlow(ref, query, SortOrder.MODIFIED).collect { value = it }
    }
    val openKey = remember { mutableStateOf<Any?>(null) }
    val noop = remember { NoteActions({}, {}, {}, {}, {}, {}, {}) }
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = padding) {
        item { LargeTitle("搜索") }
        val list = results
        if (query.isBlank()) {
            item {
                T(
                    if (ref == FolderRef.All) "搜索所有备忘录" else "在此文件夹中搜索",
                    size = 15.sp, color = c.secondary, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        } else if (list != null && list.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
                    T("无结果", size = 20.sp, weight = FontWeight.SemiBold, color = c.secondary)
                }
            }
        } else if (list != null) {
            item { SectionHeader("备忘录 · ${list.size}") }
            itemsIndexed(list, key = { _, n -> n.id }) { i, n ->
                NoteRow(
                    n = n, first = i == 0, last = i == list.lastIndex, sort = SortOrder.MODIFIED,
                    trash = n.deleted != null, showFolder = true, selecting = false, isSelected = false,
                    openKey = openKey, actions = noop,
                    onOpen = {
                        val trimmed = query.trim().takeIf { it.isNotEmpty() }
                        if (onOpenNote != null) onOpenNote(n.id, n.folderId, trimmed)
                        else nav.push(Route.Editor(n.id, n.folderId, initialFindQuery = trimmed))
                    }, onLongPress = {},
                    highlight = query, interactiveActions = false,
                )
            }
        }
    }
}

// ============================================================ 画廊视图

@Composable
private fun GalleryGrid(
    title: String,
    notes: List<NoteSummary>,
    sort: SortOrder,
    gridState: LazyGridState,
    topPad: Dp,
    bottomPad: Dp,
    onOpen: (NoteSummary) -> Unit,
    onLongPress: (NoteSummary) -> Unit,
    selecting: Boolean,
    selected: Map<Long, Boolean>,
    activeNoteId: Long? = null,
    unlocked: Boolean,
) {
    val c = LocalIos.current
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(150.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topPad, bottom = bottomPad),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.padding(start = 4.dp)) { T(title, size = 34.sp, weight = FontWeight.Bold, maxLines = 1) }
        }
        items(notes, key = { it.id }) { n ->
            val sel = selecting && selected.containsKey(n.id)
            val isActiveCard = !selecting && activeNoteId == n.id
            val concealed = n.locked && !unlocked
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.pressScale(
                    scale = 0.96f,
                    onLongPress = if (selecting) null else ({ onLongPress(n) }),
                ) { onOpen(n) },
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.82f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.card)
                        .border(if (sel || isActiveCard) 2.5.dp else 0.5.dp, if (sel || isActiveCard) c.tint else c.separator, RoundedCornerShape(14.dp))
                ) {
                    if (concealed) {
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(Ic.Lock, c.tint, 30.dp)
                            Spacer(Modifier.height(6.dp))
                            T("已锁定", size = 12.sp, color = c.secondary)
                        }
                    } else if (n.thumb != null) {
                        Thumb(n.thumb, Modifier.fillMaxSize(), reqWidth = 600)
                    } else {
                        Column(Modifier.padding(12.dp)) {
                            T(n.title.ifEmpty { "新备忘录" }, size = 12.sp, weight = FontWeight.Bold, maxLines = 2)
                            Spacer(Modifier.height(4.dp))
                            T(n.snippet, size = 11.sp, color = c.label.copy(alpha = 0.75f), maxLines = 9)
                        }
                    }
                    if (n.pinned) Icon(Ic.PinFill, c.tint, 16.dp, Modifier.align(Alignment.TopEnd).padding(6.dp))
                    if (selecting) {
                        Box(
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .size(24.dp)
                                .clip(CircleShape)
                                .then(
                                    if (sel) Modifier.background(c.tint)
                                    else Modifier
                                        .background(c.card.copy(alpha = 0.85f))
                                        .border(1.5.dp, c.tertiary, CircleShape)
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (sel) Icon(Ic.Check, c.onTint, 14.dp)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                T(if (concealed) "隐私备忘录" else n.title.ifEmpty { "新备忘录" }, size = 13.sp, weight = FontWeight.SemiBold, maxLines = 1, align = TextAlign.Center)
                T(Dates.rowLabel(if (sort == SortOrder.CREATED) n.created else n.modified), size = 12.sp, color = c.secondary, maxLines = 1)
            }
        }
    }
}

// ============================================================ 移动到文件夹

@Composable
fun MoveSheet(currentFolder: Long?, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val c = LocalIos.current
    val folders by NotesApp.instance.repo.folders.collectAsStateWithLifecycle(initialValue = null)
    IosSheet(onDismiss) {
        Box(Modifier.fillMaxWidth().padding(16.dp)) {
            T("选择文件夹", size = 17.sp, weight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
            GlassCircle(Ic.Xmark, size = 40.dp, iconSize = 18.dp, modifier = Modifier.align(Alignment.CenterEnd), onClick = onDismiss)
        }
        val list = folders?.folders.orEmpty()
        T("我的手机", size = 20.sp, weight = FontWeight.Bold, modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 8.dp))
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .heightIn(max = 420.dp)
                .clip(RoundedCornerShape(26.dp))
                .verticalScroll(rememberScrollState())
        ) {
            list.forEachIndexed { i, f ->
                val current = f.id == currentFolder
                GroupedRow(
                    first = i == 0, last = i == list.lastIndex,
                    modifier = Modifier.height(54.dp),
                    separatorStart = 64.dp,
                    onClick = if (current) null else ({ onPick(f.id) }),
                ) {
                    Icon(Ic.Folder, if (current) c.tertiary else c.tint, 28.dp)
                    Spacer(Modifier.width(16.dp))
                    T(f.name, size = 17.sp, color = if (current) c.secondary else c.label, modifier = Modifier.weight(1f), maxLines = 1)
                    T(f.count.toString(), size = 17.sp, color = c.secondary)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

suspend fun shareNote(context: Context, id: Long) {
    shareNotes(context, listOf(id))
}

/** 支持单篇与多选合并分享（全链路后台单 SQL 批量加载 + 多核编解码，超大批量自动导出 Markdown 文件） */
suspend fun shareNotes(context: Context, ids: List<Long>) {
    if (ids.isEmpty()) return
    val repo = NotesApp.instance.repo
    val unlocked = PrivacyLock.unlocked
    val records = repo.loadAll(ids)
    val docs = withContext(AppExecutors.cpu) {
        records.asSequence()
            .filter { !(it.locked && !unlocked) }
            .map { DocCodec.decode(it.body) }
            .toList()
    }
    if (docs.isEmpty()) {
        Toast.makeText(context, "当前所选备忘录无法分享", Toast.LENGTH_SHORT).show()
        return
    }
    if (docs.size == 1) {
        val (plain, html) = withContext(AppExecutors.cpu) {
            val doc = docs.first()
            DocSpannable.toShareText(doc) to DocSpannable.toShareHtml(doc)
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, plain)
            putExtra(Intent.EXTRA_HTML_TEXT, html)
        }
        runCatching {
            context.startActivity(Intent.createChooser(send, "共享备忘录").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return
    }

    val prepared = withContext(AppExecutors.cpu) {
        val plainJoined = docs.joinToString("\n\n──────────\n\n") { DocSpannable.toShareText(it).trimEnd() }
        val htmlJoined = docs.joinToString("<hr/>") { DocSpannable.toShareHtml(it) }
        val totalBytes = plainJoined.toByteArray(Charsets.UTF_8).size + htmlJoined.toByteArray(Charsets.UTF_8).size
        Triple(plainJoined, htmlJoined, totalBytes)
    }

    if (prepared.third <= 200 * 1024) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "备忘录（共 ${docs.size} 篇）")
            putExtra(Intent.EXTRA_TEXT, prepared.first)
            putExtra(Intent.EXTRA_HTML_TEXT, prepared.second)
        }
        runCatching {
            context.startActivity(Intent.createChooser(send, "分享 ${docs.size} 篇备忘录").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    } else {
        // 超大批量在后台线程构建并写入标准 Markdown 文件，规避 Android Binder 传输上限与主线程阻塞
        val mdFile = withContext(AppExecutors.io) {
            val content = withContext(AppExecutors.cpu) {
                docs.joinToString("\n\n---\n\n") { MarkdownCodec.encode(it).trimEnd() } + "\n"
            }
            val dir = File(context.applicationContext.cacheDir, "shares").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, "备忘录导出_${docs.size}篇.md")
            out.writeText(content, Charsets.UTF_8)
            out
        }
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.files", mdFile)
        }.getOrNull() ?: return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_SUBJECT, "备忘录（共 ${docs.size} 篇）")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(Intent.createChooser(send, "分享 ${docs.size} 篇备忘录").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

