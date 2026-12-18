package com.memo.notes.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.memo.notes.security.PrivacyLock
import com.memo.notes.ui.theme.LocalIos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 仿 iOS 胶囊开关 */
@Composable
fun IosSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val c = LocalIos.current
    val track by animateColorAsState(
        targetValue = if (checked) Color(0xFF34C759) else c.fill,
        label = "swTrack",
    )
    val thumbX by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 600f),
        label = "swThumb",
    )
    Box(
        Modifier
            .size(width = 51.dp, height = 31.dp)
            .clip(CircleShape)
            .background(if (enabled) track else c.fill)
            .clickable(remember { MutableInteractionSource() }, null, enabled = enabled) {
                onCheckedChange(!checked)
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset(x = thumbX)
                .size(27.dp)
                .shadow(3.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.16f), spotColor = Color.Black.copy(alpha = 0.22f))
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    imeAction: ImeAction = ImeAction.Next,
    onDone: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
) {
    val c = LocalIos.current
    var visible by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.card)
            .padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) T(placeholder, size = 16.sp, color = c.secondary)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    fontSize = 16.sp,
                    color = c.label,
                    fontFamily = com.memo.notes.editor.AppComposeFonts.family(null),
                ),
                cursorBrush = SolidColor(c.tint),
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = imeAction,
                ),
                keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
            )
        }
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .clickable(remember { MutableInteractionSource() }, null) { visible = !visible },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (visible) Ic.EyeOff else Ic.Eye, c.secondary, 18.dp)
        }
    }
}

@Composable
private fun PlainField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    imeAction: ImeAction = ImeAction.Done,
    onDone: (() -> Unit)? = null,
) {
    val c = LocalIos.current
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.card)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) T(placeholder, size = 16.sp, color = c.secondary)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                fontSize = 16.sp,
                color = c.label,
                fontFamily = com.memo.notes.editor.AppComposeFonts.family(null),
            ),
            cursorBrush = SolidColor(c.tint),
            keyboardOptions = KeyboardOptions(imeAction = imeAction),
            keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 首次设置 / 修改隐私笔记密码 */
