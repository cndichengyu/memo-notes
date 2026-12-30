package com.memo.notes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.memo.notes.NotesApp
import com.memo.notes.data.FolderRef
import com.memo.notes.data.NotesDb
import com.memo.notes.data.SortOrder
import com.memo.notes.security.PrivacyLock
import com.memo.notes.ui.components.GlassCircle
import com.memo.notes.ui.components.Ic
import com.memo.notes.ui.components.Icon
import com.memo.notes.ui.components.T
import com.memo.notes.ui.components.pressScale
import com.memo.notes.ui.editor.EditorScreen
import com.memo.notes.ui.folders.FoldersScreen
import com.memo.notes.ui.notes.NotesScreen
import com.memo.notes.ui.theme.LocalIos

/**
 * 平板横屏 / 折叠屏大屏工作区状态：
 * 与手机端单栈 [Navigator] 共享当前选中文件夹与当前打开的备忘录，
 * 旋转屏幕或自由分屏缩放时无缝保留编辑上下文，不丢草稿。
 */
@Stable
class TabletWorkspaceState {
    var selectedFolderRef by mutableStateOf<FolderRef>(FolderRef.All)
    var selectedFolderTitle by mutableStateOf("全部备忘录")
    var activeEditor by mutableStateOf<Route.Editor?>(null)
    /** 2 栏模式（680–959dp）下左侧栏是否正展示文件夹列表 */
    var showFoldersInTwoPane by mutableStateOf(false)
    /** 3 栏模式（≥960dp）下左侧文件夹边栏是否展开 */
    var showFoldersSidebar by mutableStateOf(true)
    /** 右侧编辑区是否处于「专注全屏写作」模式（收起左侧所有栏） */
    var focusWritingMode by mutableStateOf(false)

    fun selectFolder(ref: FolderRef, title: String) {
        selectedFolderRef = ref
        selectedFolderTitle = title
        showFoldersInTwoPane = false
        focusWritingMode = false
    }

    fun openNote(noteId: Long, folderId: Long, findQuery: String? = null) {
        val cleanFind = findQuery?.trim()?.takeIf { it.isNotEmpty() }
        if (activeEditor?.noteId == noteId && activeEditor?.initialFindQuery == cleanFind) return
        activeEditor = Route.Editor(noteId = noteId, folderId = folderId, initialFindQuery = cleanFind)
    }

    fun openNewNote(folderId: Long = defaultNewFolderId(), locked: Boolean = selectedFolderRef == FolderRef.Locked) {
        activeEditor = Route.Editor(noteId = null, folderId = folderId, initialLocked = locked)
    }

    fun defaultNewFolderId(): Long = (selectedFolderRef as? FolderRef.Id)?.id ?: NotesDb.DEFAULT_FOLDER_ID

    /** 从手机端单栈同步当前位置到平板分屏 */
    fun syncFromNavigator(nav: Navigator) {
        val notesRoute = nav.entries.lastOrNull { it.route is Route.Notes }?.route as? Route.Notes
        if (notesRoute != null) {
            selectedFolderRef = notesRoute.ref
            selectedFolderTitle = notesRoute.title
            showFoldersInTwoPane = false
        }
        val editorRoute = nav.entries.lastOrNull { it.route is Route.Editor }?.route as? Route.Editor
        if (editorRoute != null) {
            if (activeEditor?.noteId != editorRoute.noteId || editorRoute.noteId == null) {
                activeEditor = editorRoute
            }
        }
    }

    /** 从平板分屏同步当前位置回手机端单栈 */
    fun syncToNavigator(nav: Navigator) {
        val desired = ArrayList<NavEntry>(3)
        desired += NavEntry(Route.Folders, initialOffset = 0f)
        if (!showFoldersInTwoPane || activeEditor != null) {
            desired += NavEntry(Route.Notes(selectedFolderRef, selectedFolderTitle), initialOffset = 0f)
        }
        activeEditor?.let { ed ->
            desired += NavEntry(ed, initialOffset = 0f)
        }
        nav.entries.clear()
        nav.entries.addAll(desired)
        nav.busy = false
    }
}

/**
 * iPadOS 风格平板横屏 / 折叠屏自适应多栏布局：
 * - `maxWidth >= 960.dp`：经典三栏（左侧文件夹 256dp + 中间备忘录列表 316dp + 右侧实时编辑区），支持侧栏收起与专注全屏写作；
 * - `680.dp <= maxWidth < 960.dp`：双栏大师-详情（左侧文件夹/备忘录列表切换 316dp + 右侧实时编辑区），同样支持专注全屏写作。
 */
