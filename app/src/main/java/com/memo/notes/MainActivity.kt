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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.memo.notes.core.AppExecutors
import com.memo.notes.core.GpuRenderer
import com.memo.notes.data.NotesDb
import com.memo.notes.doc.DocCodec
import com.memo.notes.doc.RichTextImporter
import com.memo.notes.security.PrivacyLock
import com.memo.notes.ui.NavHost
import com.memo.notes.ui.Navigator
import com.memo.notes.ui.Route
import com.memo.notes.ui.components.PostUpdateSheet
import com.memo.notes.ui.editor.EditorScreen
import com.memo.notes.ui.folders.FoldersScreen
import com.memo.notes.ui.notes.NotesScreen
import com.memo.notes.ui.theme.MemoTheme
import com.memo.notes.update.AppChangelog
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var shareEvent by mutableStateOf<Pair<Long, Intent>?>(null)
    private var shareSeq = 0L
    private var displayListenerHandle: AutoCloseable? = null

    private fun enqueueShare(intent: Intent?) {
        if (RichTextImporter.isShareIntent(intent) && intent != null) {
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
        enqueueShare(intent)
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
                val pending = shareEvent
                LaunchedEffect(pending) {
                    val ev = pending ?: return@LaunchedEffect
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
                        nav.openSharedNote(Route.Editor(savedId, NotesDb.DEFAULT_FOLDER_ID))
                        Toast.makeText(this@MainActivity, "已接收分享内容并保存为备忘录", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@MainActivity, "未读取到可导入的分享内容", Toast.LENGTH_SHORT).show()
                    }
                    if (shareEvent?.first == ev.first) shareEvent = null
                }
                NavHost(nav) { route ->
                    when (route) {
                        Route.Folders -> FoldersScreen(nav)
                        is Route.Notes -> NotesScreen(route, nav)
                        is Route.Editor -> EditorScreen(route, nav)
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        enqueueShare(intent)
    }

    override fun onResume() {
        super.onResume()
        GpuRenderer.applyToWindow(this)
        PrivacyLock.onAppResume()
        com.memo.notes.sync.WebDavSyncManager.triggerOnForeground()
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
