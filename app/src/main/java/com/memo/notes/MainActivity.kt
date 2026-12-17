package com.memo.notes

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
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
        window.isNavigationBarContrastEnforced = false
        setContent {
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
}
