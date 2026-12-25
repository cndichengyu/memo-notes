package com.memo.notes.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.memo.notes.NotesApp
import com.memo.notes.R
import com.memo.notes.data.NoteSummary
import com.memo.notes.ui.Dates

/** 桌面列表小组件的 RemoteViewsFactory：只加载未锁定、未删除的普通备忘录 */
class MemoListWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        return MemoListFactory(applicationContext, appWidgetId)
    }

    private class MemoListFactory(
        private val context: Context,
        private val appWidgetId: Int,
    ) : RemoteViewsFactory {

        private var items: List<NoteSummary> = emptyList()

        override fun onCreate() = Unit

        override fun onDataSetChanged() {
            val folderId = MemoWidgetStore.getFolderId(context, appWidgetId)
            items = runCatching {
                NotesApp.instance.repo.queryWidgetNotes(folderId, limit = 25)
            }.getOrDefault(emptyList())
        }

        override fun onDestroy() {
            items = emptyList()
        }

        override fun getCount(): Int = items.size

        override fun getViewAt(position: Int): RemoteViews {
            val rv = RemoteViews(context.packageName, R.layout.widget_list_item)
            val note = items.getOrNull(position) ?: return rv
            rv.setTextViewText(R.id.widget_item_title, note.title.ifBlank { "新备忘录" })
            rv.setTextViewText(R.id.widget_item_date, Dates.rowLabel(note.modified))
            rv.setTextViewText(R.id.widget_item_snippet, note.snippet.ifBlank { "无附加文本" })
            rv.setViewVisibility(R.id.widget_item_pin, if (note.pinned) View.VISIBLE else View.GONE)

            val fillIn = Intent().apply {
                putExtra(MemoWidgetStore.EXTRA_WIDGET_ACTION, MemoWidgetStore.ACTION_OPEN_NOTE)
                putExtra(MemoWidgetStore.EXTRA_NOTE_ID, note.id)
                putExtra(MemoWidgetStore.EXTRA_FOLDER_ID, note.folderId)
            }
            rv.setOnClickFillInIntent(R.id.widget_item_root, fillIn)
            return rv
        }

        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount(): Int = 1
        override fun getItemId(position: Int): Long = items.getOrNull(position)?.id ?: position.toLong()
        override fun hasStableIds(): Boolean = true
    }
}
