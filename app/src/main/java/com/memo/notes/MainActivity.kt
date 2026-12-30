package com.memo.notes

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.memo.notes.core.AppExecutors
import com.memo.notes.core.GpuRenderer
import com.memo.notes.data.FolderRef
import com.memo.notes.data.NotesDb
import com.memo.notes.doc.DocCodec
import com.memo.notes.doc.RichTextImporter
import com.memo.notes.security.PrivacyLock
import com.memo.notes.ui.NavHost
import com.memo.notes.ui.Navigator
import com.memo.notes.ui.Route
import com.memo.notes.ui.TabletWorkspace
import com.memo.notes.ui.TabletWorkspaceState
import com.memo.notes.ui.components.PostUpdateSheet
import com.memo.notes.ui.editor.EditorScreen
import com.memo.notes.ui.folders.FoldersScreen
import com.memo.notes.ui.notes.NotesScreen
import com.memo.notes.ui.theme.MemoTheme
import com.memo.notes.update.AppChangelog
import com.memo.notes.widget.MemoWidgetStore
import kotlinx.coroutines.withContext

private data class WidgetNavEvent(
    val seq: Long,
    val action: String,
    val noteId: Long,
    val folderId: Long,
    val folderName: String,
)

class MainActivity : ComponentActivity() {
    private var shareEvent by mutableStateOf<Pair<Long, Intent>?>(null)
    private var shareSeq = 0L
    private var widgetEvent by mutableStateOf<WidgetNavEvent?>(null)
    private var widgetSeq = 0L
    private var displayListenerHandle: AutoCloseable? = null

