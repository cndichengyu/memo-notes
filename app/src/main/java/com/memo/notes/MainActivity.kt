package com.memo.notes

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.memo.notes.security.PrivacyLock
import com.memo.notes.ui.NavHost
import com.memo.notes.ui.Navigator
import com.memo.notes.ui.Route
import com.memo.notes.ui.editor.EditorScreen
import com.memo.notes.ui.folders.FoldersScreen
import com.memo.notes.ui.notes.NotesScreen
import com.memo.notes.ui.theme.MemoTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
        }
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
                NavHost(nav) { route ->
                    when (route) {
                        Route.Folders -> FoldersScreen(nav)
                        is Route.Notes -> NotesScreen(route, nav)
                        is Route.Editor -> EditorScreen(route, nav)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        PrivacyLock.onAppResume()
        com.memo.notes.sync.WebDavSyncManager.triggerOnForeground()
        com.memo.notes.update.AppUpdateManager.onAppResume(this)
    }

    override fun onStop() {
        super.onStop()
        PrivacyLock.onAppStop()
    }
}
