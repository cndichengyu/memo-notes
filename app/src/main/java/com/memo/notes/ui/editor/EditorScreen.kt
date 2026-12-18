package com.memo.notes.ui.editor

import android.content.Intent
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.memo.notes.NotesApp
import com.memo.notes.doc.ImageAttachment
import com.memo.notes.doc.ListKind
import com.memo.notes.doc.TableAttachment
import com.memo.notes.editor.EditorColumn
import com.memo.notes.editor.EditorScrollView
import com.memo.notes.editor.EditorTheme
import com.memo.notes.editor.RichEditText
import com.memo.notes.ui.LocalIsTop
import com.memo.notes.ui.Navigator
import com.memo.notes.ui.Route
import com.memo.notes.ui.components.CapsuleButton
import com.memo.notes.ui.components.CapsuleTextButton
import com.memo.notes.ui.components.FloatingTopBar
import com.memo.notes.ui.components.GlassCapsule
import com.memo.notes.ui.components.GlassCircle
import com.memo.notes.ui.components.GlassPill
import com.memo.notes.ui.components.Ic
import com.memo.notes.ui.components.Icon
import com.memo.notes.ui.components.IosMenu
import com.memo.notes.ui.components.MenuItem
import com.memo.notes.ui.components.T
import com.memo.notes.ui.components.TintCircle
import com.memo.notes.ui.components.pressScale
import com.memo.notes.ui.notes.MoveSheet
import com.memo.notes.ui.theme.LocalIos
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(route: Route.Editor, nav: Navigator) {
    val c = LocalIos.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val app = NotesApp.instance
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()
    val isTop = LocalIsTop.current
    val controller = remember(route.token) { EditorController(route) }

    var panelOpen by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var attachMenu by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var sketching by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }

    val imeVisible = WindowInsets.isImeVisible
    val imeBottom = WindowInsets.ime.getBottom(density)
    var panelHeightPx by remember { mutableIntStateOf(0) }
    LaunchedEffect(imeBottom) { if (imeBottom > panelHeightPx) panelHeightPx = imeBottom }
    val editing = controller.focused && (imeVisible || panelOpen) && !controller.deleted

    // 键盘被系统收起（返回手势）时结束编辑
    LaunchedEffect(imeVisible, panelOpen) {
        if (!imeVisible && !panelOpen && controller.focused) {
            delay(120)
            if (!panelOpen) controller.editor?.clearFocus()
        }
    }
    // 面板打开时用户又点了正文、键盘重新弹出：收起面板。
    // 只看键盘状态的变化；刚打开面板时键盘还没收完，不能因此把面板关掉。
    LaunchedEffect(imeVisible) {
        if (imeVisible && panelOpen) panelOpen = false
    }

    LaunchedEffect(dark) { controller.applyTheme(EditorTheme(context, dark)) }

    // 新建备忘录：推入动画结束后弹出键盘
    LaunchedEffect(controller) {
        if (controller.isNew) {
            delay(360)
            controller.startEditing(context)
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(controller) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) controller.flush() }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            controller.close()
        }
    }

    BackHandler(enabled = isTop && (panelOpen || finding || editing)) {
        when {
            panelOpen -> { panelOpen = false; controller.showKeyboard(context) }
            finding -> { finding = false; controller.editor?.clearFind() }
            else -> controller.endEditing(context)
        }
    }

    // 链接
    controller.linkToOpen?.let { url ->
        LaunchedEffect(url) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            controller.linkToOpen = null
        }
    }

    // 图片选择 / 拍照
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            app.attachments.importImage(uri)?.let { controller.insert(ImageAttachment(0, it.file, it.width, it.height)) }
        }
    }
    var cameraFile by remember { mutableStateOf<File?>(null) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraFile
        if (ok && f != null) scope.launch {
            app.attachments.importImage(Uri.fromFile(f))?.let { controller.insert(ImageAttachment(0, it.file, it.width, it.height)) }
            f.delete()
        }
    }
    fun launchCamera() {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "photo_${System.currentTimeMillis()}.jpg")
        cameraFile = f
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
        runCatching { takePhoto.launch(uri) }
    }

    val statusTopPx = with(density) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding().roundToPx() }

    Box(Modifier.fillMaxSize().background(c.editorBg)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize().clipToBounds(),
                    factory = { ctx -> buildEditorViews(ctx, controller, EditorTheme(ctx, dark), statusTopPx) },
                    update = { v ->
                        val header = (v as NestedScrollView).findViewWithTag<TextView>("header")
                        val lp = header.layoutParams as LinearLayout.LayoutParams
                        val want = statusTopPx + (60 * v.resources.displayMetrics.density).toInt()
                        if (lp.topMargin != want) {
                            lp.topMargin = want
                            header.layoutParams = lp
                        }
                    },
                )

                if (controller.deleted) {
                    DeletedBanner(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 62.dp)) { controller.restore() }
                }

                FloatingTopBar(
                    scrolled = controller.scrolled,
                    smallTitle = null,
                    background = c.editorBg,
                    left = { GlassCircle(Ic.ChevronLeft) { controller.endEditing(context); nav.pop() } },
                    right = {
                        if (editing) {
                            GlassCapsule {
                                CapsuleButton(Ic.Undo, enabled = controller.canUndo) { controller.editor?.undo() }
                                CapsuleButton(Ic.Redo, enabled = controller.canRedo) { controller.editor?.redo() }
                            }
                            Spacer(Modifier.width(10.dp))
                            TintCircle(Ic.Check) { panelOpen = false; controller.endEditing(context) }
                        } else {
                            Box {
                                GlassCapsule {
                                    CapsuleButton(Ic.Share) {
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, controller.shareText())
                                        }
                                        runCatching { context.startActivity(Intent.createChooser(send, "共享备忘录")) }
                                    }
                                    CapsuleButton(Ic.Ellipsis) { moreMenu = true }
                                }
                                if (moreMenu) {
                                    IosMenu(
                                        anchor = IntOffset(with(density) { 100.dp.roundToPx() }, with(density) { 56.dp.roundToPx() }),
                                        alignEnd = true,
                                        onDismiss = { moreMenu = false },
                                        items = if (controller.deleted) listOf(
                                            MenuItem("恢复", Ic.Restore) { controller.restore() },
                                        ) else listOf(
                                            MenuItem("在备忘录中查找", Ic.Search) { finding = true },
                                            MenuItem("移动备忘录", Ic.MoveFolder) { moving = true },
                                            MenuItem(if (controller.pinned) "取消置顶" else "置顶", Ic.Pin) { controller.togglePin() },
                                            null,
                                            MenuItem("删除", Ic.Trash, destructive = true) { controller.trash { nav.pop() } },
                                        ),
                                    )
                                }
                            }
                        }
                    },
                )

                if (finding) {
                    FindBar(
                        controller = controller,
                        modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 62.dp),
                        onDone = { finding = false; controller.editor?.clearFind() },
                    )
                }

                if (!editing && !controller.deleted && !finding) {
                    Row(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box {
                            GlassCapsule {
                                CapsuleButton(Ic.Checklist) {
                                    controller.startEditing(context, atEnd = true)
                                    controller.editor?.let { ed ->
                                        val s = ed.text!!
                                        val pos = ed.selectionStart
                                        if (pos > 0 && s[pos - 1] != '\n') s.insert(pos, "\n")
                                        if (ed.currentFormat().list != ListKind.CHECK) ed.toggleChecklist()
                                    }
                                }
                                CapsuleButton(Ic.Paperclip) { attachMenu = true }
                                CapsuleButton(Ic.Pen) { sketching = true }
                            }
                            if (attachMenu) AttachMenu(onDismiss = { attachMenu = false }, onPhoto = {
                                pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }, onCamera = ::launchCamera, onTable = {
                                controller.insert(TableAttachment(0, List(3) { List(3) { "" } }))
                            })
                        }
                        Spacer(Modifier.weight(1f))
                        GlassCircle(Ic.Compose) {
                            controller.endEditing(context)
                            nav.replaceTop(Route.Editor(null, controller.folderId))
                        }
                    }
                }
            }

            if (editing) {
                AccessoryBar(
                    panelOpen = panelOpen,
                    onFormat = {
                        if (panelOpen) {
                            panelOpen = false
                            controller.showKeyboard(context)
                        } else {
                            panelOpen = true
                            controller.hideKeyboardKeepFocus(context)
                        }
                    },
                    onChecklist = { controller.editor?.toggleChecklist() },
                    onTable = { controller.insert(TableAttachment(0, List(3) { List(3) { "" } })) },
                    onAttach = { attachMenu = true },
                    onPen = { sketching = true },
                    onDone = { panelOpen = false; controller.endEditing(context) },
                    attachMenu = attachMenu,
                    attachMenuContent = {
                        AttachMenu(onDismiss = { attachMenu = false }, onPhoto = {
                            pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }, onCamera = ::launchCamera, onTable = {
                            controller.insert(TableAttachment(0, List(3) { List(3) { "" } }))
                        })
                    },
                )
            }
            if (panelOpen && editing) {
                val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val h = if (panelHeightPx > 0) with(density) { panelHeightPx.toDp() } else 300.dp + navBottom
                FormatPanel(controller.format, controller.editor, h) {
                    panelOpen = false
                    controller.showKeyboard(context)
                }
            } else {
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.ime))
            }
        }
    }

    if (moving) {
        MoveSheet(currentFolder = controller.folderId, onDismiss = { moving = false }, onPick = { controller.moveTo(it); moving = false })
    }
    controller.imageToShow?.let { file ->
        ImageViewer(file = file, onDismiss = { controller.imageToShow = null })
    }
    controller.tableEdit?.let { (offset, cells) ->
        TableEditor(
            initial = cells,
            onDismiss = { controller.tableEdit = null },
            onSave = { controller.editor?.updateTable(offset, it); controller.tableEdit = null },
            onDelete = { controller.editor?.deleteAttachment(offset); controller.tableEdit = null },
        )
    }
    if (sketching) {
        SketchScreen(
            onDismiss = { sketching = false },
            onDone = { bmp ->
                sketching = false
                scope.launch {
                    val imp = app.attachments.saveBitmap(bmp)
                    controller.insert(ImageAttachment(0, imp.file, imp.width, imp.height))
                }
            },
        )
    }
}

