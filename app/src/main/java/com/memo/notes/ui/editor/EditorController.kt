package com.memo.notes.ui.editor

import android.content.Context
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.widget.NestedScrollView
import com.memo.notes.NotesApp
import com.memo.notes.doc.Attachment
import com.memo.notes.doc.DocCodec
import com.memo.notes.doc.NoteDoc
import com.memo.notes.editor.EditorTheme
import com.memo.notes.editor.FormatState
import com.memo.notes.editor.RichEditText
import com.memo.notes.ui.Dates
import com.memo.notes.ui.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 编辑页状态：加载、自动保存（停止输入 0.6 秒后，编码在后台线程）、离开时清理空白备忘录。
 */
class EditorController(route: Route.Editor) : RichEditText.Listener {
    private val app = NotesApp.instance
    private val repo = app.repo
    private val main = MainScope()

    var noteId: Long? = route.noteId
        private set
    var folderId: Long = route.folderId
        private set
    val isNew = route.noteId == null

    var editor: RichEditText? = null
        private set
    private var header: TextView? = null
    var scroll: NestedScrollView? = null
        private set

    var format by mutableStateOf(FormatState())
    var canUndo by mutableStateOf(false)
    var canRedo by mutableStateOf(false)
    var loaded by mutableStateOf(route.noteId == null)
    var pinned by mutableStateOf(false)
    var deleted by mutableStateOf(false)
    var focused by mutableStateOf(false)
    var scrolled by mutableStateOf(false)
    var imageToShow by mutableStateOf<String?>(null)
    var tableEdit by mutableStateOf<Pair<Int, List<List<String>>>?>(null)
    var linkToOpen by mutableStateOf<String?>(null)

    private var modified = System.currentTimeMillis()
    private var dirty = false
    private var saveJob: Job? = null
    private var closed = false

    fun attach(view: RichEditText, headerView: TextView, scrollView: NestedScrollView) {
        editor = view
        header = headerView
        scroll = scrollView
        view.listener = this
        view.setOnFocusChangeListener { _, has -> focused = has }
        scrollView.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { _, _, y, _, _ ->
            val s = y > 8
            if (s != scrolled) scrolled = s
        })
        updateHeader()
        if (!isNew) main.launch { load() }
    }

    private suspend fun load() {
        val id = noteId ?: return
        val rec = repo.load(id) ?: return
        val doc = withContext(Dispatchers.Default) { DocCodec.decode(rec.body) }
        editor?.setDoc(doc)
        pinned = rec.pinned
        deleted = rec.deleted != null
        folderId = rec.folderId
        modified = rec.modified
        editor?.readOnly = deleted
        updateHeader()
        loaded = true
    }

    fun applyTheme(theme: EditorTheme) {
        editor?.applyTheme(theme)
        header?.setTextColor(theme.secondaryColor)
    }

    private fun updateHeader() {
        header?.text = Dates.header(modified)
    }

    // ------------------------------------------------ RichEditText.Listener

    override fun onContentChanged() {
        if (!loaded || closed) return
        dirty = true
        saveJob?.cancel()
        saveJob = main.launch {
            delay(600)
            saveNow()
        }
    }

    override fun onFormatChanged(state: FormatState) {
        format = state
    }

    override fun onHistoryChanged(canUndo: Boolean, canRedo: Boolean) {
        this.canUndo = canUndo
        this.canRedo = canRedo
    }

    override fun onImageTapped(file: String) {
        imageToShow = file
    }

    override fun onTableTapped(offset: Int, cells: List<List<String>>) {
        tableEdit = offset to cells
    }

    override fun onLinkTapped(url: String) {
        linkToOpen = url
    }

    // ------------------------------------------------ 保存

    suspend fun saveNow() {
        val ed = editor ?: return
        if (!dirty || deleted) return
        dirty = false
        val doc = ed.snapshot()
        val id = noteId
        if (doc.isBlank && id == null) return
        val bytes = withContext(Dispatchers.Default) { DocCodec.encode(doc) }
        noteId = repo.save(id, folderId, doc, bytes, touch = true)
        modified = System.currentTimeMillis()
        updateHeader()
    }

    /** 离开编辑页：同步取快照，在应用级协程里落盘；空白备忘录直接删除 */
    fun close() {
        if (closed) return
        closed = true
        saveJob?.cancel()
        val ed = editor
        val doc: NoteDoc? = ed?.snapshot()
        val id = noteId
        val wasDirty = dirty
        val fid = folderId
        val isDeleted = deleted
        main.cancel()
        if (doc == null || isDeleted) return
        app.appScope.launch {
            if (doc.isBlank) {
                if (id != null) repo.deleteForever(id)
            } else if (wasDirty) {
                repo.save(id, fid, doc, DocCodec.encode(doc), touch = true)
            }
        }
    }

    /** Activity 进入后台时立即保存 */
    fun flush() {
        if (closed) return
        main.launch { saveNow() }
    }

    // ------------------------------------------------ 操作

    fun togglePin() {
        val id = noteId ?: return
        pinned = !pinned
        main.launch { repo.setPinned(id, pinned) }
    }

    fun moveTo(fid: Long) {
        folderId = fid
        val id = noteId ?: return
        main.launch { repo.move(id, fid) }
    }

    fun trash(after: () -> Unit) {
        val id = noteId
        main.launch {
            if (id != null) repo.trash(id)
            deleted = true
            after()
        }
    }

    fun restore() {
        val id = noteId ?: return
        main.launch {
            repo.restore(id)
            deleted = false
            editor?.readOnly = false
        }
    }

    fun insert(att: Attachment) {
        val ed = editor ?: return
        if (!ed.hasFocus()) {
            ed.requestFocus()
            ed.moveCursorToEnd()
        }
        ed.insertAttachment(att)
    }

    fun startEditing(context: Context, atEnd: Boolean = false) {
        val ed = editor ?: return
        if (deleted) return
        ed.requestFocus()
        if (atEnd) ed.moveCursorToEnd()
        val imm = context.getSystemService(InputMethodManager::class.java)
        ed.post { imm?.showSoftInput(ed, InputMethodManager.SHOW_IMPLICIT) }
    }

    fun endEditing(context: Context) {
        val ed = editor ?: return
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(ed.windowToken, 0)
        ed.clearFocus()
    }

    fun hideKeyboardKeepFocus(context: Context) {
        val ed = editor ?: return
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(ed.windowToken, 0)
    }

    fun showKeyboard(context: Context) {
        val ed = editor ?: return
        if (!ed.hasFocus()) ed.requestFocus()
        context.getSystemService(InputMethodManager::class.java)?.showSoftInput(ed, InputMethodManager.SHOW_IMPLICIT)
    }

    fun shareText(): String = com.memo.notes.editor.DocSpannable.toShareText(editor?.snapshot() ?: NoteDoc.empty())
}
