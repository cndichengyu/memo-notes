package com.memo.notes.editor

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.fonts.FontStyle
import android.graphics.fonts.SystemFonts
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import com.memo.notes.NotesApp
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import androidx.compose.ui.text.font.FontFamily as ComposeFontFamily

/**
 * 应用字体：表情 → 拉丁文 → 中文 → 系统字体，依次回退。
 * 支持在设置中实时切换为系统自带字体或系统自带表情。
 *
 * * 表情：微软 Fluent Emoji Color（MIT 许可），由矢量 SVG 渲染并打包成 CBDT 位图字体，见 tools/emoji。
 *   cmap 只收录默认显示为表情的字符，©、♥、数字等只在后跟 U+FE0F 时才被接管，普通文字不受影响。
 * * 拉丁文、数字：Inter 可变字体（SIL OFL 1.1），最接近苹果 SF 的开源字体。
 * * 中文：HarmonyOS Sans SC 常规 + 半粗（华为，免费随软件分发，不得修改字体文件，需在应用内注明）。
 *   苹方最粗就是 Semibold，iOS 的“粗体”也是它，所以这里同样用半粗当粗体。
 *
 * * 等宽：系统自带的等宽字体（通常是 DroidSansMono），中文同样回退到 HarmonyOS Sans。
 *
 * 字体文件在 APK 里不压缩，直接内存映射，不额外占内存。需要 Android 10（API 29）的 CustomFallbackBuilder；
 * 更老的系统用系统字体。
 */
object AppFonts {
    private const val PREF_SYSTEM_FONT = "use_system_font"
    private const val PREF_SYSTEM_EMOJI = "use_system_emoji"
    private const val EMOJI = "emoji/MemoEmoji.ttf"
    private const val INTER = "fonts/InterVariable.ttf"
    private const val INTER_ITALIC = "fonts/InterVariable-Italic.ttf"
    private const val CJK_REGULAR = "fonts/HarmonyOS_SansSC_Regular.ttf"
    private const val CJK_SEMIBOLD = "fonts/HarmonyOS_SansSC_Semibold.ttf"

    @Volatile
    private var emoji: FontFamily? = null
    @Volatile
    private var latin: FontFamily? = null
    @Volatile
    private var cjk: FontFamily? = null
    @Volatile
    private var mono: FontFamily? = null
    @Volatile
    private var monoFuture: java.util.concurrent.Future<FontFamily?>? = null
    private var inited = false
    private val cache = HashMap<Int, Typeface>()

    /** 是否改用系统自带文字字体（实时驱动界面与编辑器刷新） */
    var useSystemFont by mutableStateOf(false)
        private set

    /** 是否改用系统自带表情字体 */
    var useSystemEmoji by mutableStateOf(false)
        private set

    /** 每次切换字体/表情偏好时递增，供 Compose 与编辑器订阅刷新 */
    var configVersion by mutableIntStateOf(0)
        private set

    /** 当前设备是否支持内置字体（Android 10+） */
    val supportsCustomFonts: Boolean get() = Build.VERSION.SDK_INT >= 29

    @Synchronized
    fun init(context: Context) {
        if (inited) return
        inited = true
        val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
        useSystemFont = prefs.getBoolean(PREF_SYSTEM_FONT, false)
        useSystemEmoji = prefs.getBoolean(PREF_SYSTEM_EMOJI, false)
        if (Build.VERSION.SDK_INT < 29) return
        val am = context.applicationContext.assets
        val pool = com.memo.notes.core.AppExecutors.cpuExecutor
        // 并行在多核后台线程完成三套核心内置字体的内存映射与构建，避免主线程串行阻塞
        val emojiTask = pool.submit<FontFamily?> {
            load("表情") { FontFamily.Builder(Font.Builder(map(am, EMOJI)).build()).build() }
        }
        val latinTask = pool.submit<FontFamily?> {
            load("Inter") {
                val upright = map(am, INTER)
                val italic = map(am, INTER_ITALIC)
                val b = FontFamily.Builder(inter(upright, 400, false))
                for (w in intArrayOf(300, 500, 600, 700)) b.addFont(inter(upright, w, false))
                for (w in intArrayOf(400, 600, 700)) b.addFont(inter(italic, w, true))
                b.build()
            }
        }
        val cjkTask = pool.submit<FontFamily?> {
            load("HarmonyOS Sans") {
                FontFamily.Builder(Font.Builder(map(am, CJK_REGULAR)).setWeight(400).build())
                    .addFont(Font.Builder(map(am, CJK_SEMIBOLD)).setWeight(600).build())
                    .build()
            }
        }
        // SystemFonts.getAvailableFonts() 需扫描系统字体目录，完全异步延迟执行，不拖慢冷启动首帧
        monoFuture = pool.submit<FontFamily?> {
            load("等宽") { systemMono() }.also { mono = it }
        }
        emoji = runCatching { emojiTask.get() }.getOrNull()
        latin = runCatching { latinTask.get() }.getOrNull()
        cjk = runCatching { cjkTask.get() }.getOrNull()
        // 异步预热常用字重 Typeface 与 ComposeFontFamily，消除首屏布局时的瞬时卡顿
        pool.execute {
            for (w in intArrayOf(400, 500, 600, 700)) {
                try { typeface(w, false, false) } catch (_: Throwable) {}
            }
            try { typeface(400, true, false) } catch (_: Throwable) {}
        }
    }