private fun buildEditorViews(ctx: android.content.Context, controller: EditorController, theme: EditorTheme, statusTopPx: Int): View {
    val dp = ctx.resources.displayMetrics.density
    val scroll = EditorScrollView(ctx).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
    }
    val column = EditorColumn(ctx).apply {
        // 让 EditText 失去焦点时焦点落在容器上，而不是又回到 EditText
        isFocusable = true
        isFocusableInTouchMode = true
        descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
    }
    val header = TextView(ctx).apply {
        tag = "header"
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(theme.secondaryColor)
        typeface = theme.regular
    }
    val editor = RichEditText(ctx, theme, NotesApp.instance.attachments.dir).apply {
        setPadding((20 * dp).toInt(), (4 * dp).toInt(), (20 * dp).toInt(), (160 * dp).toInt())
    }
    column.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = statusTopPx + (60 * dp).toInt()
        bottomMargin = (6 * dp).toInt()
    })
    column.addView(editor, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    scroll.addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    controller.attach(editor, header, scroll)
    return scroll
}

@Composable
private fun AccessoryBar(
    panelOpen: Boolean,
    onFormat: () -> Unit,
    onChecklist: () -> Unit,
    onTable: () -> Unit,
    onAttach: () -> Unit,
    onPen: () -> Unit,
    onDone: () -> Unit,
    attachMenu: Boolean,
    attachMenuContent: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            GlassCapsule(Modifier.fillMaxWidth()) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val c = LocalIos.current
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(if (panelOpen) c.tint.copy(alpha = 0.18f) else Color.Transparent)
                    ) { CapsuleTextButton("Aa", onFormat) }
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { CapsuleButton(Ic.Checklist, onClick = onChecklist) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { CapsuleButton(Ic.Table, onClick = onTable) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { CapsuleButton(Ic.Paperclip, onClick = onAttach) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { CapsuleButton(Ic.Pen, onClick = onPen) }
            }
            if (attachMenu) attachMenuContent()
        }
        Spacer(Modifier.width(10.dp))
        GlassCircle(Ic.Xmark, iconSize = 20.dp, onClick = onDone)
    }
}

