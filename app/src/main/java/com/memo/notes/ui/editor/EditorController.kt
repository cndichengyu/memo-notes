package com.memo.notes.ui.editor

import android.content.Context
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.widget.NestedScrollView
import com.memo.notes.NotesApp
import com.memo.notes.core.AppExecutors
import com.memo.notes.doc.Attachment
import com.memo.notes.doc.DocCodec
import com.memo.notes.doc.NoteDoc
import com.memo.notes.editor.EditorTheme
import com.memo.notes.editor.FormatState
import com.memo.notes.editor.RichEditText
import com.memo.notes.security.PrivacyLock
import com.memo.notes.ui.Dates
import com.memo.notes.ui.Route
import com.memo.notes.ui.components.LiquidGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class ImagePreview(
    val files: List<String>,
    val initialIndex: Int,
)

/**
 * 编辑页状态：加载、自动保存（停止输入 0.6 秒后，编码在后台线程）、离开时清理空白备忘录。
 * 所有写库操作通过 [saveMutex] 串行并在应用级协程落盘，避免快速返回时丢改动或重复插入。
 */
class EditorController(route: Route.Editor) : RichEditText.Listener {
    private val app = NotesApp.instance
    private val repo = app.repo
    private val main = MainScope()
    private val saveMutex = Mutex()

    @Volatile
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
    var locked by mutableStateOf(route.initialLocked)
    var deleted by mutableStateOf(false)
    var focused by mutableStateOf(false)
    var scrolled by mutableStateOf(false)
    var scrollY by mutableIntStateOf(0)
    var drawVersion by mutableLongStateOf(0L)
    var imageToShow by mutableStateOf<ImagePreview?>(null)
    var tableEdit by mutableStateOf<Pair<Int, List<List<String>>>?>(null)
    var linkToOpen by mutableStateOf<String?>(null)
    /** 新建笔记首次落盘拿到数据库 ID 后回调（供平板多栏模式即时高亮当前编辑项） */
    var onNoteIdAssigned: ((Long) -> Unit)? = null

    /** 编辑器里是否已载入当前笔记正文（未解锁的隐私笔记为 false，防止关闭时误把空内容写回数据库） */
    private var docBound = route.noteId == null
    private var pendingInsertPos: Int? = null
    private var modified = System.currentTimeMillis()
    private var editGen = 0L
    private var savedGen = 0L
    private var lastAutoSaveMs = 0L
    private var saveJob: Job? = null
    private var closed = false