@Composable
fun TabletWorkspace(
    maxWidth: Dp,
    nav: Navigator,
    workspace: TabletWorkspaceState,
) {
    val c = LocalIos.current
    val repo = NotesApp.instance.repo
    val isThreePane = maxWidth >= 960.dp

    val notesInFolder by repo.notes(workspace.selectedFolderRef, SortOrder.MODIFIED)
        .collectAsStateWithLifecycle(initialValue = null)

    // 进入平板大屏且右侧尚无选中笔记时，自动展示当前文件夹第一篇未锁定备忘录（避免大片空白）
    LaunchedEffect(notesInFolder, workspace.selectedFolderRef, PrivacyLock.unlocked) {
        val list = notesInFolder ?: return@LaunchedEffect
        val cur = workspace.activeEditor
        if (cur == null) {
            val firstOpenable = list.firstOrNull { !it.locked || PrivacyLock.unlocked }
            if (firstOpenable != null) {
                workspace.activeEditor = Route.Editor(firstOpenable.id, firstOpenable.folderId)
            }
        } else if (cur.noteId != null && workspace.selectedFolderRef == FolderRef.Trash) {
            // 回收站内若正在查看的笔记被永久删除，则清空右侧避免显示空壳
            if (list.none { it.id == cur.noteId }) {
                workspace.activeEditor = null
            }
        }
    }

    BackHandler(enabled = workspace.focusWritingMode || (!isThreePane && !workspace.showFoldersInTwoPane)) {
        when {
            workspace.focusWritingMode -> workspace.focusWritingMode = false
            !isThreePane && !workspace.showFoldersInTwoPane -> workspace.showFoldersInTwoPane = true
        }
    }

    Row(
        Modifier
            .fillMaxSize()
            .background(c.groupedBg)
            .displayCutoutPadding(),
    ) {
        if (isThreePane) {
            // ── 第 1 栏：文件夹边栏（可平滑折叠） ──
            AnimatedVisibility(
                visible = workspace.showFoldersSidebar && !workspace.focusWritingMode,
                enter = expandHorizontally(spring(dampingRatio = 0.88f, stiffness = 420f)) + fadeIn(tween(180)),
                exit = shrinkHorizontally(tween(200)) + fadeOut(tween(140)),
            ) {
                Row(Modifier.fillMaxHeight()) {
                    Box(Modifier.width(264.dp).fillMaxHeight()) {
                        CompositionLocalProvider(LocalIsTop provides false) {
                            FoldersScreen(
                                nav = nav,
                                embedded = true,
                                selectedRef = workspace.selectedFolderRef,
                                showBottomBar = false,
                                onSelectFolder = { ref, title -> workspace.selectFolder(ref, title) },
                                onCompose = { workspace.openNewNote() },
                                onOpenSearchNote = { id, fid, q -> workspace.openNote(id, fid, q) },
                            )
                        }
                    }
                    Box(Modifier.width(0.6.dp).fillMaxHeight().background(c.separator))
                }
            }

            // ── 第 2 栏：备忘录列表栏（专注写作时可平滑折叠） ──
            AnimatedVisibility(
                visible = !workspace.focusWritingMode,
                enter = expandHorizontally(spring(dampingRatio = 0.88f, stiffness = 420f)) + fadeIn(tween(180)),
                exit = shrinkHorizontally(tween(200)) + fadeOut(tween(140)),
            ) {
                Row(Modifier.fillMaxHeight()) {
                    Box(Modifier.width(316.dp).fillMaxHeight()) {
                        CompositionLocalProvider(LocalIsTop provides false) {
                            key(workspace.selectedFolderRef.key) {
                                NotesScreen(
                                    route = Route.Notes(workspace.selectedFolderRef, workspace.selectedFolderTitle),
                                    nav = nav,
                                    embedded = true,
                                    activeNoteId = workspace.activeEditor?.noteId,
                                    showSidebarToggle = true,
                                    onToggleSidebar = { workspace.showFoldersSidebar = !workspace.showFoldersSidebar },
                                    onOpenNote = { n -> workspace.openNote(n.id, n.folderId) },
                                    onOpenSearchNote = { id, fid, q -> workspace.openNote(id, fid, q) },
                                    onComposeNote = { fid, locked -> workspace.openNewNote(fid, locked) },
                                )
                            }
                        }
                    }
                    Box(Modifier.width(0.6.dp).fillMaxHeight().background(c.separator))
                }
            }
        } else {
            // ── 2 栏模式（680–959dp）：左侧在「文件夹」与「备忘录列表」之间丝滑切换 ──
            AnimatedVisibility(
                visible = !workspace.focusWritingMode,
                enter = expandHorizontally(spring(dampingRatio = 0.88f, stiffness = 420f)) + fadeIn(tween(180)),
                exit = shrinkHorizontally(tween(200)) + fadeOut(tween(140)),
            ) {
                Row(Modifier.fillMaxHeight()) {
                    Box(Modifier.width(316.dp).fillMaxHeight()) {
                        AnimatedContent(
                            targetState = workspace.showFoldersInTwoPane,
                            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                            label = "twoPaneLeft",
                        ) { showingFolders ->
                            CompositionLocalProvider(LocalIsTop provides false) {
                                if (showingFolders) {
                                    FoldersScreen(
                                        nav = nav,
                                        embedded = true,
                                        selectedRef = workspace.selectedFolderRef,
                                        showBottomBar = true,
                                        onSelectFolder = { ref, title -> workspace.selectFolder(ref, title) },
                                        onCompose = { workspace.openNewNote() },
                                        onOpenSearchNote = { id, fid, q -> workspace.openNote(id, fid, q) },
                                    )
                                } else {
                                    key(workspace.selectedFolderRef.key) {
                                        NotesScreen(
                                            route = Route.Notes(workspace.selectedFolderRef, workspace.selectedFolderTitle),
                                            nav = nav,
                                            embedded = true,
                                            activeNoteId = workspace.activeEditor?.noteId,
                                            onBackToFolders = { workspace.showFoldersInTwoPane = true },
                                            onOpenNote = { n -> workspace.openNote(n.id, n.folderId) },
                                    onOpenSearchNote = { id, fid, q -> workspace.openNote(id, fid, q) },
                                            onComposeNote = { fid, locked -> workspace.openNewNote(fid, locked) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Box(Modifier.width(0.6.dp).fillMaxHeight().background(c.separator))
                }
            }
        }

        // ── 右侧主编辑区（占满剩余全部宽度，内置 740dp 舒适阅读行宽） ──
        Box(Modifier.weight(1f).fillMaxHeight().background(c.editorBg)) {
            val active = workspace.activeEditor
            if (active != null) {
                CompositionLocalProvider(LocalIsTop provides true) {
                    key(active.key) {
                        EditorScreen(
                            route = active,
                            nav = nav,
                            embedded = true,
                            focusModeActive = workspace.focusWritingMode,
                            onToggleFocusMode = { workspace.focusWritingMode = !workspace.focusWritingMode },
                            onNoteIdAssigned = { assignedId ->
                                if (workspace.activeEditor?.token == active.token && workspace.activeEditor?.noteId == null) {
                                    workspace.activeEditor = active.copy(noteId = assignedId)
                                }
                            },
                            onTrashed = {
                                val next = notesInFolder.orEmpty()
                                    .firstOrNull { it.id != active.noteId && (!it.locked || PrivacyLock.unlocked) }
                                workspace.activeEditor = next?.let { Route.Editor(it.id, it.folderId) }
                            },
                            onNewNote = { fid, locked -> workspace.openNewNote(fid, locked) },
                        )
                    }
                }
            } else {
                TabletEmptyDetail(
                    focusModeActive = workspace.focusWritingMode,
                    onToggleFocusMode = { workspace.focusWritingMode = !workspace.focusWritingMode },
                    onNewNote = { workspace.openNewNote() },
                )
            }
        }
    }
}

@Composable
private fun TabletEmptyDetail(
    focusModeActive: Boolean,
    onToggleFocusMode: () -> Unit,
    onNewNote: () -> Unit,
) {
    val c = LocalIos.current
    Box(Modifier.fillMaxSize().background(c.editorBg)) {
        Box(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            GlassCircle(Ic.Sidebar, tint = if (focusModeActive) c.tint else c.label, onClick = onToggleFocusMode)
        }
        Column(
            Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(c.tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Ic.Compose, c.tint, 30.dp)
            }
            Spacer(Modifier.height(16.dp))
            T("选择一篇备忘录开始阅读或编辑", size = 17.sp, weight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            T("或者立即创建一条新的备忘录", size = 14.sp, color = c.secondary)
            Spacer(Modifier.height(20.dp))
            Box(
                Modifier
                    .pressScale(scale = 0.96f, onClick = onNewNote)
                    .clip(CircleShape)
                    .background(c.tint)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            ) {
                T("新建备忘录", size = 15.5.sp, weight = FontWeight.SemiBold, color = c.onTint)
            }
        }
    }
}
