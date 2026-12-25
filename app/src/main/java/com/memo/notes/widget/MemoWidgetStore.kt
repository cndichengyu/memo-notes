package com.memo.notes.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import com.memo.notes.MainActivity
import com.memo.notes.NotesApp
import com.memo.notes.R
import com.memo.notes.core.AppExecutors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 桌面小组件深链参数与每实例配置持久化 */
object MemoWidgetStore {
    const val EXTRA_WIDGET_ACTION = "memo_widget_action"
    const val ACTION_OPEN_NOTE = "open_note"
    const val ACTION_OPEN_FOLDER = "open_folder"
    const val ACTION_NEW_NOTE = "new_note"
    const val EXTRA_NOTE_ID = "memo_widget_note_id"
    const val EXTRA_FOLDER_ID = "memo_widget_folder_id"
    const val EXTRA_FOLDER_NAME = "memo_widget_folder_name"

    /** folderId = -1 表示展示「全部备忘录」 */
    const val FOLDER_ALL = -1L
    /** noteId = -1 表示自动展示最新/置顶的非锁定备忘录 */
    const val NOTE_AUTO = -1L

    private const val PREFS = "memo_widgets"
    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getFolderId(context: Context, appWidgetId: Int): Long =
        prefs(context).getLong("list_folder_$appWidgetId", FOLDER_ALL)

    fun setFolderId(context: Context, appWidgetId: Int, folderId: Long) {
        prefs(context).edit().putLong("list_folder_$appWidgetId", folderId).apply()
    }

    fun getNoteId(context: Context, appWidgetId: Int): Long =
        prefs(context).getLong("single_note_$appWidgetId", NOTE_AUTO)

    fun setNoteId(context: Context, appWidgetId: Int, noteId: Long) {
        prefs(context).edit().putLong("single_note_$appWidgetId", noteId).apply()
    }

    fun deleteConfig(context: Context, appWidgetId: Int) {
        prefs(context).edit()
            .remove("list_folder_$appWidgetId")
            .remove("single_note_$appWidgetId")
            .apply()
    }

    fun activityPendingIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(context, requestCode, intent, flags)
    }

    fun templatePendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = "com.memo.notes.ACTION_WIDGET_ITEM"
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val mutFlag = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutFlag)
    }

    fun newNoteIntent(context: Context, folderId: Long): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = "com.memo.notes.ACTION_WIDGET_NEW_$folderId"
            putExtra(EXTRA_WIDGET_ACTION, ACTION_NEW_NOTE)
            putExtra(EXTRA_FOLDER_ID, folderId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

    fun openFolderIntent(context: Context, folderId: Long, folderName: String): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = "com.memo.notes.ACTION_WIDGET_FOLDER_$folderId"
            putExtra(EXTRA_WIDGET_ACTION, ACTION_OPEN_FOLDER)
            putExtra(EXTRA_FOLDER_ID, folderId)
            putExtra(EXTRA_FOLDER_NAME, folderName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

    fun openNoteIntent(context: Context, noteId: Long, folderId: Long): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = "com.memo.notes.ACTION_WIDGET_NOTE_$noteId"
            putExtra(EXTRA_WIDGET_ACTION, ACTION_OPEN_NOTE)
            putExtra(EXTRA_NOTE_ID, noteId)
            putExtra(EXTRA_FOLDER_ID, folderId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
}

/** 备忘录数据变动时防抖异步刷新所有桌面小组件（列表 + 单篇），避免高频输入反复打扰桌面进程 */
object MemoWidgetUpdater {
    private var job: Job? = null

    fun scheduleRefresh(context: Context, immediate: Boolean = false) {
        val ctx = context.applicationContext
        val app = runCatching { NotesApp.instance }.getOrNull() ?: return
        job?.cancel()
        job = app.appScope.launch(AppExecutors.io) {
            if (!immediate) delay(280L)
            refreshNow(ctx)
        }
    }

    fun refreshNow(context: Context) {
        val ctx = context.applicationContext
        val mgr = AppWidgetManager.getInstance(ctx) ?: return
        val listIds = mgr.getAppWidgetIds(ComponentName(ctx, MemoListWidgetProvider::class.java))
        if (listIds.isNotEmpty()) {
            for (id in listIds) {
                MemoListWidgetProvider.updateOne(ctx, mgr, id)
            }
            mgr.notifyAppWidgetViewDataChanged(listIds, R.id.widget_list_view)
        }
        val singleIds = mgr.getAppWidgetIds(ComponentName(ctx, MemoSingleWidgetProvider::class.java))
        if (singleIds.isNotEmpty()) {
            for (id in singleIds) {
                MemoSingleWidgetProvider.updateOne(ctx, mgr, id)
            }
        }
    }
}