    private fun enqueueIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val wAction = intent.getStringExtra(MemoWidgetStore.EXTRA_WIDGET_ACTION)
        if (!wAction.isNullOrBlank()) {
            widgetEvent = WidgetNavEvent(
                seq = ++widgetSeq,
                action = wAction,
                noteId = intent.getLongExtra(MemoWidgetStore.EXTRA_NOTE_ID, -1L),
                folderId = intent.getLongExtra(MemoWidgetStore.EXTRA_FOLDER_ID, NotesDb.DEFAULT_FOLDER_ID),
                folderName = intent.getStringExtra(MemoWidgetStore.EXTRA_FOLDER_NAME).orEmpty(),
            )
            return
        }
        if (RichTextImporter.isShareIntent(intent)) {
            shareEvent = (++shareSeq) to intent
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        GpuRenderer.applyToWindow(this)
        displayListenerHandle = GpuRenderer.registerDisplayListener(this)
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
        }
        enqueueIncomingIntent(intent)
        setContent {
            val dark = isSystemInDarkTheme()
            DisposableEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            MemoTheme {
                val nav = remember { Navigator() }
                val workspace = remember { TabletWorkspaceState() }

                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val isTabletPane = maxWidth >= 680.dp
                    var prevTabletPane by remember { mutableStateOf<Boolean?>(null) }

                    // 旋转屏幕或分屏缩放时，在手机单栈与平板多栏之间无缝同步当前文件夹与编辑中的备忘录
                    LaunchedEffect(isTabletPane) {
                        val prev = prevTabletPane
                        if (prev != null && prev != isTabletPane) {
                            if (isTabletPane) workspace.syncFromNavigator(nav)
                            else workspace.syncToNavigator(nav)
                        }
                        prevTabletPane = isTabletPane
                    }

                    // 处理外部应用系统分享导入
                    val pendingShare = shareEvent
                    LaunchedEffect(pendingShare) {
                        val ev = pendingShare ?: return@LaunchedEffect
                        val (_, shareIntent) = ev
                        val app = NotesApp.instance
                        val doc = withContext(AppExecutors.io) {
                            RichTextImporter.fromShareIntent(this@MainActivity, shareIntent, app.attachments)
                        }
                        val savedId = if (doc != null && !doc.isBlank) {
                            val encoded = withContext(AppExecutors.cpu) { DocCodec.encode(doc) }
                            withContext(AppExecutors.io) {
                                app.repo.save(
                                    id = null,
                                    folderId = NotesDb.DEFAULT_FOLDER_ID,
                                    doc = doc,
                                    body = encoded,
                                    touch = true,
                                )
                            }
                        } else null
                        setIntent(Intent(Intent.ACTION_MAIN))
                        if (savedId != null) {
                            val route = Route.Editor(savedId, NotesDb.DEFAULT_FOLDER_ID)
                            if (isTabletPane) {
                                workspace.selectFolder(FolderRef.All, "全部备忘录")
                                workspace.activeEditor = route
                            } else {
                                nav.openSharedNote(route)
                            }
                            Toast.makeText(this@MainActivity, "已接收分享内容并保存为备忘录", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this@MainActivity, "未读取到可导入的分享内容", Toast.LENGTH_SHORT).show()
                        }
                        if (shareEvent?.first == ev.first) shareEvent = null
                    }

                    // 处理桌面小组件深链（直达新建 / 直达指定备忘录 / 直达文件夹）
                    val pendingWidget = widgetEvent
                    LaunchedEffect(pendingWidget) {
                        val ev = pendingWidget ?: return@LaunchedEffect
                        setIntent(Intent(Intent.ACTION_MAIN))
                        when (ev.action) {
                            MemoWidgetStore.ACTION_NEW_NOTE -> {
                                val fid = if (ev.folderId > 0L) ev.folderId else NotesDb.DEFAULT_FOLDER_ID
                                if (isTabletPane) {
                                    workspace.openNewNote(fid, locked = false)
                                } else {
                                    nav.openSharedNote(Route.Editor(null, fid))
                                }
                            }
                            MemoWidgetStore.ACTION_OPEN_NOTE -> {
                                if (ev.noteId > 0L) {
                                    val fid = if (ev.folderId > 0L) ev.folderId else NotesDb.DEFAULT_FOLDER_ID
                                    if (isTabletPane) {
                                        workspace.openNote(ev.noteId, fid)
                                    } else {
                                        nav.openSharedNote(Route.Editor(ev.noteId, fid))
                                    }
                                }
                            }
                            MemoWidgetStore.ACTION_OPEN_FOLDER -> {
                                val ref = if (ev.folderId > 0L) FolderRef.Id(ev.folderId) else FolderRef.All
                                val title = ev.folderName.ifBlank { if (ref == FolderRef.All) "全部备忘录" else "备忘录" }
                                if (isTabletPane) {
                                    workspace.selectFolder(ref, title)
                                } else {
                                    nav.openFolder(Route.Notes(ref, title))
                                }
                            }
                        }
                        if (widgetEvent?.seq == ev.seq) widgetEvent = null
                    }

                    if (isTabletPane) {
                        TabletWorkspace(maxWidth = maxWidth, nav = nav, workspace = workspace)
                    } else {
                        NavHost(nav) { route ->
                            when (route) {
                                Route.Folders -> FoldersScreen(nav)
                                is Route.Notes -> NotesScreen(route, nav)
                                is Route.Editor -> EditorScreen(route, nav)
                            }
                        }
                    }

                    // 每次版本更新后首次启动自动弹出「更新内容 + 请开发者喝杯咖啡 ☕」弹窗
                    AppChangelog.pendingSheet?.let { info ->
                        PostUpdateSheet(
                            info = info,
                            onDismiss = { AppChangelog.markSeen(this@MainActivity) },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        enqueueIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        GpuRenderer.applyToWindow(this)
        PrivacyLock.onAppResume()
        com.memo.notes.sync.WebDavSyncManager.triggerOnForeground()
        com.memo.notes.backup.BackupManager.checkDueOnForeground(this)
        com.memo.notes.update.AppUpdateManager.onAppResume(this)
    }

    override fun onStop() {
        super.onStop()
        PrivacyLock.onAppStop()
    }

    override fun onDestroy() {
        displayListenerHandle?.close()
        displayListenerHandle = null
        super.onDestroy()
    }
}