    fun attach(view: RichEditText, headerView: TextView, scrollView: NestedScrollView) {
        editor = view
        header = headerView
        scroll = scrollView
        view.listener = this
        view.setOnFocusChangeListener { _, has -> focused = has }
        scrollView.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { _, _, y, _, _ ->
            if (LiquidGlass.enabled && scrollY != y) scrollY = y
            val s = y > 8
            if (s != scrolled) scrolled = s
        })
        updateHeader()
        if (!isNew) main.launch { load() }
    }

    private suspend fun load() {
        val id = noteId ?: return
        val rec = repo.load(id) ?: return
        pinned = rec.pinned
        locked = rec.locked
        deleted = rec.deleted != null
        folderId = rec.folderId
        modified = rec.modified
        updateHeader()
        if (rec.locked && !PrivacyLock.unlocked) {
            docBound = false
            editor?.readOnly = true
            editor?.setDoc(NoteDoc.empty())
        } else {
            val doc = withContext(AppExecutors.cpu) { DocCodec.decode(rec.body) }
            editor?.setDoc(doc)
            editor?.readOnly = deleted
            docBound = true
        }
        loaded = true
        if (LiquidGlass.enabled) drawVersion++
    }

    /** 隐私笔记完成解锁后，按需从数据库载入正文（与落盘队列串行，避免读到旧数据） */
    fun ensureLoadedIfUnlocked() {
        if (closed || docBound || !PrivacyLock.unlocked) return
        val id = noteId ?: return
        main.launch {
            if (closed || docBound || !PrivacyLock.unlocked) return@launch
            val rec = saveMutex.withLock { repo.load(id) } ?: return@launch
            val doc = withContext(AppExecutors.cpu) { DocCodec.decode(rec.body) }
            if (closed || !PrivacyLock.unlocked) return@launch
            editor?.setDoc(doc)
            editor?.readOnly = deleted
            docBound = true
            if (LiquidGlass.enabled) drawVersion++
        }
    }

    /** 隐私笔记重新上锁时：先落盘未保存改动，再清空编辑器缓冲区，确保内存中不残留可见正文 */
    fun clearEditorForLock(context: Context) {
        if (!locked) return
        flush()
        endEditing(context)
        if (docBound && noteId != null) {
            docBound = false
            editor?.readOnly = true
            editor?.setDoc(NoteDoc.empty())
            editGen = savedGen
        }
    }

    fun applyTheme(theme: EditorTheme) {
        editor?.applyTheme(theme)
        header?.setTextColor(theme.secondaryColor)
        header?.typeface = theme.regular
        if (LiquidGlass.enabled) drawVersion++
    }

    private fun updateHeader() {
        header?.text = Dates.header(modified)
    }

    // ------------------------------------------------ RichEditText.Listener

    override fun onContentChanged() {
        if (!loaded || !docBound || closed) return
        editGen++
        if (LiquidGlass.enabled) drawVersion++
        val now = System.currentTimeMillis()
        // 连续输入期间每 10 秒保底自动保存一次，停顿 0.6 秒立即落盘，杜绝意外丢稿
        if (lastAutoSaveMs > 0L && now - lastAutoSaveMs >= 10_000L) {
            lastAutoSaveMs = now
            saveJob?.cancel()
            saveJob = main.launch { saveNow() }
            return
        }
        if (lastAutoSaveMs == 0L) lastAutoSaveMs = now
        saveJob?.cancel()
        saveJob = main.launch {
            delay(600)
            lastAutoSaveMs = System.currentTimeMillis()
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

    override fun onImageTapped(offset: Int, file: String) {
        val all = editor?.imageAttachments().orEmpty()
        if (all.isEmpty()) {
            imageToShow = ImagePreview(listOf(file), 0)
            return
        }
        val idx = all.indexOfFirst { it.first == offset && it.second == file }
            .takeIf { it >= 0 }
            ?: all.indexOfFirst { it.second == file }.coerceAtLeast(0)
        imageToShow = ImagePreview(all.map { it.second }, idx)
    }

    /** 返回当前备忘录中包含的所有图片附件文件名（按正文先后顺序） */
    fun imageFiles(): List<String> = editor?.imageAttachments()?.map { it.second }.orEmpty()

    override fun onTableTapped(offset: Int, cells: List<List<String>>) {
        tableEdit = offset to cells
    }

    override fun onLinkTapped(url: String) {
        linkToOpen = url
    }

    // ------------------------------------------------ 保存

    private fun launchPersist(doc: NoteDoc, fid: Long, isLocked: Boolean, gen: Long, deleteIfBlank: Boolean): Job =
        app.appScope.launch(AppExecutors.cpu) {
            saveMutex.withLock {
                if (deleted) return@withLock
                val id = noteId
                if (doc.isBlank) {
                    if (deleteIfBlank && id != null) {
                        repo.deleteForever(id)
                        noteId = null
                    }
                    savedGen = maxOf(savedGen, gen)
                    return@withLock
                }
                if (gen <= savedGen && id != null) return@withLock
                val bytes = DocCodec.encode(doc)
                val wasNew = id == null
                val savedId = repo.save(id, fid, doc, bytes, touch = true, locked = isLocked)
                noteId = savedId
                savedGen = maxOf(savedGen, gen)
                val now = System.currentTimeMillis()
                withContext(Dispatchers.Main.immediate) {
                    if (wasNew) onNoteIdAssigned?.invoke(savedId)
                    if (!closed) {
                        modified = now
                        updateHeader()
                    }
                }
            }
        }

    suspend fun saveNow() {
        val ed = editor ?: return
        if (!docBound || deleted || editGen <= savedGen) return
        val doc = ed.snapshot()
        if (doc.isBlank && noteId == null) return
        launchPersist(doc, folderId, locked, editGen, deleteIfBlank = false).join()
    }

    /** 离开编辑页：同步取快照，在应用级协程里串行落盘；空白备忘录直接删除 */
    fun close() {
        if (closed) return
        closed = true
        saveJob?.cancel()
        val bound = docBound
        val doc = if (bound) editor?.snapshot() else null
        val gen = editGen
        val fid = folderId
        val isLocked = locked
        val isDeleted = deleted
        main.cancel()
        if (!bound || doc == null || isDeleted) return
        launchPersist(doc, fid, isLocked, gen, deleteIfBlank = true)
    }

    /** Activity 进入后台时立即保存 */
    fun flush() {
        if (closed || deleted || !docBound) return
        val ed = editor ?: return
        if (editGen <= savedGen) return
        saveJob?.cancel()
        val doc = ed.snapshot()
        if (doc.isBlank && noteId == null) return
        launchPersist(doc, folderId, locked, editGen, deleteIfBlank = false)
    }

    // ------------------------------------------------ 操作

    fun togglePin() {
        if (deleted || !docBound) return
        main.launch {
            if (noteId == null) {
                val doc = editor?.snapshot() ?: return@launch
                if (doc.isBlank) return@launch
                launchPersist(doc, folderId, locked, editGen, deleteIfBlank = false).join()
            }
            val id = noteId ?: return@launch
            val next = !pinned
            pinned = next
            repo.setPinned(id, next)
        }
    }

    fun updateLocked(target: Boolean) {
        if (deleted) return
        main.launch {
            if (noteId == null && docBound) {
                val doc = editor?.snapshot()
                if (doc != null && !doc.isBlank) {
                    launchPersist(doc, folderId, target, editGen, deleteIfBlank = false).join()
                }
            }
            locked = target
            saveMutex.withLock {
                val id = noteId ?: return@withLock
                repo.setLocked(id, target)
            }
        }
    }

    fun moveTo(fid: Long) {
        folderId = fid
        app.appScope.launch {
            saveMutex.withLock {
                val id = noteId ?: return@withLock
                repo.move(id, fid)
            }
        }
    }

    fun trash(after: () -> Unit) {
        saveJob?.cancel()
        deleted = true
        main.launch {
            saveMutex.withLock {
                noteId?.let { repo.trash(it) }
            }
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

    /** 启动相册/相机/手绘前记住当前光标位置，返回后在原光标处插入而不是跳到末尾 */
    fun prepareInsert() {
        val ed = editor ?: return
        pendingInsertPos = if (focused || ed.hasFocus()) ed.selectionStart.takeIf { it >= 0 } else null
    }

    fun insert(att: Attachment) {
        val ed = editor ?: return
        if (!docBound || deleted) return
        val savedPos = pendingInsertPos
        pendingInsertPos = null
        if (!ed.hasFocus()) {
            ed.requestFocus()
            if (savedPos != null) {
                val max = ((ed.text?.length ?: 1) - 1).coerceAtLeast(0)
                ed.setSelection(savedPos.coerceIn(0, max))
            } else {
                ed.moveCursorToEnd()
            }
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

    fun snapshotForShare(): NoteDoc = editor?.snapshot() ?: NoteDoc.empty()

    fun shareText(): String = com.memo.notes.editor.DocSpannable.toShareText(snapshotForShare())
}