@Composable
fun SetPasswordSheet(
    changing: Boolean,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val c = LocalIos.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bioSupported = remember(context) { PrivacyLock.canUseBiometrics(context) }

    var current by remember { mutableStateOf("") }
    var pwd by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf(if (changing) PrivacyLock.passwordHint else "") }
    var useBio by remember { mutableStateOf(if (changing) PrivacyLock.biometricEnabled else bioSupported) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val firstFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    fun submit() {
        if (busy) return
        if (changing && current.isEmpty()) {
            error = "请输入当前密码"
            return
        }
        if (pwd.length < PrivacyLock.MIN_PASSWORD_LEN) {
            error = "密码长度至少需要 ${PrivacyLock.MIN_PASSWORD_LEN} 位"
            return
        }
        if (pwd != confirm) {
            error = "两次输入的新密码不一致"
            return
        }
        busy = true
        error = null
        scope.launch {
            val ok = withContext(Dispatchers.Default) {
                if (changing && !PrivacyLock.checkPassword(context, current)) {
                    false
                } else {
                    PrivacyLock.setPassword(context, pwd, hint, useBio)
                    true
                }
            }
            busy = false
            if (ok) {
                onSaved()
            } else {
                error = "当前密码不正确"
            }
        }
    }

    IosSheet(onDismiss = onDismiss) {
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp)) {
            T(
                if (changing) "修改隐私密码" else "设置隐私密码",
                size = 17.sp, weight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.Center),
            )
            GlassCircle(Ic.Xmark, size = 38.dp, iconSize = 17.dp, modifier = Modifier.align(Alignment.CenterEnd), onClick = onDismiss)
        }
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            T(
                if (changing) "修改密码后将统一用于解锁所有隐私笔记。"
                else "隐私笔记仅保存在本机并隐藏内容预览，退出后台后自动重新锁定。请妥善记住密码。",
                size = 13.sp, color = c.secondary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
            if (changing) {
                PasswordField(
                    value = current,
                    onValueChange = { current = it; error = null },
                    placeholder = "当前密码",
                    imeAction = ImeAction.Next,
                    focusRequester = firstFocus,
                )
            }
            PasswordField(
                value = pwd,
                onValueChange = { pwd = it; error = null },
                placeholder = if (changing) "新密码（至少 ${PrivacyLock.MIN_PASSWORD_LEN} 位）" else "输入密码（至少 ${PrivacyLock.MIN_PASSWORD_LEN} 位）",
                imeAction = ImeAction.Next,
                focusRequester = if (!changing) firstFocus else null,
            )
            PasswordField(
                value = confirm,
                onValueChange = { confirm = it; error = null },
                placeholder = "再次输入密码",
                imeAction = ImeAction.Next,
            )
            PlainField(
                value = hint,
                onValueChange = { hint = it },
                placeholder = "密码提示（选填）",
                imeAction = ImeAction.Done,
                onDone = ::submit,
            )
            if (bioSupported) {
                Box(Modifier.clip(RoundedCornerShape(16.dp))) {
                    GroupedRow(
                        first = true, last = true,
                        modifier = Modifier.heightIn(min = 52.dp),
                        onClick = { useBio = !useBio },
                    ) {
                        T("启用指纹 / 人脸解锁", size = 16.sp, modifier = Modifier.weight(1f))
                        IosSwitch(checked = useBio, onCheckedChange = { useBio = it })
                    }
                }
            }
            if (error != null) {
                T(error!!, size = 13.sp, color = c.destructive, modifier = Modifier.padding(horizontal = 4.dp))
            }
            Spacer(Modifier.height(2.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(CircleShape)
                    .background(if (busy) c.fill else c.tint)
                    .pressScale(enabled = !busy, scale = 0.97f, onClick = ::submit),
                contentAlignment = Alignment.Center,
            ) {
                T(
                    if (busy) "正在保存…" else "完成",
                    size = 17.sp, weight = FontWeight.SemiBold,
                    color = if (busy) c.secondary else c.onTint,
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** 输入密码或调用指纹/面容解锁隐私笔记 */
@Composable
fun UnlockSheet(
    title: String = "解锁隐私笔记",
    autoPromptBiometric: Boolean = true,
    onDismiss: () -> Unit,
    onUnlocked: () -> Unit,
) {
    val c = LocalIos.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val canBio = remember(context) { PrivacyLock.biometricEnabled && PrivacyLock.canUseBiometrics(context) }

    var pwd by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var wrongAttempts by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val focusReq = remember { FocusRequester() }

    fun triggerBio() {
        PrivacyLock.authenticateBiometric(
            context = context,
            title = title,
            onSuccess = onUnlocked,
            onError = { msg -> if (!msg.isNullOrBlank()) error = msg },
        )
    }

    LaunchedEffect(Unit) {
        if (autoPromptBiometric && canBio) {
            triggerBio()
        } else {
            runCatching { focusReq.requestFocus() }
        }
    }

    fun submit() {
        if (busy || pwd.isEmpty()) return
        busy = true
        error = null
        scope.launch {
            val ok = withContext(Dispatchers.Default) { PrivacyLock.unlockWithPassword(context, pwd) }
            busy = false
            if (ok) {
                onUnlocked()
            } else {
                wrongAttempts++
                pwd = ""
                error = "密码不正确，请重试"
            }
        }
    }

    IosSheet(onDismiss = onDismiss) {
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp)) {
            T(title, size = 17.sp, weight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
            GlassCircle(Ic.Xmark, size = 38.dp, iconSize = 17.dp, modifier = Modifier.align(Alignment.CenterEnd), onClick = onDismiss)
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PasswordField(
                value = pwd,
                onValueChange = { pwd = it; error = null },
                placeholder = "输入隐私密码",
                imeAction = ImeAction.Done,
                onDone = ::submit,
                focusRequester = focusReq,
            )
            if (error != null) {
                T(error!!, size = 13.sp, color = c.destructive, modifier = Modifier.padding(horizontal = 4.dp))
            }
            if (wrongAttempts > 0 && PrivacyLock.passwordHint.isNotBlank()) {
                T("密码提示：${PrivacyLock.passwordHint}", size = 13.sp, color = c.secondary, modifier = Modifier.padding(horizontal = 4.dp))
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(CircleShape)
                    .background(if (busy || pwd.isEmpty()) c.fill else c.tint)
                    .pressScale(enabled = !busy && pwd.isNotEmpty(), scale = 0.97f, onClick = ::submit),
                contentAlignment = Alignment.Center,
            ) {
                T(
                    if (busy) "正在验证…" else "解锁",
                    size = 17.sp, weight = FontWeight.SemiBold,
                    color = if (busy || pwd.isEmpty()) c.secondary else c.onTint,
                )
            }
            if (canBio) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(CircleShape)
                        .background(c.card)
                        .pressScale(scale = 0.97f, onClick = ::triggerBio),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Ic.ShieldLock, c.tint, 19.dp)
                        Spacer(Modifier.width(8.dp))
                        T("使用指纹 / 人脸解锁", size = 16.sp, weight = FontWeight.Medium, color = c.tint)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/**
 * 首次开启隐私笔记向导（参考 iOS 备忘录）：
 * - 设备已设开屏锁（指纹 / 人脸 / 锁屏密码）时，优先提供「直接调用手机开屏指纹/人脸解锁」与「独立密码」双选；
 * - 未设系统开屏锁时直接进入独立密码设置。
 */
@Composable
fun PrivacySetupSheet(
    onDismiss: () -> Unit,
    onConfigured: () -> Unit,
) {
    val c = LocalIos.current
    val context = LocalContext.current
    val canDevice = remember(context) { PrivacyLock.canUseDeviceLock(context) }
    val canBio = remember(context) { PrivacyLock.canUseBiometrics(context) }
    var useCustomPassword by remember { mutableStateOf(!canDevice) }
    var error by remember { mutableStateOf<String?>(null) }

    if (useCustomPassword) {
        SetPasswordSheet(
            changing = false,
            onDismiss = onDismiss,
            onSaved = onConfigured,
        )
        return
    }

    IosSheet(onDismiss = onDismiss) {
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp)) {
            T("开启隐私笔记", size = 17.sp, weight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
            GlassCircle(Ic.Xmark, size = 38.dp, iconSize = 17.dp, modifier = Modifier.align(Alignment.CenterEnd), onClick = onDismiss)
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            T(
                "选择隐私笔记的解锁方式。隐私笔记与普通文件夹和搜索隔离，退出后台后自动重新锁定。",
                size = 13.sp, color = c.secondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Box(Modifier.clip(RoundedCornerShape(22.dp))) {
                Column {
                    GroupedRow(
                        first = true, last = false,
                        modifier = Modifier.heightIn(min = 72.dp),
                        onClick = {
                            error = null
                            PrivacyLock.authenticateDeviceLock(
                                context = context,
                                title = "开启隐私笔记保护",
                                subtitle = if (canBio) "验证手机指纹、人脸或锁屏密码" else "验证手机锁屏密码",
                                onSuccess = {
                                    PrivacyLock.enableDeviceLock(context)
                                    onConfigured()
                                },
                                onError = { msg -> if (!msg.isNullOrBlank()) error = msg },
                            )
                        },
                    ) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(c.tint.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Ic.ShieldLock, c.tint, 22.dp)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                T("使用手机开屏解锁", size = 16.sp, weight = FontWeight.SemiBold)
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(c.tint.copy(alpha = 0.16f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                ) {
                                    T("推荐", size = 11.sp, weight = FontWeight.SemiBold, color = c.tint)
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            T(
                                if (canBio) "直接调用本机指纹、人脸或锁屏密码，无需额外记密码"
                                else "直接调用本机锁屏密码，录入指纹/人脸后将自动支持",
                                size = 12.sp, color = c.secondary,
                            )
                        }
                        Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                    }
                    GroupedRow(
                        first = false, last = true,
                        modifier = Modifier.heightIn(min = 70.dp),
                        onClick = { useCustomPassword = true },
                    ) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(c.fill),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Ic.Lock, c.label, 20.dp)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                            T("设置独立隐私密码", size = 16.sp, weight = FontWeight.SemiBold)
                            Spacer(Modifier.height(2.dp))
                            T("为备忘录单独设密，并可同时开启指纹与人脸快捷解锁", size = 12.sp, color = c.secondary)
                        }
                        Icon(Ic.ChevronRight, c.tertiary, 15.dp)
                    }
                }
            }
            if (error != null) {
                T(error!!, size = 13.sp, color = c.destructive, modifier = Modifier.padding(horizontal = 4.dp))
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/**
 * 统一解锁入口：
 * - 手机开屏模式：直接调起安卓系统指纹 / 人脸 / 锁屏验证；
 * - 独立密码模式：打开密码面板（启用生物识别时自动拉起指纹/人脸）。
 */
@Composable
fun PrivacyUnlockFlow(
    title: String = "解锁隐私笔记",
    onDismiss: () -> Unit,
    onUnlocked: () -> Unit,
) {
    val context = LocalContext.current
    if (PrivacyLock.usesDeviceLock) {
        var errMsg by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) {
            PrivacyLock.authenticateDeviceLock(
                context = context,
                title = title,
                subtitle = "验证手机指纹、人脸或锁屏密码",
                onSuccess = onUnlocked,
                onError = { msg ->
                    if (msg.isNullOrBlank()) onDismiss()
                    else errMsg = msg
                },
            )
        }
        errMsg?.let { msg ->
            IosAlert(
                title = "无法调用系统解锁",
                message = msg,
                onDismiss = onDismiss,
                buttons = listOf(
                    AlertButton("知道了", AlertButton.Kind.Primary) { onDismiss() },
                ),
            )
        }
    } else {
        UnlockSheet(
            title = title,
            onDismiss = onDismiss,
            onUnlocked = onUnlocked,
        )
    }
}

/** 隐私笔记未解锁时的全屏遮罩页 */
@Composable
fun LockedPlaceholder(
    title: String,
    subtitle: String,
    buttonText: String = "查看备忘录",
    onUnlockClick: () -> Unit,
) {
    val c = LocalIos.current
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(c.tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Ic.Lock, c.tint, 34.dp)
        }
        Spacer(Modifier.height(20.dp))
        T(title, size = 22.sp, weight = FontWeight.Bold, align = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        T(subtitle, size = 15.sp, color = c.secondary, align = TextAlign.Center)
        Spacer(Modifier.height(26.dp))
        Box(
            Modifier
                .height(48.dp)
                .clip(CircleShape)
                .background(c.tint)
                .pressScale(scale = 0.95f, onClick = onUnlockClick)
                .padding(horizontal = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            T(buttonText, size = 16.sp, weight = FontWeight.SemiBold, color = c.onTint)
        }
    }
}
