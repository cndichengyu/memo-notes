package com.memo.notes.ui.components

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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
import com.memo.notes.R
import com.memo.notes.ui.Haptics
import com.memo.notes.ui.theme.LocalIos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

internal enum class CoffeePayChannel(
    val title: String,
    val badge: String,
    val hint: String,
    val resId: Int,
    val topColor: Color,
    val bottomColor: Color,
    val topArgb: Int,
    val bottomArgb: Int,
    val filePrefix: String,
) {
    WECHAT(
        title = "微信支付",
        badge = "微信扫一扫 · 请喝咖啡",
        hint = "保存后打开微信「扫一扫」选择相册即可",
        resId = R.drawable.qr_wechat,
        topColor = Color(0xFF07C160),
        bottomColor = Color(0xFF059E4E),
        topArgb = 0xFF07C160.toInt(),
        bottomArgb = 0xFF059E4E.toInt(),
        filePrefix = "MemoNotes_WeChat_Coffee",
    ),
    ALIPAY(
        title = "支付宝",
        badge = "支付宝扫一扫 · 请喝咖啡",
        hint = "保存后打开支付宝「扫一扫」选择相册即可",
        resId = R.drawable.qr_alipay,
        topColor = Color(0xFF1677FF),
        bottomColor = Color(0xFF0E5EDB),
        topArgb = 0xFF1677FF.toInt(),
        bottomArgb = 0xFF0E5EDB.toInt(),
        filePrefix = "MemoNotes_Alipay_Coffee",
    ),
}

/**
 * 「请开发者喝杯咖啡」赞赏弹窗：
 * - 微信支付 / 支付宝双渠道平滑切换与品牌色彩渐变联动
 * - 纯净高清无名收款码，保留 100% 扫码识别率
 * - 一键合成高清赞赏海报并保存至系统相册
 */
@Composable
fun DonateCoffeeSheet(onDismiss: () -> Unit) {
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

    val cardTop by animateColorAsState(channel.topColor, tween(280), label = "coffeeTop")
    val cardBot by animateColorAsState(channel.bottomColor, tween(280), label = "coffeeBot")

    IosSheet(onDismiss = onDismiss) {
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
            T("请开发者喝杯咖啡", size = 17.sp, weight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
            GlassCircle(Ic.Xmark, size = 38.dp, iconSize = 17.dp, modifier = Modifier.align(Alignment.CenterEnd), onClick = onDismiss)
        }

        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            T(
                text = "本应用免费开源、默认本地离线、无广告零追踪。\n如果它让你的记录更顺手，欢迎随心请喝一杯咖啡 ☕",
                size = 13.sp,
                color = c.secondary,
                align = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            )

            Spacer(Modifier.height(14.dp))

            // 微信 / 支付宝 iOS 分段切换条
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
                            .height(36.dp)
                            .clip(CircleShape)
                            .then(
                                if (selected) Modifier
                                    .shadow(4.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.12f))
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
                            size = 14.sp,
                            weight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) c.label else c.secondary,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // 品牌色渐变赞赏卡片（纯白高清收款码居中悬浮）
            Column(
                Modifier
                    .fillMaxWidth()
                    .shadow(16.dp, RoundedCornerShape(28.dp), ambientColor = cardTop.copy(alpha = 0.30f))
                    .clip(RoundedCornerShape(28.dp))
                    .background(Brush.verticalGradient(listOf(cardTop, cardBot)))
                    .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(28.dp))
                    .padding(horizontal = 22.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.18f))
                        .padding(horizontal = 14.dp, vertical = 5.dp),
                ) {
                    T(channel.badge, size = 13.sp, weight = FontWeight.SemiBold, color = Color.White)
                }

                Spacer(Modifier.height(16.dp))

                AnimatedContent(
                    targetState = channel,
                    transitionSpec = {
                        (fadeIn(tween(200)) + scaleIn(initialScale = 0.94f, animationSpec = tween(220))) togetherWith fadeOut(tween(120))
                    },
                    label = "memoQrSwitch",
                ) { ch ->
                    Box(
                        Modifier
                            .size(226.dp)
                            .shadow(12.dp, RoundedCornerShape(22.dp), ambientColor = Color.Black.copy(alpha = 0.18f))
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color.White)
                            .padding(8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(ch.resId),
                            contentDescription = "${ch.title}收款码",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .size(210.dp)
                                .clip(RoundedCornerShape(14.dp)),
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                T(
                    text = channel.hint,
                    size = 12.sp,
                    color = Color.White.copy(alpha = 0.88f),
                    align = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(16.dp))

            // 一键保存纯净收款码海报到相册
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .pressScale(scale = 0.97f) {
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
                    .clip(CircleShape)
                    .background(c.tint),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (savedFeedback) Ic.Check else Ic.Download, c.onTint, 18.dp)
                Spacer(Modifier.width(8.dp))
                T(
                    text = if (savedFeedback) "已保存到相册" else "保存收款码到相册",
                    size = 15.5.sp,
                    weight = FontWeight.SemiBold,
                    color = c.onTint,
                    maxLines = 1,
                )
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}

/** 合成高清纯净赞赏收款码海报并保存至系统相册（供独立赞赏页与更新后弹窗共用） */
internal suspend fun saveCoffeePosterToGallery(context: Context, channel: CoffeePayChannel): Boolean =
    withContext(com.memo.notes.core.AppExecutors.io) {
        runCatching {
            val qrBmp = BitmapFactory.decodeResource(context.resources, channel.resId) ?: return@withContext false
            val w = 1080
            val h = 1320
            val poster = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(poster)

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 0f, h.toFloat(), channel.topArgb, channel.bottomArgb, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = 54f
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("请开发者喝杯咖啡", w * 0.5f, 156f, titlePaint)

            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xE6FFFFFF.toInt()
                textSize = 34f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(channel.badge, w * 0.5f, 224f, subPaint)

            val cardSide = 780f
            val cardLeft = (w - cardSide) * 0.5f
            val cardTop = 290f
            val cardRect = RectF(cardLeft, cardTop, cardLeft + cardSide, cardTop + cardSide)
            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
            }
            canvas.drawRoundRect(cardRect, 56f, 56f, cardPaint)

            val qrPad = 36
            val dst = Rect(
                (cardLeft + qrPad).toInt(),
                (cardTop + qrPad).toInt(),
                (cardLeft + cardSide - qrPad).toInt(),
                (cardTop + cardSide - qrPad).toInt(),
            )
            val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(qrBmp, null, dst, bmpPaint)

            val footPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xD9FFFFFF.toInt()
                textSize = 32f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("备忘录 Memo Notes · 感谢你的支持", w * 0.5f, 1184f, footPaint)

            val fileName = "${channel.filePrefix}_${System.currentTimeMillis()}.png"
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MemoNotes")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
                resolver.openOutputStream(uri)?.use { out ->
                    poster.compress(Bitmap.CompressFormat.PNG, 100, out)
                } ?: return@withContext false
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "MemoNotes").apply { mkdirs() }
                val outFile = File(dir, fileName)
                FileOutputStream(outFile).use { out ->
                    poster.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf("image/png"), null)
            }
            poster.recycle()
            true
        }.getOrDefault(false)
    }