@Composable
private fun AttachMenu(onDismiss: () -> Unit, onPhoto: () -> Unit, onCamera: () -> Unit, onTable: () -> Unit) {
    IosMenu(
        anchor = IntOffset(0, -20),
        onDismiss = onDismiss,
        items = listOf(
            MenuItem("选择照片", Ic.Photo, onClick = onPhoto),
            MenuItem("拍照", Ic.Camera, onClick = onCamera),
            MenuItem("插入表格", Ic.Table, onClick = onTable),
        ),
    )
}

@Composable
private fun DeletedBanner(modifier: Modifier, onRestore: () -> Unit) {
    val c = LocalIos.current
    Row(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .shadow(8.dp, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .background(c.glass)
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T("已删除的备忘录不能编辑。", size = 15.sp, color = c.secondary, modifier = Modifier.weight(1f))
        GlassPill("恢复", bold = true, onClick = onRestore)
    }
}

@Composable
private fun FindBar(controller: EditorController, modifier: Modifier, onDone: () -> Unit) {
    val c = LocalIos.current
    var q by remember { mutableStateOf("") }
    var count by remember { mutableIntStateOf(0) }
    var idx by remember { mutableIntStateOf(0) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { fr.requestFocus() }
    LaunchedEffect(q) {
        count = controller.editor?.find(q) ?: 0
        idx = 0
        if (count > 0) controller.editor?.focusFindMatch(0)
    }
    Row(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(50.dp)
            .shadow(10.dp, CircleShape)
            .clip(CircleShape)
            .background(c.glass)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Ic.Search, c.secondary, 18.dp)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (q.isEmpty()) T("在备忘录中查找", size = 17.sp, color = c.secondary)
            BasicTextField(
                value = q,
                onValueChange = { q = it },
                singleLine = true,
                textStyle = TextStyle(fontSize = 17.sp, color = c.label, fontFamily = com.memo.notes.editor.AppComposeFonts.family(null)),
                cursorBrush = SolidColor(c.tint),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    if (count > 0) { idx = (idx + 1) % count; controller.editor?.focusFindMatch(idx) }
                }),
                modifier = Modifier.fillMaxWidth().focusRequester(fr),
            )
        }
        if (q.isNotEmpty()) T(if (count == 0) "无结果" else "${idx + 1}/$count", size = 14.sp, color = c.secondary)
        CapsuleButton(Ic.ChevronDown, enabled = count > 0) {
            idx = (idx + 1) % count; controller.editor?.focusFindMatch(idx)
        }
        Box(
            Modifier
                .padding(end = 6.dp)
                .pressScale(onClick = onDone)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            T("完成", size = 17.sp, weight = FontWeight.SemiBold, color = c.tint)
        }
    }
}