    /**
     * 系统等宽字体。CustomFallbackBuilder.setSystemFallback("monospace") 在部分系统上不生效
     * （实测 Android 16 上退回了无衬线字体），所以直接从系统字体列表里找等宽字体文件。
     */
    private fun systemMono(): FontFamily {
        val monos = SystemFonts.getAvailableFonts().filter {
            val name = it.file?.name ?: return@filter false
            name.contains("Mono", ignoreCase = true) && it.style.slant == FontStyle.FONT_SLANT_UPRIGHT
        }
        val pick = monos.firstOrNull { it.file!!.name.startsWith("DroidSansMono") }
            ?: monos.firstOrNull { !it.file!!.name.contains("Cutive", ignoreCase = true) }
            ?: monos.first()
        return FontFamily.Builder(Font.Builder(pick.file!!).build()).build()
    }

    private inline fun load(name: String, block: () -> FontFamily): FontFamily? =
        runCatching(block).onFailure { Log.w("AppFonts", "$name 字体加载失败，改用系统字体", it) }.getOrNull()

    /** 直接映射 APK 里未压缩的字体，多个字重实例共享同一份映射 */
    private fun map(am: AssetManager, path: String): ByteBuffer =
        am.openFd(path).use { fd ->
            FileInputStream(fd.fileDescriptor).channel.use { ch ->
                ch.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        }

    private fun inter(buf: ByteBuffer, weight: Int, italic: Boolean): Font =
        Font.Builder(buf)
            .setFontVariationSettings("'wght' $weight")
            .setWeight(weight)
            .setSlant(if (italic) FontStyle.FONT_SLANT_ITALIC else FontStyle.FONT_SLANT_UPRIGHT)
            .build()

    fun updateSystemFont(enabled: Boolean) {
        if (useSystemFont == enabled) return
        useSystemFont = enabled
        NotesApp.instance.prefs.edit().putBoolean(PREF_SYSTEM_FONT, enabled).apply()
        invalidateCaches()
    }

    fun updateSystemEmoji(enabled: Boolean) {
        if (useSystemEmoji == enabled) return
        useSystemEmoji = enabled
        NotesApp.instance.prefs.edit().putBoolean(PREF_SYSTEM_EMOJI, enabled).apply()
        invalidateCaches()
    }

    private fun invalidateCaches() {
        synchronized(this) { cache.clear() }
        AppComposeFonts.clearCache()
        EmojiFallback.clearCache()
        configVersion++
    }

    /** 表情字体是否处于启用状态（多人表情回退逻辑要用） */
    val emojiAvailable: Boolean get() = !useSystemEmoji && emoji != null

    /** 内置文字字体是否处于启用状态 */
    val bundledTextActive: Boolean get() = !useSystemFont && (latin != null || cjk != null)

    /** 是否有任何自带字体处于启用状态 */
    val available: Boolean get() = emojiAvailable || bundledTextActive

    /** 应用字体；weight 100..900。mono 时拉丁文换成系统等宽字体 */
    @Synchronized
    fun typeface(weight: Int = 400, italic: Boolean = false, mono: Boolean = false): Typeface {
        val w = weight.coerceIn(100, 900)
        val key = (w shl 2) or (if (italic) 1 else 0) or (if (mono) 2 else 0)
        cache[key]?.let { return it }
        val activeEmoji = if (useSystemEmoji) null else emoji
        val activeLatin = if (useSystemFont) null else latin
        val activeCjk = if (useSystemFont) null else cjk
        val resolvedMono = if (mono) {
            this.mono ?: runCatching { monoFuture?.get() }.getOrNull().also { if (it != null) this.mono = it }
        } else null
        val families = if (mono) {
            listOfNotNull(activeEmoji, if (activeEmoji != null || activeCjk != null) resolvedMono else null, activeCjk)
        } else {
            listOfNotNull(activeEmoji, activeLatin, activeCjk)
        }
        val tf = if (families.isNotEmpty() && Build.VERSION.SDK_INT >= 29) {
            val b = Typeface.CustomFallbackBuilder(families[0])
            for (i in 1 until families.size) b.addCustomFallback(families[i])
            b.setSystemFallback(if (mono) "monospace" else "sans-serif")
                .setStyle(FontStyle(w, if (italic) FontStyle.FONT_SLANT_ITALIC else FontStyle.FONT_SLANT_UPRIGHT))
                .build()
        } else {
            val base = if (mono) Typeface.MONOSPACE else Typeface.DEFAULT
            if (Build.VERSION.SDK_INT >= 28) Typeface.create(base, w, italic)
            else Typeface.create(base, (if (w >= 600) Typeface.BOLD else 0) or (if (italic) Typeface.ITALIC else 0))
        }
        cache[key] = tf
        return tf
    }
}

/**
 * Compose 用的字体族：按字重/斜体各建一个，内部就是上面带表情回退的 Typeface。
 * （Compose 的 FontFamily.Resolver 是密封接口，不能替换，所以在文字组件里显式传入。）
 */
object AppComposeFonts {
    private val cache = HashMap<Int, ComposeFontFamily>()

