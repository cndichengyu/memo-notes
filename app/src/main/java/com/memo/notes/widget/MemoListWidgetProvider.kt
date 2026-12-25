package com.memo.notes.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import com.memo.notes.NotesApp
import com.memo.notes.R
import com.memo.notes.core.AppExecutors
import com.memo.notes.data.NotesDb
import kotlinx.coroutines.launch

/** iOS 风格「备忘录列表」桌面小组件（支持文件夹筛选、滚动浏览、直达编辑与一键新建） */
class MemoListWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        val ctx = context.applicationContext
        NotesApp.instance.appScope.launch(AppExecutors.io) {
            try {
                for (id in appWidgetIds) {
                    updateOne(ctx, appWidgetManager, id)
                }
                appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.widget_list_view)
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
            val folderId = MemoWidgetStore.getFolderId(ctx, appWidgetId)
            val header = repo.queryWidgetFolderHeader(folderId)
            val targetNewFolder = if (header.resolvedFolderId > 0L) header.resolvedFolderId else NotesDb.DEFAULT_FOLDER_ID

            val views = RemoteViews(ctx.packageName, R.layout.widget_list)
            views.setTextViewText(R.id.widget_folder_title, header.name)
            views.setTextViewText(R.id.widget_count, if (header.count > 0) "${header.count}" else "")

            val openFolderIntent = MemoWidgetStore.openFolderIntent(ctx, header.resolvedFolderId, header.name)
            views.setOnClickPendingIntent(
                R.id.widget_header,
                MemoWidgetStore.activityPendingIntent(ctx, 10_000 + appWidgetId, openFolderIntent),
            )

            val composeIntent = MemoWidgetStore.newNoteIntent(ctx, targetNewFolder)
            views.setOnClickPendingIntent(
                R.id.widget_compose_btn,
                MemoWidgetStore.activityPendingIntent(ctx, 20_000 + appWidgetId, composeIntent),
            )

            val serviceIntent = Intent(ctx, MemoListWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                // 不同 widgetId 区分不同文件夹筛选条件，避免 Launcher 复用 RemoteViewsFactory
                data = Uri.parse("memo-widget://list/$appWidgetId/$folderId")
            }
            @Suppress("DEPRECATION")
            views.setRemoteAdapter(R.id.widget_list_view, serviceIntent)
            views.setEmptyView(R.id.widget_list_view, R.id.widget_empty_view)
            views.setPendingIntentTemplate(
                R.id.widget_list_view,
                MemoWidgetStore.templatePendingIntent(ctx, 30_000 + appWidgetId),
            )

            mgr.updateAppWidget(appWidgetId, views)
        }
    }
}
