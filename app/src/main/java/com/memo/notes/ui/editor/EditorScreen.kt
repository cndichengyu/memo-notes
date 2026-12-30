package com.memo.notes.ui.editor

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.memo.notes.NotesApp
import com.memo.notes.backup.DataTransfer
import com.memo.notes.backup.SingleExportFormat
import com.memo.notes.core.AppExecutors
import com.memo.notes.core.GpuRenderer
import com.memo.notes.doc.ImageAttachment
import kotlinx.coroutines.withContext
import com.memo.notes.doc.ListKind
import com.memo.notes.doc.TableAttachment
import com.memo.notes.editor.AppFonts
import com.memo.notes.editor.EditorColumn
import com.memo.notes.editor.EditorScrollView
import com.memo.notes.editor.EditorTheme
import com.memo.notes.editor.RichEditText
import com.memo.notes.security.PrivacyLock
import com.memo.notes.security.SecureWindowEffect
import com.memo.notes.ui.Haptics
import com.memo.notes.ui.LocalIsTop
import com.memo.notes.ui.Navigator
import com.memo.notes.ui.Route
import com.memo.notes.ui.components.AlertButton
import com.memo.notes.ui.components.CapsuleButton
import com.memo.notes.ui.components.CapsuleTextButton
import com.memo.notes.ui.components.FloatingTopBar
import com.memo.notes.ui.components.GlassCapsule
import com.memo.notes.ui.components.GlassCircle
import com.memo.notes.ui.components.GlassPill
import com.memo.notes.ui.components.Ic
import com.memo.notes.ui.components.Icon
import com.memo.notes.ui.components.IosAlert
import com.memo.notes.ui.components.IosInlineMenu
import com.memo.notes.ui.components.LockedPlaceholder
import com.memo.notes.ui.components.MenuItem
import com.memo.notes.ui.components.PrivacySetupSheet
import com.memo.notes.ui.components.PrivacyUnlockFlow
import com.memo.notes.ui.components.ProvideLiquidGlassBackdrop
import com.memo.notes.ui.components.T
import com.memo.notes.ui.components.TintCircle
import com.memo.notes.ui.components.liquidGlassBackdrop
import com.memo.notes.ui.components.liquidGlassSurface
import com.memo.notes.ui.components.pressScale
import com.memo.notes.ui.components.rememberLiquidGlassBackdrop
import com.memo.notes.ui.notes.MoveSheet
import com.memo.notes.ui.theme.LocalIos
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(
    route: Route.Editor,
    nav: Navigator,
    embedded: Boolean = false,
    focusModeActive: Boolean = false,
    onToggleFocusMode: (() -> Unit)? = null,
    onNoteIdAssigned: ((Long) -> Unit)? = null,
    onTrashed: (() -> Unit)? = null,
    onNewNote: ((Long, Boolean) -> Unit)? = null,
) {
    val c = LocalIos.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val app = NotesApp.instance
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()
    val fontVersion = AppFonts.configVersion
    val isTop = LocalIsTop.current
    val controller = remember(route.token) {
        EditorController(route).also { it.onNoteIdAssigned = onNoteIdAssigned }
    }
    LaunchedEffect(controller, onNoteIdAssigned) {
        controller.onNoteIdAssigned = onNoteIdAssigned
    }

    val lockedGate = controller.locked && !PrivacyLock.unlocked
    SecureWindowEffect(enabled = controller.locked && PrivacyLock.unlocked)

    var panelOpen by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var menuImages by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingSaveImages by remember { mutableStateOf<List<String>?>(null) }
    var attachMenu by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var exportingNote by remember { mutableStateOf(false) }
    var pendingExportFormat by remember { mutableStateOf(SingleExportFormat.MD) }
    var sketching by remember { mutableStateOf(false) }
    var finding by remember(route.token) { mutableStateOf(!route.initialFindQuery.isNullOrBlank()) }
    var initialFindQuery by remember(route.token) { mutableStateOf(route.initialFindQuery?.trim().orEmpty()) }
    var showUnlock by remember { mutableStateOf(false) }
    var showSetPasswordForLock by remember { mutableStateOf(false) }

    val imeVisible = WindowInsets.isImeVisible
    val imeBottom = WindowInsets.ime.getBottom(density)
    val navBottomPx = WindowInsets.navigationBars.getBottom(density)
    val minImeRecordPx = with(density) { 180.dp.roundToPx() }
    var panelHeightPx by remember { mutableIntStateOf(0) }
    LaunchedEffect(imeBottom) {
        if (imeBottom >= minImeRecordPx && imeBottom > panelHeightPx) panelHeightPx = imeBottom
    }
    val editing = controller.focused && (imeVisible || panelOpen) && !controller.deleted && !lockedGate
    val targetPanelPx = (if (panelHeightPx > 0) panelHeightPx else with(density) { 300.dp.roundToPx() } + navBottomPx)
        .coerceIn(with(density) { 260.dp.roundToPx() } + navBottomPx, with(density) { 420.dp.roundToPx() } + navBottomPx)

    // 底部托盘高度与格式面板展开/收起物理状态：
    // - 键盘 <-> 格式面板互切时锁住高度，避免工具栏掉到底部再弹回；
    // - 展开或收起格式面板时带 iOS 弹簧位移与渐显，告别一帧硬切。
    val panelShow = panelOpen && editing
    var holdTrayForImeSwitch by remember { mutableStateOf(false) }
    val panelTrayAnim = remember { Animatable(0f) }
    val panelRevealAnim = remember { Animatable(0f) }

    LaunchedEffect(panelShow, targetPanelPx) {
        if (panelShow) {
            holdTrayForImeSwitch = false
            val swapFromIme = imeBottom >= minImeRecordPx
            if (swapFromIme) {
                panelTrayAnim.snapTo(maxOf(imeBottom, targetPanelPx).toFloat())
                panelRevealAnim.snapTo(0f)
                launch { panelTrayAnim.animateTo(targetPanelPx.toFloat(), spring(dampingRatio = 0.88f, stiffness = 420f)) }
                panelRevealAnim.animateTo(1f, spring(dampingRatio = 0.84f, stiffness = 420f))
            } else {
                launch { panelTrayAnim.animateTo(targetPanelPx.toFloat(), spring(dampingRatio = 0.86f, stiffness = 400f)) }
                panelRevealAnim.animateTo(1f, tween(210, easing = FastOutSlowInEasing))
            }
        } else {
            if (holdTrayForImeSwitch) {
                panelRevealAnim.animateTo(0f, tween(140, easing = FastOutSlowInEasing))
            } else {
                launch { panelRevealAnim.animateTo(0f, tween(160, easing = FastOutSlowInEasing)) }
                panelTrayAnim.animateTo(0f, spring(dampingRatio = 0.90f, stiffness = 420f))
            }
        }
    }
    LaunchedEffect(holdTrayForImeSwitch, imeVisible) {
        if (!holdTrayForImeSwitch) return@LaunchedEffect
        if (imeVisible) {
            delay(80)
            holdTrayForImeSwitch = false
            panelTrayAnim.snapTo(0f)
        } else {
            delay(340)
            holdTrayForImeSwitch = false
            if (!panelShow) panelTrayAnim.animateTo(0f, spring(dampingRatio = 0.90f, stiffness = 420f))
        }
    }
    val effectivePanelTrayPx = when {
        panelShow -> panelTrayAnim.value.roundToInt()
        holdTrayForImeSwitch -> maxOf(panelTrayAnim.value.roundToInt(), targetPanelPx)
        else -> panelTrayAnim.value.roundToInt()
    }
    val bottomTrayPx = maxOf(imeBottom, effectivePanelTrayPx)
    val barBottomInsetDp = with(density) { (navBottomPx - bottomTrayPx).coerceAtLeast(0).toDp() }

    // 隐私笔记状态变化：上锁时立即保存并清空缓冲区；解锁后按需加载正文
    LaunchedEffect(lockedGate) {
        if (lockedGate) {
            panelOpen = false
            attachMenu = false
            moreMenu = false
            finding = false
            sketching = false
            controller.clearEditorForLock(context)
        } else if (controller.locked) {
            controller.ensureLoadedIfUnlocked()
        }
    }

    // 键盘被系统收起（返回手势）时结束编辑；插入菜单或格式面板打开期间不主动清焦点
    LaunchedEffect(imeVisible, panelOpen, attachMenu) {
        if (!imeVisible && !panelOpen && !attachMenu && controller.focused) {
            delay(120)
            if (!panelOpen && !attachMenu) controller.editor?.clearFocus()
        }
    }
    // 面板打开时用户又点了正文、键盘重新弹出：收起面板。
    // 只看键盘状态的变化；刚打开面板时键盘还没收完，不能因此把面板关掉。
    LaunchedEffect(imeVisible) {
        if (imeVisible && panelOpen) {
            holdTrayForImeSwitch = true
            panelOpen = false
        }
    }
    // 进入编辑态时自动退出页内查找，避免查找条遮挡顶部文字
    LaunchedEffect(editing) {
        if (editing && finding) {
            finding = false
            controller.editor?.clearFind()
        }
    }

    LaunchedEffect(dark, fontVersion) { controller.applyTheme(EditorTheme(context, dark, fontVersion)) }

    // 新建备忘录：推入动画结束后弹出键盘
    LaunchedEffect(controller) {
        if (controller.isNew && !lockedGate) {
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

    BackHandler(enabled = isTop && (moreMenu || attachMenu || panelOpen || finding || editing)) {
        when {
            moreMenu -> moreMenu = false
            attachMenu -> attachMenu = false
            panelOpen -> {
                holdTrayForImeSwitch = true
                panelOpen = false
                controller.showKeyboard(context)
            }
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

    val exportSingleDoc = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val snap = controller.snapshotForShare()
        val fmt = pendingExportFormat
        scope.launch {
            val res = runCatching {
                DataTransfer.exportSingleNoteToUri(
                    app = app,
                    uri = uri,
                    doc = snap,
                    format = fmt,
                    pinned = controller.pinned,
                )
            }
            res.fold(
                onSuccess = {
                    Haptics.tick(context)
                    Toast.makeText(context, it.summary, Toast.LENGTH_SHORT).show()
                },
                onFailure = {
                    Toast.makeText(context, "导出失败：${it.message ?: "请重试"}", Toast.LENGTH_SHORT).show()
                },
            )
        }
    }

    fun launchSingleExport(format: SingleExportFormat) {
        exportingNote = false
        pendingExportFormat = format
        if (controller.locked) PrivacyLock.suppressAutoLockBriefly()
        val title = controller.snapshotForShare().summary().title.ifBlank { "备忘录" }
        val fileName = DataTransfer.suggestedFileName(title, format.ext)
        runCatching { exportSingleDoc.launch(fileName) }
            .onFailure { Toast.makeText(context, "无法打开文件保存面板", Toast.LENGTH_SHORT).show() }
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
    fun launchPhotoPicker() {
        controller.prepareInsert()
        attachMenu = false
        panelOpen = false
        if (controller.locked) PrivacyLock.suppressAutoLockBriefly()
        runCatching { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }
    fun launchCamera() {
        controller.prepareInsert()
        attachMenu = false
        panelOpen = false
        if (controller.locked) PrivacyLock.suppressAutoLockBriefly()
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "photo_${System.currentTimeMillis()}.jpg")
        cameraFile = f
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
        runCatching { takePhoto.launch(uri) }
    }
    fun openSketch() {
        controller.prepareInsert()
        attachMenu = false
        panelOpen = false
        controller.hideKeyboardKeepFocus(context)
        sketching = true
    }

    fun performSaveNoteImages(images: List<String>) {
        if (images.isEmpty()) return
        scope.launch {
            val (ok, total) = app.attachments.saveAllToGallery(images)
            if (ok > 0) {
                Haptics.tick(context)
                val msg = when {
                    total == 1 -> "已保存到相册"
                    ok == total -> "已保存全部 $ok 张图片到相册"
                    else -> "已保存 $ok/$total 张图片到相册"
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "保存图片失败", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val requestSaveImagesPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val pending = pendingSaveImages
        pendingSaveImages = null
        if (granted && pending != null) {
            performSaveNoteImages(pending)
        } else if (!granted) {
            Toast.makeText(context, "需要存储权限才能保存图片到相册", Toast.LENGTH_SHORT).show()
        }
    }
    fun saveNoteImagesToGallery(images: List<String>) {
        if (images.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 29 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        ) {
            performSaveNoteImages(images)
        } else {
            if (controller.locked) PrivacyLock.suppressAutoLockBriefly()
            pendingSaveImages = images
            requestSaveImagesPerm.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    val statusTopPx = with(density) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding().roundToPx() }
    val backdrop = rememberLiquidGlassBackdrop {
        (controller.scrollY.toLong() shl 32) xor controller.drawVersion xor (if (lockedGate) 1L else 0L)
    }

    ProvideLiquidGlassBackdrop(backdrop) {
    BoxWithConstraints(Modifier.fillMaxSize().background(c.editorBg)) {
        // 平板大屏/专注全屏写作时居中保持舒适行宽（约 740dp），避免文字横拉满屏
        val editorSidePadPx = with(density) {
            val extra = ((maxWidth - 740.dp) / 2f).coerceAtLeast(0.dp)
            (20.dp + extra).roundToPx()
        }
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.fillMaxSize().liquidGlassBackdrop(backdrop, c.editorBg)) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize().clipToBounds(),
                        factory = { ctx -> buildEditorViews(ctx, controller, EditorTheme(ctx, dark, fontVersion), statusTopPx, editorSidePadPx) },
                        update = { v ->
                            val header = (v as NestedScrollView).findViewWithTag<TextView>("header")
                            val lp = header.layoutParams as LinearLayout.LayoutParams
                            val want = statusTopPx + (60 * v.resources.displayMetrics.density).toInt()
                            if (lp.topMargin != want) {
                                lp.topMargin = want
                                header.layoutParams = lp
                            }
                            val ed = controller.editor
                            if (ed != null && (ed.paddingLeft != editorSidePadPx || ed.paddingRight != editorSidePadPx)) {
                                ed.setPadding(editorSidePadPx, ed.paddingTop, editorSidePadPx, ed.paddingBottom)
                            }
                        },
                    )

                    if (lockedGate) {
                        Box(Modifier.fillMaxSize().background(c.editorBg)) {
                            LockedPlaceholder(
                                title = "此隐私笔记已锁定",
                                subtitle = if (PrivacyLock.usesDeviceLock) "验证手机指纹、人脸或锁屏密码以查看内容" else "输入隐私密码或验证指纹/人脸以查看内容",
                                buttonText = "查看备忘录",
                                onUnlockClick = { showUnlock = true },
                            )
                        }
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = !lockedGate && controller.deleted,
                    enter = fadeIn(tween(180)) + slideInVertically(spring(0.84f, 440f)) { -it / 2 },
                    exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { -it / 2 },
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 62.dp),
                ) {
                    DeletedBanner(Modifier) { controller.restore() }
                }

                FloatingTopBar(
                    scrolled = !lockedGate && controller.scrolled,
                    smallTitle = null,
                    background = c.editorBg,
                    left = {
                        if (embedded) {
                            if (onToggleFocusMode != null) {
                                GlassCircle(
                                    icon = Ic.Sidebar,
                                    tint = if (focusModeActive) c.tint else c.label,
                                ) { onToggleFocusMode() }
                            }
                        } else {
                            GlassCircle(Ic.ChevronLeft) {
                                holdTrayForImeSwitch = false
                                panelOpen = false
                                attachMenu = false
                                moreMenu = false
                                controller.endEditing(context)
                                nav.pop()
                            }
                        }
                    },
                    right = {
                        AnimatedContent(
                            targetState = when {
                                lockedGate -> 0
                                editing -> 1
                                else -> 2
                            },
                            contentAlignment = Alignment.CenterEnd,
                            transitionSpec = {
                                ((fadeIn(tween(180)) + scaleIn(spring(0.82f, 480f), initialScale = 0.90f))
                                    .togetherWith(fadeOut(tween(130)) + scaleOut(tween(140), targetScale = 0.90f)))
                                    .using(SizeTransform(clip = false))
                            },
                            label = "editorTopRight",
                        ) { mode ->
                            when (mode) {
                                0 -> Spacer(Modifier.width(1.dp))
                                1 -> Row(verticalAlignment = Alignment.CenterVertically) {
                                    GlassCapsule {
                                        CapsuleButton(Ic.Undo, enabled = controller.canUndo) { controller.editor?.undo() }
                                        CapsuleButton(Ic.Redo, enabled = controller.canRedo) { controller.editor?.redo() }
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    TintCircle(Ic.Check) {
                                        holdTrayForImeSwitch = false
                                        panelOpen = false
                                        attachMenu = false
                                        controller.endEditing(context)
                                    }
                                }
                                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (controller.locked && !controller.deleted) {
                                        GlassCircle(Ic.Unlock, tint = c.tint) {
                                            holdTrayForImeSwitch = false
                                            panelOpen = false
                                            attachMenu = false
                                            moreMenu = false
                                            controller.flush()
                                            PrivacyLock.lockAll()
                                        }
                                        Spacer(Modifier.width(10.dp))
                                    }
                                    GlassCapsule {
                                        CapsuleButton(Ic.Share) {
                                            moreMenu = false
                                            attachMenu = false
                                            val snap = controller.snapshotForShare()
                                            scope.launch {
                                                val (plain, html) = withContext(AppExecutors.cpu) {
                                                    com.memo.notes.editor.DocSpannable.toShareText(snap) to
                                                        com.memo.notes.editor.DocSpannable.toShareHtml(snap)
                                                }
                                                val send = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, plain)
                                                    putExtra(Intent.EXTRA_HTML_TEXT, html)
                                                }
                                                runCatching { context.startActivity(Intent.createChooser(send, "共享备忘录")) }
                                            }
                                        }
                                        CapsuleButton(Ic.Ellipsis) {
                                            attachMenu = false
                                            val next = !moreMenu
                                            if (next) {
                                                menuImages = controller.imageFiles().distinct()
                                            }
                                            moreMenu = next
                                        }
                                    }
                                }
                            }
                        }
                    },
                )

                androidx.compose.animation.AnimatedVisibility(
                    visible = !lockedGate && finding,
                    enter = fadeIn(tween(180)) + slideInVertically(spring(0.84f, 460f)) { -it / 2 },
                    exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { -it / 2 },
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 62.dp),
                ) {
                    FindBar(
                        controller = controller,
                        initialQuery = initialFindQuery,
                        autoFocus = initialFindQuery.isEmpty(),
                        modifier = Modifier,
                        onDone = {
                            finding = false
                            initialFindQuery = ""
                            controller.editor?.clearFind()
                        },
                    )
                }

                // 统一底部工具容器：非编辑态 <-> 编辑态丝滑交叉形变并随键盘/格式面板一体升降
                val panelCollapsing = !editing && !lockedGate && panelTrayAnim.value > 28f
                val showAccessoryBar = editing || panelCollapsing
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(bottom = barBottomInsetDp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !lockedGate && !showAccessoryBar && !controller.deleted && !finding,
                        enter = fadeIn(tween(200)) +
                            slideInVertically(spring(dampingRatio = 0.84f, stiffness = 460f)) { it / 2 } +
                            scaleIn(spring(dampingRatio = 0.84f, stiffness = 460f), initialScale = 0.94f),
                        exit = fadeOut(tween(140)) +
                            slideOutVertically(tween(170, easing = FastOutSlowInEasing)) { -it / 3 } +
                            scaleOut(tween(150), targetScale = 0.94f),
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlassCapsule {
                                CapsuleButton(Ic.Checklist) {
                                    attachMenu = false
                                    controller.startEditing(context, atEnd = true)
                                    controller.editor?.let { ed ->
                                        val s = ed.text!!
                                        val pos = ed.selectionStart
                                        if (pos > 0 && s[pos - 1] != '\n') s.insert(pos, "\n")
                                        if (ed.currentFormat().list != ListKind.CHECK) ed.toggleChecklist()
                                    }
                                }
                                CapsuleButton(Ic.Paperclip, active = attachMenu) {
                                    moreMenu = false
                                    attachMenu = !attachMenu
                                }
                                CapsuleButton(Ic.Pen) { openSketch() }
                            }
                            Spacer(Modifier.weight(1f))
                            GlassCircle(Ic.Compose) {
                                attachMenu = false
                                moreMenu = false
                                controller.endEditing(context)
                                if (onNewNote != null) onNewNote(controller.folderId, controller.locked)
                                else nav.replaceTop(Route.Editor(null, controller.folderId, initialLocked = controller.locked))
                            }
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = showAccessoryBar,
                        enter = fadeIn(tween(200)) +
                            slideInVertically(spring(dampingRatio = 0.82f, stiffness = 440f)) { it / 2 } +
                            scaleIn(spring(dampingRatio = 0.82f, stiffness = 440f), initialScale = 0.93f),
                        exit = fadeOut(tween(140)) +
                            slideOutVertically(tween(170, easing = FastOutSlowInEasing)) { it / 2 } +
                            scaleOut(tween(150), targetScale = 0.93f),
                    ) {
                        AccessoryBar(
                            panelOpen = panelOpen,
                            attachOpen = attachMenu,
                            onFormat = {
                                attachMenu = false
                                if (panelOpen) {
                                    holdTrayForImeSwitch = true
                                    panelOpen = false
                                    controller.showKeyboard(context)
                                } else {
                                    panelOpen = true
                                    controller.hideKeyboardKeepFocus(context)
                                }
                            },
                            onChecklist = {
                                attachMenu = false
                                controller.editor?.toggleChecklist()
                            },
                            onTable = {
                                attachMenu = false
                                controller.insert(TableAttachment(0, List(3) { List(3) { "" } }))
                            },
                            onAttach = { attachMenu = !attachMenu },
                            onPen = ::openSketch,
                            onDone = {
                                holdTrayForImeSwitch = false
                                attachMenu = false
                                panelOpen = false
                                controller.endEditing(context)
                            },
                        )
                    }
                }

                // 窗内浮层插入菜单：支持双向液态绽放/回缩动画，不抢 EditText 焦点
                IosInlineMenu(
                    visible = !lockedGate && attachMenu,
                    alignment = if (editing) Alignment.BottomCenter else Alignment.BottomStart,
                    transformOrigin = if (editing) TransformOrigin(0.62f, 1f) else TransformOrigin(0.28f, 1f),
                    modifier = Modifier.padding(
                        start = if (editing) 0.dp else 16.dp,
                        bottom = barBottomInsetDp + 66.dp,
                    ),
                    onDismiss = { attachMenu = false },
                    items = listOf(
                        MenuItem("选择照片", Ic.Photo, onClick = ::launchPhotoPicker),
                        MenuItem("拍照", Ic.Camera, onClick = ::launchCamera),
                        MenuItem("插入表格", Ic.Table) {
                            controller.insert(TableAttachment(0, List(3) { List(3) { "" } }))
                        },
                    ),
                )

                // 顶部“更多”菜单同样支持双向液态绽放/回缩动画
                IosInlineMenu(
                    visible = !lockedGate && moreMenu,
                    alignment = Alignment.TopEnd,
                    transformOrigin = TransformOrigin(0.92f, 0f),
                    modifier = Modifier.statusBarsPadding().padding(top = 62.dp, end = 16.dp),
                    onDismiss = { moreMenu = false },
                    items = if (controller.deleted) buildList {
                        add(MenuItem("恢复", Ic.Restore) { controller.restore() })
                        if (menuImages.isNotEmpty()) {
                            add(
                                MenuItem(
                                    title = if (menuImages.size == 1) "保存图片到相册" else "保存全部图片 (${menuImages.size})",
                                    icon = Ic.Download,
                                ) { saveNoteImagesToGallery(menuImages) }
                            )
                        }
                    } else buildList {
                        add(MenuItem("在备忘录中查找", Ic.Search) { finding = true })
                        add(MenuItem("导出备忘录", Ic.Download) { exportingNote = true })
                        if (menuImages.isNotEmpty()) {
                            add(
                                MenuItem(
                                    title = if (menuImages.size == 1) "保存图片到相册" else "保存全部图片 (${menuImages.size})",
                                    icon = Ic.Download,
                                ) { saveNoteImagesToGallery(menuImages) }
                            )
                        }
                        add(MenuItem("移动备忘录", Ic.MoveFolder) { moving = true })
                        add(MenuItem(if (controller.pinned) "取消置顶" else "置顶", Ic.Pin) { controller.togglePin() })
                        add(
                            MenuItem(
                                title = if (controller.locked) "移出隐私笔记" else "移入隐私笔记",
                                icon = if (controller.locked) Ic.Unlock else Ic.Lock,
                            ) {
                                if (controller.locked) {
                                    controller.updateLocked(false)
                                } else if (PrivacyLock.isConfigured) {
                                    controller.updateLocked(true)
                                } else {
                                    showSetPasswordForLock = true
                                }
                            }
                        )
                        add(null)
                        add(
                            MenuItem("删除", Ic.Trash, destructive = true) {
                                controller.trash {
                                    if (onTrashed != null) onTrashed() else nav.pop()
                                }
                            }
                        )
                    },
                )
            }

            // 底部键盘 / 格式面板统一弹性托盘
            val trayDp = with(density) { bottomTrayPx.toDp() }
            if (bottomTrayPx > 0 || panelRevealAnim.value > 0.01f) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(trayDp)
                        .clipToBounds(),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    val reveal = panelRevealAnim.value
                    if (panelShow || reveal > 0.01f) {
                        val panelH = with(density) { targetPanelPx.toDp() }
                        Box(
                            Modifier
                                .widthIn(max = 680.dp)
                                .fillMaxWidth()
                                .height(panelH)
                                .graphicsLayer {
                                    alpha = reveal.coerceIn(0f, 1f)
                                    val slideDp = 36.dp.toPx()
                                    translationY = (1f - reveal) * slideDp
                                    val sc = 0.96f + 0.04f * reveal
                                    scaleX = sc
                                    scaleY = sc
                                    transformOrigin = TransformOrigin(0.5f, 1f)
                                }
                        ) {
                            FormatPanel(controller.format, controller.editor, panelH) {
                                holdTrayForImeSwitch = true
                                panelOpen = false
                                controller.showKeyboard(context)
                            }
                        }
                    }
                }
            }
        }
    }
    }

    if (exportingNote) {
        IosAlert(
            title = "导出当前备忘录",
            message = "选择导出格式，可保存至手机任意目录用于备份或迁移到其他软件。",
            onDismiss = { exportingNote = false },
            buttons = listOf(
                AlertButton("Markdown (.md)", AlertButton.Kind.Primary) { launchSingleExport(SingleExportFormat.MD) },
                AlertButton("纯文本 (.txt)", AlertButton.Kind.Normal) { launchSingleExport(SingleExportFormat.TXT) },
                AlertButton("JSON (.json)", AlertButton.Kind.Normal) { launchSingleExport(SingleExportFormat.JSON) },
                AlertButton("取消", AlertButton.Kind.Cancel) { exportingNote = false },
            ),
        )
    }

    if (moving) {
        MoveSheet(currentFolder = controller.folderId, onDismiss = { moving = false }, onPick = { controller.moveTo(it); moving = false })
    }
    if (!lockedGate) {
        controller.imageToShow?.let { preview ->
            ImageViewer(
                files = preview.files,
                initialIndex = preview.initialIndex,
                locked = controller.locked,
                onDismiss = { controller.imageToShow = null },
            )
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
    if (showUnlock) {
        PrivacyUnlockFlow(
            title = "解锁隐私笔记",
            onDismiss = { showUnlock = false },
            onUnlocked = { showUnlock = false },
        )
    }
    if (showSetPasswordForLock) {
        PrivacySetupSheet(
            onDismiss = { showSetPasswordForLock = false },
            onConfigured = {
                showSetPasswordForLock = false
                controller.updateLocked(true)
            },
        )
    }
}

private fun buildEditorViews(
    ctx: android.content.Context,
    controller: EditorController,
    theme: EditorTheme,
    statusTopPx: Int,
    sidePadPx: Int,
): View {
    val dp = ctx.resources.displayMetrics.density
    val scroll = EditorScrollView(ctx).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        GpuRenderer.applyToView(this)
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
        setPadding(sidePadPx, (4 * dp).toInt(), sidePadPx, (160 * dp).toInt())
        GpuRenderer.applyToView(this)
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
    modifier: Modifier = Modifier,
    panelOpen: Boolean,
    attachOpen: Boolean,
    onFormat: () -> Unit,
    onChecklist: () -> Unit,
    onTable: () -> Unit,
    onAttach: () -> Unit,
    onPen: () -> Unit,
    onDone: () -> Unit,
) {
    Row(
        modifier
            .widthIn(max = 680.dp)
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            GlassCapsule(Modifier.fillMaxWidth()) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { CapsuleTextButton("Aa", active = panelOpen, onClick = onFormat) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { CapsuleButton(Ic.Checklist, onClick = onChecklist) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { CapsuleButton(Ic.Table, onClick = onTable) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { CapsuleButton(Ic.Paperclip, active = attachOpen, onClick = onAttach) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { CapsuleButton(Ic.Pen, onClick = onPen) }
            }
        }
        Spacer(Modifier.width(10.dp))
        GlassCircle(Ic.Xmark, iconSize = 20.dp, onClick = onDone)
    }
}

@Composable
private fun DeletedBanner(modifier: Modifier, onRestore: () -> Unit) {
    val c = LocalIos.current
    Row(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = RoundedCornerShape(18.dp),
                cornerRadius = 18.dp,
                frostStrength = 0.34f,
                blurRadiusDp = 5.5f,
                elevation = 8.dp,
                swellPressScale = 1.022f,
                enableGelPull = true,
            )
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T("已删除的备忘录不能编辑。", size = 15.sp, color = c.secondary, modifier = Modifier.weight(1f))
        GlassPill("恢复", bold = true, onClick = onRestore)
    }
}

@Composable
private fun FindBar(
    controller: EditorController,
    initialQuery: String = "",
    autoFocus: Boolean = true,
    modifier: Modifier,
    onDone: () -> Unit,
) {
    val c = LocalIos.current
    var q by remember(initialQuery) { mutableStateOf(initialQuery) }
    var count by remember { mutableIntStateOf(0) }
    var idx by remember { mutableIntStateOf(0) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(autoFocus) {
        if (autoFocus) fr.requestFocus()
    }
    LaunchedEffect(q, controller.loaded) {
        if (!controller.loaded) return@LaunchedEffect
        val trimmed = q.trim()
        count = controller.editor?.find(trimmed) ?: 0
        idx = 0
        if (count > 0) {
            delay(40)
            controller.editor?.focusFindMatch(0)
        }
    }
    Row(
        modifier
            .padding(horizontal = 14.dp)
            .fillMaxWidth()
            .height(50.dp)
            .liquidGlassSurface(
                shape = CircleShape,
                frostStrength = 0.34f,
                blurRadiusDp = 5.5f,
                swellPressScale = 1.025f,
                enableGelPull = true,
            )
            .padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Ic.Search, c.secondary, 17.dp)
        Spacer(Modifier.width(7.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (q.isEmpty()) T("在备忘录中查找", size = 16.sp, color = c.secondary, maxLines = 1)
            BasicTextField(
                value = q,
                onValueChange = { q = it },
                singleLine = true,
                textStyle = TextStyle(fontSize = 16.sp, color = c.label, fontFamily = com.memo.notes.editor.AppComposeFonts.family(null)),
                cursorBrush = SolidColor(c.tint),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    if (count > 0) {
                        idx = (idx + 1) % count
                        controller.editor?.focusFindMatch(idx)
                    }
                }),
                modifier = Modifier.fillMaxWidth().focusRequester(fr),
            )
        }
        if (q.isNotEmpty()) {
            T(
                text = if (count == 0) "0/0" else "${idx + 1}/$count",
                size = 13.sp,
                weight = FontWeight.Medium,
                color = if (count == 0) c.destructive else c.secondary,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        Box(
            Modifier
                .width(34.dp)
                .height(38.dp)
                .pressScale(enabled = count > 0) {
                    if (count > 0) {
                        idx = (idx - 1 + count) % count
                        controller.editor?.focusFindMatch(idx)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Ic.ChevronUp, if (count > 0) c.label else c.tertiary, 19.dp)
        }
        Box(
            Modifier
                .width(34.dp)
                .height(38.dp)
                .pressScale(enabled = count > 0) {
                    if (count > 0) {
                        idx = (idx + 1) % count
                        controller.editor?.focusFindMatch(idx)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Ic.ChevronDown, if (count > 0) c.label else c.tertiary, 19.dp)
        }
        Box(
            Modifier
                .padding(end = 4.dp)
                .pressScale(onClick = onDone)
                .padding(horizontal = 7.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            T("完成", size = 16.sp, weight = FontWeight.SemiBold, color = c.tint, maxLines = 1)
        }
    }
}