    @Synchronized
    internal fun clearCache() {
        cache.clear()
    }

    /** 自带字体都未启用时返回 null，调用方照常用系统默认字体 */
    @Synchronized
    fun family(weight: FontWeight?, italic: Boolean = false): ComposeFontFamily? {
        // 读取 configVersion，让调用此函数的 Composable 在切换字体/表情后自动重组
        @Suppress("UNUSED_VARIABLE")
        val ver = AppFonts.configVersion
        if (!AppFonts.available) return null
        val w = (weight ?: FontWeight.Normal).weight
        val key = (w shl 1) or (if (italic) 1 else 0)
        return cache.getOrPut(key) { ComposeFontFamily(androidx.compose.ui.text.font.Typeface(AppFonts.typeface(w, italic))) }
    }
}

/**
 * Fluent Emoji 没有“多人”类表情（家庭、情侣、亲吻、牵手、带肤色的握手等 ZWJ 序列）。
 * 因为表情字体认得其中的单个人物，这些序列会被拆成几个小人；这里找出这类序列，
 * 若系统表情能画成一个整体，就让它们改用系统字体。只检查含 ZWJ 或肤色修饰符的字素，开销很小。
 */
object EmojiFallback {
    private var ours: android.graphics.Paint? = null
    private val system by lazy { android.graphics.Paint().apply { typeface = Typeface.DEFAULT } }
    private val cache = HashMap<String, Boolean>()

    @Synchronized
    internal fun clearCache() {
        ours = null
        cache.clear()
    }

    private fun oursPaint(): android.graphics.Paint =
        ours ?: android.graphics.Paint().apply { typeface = AppFonts.typeface() }.also { ours = it }

    /** 是否含 ZWJ 或肤色修饰符（U+1F3FB..1F3FF，UTF-16 为 D83C DFFB..DFFF） */
    fun hasCandidate(s: CharSequence, start: Int = 0, end: Int = s.length): Boolean {
        for (i in start until end) {
            val c = s[i]
            if (c == '‍') return true
            if (c == '\uD83C' && i + 1 < end && s[i + 1] in '\uDFFB'..'\uDFFF') return true
        }
        return false
    }

    @Synchronized
    fun needsSystem(cluster: String): Boolean = cache.getOrPut(cluster) {
        !oursPaint().hasGlyph(cluster) && system.hasGlyph(cluster)
    }

    /** 逐个字素找出需要系统字体的表情序列，回调 (起点, 终点) */
    inline fun forEach(s: CharSequence, start: Int, end: Int, block: (Int, Int) -> Unit) {
        if (!AppFonts.emojiAvailable || end <= start || !hasCandidate(s, start, end)) return
        val it = android.icu.text.BreakIterator.getCharacterInstance()
        it.setText(s.subSequence(start, end).toString())
        var a = it.first()
        var b = it.next()
        while (b != android.icu.text.BreakIterator.DONE) {
            if (b - a > 2 && hasCandidate(s, start + a, start + b) &&
                needsSystem(s.subSequence(start + a, start + b).toString())
            ) block(start + a, start + b)
            a = b
            b = it.next()
        }
    }

    /** 编辑器：在 [start, end) 内重新标记 */
    fun apply(s: android.text.Spannable, start: Int, end: Int) {
        for (sp in s.getSpans(start, end, SystemEmojiSpan::class.java)) s.removeSpan(sp)
        forEach(s, start, end) { a, b -> s.setSpan(SystemEmojiSpan(), a, b, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }

    /** Compose 文本：用系统字体画这些序列 */
    val systemFamily: ComposeFontFamily by lazy { ComposeFontFamily(androidx.compose.ui.text.font.Typeface(Typeface.DEFAULT)) }

    fun annotate(text: String): androidx.compose.ui.text.AnnotatedString {
        val b = androidx.compose.ui.text.AnnotatedString.Builder(text)
        forEach(text, 0, text.length) { a, e -> b.addStyle(androidx.compose.ui.text.SpanStyle(fontFamily = systemFamily), a, e) }
        return b.toAnnotatedString()
    }
}

/** 不保存进文档，只影响显示：改用系统字体（保留粗体/斜体样式） */
class SystemEmojiSpan : android.text.style.MetricAffectingSpan() {
    private fun apply(tp: android.text.TextPaint) {
        tp.typeface = Typeface.create(Typeface.DEFAULT, tp.typeface?.style ?: Typeface.NORMAL)
    }
    override fun updateMeasureState(tp: android.text.TextPaint) = apply(tp)
    override fun updateDrawState(tp: android.text.TextPaint) = apply(tp)
}
