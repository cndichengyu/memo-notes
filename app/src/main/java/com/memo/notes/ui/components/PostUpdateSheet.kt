package com.memo.notes.ui.components

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.memo.notes.ui.Haptics
import com.memo.notes.ui.theme.LocalIos
import com.memo.notes.update.PostUpdateInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 每次版本更新后首次打开自动弹出的「更新内容 + 请开发者喝杯咖啡 ☕」综合弹窗：
 * - 上半区清晰展示新版本号、核心更新亮点；
 * - 下半区内置温暖苹果风「请开发者喝杯咖啡 ☕」赞赏卡片，支持微信支付 / 支付宝一键切换与保存高清收款码到相册；
 * - 底部固定「开始使用」按钮，关闭后登记当前版本已读，不再重复打扰。
 */
@Composable
fun PostUpdateSheet(
    info: PostUpdateInfo,
    onDismiss: () -> Unit,
) {
    val c = LocalIos.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var channelIdx by remember { mutableIntStateOf(0) }
    val channel = CoffeePayChannel.entries[channelIdx]
    var savedFeedback by remember { mutableStateOf(false) }

    LaunchedEffect(savedFeedback) {
        if (savedFeedback) {
            delay(1800)
            savedFeedback = false
        }
    }

    val cardTop by animateColorAsState(channel.topColor, tween(260), label = "postCoffeeTop")
    val cardBot by animateColorAsState(channel.bottomColor, tween(260), label = "postCoffeeBot")

    IosSheet(onDismiss = onDismiss) {
        // 顶部版本徽章与关闭按钮
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)) {
            Row(
                Modifier
                    .align(Alignment.Center)
                    .clip(CircleShape)
                    .background(c.tint.copy(alpha = if (c.dark) 0.20f else 0.14f))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Ic.ArrowUpCircle, c.tint, 14.dp)
                Spacer(Modifier.width(5.dp))
                T(
                    text = if (info.isManualPreview) "当前版本 v${info.version}" else "已更新至 v${info.version}",
                    size = 13.sp,
                    weight = FontWeight.SemiBold,
                    color = c.tint,
                )
            }
            GlassCircle(
                icon = Ic.Xmark,
                size = 38.dp,
                iconSize = 17.dp,
                modifier = Modifier.align(Alignment.CenterEnd),
                onClick = onDismiss,
            )
        }

        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 570.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 标题区
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                T(
                    text = "欢迎体验新版本",
                    size = 22.sp,
                    weight = FontWeight.Bold,
                    align = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                T(
                    text = info.headline,
                    size = 13.5.sp,
                    color = c.secondary,
                    align = TextAlign.Center,
                )
            }

            // 更新内容卡片
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(c.card)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(c.tint.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Ic.Check, c.tint, 14.dp)
                    }
                    Spacer(Modifier.width(9.dp))
                    T("本次更新内容", size = 15.5.sp, weight = FontWeight.SemiBold)
                }

                info.highlights.forEachIndexed { idx, item ->
                    if (idx > 0) {
                        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.separator.copy(alpha = 0.7f)))
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Box(
                            Modifier
                                .padding(top = 6.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(c.tint)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            if (item.title.isNotBlank()) {
                                T(item.title, size = 14.5.sp, weight = FontWeight.SemiBold)
                                Spacer(Modifier.height(2.dp))
                                T(item.detail, size = 13.sp, color = c.secondary)
                            } else {
                                T(item.detail, size = 13.5.sp, color = c.label)
                            }
                        }
                    }
                }
            }

            // 内置「请开发者喝杯咖啡 ☕」赞赏卡片
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(c.card)
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(if (c.dark) Color(0xFF332619) else Color(0xFFFFF3E4)),
                        contentAlignment = Alignment.Center,
                    ) {
                        T("☕", size = 19.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        T("请开发者喝杯咖啡 ☕", size = 15.5.sp, weight = FontWeight.SemiBold)
                        Spacer(Modifier.height(1.dp))
                        T("免费开源、纯本地离线、无广告，欢迎随心支持", size = 12.sp, color = c.secondary)
                    }
                }

                Spacer(Modifier.height(12.dp))

                // 微信 / 支付宝分段切换
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(c.fill)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    CoffeePayChannel.entries.forEachIndexed { idx, ch ->
                        val selected = idx == channelIdx
                        Box(
                            Modifier
                                .weight(1f)
                                .height(34.dp)
                                .clip(CircleShape)
                                .then(
                                    if (selected) Modifier
                                        .shadow(3.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.12f))
                                        .background(c.card)
                                    else Modifier
                                )
                                .pressScale(scale = 0.97f) {
                                    if (channelIdx != idx) {
                                        Haptics.tick(context)
                                        channelIdx = idx
                                        savedFeedback = false
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            T(
                                text = ch.title,
                                size = 13.5.sp,
                                weight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) c.label else c.secondary,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // 紧凑高清二维码品牌渐变卡
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.verticalGradient(listOf(cardTop, cardBot)))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(22.dp))
                        .padding(horizontal = 16.dp, vertical = 15.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AnimatedContent(
                        targetState = channel,
                        transitionSpec = {
                            (fadeIn(tween(180)) + scaleIn(initialScale = 0.94f, animationSpec = tween(200))) togetherWith fadeOut(tween(110))
                        },
                        label = "postUpdateQr",
                    ) { ch ->
                        Box(
                            Modifier
                                .size(182.dp)
                                .shadow(10.dp, RoundedCornerShape(18.dp), ambientColor = Color.Black.copy(alpha = 0.16f))
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color.White)
                                .padding(7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                painter = painterResource(ch.resId),
                                contentDescription = "${ch.title}收款码",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(168.dp)
                                    .clip(RoundedCornerShape(12.dp)),
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    T(
                        text = channel.hint,
                        size = 11.5.sp,
                        color = Color.White.copy(alpha = 0.90f),
                        align = TextAlign.Center,
                    )

                    Spacer(Modifier.height(10.dp))

                    // 保存收款码到相册按钮
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.20f))
                            .border(0.8.dp, Color.White.copy(alpha = 0.32f), CircleShape)
                            .pressScale(scale = 0.96f) {
                                scope.launch {
                                    val ok = saveCoffeePosterToGallery(context, channel)
                                    if (ok) {
                                        Haptics.tick(context)
                                        savedFeedback = true
                                        Toast.makeText(context, "已保存${channel.title}收款码到相册", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "保存失败，请直接截屏扫码", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (savedFeedback) Ic.Check else Ic.Download, Color.White, 15.dp)
                        Spacer(Modifier.width(6.dp))
                        T(
                            text = if (savedFeedback) "已保存到相册" else "保存收款码到相册",
                            size = 13.sp,
                            weight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                    }
                }
            }

            Spacer(Modifier.height(2.dp))
        }

        // 固定底部操作栏
        Box(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .pressScale(scale = 0.97f, onClick = onDismiss)
                    .clip(CircleShape)
                    .background(c.tint),
                contentAlignment = Alignment.Center,
            ) {
                T("开始使用", size = 16.sp, weight = FontWeight.SemiBold, color = c.onTint)
            }
        }
    }
}
