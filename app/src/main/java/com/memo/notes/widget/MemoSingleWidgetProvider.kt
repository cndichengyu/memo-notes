package com.memo.notes.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.memo.notes.NotesApp
import com.memo.notes.R
import com.memo.notes.core.AppExecutors
import com.memo.notes.data.NotesDb
import com.memo.notes.doc.DocCodec
import com.memo.notes.editor.DocSpannable
import com.memo.notes.ui.Dates
import kotlinx.coroutines.launch

/** iOS 风格「快速便签」单篇桌面小组件（支持自动追踪置顶/最新笔记或固定单篇，完整显示清单勾选符号） */
class MemoSingleWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        val ctx = context.applicationContext
        NotesApp.instance.appScope.launch(AppExecutors.io) {
            try {
                for (id in appWidgetIds) {
                    updateOne(ctx, appWidgetManager, id)
                }
            } finally {
                pending.finish()
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        for (id in appWidgetIds) MemoWidgetStore.deleteConfig(context, id)
    }

    companion object {
        fun updateOne(context: Context, mgr: AppWidgetManager, appWidgetId: Int) {
            val ctx = context.applicationContext
            val repo = NotesApp.instance.repo
            val configuredNoteId = MemoWidgetStore.getNoteId(ctx, appWidgetId)
            val data = repo.queryWidgetSingleNote(configuredNoteId)

            val views = RemoteViews(ctx.packageName, R.layout.widget_single)
            if (data == null) {
                val emptyTitle = if (configuredNoteId > 0L) "备忘录已锁定或删除" else "备忘录"
                val emptyBody = if (configuredNoteId > 0L) {
                    "该备忘录已移入隐私笔记或回收站。长按小组件可重新选择展示内容。"
                } else {
                    "轻触这里开始记录想法、清单或待办事项"
                }
                views.setTextViewText(R.id.widget_single_title, emptyTitle)
                views.setTextViewText(R.id.widget_single_body, emptyBody)
                views.setTextViewText(R.id.widget_single_meta, "点击新建备忘录")
                val newIntent = MemoWidgetStore.newNoteIntent(ctx, NotesDb.DEFAULT_FOLDER_ID)
                val pi = MemoWidgetStore.activityPendingIntent(ctx, 40_000 + appWidgetId, newIntent)
                views.setOnClickPendingIntent(R.id.widget_single_root, pi)
                views.setOnClickPendingIntent(R.id.widget_single_compose, pi)
            } else {
                val doc = DocCodec.decode(data.body)
                val shareLines = DocSpannable.toShareText(doc).lines()
                val title = data.title.ifBlank { shareLines.firstOrNull { it.isNotBlank() } ?: "新备忘录" }
                val bodyPreview = buildPreviewBody(title, shareLines)
                val meta = buildString {
                    if (data.pinned) append("置顶 · ")
                    append(Dates.rowLabel(data.modified))
                    if (!data.folderName.isNullOrBlank()) append(" · ").append(data.folderName)
                }

                views.setTextViewText(R.id.widget_single_title, title)
                views.setTextViewText(R.id.widget_single_body, bodyPreview.ifBlank { "无附加文本" })
                views.setTextViewText(R.id.widget_single_meta, meta)

                val openIntent = MemoWidgetStore.openNoteIntent(ctx, data.id, data.folderId)
                val openPi = MemoWidgetStore.activityPendingIntent(ctx, 50_000 + appWidgetId, openIntent)
                views.setOnClickPendingIntent(R.id.widget_single_header, openPi)
                views.setOnClickPendingIntent(R.id.widget_single_body_wrap, openPi)

                val composeIntent = MemoWidgetStore.newNoteIntent(ctx, data.folderId)
                views.setOnClickPendingIntent(
                    R.id.widget_single_compose,
                    MemoWidgetStore.activityPendingIntent(ctx, 60_000 + appWidgetId, composeIntent),
                )
            }

            mgr.updateAppWidget(appWidgetId, views)
        }

        private fun buildPreviewBody(title: String, lines: List<String>): String {
            if (lines.isEmpty()) return ""
            val nonEmpty = lines.map { it.trimEnd() }.filter { it.isNotBlank() }
            if (nonEmpty.isEmpty()) return ""
            val first = nonEmpty.first()
            val rest = if (first == title || first.removePrefix("• ").removePrefix("- ") == title) {
                nonEmpty.drop(1)
            } else {
                nonEmpty
            }
            return (if (rest.isNotEmpty()) rest else nonEmpty).take(8).joinToString("\n")
        }
    }
}
