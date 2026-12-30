package com.memo.notes

import android.app.Application
import com.memo.notes.core.AppExecutors
import com.memo.notes.data.AttachmentStore
import com.memo.notes.data.NotesDb
import com.memo.notes.data.NotesRepository
import com.memo.notes.doc.CharKind
import com.memo.notes.doc.CharRun
import com.memo.notes.doc.DocCodec
import com.memo.notes.doc.ListKind
import com.memo.notes.doc.NoteDoc
import com.memo.notes.doc.ParaAttrs
import com.memo.notes.doc.ParaStyle
import com.memo.notes.update.AppChangelog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class NotesApp : Application() {
    lateinit var repo: NotesRepository
        private set
    lateinit var attachments: AttachmentStore
        private set

    /** 比页面活得久的后台任务（使用多核计算线程池，避免阻塞 UI 线程） */
    val appScope = CoroutineScope(SupervisorJob() + AppExecutors.cpu)

    val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        com.memo.notes.editor.AppFonts.init(this)
        com.memo.notes.security.PrivacyLock.init(this)
        com.memo.notes.ui.components.LiquidGlass.init(this)
        com.memo.notes.update.AppUpdateManager.init(this)
        com.memo.notes.backup.BackupManager.init(this)
        AppChangelog.checkOnAppStart(this)
        repo = NotesRepository(this)
        repo.onLocalMutation = { com.memo.notes.sync.WebDavSyncManager.notifyLocalChange() }
        attachments = AttachmentStore(this)
        // WebDAV 凭据加载涉及 AndroidKeyStore IPC，在后台 IO 线程异步初始化
        com.memo.notes.sync.WebDavSyncManager.init(this)
        appScope.launch(AppExecutors.io) {
            attachments.ensureDir()
            repo.purgeOldTrash()
            attachments.gc(repo.referencedFiles())
            if (!prefs.getBoolean("seeded", false)) {
                val existing = repo.noteCount()
                if (existing == 0) seedWelcome()
                prefs.edit().putBoolean("seeded", true).apply()
                AppChangelog.finishInitialCheck(this@NotesApp, hadExistingNotes = existing > 0)
            }
            com.memo.notes.update.AppUpdateManager.cleanupOldApks(this@NotesApp)
            com.memo.notes.update.AppUpdateManager.checkOnStartupIfEnabled(this@NotesApp)
        }
    }

    /** 首次启动的示例备忘录，展示各类格式 */
    private suspend fun seedWelcome() {
        val lines = listOf(
            "欢迎使用备忘录" to ParaAttrs.TITLE,
            "一、富文本格式一览" to ParaAttrs(style = ParaStyle.HEADING),
            "点按键盘上方的 Aa 打开格式面板，可以设置标题、小标题、副标题、正文和等宽字体。" to ParaAttrs.BODY,
            "支持粗体、斜体、下划线、删除线，以及紫粉橙绿蓝五种颜色和高亮。" to ParaAttrs.BODY,
            "列表与清单" to ParaAttrs(style = ParaStyle.SUBHEADING),
            "项目符号列表" to ParaAttrs(list = ListKind.BULLET),
            "短横线列表" to ParaAttrs(list = ListKind.DASH),
            "编号列表会自动编号" to ParaAttrs(list = ListKind.NUMBER),
            "第二项" to ParaAttrs(list = ListKind.NUMBER),
            "点按圆圈勾选清单项" to ParaAttrs(list = ListKind.CHECK, checked = true),
            "未完成的事项" to ParaAttrs(list = ListKind.CHECK),
            "“块引用”会在左侧显示一条竖线。" to ParaAttrs(quote = true),
            "在行首输入 “- ”、“* ” 或 “1. ” 会自动变成列表。" to ParaAttrs.BODY,
            "表情使用 Fluent 渐变风格 😀🎉👍🏻❤️ 1️⃣ ✅ 📝（可在设置中切换系统字体与表情）" to ParaAttrs.BODY,
        )
        val text = lines.joinToString("\n") { it.first }
        fun range(sub: String): Pair<Int, Int> { val i = text.indexOf(sub); return i to i + sub.length }
        val runs = ArrayList<CharRun>()
        range("粗体").let { runs += CharRun(CharKind.BOLD, it.first, it.second) }
        range("斜体").let { runs += CharRun(CharKind.ITALIC, it.first, it.second) }
        range("下划线").let { runs += CharRun(CharKind.UNDERLINE, it.first, it.second) }
        range("删除线").let { runs += CharRun(CharKind.STRIKE, it.first, it.second) }
        range("紫粉橙绿蓝五种颜色").let { runs += CharRun(CharKind.COLOR, it.first, it.second, 0) }
        range("高亮").let { runs += CharRun(CharKind.HIGHLIGHT, it.first, it.second, 2) }
        range("Aa").let { runs += CharRun(CharKind.BOLD, it.first, it.second) }
        val doc = NoteDoc(text, lines.map { it.second }, runs, emptyList())
        repo.save(null, NotesDb.DEFAULT_FOLDER_ID, doc, DocCodec.encode(doc), touch = true)
    }

    companion object {
        lateinit var instance: NotesApp
            private set
    }
}
