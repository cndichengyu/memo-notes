package com.memo.notes.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.memo.notes.NotesApp
import com.memo.notes.R
import com.memo.notes.core.AppExecutors
import com.memo.notes.core.GpuRenderer
import com.memo.notes.data.Folder
import com.memo.notes.data.NoteSummary
import com.memo.notes.ui.Dates
import com.memo.notes.ui.components.GlassCircle
import com.memo.notes.ui.components.GroupedRow
import com.memo.notes.ui.components.Ic
import com.memo.notes.ui.components.Icon
import com.memo.notes.ui.components.SectionHeader
import com.memo.notes.ui.components.T
import com.memo.notes.ui.components.groupShape
import com.memo.notes.ui.theme.LocalIos
import com.memo.notes.ui.theme.MemoTheme
import kotlinx.coroutines.withContext

/**
 * 桌面小组件配置页（同时服务「备忘录列表」与「快速便签」两类小组件）：
 * - 列表小组件：选择「全部备忘录」或任意自定义文件夹；
 * - 单篇小组件：选择「自动展示最新/置顶备忘录」或固定展示某篇普通备忘录（严格过滤隐私笔记）。
 */
class WidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        GpuRenderer.applyToWindow(this)
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
        }

        val appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        setResult(RESULT_CANCELED)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val mgr = AppWidgetManager.getInstance(this)
        val info = mgr.getAppWidgetInfo(appWidgetId)
        val isSingleWidget = info?.provider?.className == MemoSingleWidgetProvider::class.java.name

        setContent {
            val dark = isSystemInDarkTheme()
            DisposableEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            MemoTheme {
                val c = LocalIos.current
                val repo = NotesApp.instance.repo
                val scope = rememberCoroutineScope()
                val folders by produceState<List<Folder>>(emptyList()) {
                    value = withContext(AppExecutors.io) { repo.queryWidgetFolders() }
                }
                val notes by produceState<List<NoteSummary>>(emptyList()) {
                    value = if (isSingleWidget) {
                        withContext(AppExecutors.io) { repo.queryWidgetNotes(MemoWidgetStore.FOLDER_ALL, limit = 80) }
                    } else emptyList()
                }
                val currentFolderId = MemoWidgetStore.getFolderId(this, appWidgetId)
                val currentNoteId = MemoWidgetStore.getNoteId(this, appWidgetId)

                fun confirmListFolder(folderId: Long) {
                    MemoWidgetStore.setFolderId(this, appWidgetId, folderId)
                    scope.launch {
                        withContext(AppExecutors.io) {
                            MemoListWidgetProvider.updateOne(this@WidgetConfigActivity, mgr, appWidgetId)
                            mgr.notifyAppWidgetViewDataChanged(intArrayOf(appWidgetId), R.id.widget_list_view)
                        }
                        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
                        finish()
                    }
                }

                fun confirmSingleNote(noteId: Long) {
                    MemoWidgetStore.setNoteId(this, appWidgetId, noteId)
                    scope.launch {
                        withContext(AppExecutors.io) {
                            MemoSingleWidgetProvider.updateOne(this@WidgetConfigActivity, mgr, appWidgetId)
                        }
                        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
                        finish()
                    }
                }

                Box(
                    Modifier
                        .fillMaxSize()
                        .background(c.groupedBg)
                        .statusBarsPadding()
                        .navigationBarsPadding(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                            T(
                                text = if (isSingleWidget) "选择快速便签内容" else "选择小组件文件夹",
                                size = 18.sp,
                                weight = FontWeight.SemiBold,
                                modifier = Modifier.align(Alignment.Center),
                            )
                            GlassCircle(
                                icon = Ic.Xmark,
                                size = 38.dp,
                                iconSize = 17.dp,
                                modifier = Modifier.align(Alignment.CenterEnd),
                                onClick = { finish() },
                            )
                        }

                        if (!isSingleWidget) {
                            val totalCount = folders.sumOf { it.count }
                            val rows = listOf(Folder(MemoWidgetStore.FOLDER_ALL, "全部备忘录", totalCount)) + folders
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            ) {
                                item { SectionHeader("展示文件夹") }
                                itemsIndexed(rows, key = { _, f -> f.id }) { i, f ->
                                    val first = i == 0
                                    val last = i == rows.lastIndex
                                    Box(Modifier.clip(groupShape(first, last))) {
                                        GroupedRow(
                                            first = first,
                                            last = last,
                                            modifier = Modifier.heightIn(min = 56.dp),
                                            separatorStart = 60.dp,
                                            onClick = { confirmListFolder(f.id) },
                                        ) {
                                            Icon(Ic.Folder, c.tint, 24.dp)
                                            Spacer(Modifier.width(14.dp))
                                            T(f.name, size = 16.5.sp, modifier = Modifier.weight(1f), maxLines = 1)
                                            T("${f.count}", size = 15.sp, color = c.secondary)
                                            if (f.id == currentFolderId) {
                                                Spacer(Modifier.width(10.dp))
                                                Icon(Ic.Check, c.tint, 18.dp)
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            ) {
                                item { SectionHeader("自动展示") }
                                item {
                                    Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                                        GroupedRow(
                                            first = true,
                                            last = true,
                                            modifier = Modifier.heightIn(min = 58.dp),
                                            onClick = { confirmSingleNote(MemoWidgetStore.NOTE_AUTO) },
                                        ) {
                                            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                                                T("自动展示最新 / 置顶备忘录", size = 16.sp, weight = FontWeight.Medium)
                                                T("随编辑与置顶实时更新，隐私笔记不会显示在桌面", size = 12.sp, color = c.secondary)
                                            }
                                            if (currentNoteId == MemoWidgetStore.NOTE_AUTO) {
                                                Spacer(Modifier.width(10.dp))
                                                Icon(Ic.Check, c.tint, 18.dp)
                                            }
                                        }
                                    }
                                }
                                if (notes.isNotEmpty()) {
                                    item { SectionHeader("固定单篇备忘录") }
                                    itemsIndexed(notes, key = { _, n -> n.id }) { i, n ->
                                        val first = i == 0
                                        val last = i == notes.lastIndex
                                        Box(Modifier.clip(groupShape(first, last))) {
                                            GroupedRow(
                                                first = first,
                                                last = last,
                                                modifier = Modifier.heightIn(min = 58.dp),
                                                onClick = { confirmSingleNote(n.id) },
                                            ) {
                                                Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                                                    T(n.title.ifBlank { "新备忘录" }, size = 16.sp, weight = FontWeight.SemiBold, maxLines = 1)
                                                    Spacer(Modifier.height(2.dp))
                                                    T(
                                                        "${Dates.rowLabel(n.modified)}  ${n.snippet.ifBlank { "无附加文本" }}",
                                                        size = 13.sp,
                                                        color = c.secondary,
                                                        maxLines = 1,
                                                    )
                                                }
                                                if (n.id == currentNoteId) {
                                                    Spacer(Modifier.width(10.dp))
                                                    Icon(Ic.Check, c.tint, 18.dp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
