package com.memo.notes

import android.app.Activity
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Bundle
import android.widget.Toast
import com.memo.notes.data.AttachmentStore
import com.memo.notes.data.NotesDb
import com.memo.notes.doc.Attachment
import com.memo.notes.doc.CharKind
import com.memo.notes.doc.CharRun
import com.memo.notes.doc.DocCodec
import com.memo.notes.doc.ImageAttachment
import com.memo.notes.doc.ListKind
import com.memo.notes.doc.NoteDoc
import com.memo.notes.doc.ParaAttrs
import com.memo.notes.doc.ParaStyle
import com.memo.notes.doc.TableAttachment
import kotlinx.coroutines.runBlocking

/**
 * 截图用的演示数据（仅 debug 构建）。**会清空现有的全部备忘录和文件夹。**
 *
 *     adb shell am start -n com.memo.notes/.DemoSeedActivity
 */
class DemoSeedActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runBlocking { DemoSeed(NotesApp.instance).run() }
        Toast.makeText(this, "演示数据已生成", Toast.LENGTH_SHORT).show()
        finish()
    }
}

private class DemoSeed(private val app: NotesApp) {
    private val repo = app.repo
    private val store = app.attachments
    private val db = NotesDb(app).writableDatabase
    /** 以今天 9:41 为基准（与截图状态栏的时间一致） */
    private val now = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 9); set(java.util.Calendar.MINUTE, 41)
        set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    private val minute = 60_000L
    private val day = 24 * 60 * minute

    suspend fun run() {
        db.delete("note_files", null, null)
        db.delete("notes", null, null)
        db.delete("folders", "id != ?", arrayOf(NotesDb.DEFAULT_FOLDER_ID.toString()))
        app.prefs.edit().putBoolean("seeded", true).putBoolean("gallery", false).putInt("sort", 0).apply()

        val inbox = NotesDb.DEFAULT_FOLDER_ID
        val work = repo.createFolder("工作")
        val life = repo.createFolder("生活")
        val travel = repo.createFolder("旅行")

        val sunset = store.saveBitmap(sunsetLandscape())
        val sea = store.saveBitmap(seaside())
        val doodle = store.saveBitmap(lightBulbDoodle())

        add(work, ago = 3 * minute, pinned = true, doc {
            p("面试准备：STAR 法则", TITLE)
            p("🙋🏻‍♀️ 开场一分钟", HEADING)
            p("先说清楚自己是谁、做过什么、为什么想来这家公司。控制在 1 分钟以内，别背稿。",
                hl("控制在 1 分钟以内", ORANGE), color("控制在 1 分钟以内", ORANGE))
            p("❗ 讲项目一定要用 STAR", HEADING)
            p("1️⃣ Situation：当时是什么情况", bold("Situation"))
            p("2️⃣ Task：你要解决什么问题", bold("Task"))
            p("3️⃣ Action：你具体做了哪些事", bold("Action"))
            p("4️⃣ Result：结果用数字说话，比如首屏耗时降低 40%",
                bold("Result"), hl("首屏耗时降低 40%", ORANGE), color("首屏耗时降低 40%", ORANGE))
            p("❌ 常见误区", SUBHEADING)
            p("只讲团队做了什么，不讲自己的贡献", list(ListKind.DASH))
            p("结果说得太虚，没有数据", list(ListKind.DASH))
            p("📝 面试前最后检查", SUBHEADING)
            p("准备 3 个能讲 5 分钟的项目", check(true))
            p("复盘上一次被问倒的问题", check(true))
            p("想好要反问面试官的 2 个问题", check(false))
        })

        add(travel, ago = 8 * minute, pinned = true, doc {
            p("京都五日游 ⛩️", TITLE)
            image(sunset)
            p("行程安排", HEADING)
            table(
                listOf("日期", "上午", "下午"),
                listOf("第 1 天", "伏见稻荷大社", "祇园散步"),
                listOf("第 2 天", "清水寺", "二年坂、三年坂"),
                listOf("第 3 天", "岚山竹林", "嵯峨野小火车"),
            )
            p("出发前准备", SUBHEADING)
            p("护照和签证", check(true))
            p("订好民宿", check(true))
            p("办一张 ICOCA 交通卡", check(false))
            p("换 3 万日元现金", check(false))
            p("小提示", SUBHEADING)
            p("伏见稻荷建议早上 7 点前到，人少、光线也好。", ParaAttrs(quote = true), bold("早上 7 点前"))
            p("想吃：汤豆腐 🍲、抹茶甜品 🍵、鲷鱼烧 🐟", list(ListKind.BULLET), color("抹茶甜品", MINT))
        })

        add(inbox, ago = 12 * minute, pinned = true, doc {
            p("本周待办", TITLE)
            p("周一：交季度复盘报告 📊", check(true))
            p("周二：牙医复诊 🦷", check(true))
            p("周三：给妈妈寄生日礼物 🎁", check(false), color("生日礼物", PINK))
            p("周四：健身房练腿 🏋️", check(false))
            p("周五：和朋友吃火锅 🍲", check(false))
            p("别忘了：周六上午 10 点取快递 📦", hl("周六上午 10 点", PURPLE))
        })

        add(life, ago = day + 3 * 60 * minute, doc = doc {
            p("番茄牛腩 🍅", TITLE)
            p("食材", HEADING)
            p("牛腩 500 克", list(ListKind.BULLET))
            p("番茄 4 个，熟一点的更出汁", list(ListKind.BULLET))
            p("洋葱半个、姜 3 片、八角 1 个", list(ListKind.BULLET))
            p("做法", HEADING)
            p("牛腩切块，冷水下锅焯水，撇去浮沫", list(ListKind.NUMBER))
            p("番茄炒到出沙，留一半最后再放", list(ListKind.NUMBER))
            p("放牛腩和香料，热水没过，小火炖 90 分钟", list(ListKind.NUMBER), bold("90 分钟"))
            p("加剩下的番茄再炖 15 分钟", list(ListKind.NUMBER))
            p("盐一定最后放，肉才不会柴。", bold("最后放"), color("最后放", PINK))
        })

        add(travel, ago = 3 * day, doc = doc {
            p("厦门 · 海边日落 🌅", TITLE)
            image(sea)
            p("环岛路傍晚六点多拍的，风很大，但是值得。")
            p("下次带三脚架，试试长曝光 📷", hl("长曝光", BLUE))
        })

        add(inbox, ago = 5 * day, doc = doc {
            p("灵感速记 💡", TITLE)
            image(doodle)
            p("通勤路上听的播客，自动生成文字摘要", list(ListKind.BULLET))
            p("周末拍的照片按颜色整理成相册 🎨", list(ListKind.BULLET))
            p("给阳台的绿植做一个浇水提醒 🪴", list(ListKind.BULLET))
        })

        add(work, ago = 12 * day, doc = doc {
            p("产品评审会议纪要", TITLE)
            p("时间：12 月 5 日 14:00　参会：产品、设计、安卓、iOS", italic("产品、设计、安卓、iOS"))
            p("结论", HEADING)
            p("搜索结果高亮关键字，本周上线 🚀", list(ListKind.NUMBER))
            p("编辑器支持表格和手绘", list(ListKind.NUMBER))
            p("列表页改成按日期分组", list(ListKind.NUMBER), strike("改成按日期分组"))
            p("待跟进", HEADING)
            p("出搜索页设计稿", check(true))
            p("补齐深色模式的配色", check(false))
            p("调试命令", SUBHEADING)
            p("adb shell am start -n com.memo.notes/.MainActivity", ParaAttrs(style = ParaStyle.MONO))
        })

        add(inbox, ago = 20 * day, doc = doc {
            p("2027 年目标 ⭐", TITLE)
            p("读完 24 本书 📖", list(ListKind.NUMBER))
            p("学会游泳 🏊", list(ListKind.NUMBER))
            p("存一笔旅行基金 ✈️", list(ListKind.NUMBER))
            p("每天 12 点前睡 争取 1 点前睡 😅", list(ListKind.NUMBER), strike("每天 12 点前睡"))
            p("每完成一项，就在这里打个勾 ✅", color("打个勾", MINT), underline("打个勾"))
        })

        add(life, ago = 41 * day, doc = doc {
            p("读书笔记 📚", TITLE)
            p("写作就是把一团乱麻，理成一根线。", ParaAttrs(quote = true))
            p("今天读完了第三章，最大的收获是：先写出来，再慢慢改好。",
                hl("先写出来，再慢慢改好", BLUE), bold("先写出来"))
            p("每天写 300 字", check(true))
            p("周末整理一次读书卡片", check(false))
        })
    }

    // ------------------------------------------------------------------ 构建备忘录

    private suspend fun add(folder: Long, ago: Long, pinned: Boolean = false, doc: NoteDoc) {
        val id = repo.save(null, folder, doc, DocCodec.encode(doc), touch = true)
        if (pinned) repo.setPinned(id, true)
        val t = now - ago
        db.update("notes", ContentValues().apply { put("modified", t); put("created", t - 30 * minute) },
            "id = ?", arrayOf(id.toString()))
    }

    private fun doc(block: DocBuilder.() -> Unit): NoteDoc = DocBuilder().apply(block).build()

    private class Mark(val sub: String, val kind: CharKind, val value: Int = 0)

    private class DocBuilder {
        private val sb = StringBuilder()
        private val paras = ArrayList<ParaAttrs>()
        private val runs = ArrayList<CharRun>()
        private val atts = ArrayList<Attachment>()

        private fun newPara(attrs: ParaAttrs): Int {
            if (paras.isNotEmpty()) sb.append('\n')
            paras += attrs
            return sb.length
        }

        fun p(text: String, vararg marks: Mark) = p(text, ParaAttrs.BODY, *marks)

        fun p(text: String, attrs: ParaAttrs, vararg marks: Mark) {
            val base = newPara(attrs)
            sb.append(text)
            for (m in marks) {
                val i = text.indexOf(m.sub)
                if (i >= 0) runs += CharRun(m.kind, base + i, base + i + m.sub.length, m.value)
            }
        }

        fun image(img: AttachmentStore.Imported) {
            val at = newPara(ParaAttrs.BODY)
            sb.append(NoteDoc.OBJ)
            atts += ImageAttachment(at, img.file, img.width, img.height)
        }

        fun table(vararg rows: List<String>) {
            val at = newPara(ParaAttrs.BODY)
            sb.append(NoteDoc.OBJ)
            atts += TableAttachment(at, rows.toList())
        }

        fun build() = NoteDoc(sb.toString(), paras, runs, atts)
    }

    private val TITLE = ParaAttrs.TITLE
    private val HEADING = ParaAttrs(style = ParaStyle.HEADING)
    private val SUBHEADING = ParaAttrs(style = ParaStyle.SUBHEADING)
    private fun list(kind: ListKind) = ParaAttrs(list = kind)
    private fun check(done: Boolean) = ParaAttrs(list = ListKind.CHECK, checked = done)

    private fun bold(s: String) = Mark(s, CharKind.BOLD)
    private fun italic(s: String) = Mark(s, CharKind.ITALIC)
    private fun underline(s: String) = Mark(s, CharKind.UNDERLINE)
    private fun strike(s: String) = Mark(s, CharKind.STRIKE)
    private fun color(s: String, c: Int) = Mark(s, CharKind.COLOR, c)
    private fun hl(s: String, c: Int) = Mark(s, CharKind.HIGHLIGHT, c)

    // 调色板下标：紫、粉、橙、薄荷、蓝
    private val PURPLE = 0
    private val PINK = 1
    private val ORANGE = 2
    private val MINT = 3
    private val BLUE = 4

    // ------------------------------------------------------------------ 演示图片（程序绘制）

    private fun sunsetLandscape(): Bitmap {
        val w = 1600; val h = 1000
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val horizon = h * 0.62f
        p.shader = LinearGradient(0f, 0f, 0f, horizon,
            intArrayOf(0xFF2B3A86.toInt(), 0xFF8E5BA6.toInt(), 0xFFF08A7A.toInt(), 0xFFFFC27A.toInt()),
            floatArrayOf(0f, 0.45f, 0.8f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), horizon, p)
        p.shader = RadialGradient(w * 0.62f, horizon - 40f, 260f,
            intArrayOf(0xCCFFF3C4.toInt(), 0x55FFD08A, 0x00FFC27A), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(w * 0.62f, horizon - 40f, 260f, p)
        p.shader = null
        p.color = 0xFFFFF1CF.toInt()
        c.drawCircle(w * 0.62f, horizon - 40f, 72f, p)
        mountains(c, w, horizon, 0xFF7A5A9E.toInt(), 0.30f, 140f, 3)
        mountains(c, w, horizon, 0xFF4F3E78.toInt(), 0.18f, 90f, 5)
        // 水面
        p.shader = LinearGradient(0f, horizon, 0f, h.toFloat(),
            intArrayOf(0xFFE39A86.toInt(), 0xFF6D4E8E.toInt(), 0xFF2A2D63.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, horizon, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = 0x66FFE9B8
        for (i in 0 until 9) {
            val y = horizon + 24f + i * 34f
            val half = 150f - i * 13f
            c.drawRoundRect(w * 0.62f - half, y, w * 0.62f + half, y + 7f, 4f, 4f, p)
        }
        // 前景塔影
        p.color = 0xFF1F1B3A.toInt()
        val bx = w * 0.2f
        for (k in 0 until 5) {
            val tw = 150f - k * 22f
            val ty = horizon - 30f - k * 70f
            val roof = Path().apply {
                moveTo(bx - tw, ty); lineTo(bx + tw, ty); lineTo(bx + tw * 0.62f, ty - 26f); lineTo(bx - tw * 0.62f, ty - 26f); close()
            }
            c.drawPath(roof, p)
            c.drawRect(bx - tw * 0.45f, ty, bx + tw * 0.45f, ty + 44f, p)
        }
        c.drawRect(bx - 4f, horizon - 30f - 5 * 70f - 60f, bx + 4f, horizon - 30f - 4 * 70f, p)
        c.drawRect(bx - 70f, horizon - 30f, bx + 70f, horizon + 4f, p)
        return bmp
    }

    private fun mountains(c: Canvas, w: Int, base: Float, color: Int, amp: Float, jag: Float, peaks: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val path = Path().apply {
            moveTo(0f, base)
            val step = w / (peaks * 2f)
            for (i in 0..peaks * 2) {
                val x = i * step
                val y = if (i % 2 == 1) base - base * amp - (i % 3) * jag * 0.3f else base - jag * 0.4f
                lineTo(x, y)
            }
            lineTo(w.toFloat(), base); close()
        }
        c.drawPath(path, p)
    }

    private fun seaside(): Bitmap {
        val w = 1600; val h = 1100
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val horizon = h * 0.55f
        p.shader = LinearGradient(0f, 0f, 0f, horizon,
            intArrayOf(0xFF3D7BD9.toInt(), 0xFF8DB8F0.toInt(), 0xFFFFC59A.toInt(), 0xFFFF9A6B.toInt()),
            floatArrayOf(0f, 0.5f, 0.85f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), horizon, p)
        p.shader = RadialGradient(w * 0.5f, horizon, 300f,
            intArrayOf(0xEEFFF4D6.toInt(), 0x66FFC08A, 0x00FF9A6B), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(w * 0.5f, horizon, 300f, p)
        p.shader = null
        p.color = 0xFFFFF4D6.toInt()
        c.drawCircle(w * 0.5f, horizon, 90f, p)
        // 云
        p.color = 0x55FFFFFF
        for ((cx, cy, r) in listOf(Triple(300f, 220f, 60f), Triple(380f, 200f, 80f), Triple(470f, 230f, 55f),
            Triple(1150f, 150f, 50f), Triple(1220f, 130f, 70f), Triple(1300f, 160f, 48f))) c.drawCircle(cx, cy, r, p)
        // 海
        p.shader = LinearGradient(0f, horizon, 0f, h * 0.82f,
            intArrayOf(0xFF2F6FB8.toInt(), 0xFF1E4F8F.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, horizon, w.toFloat(), h * 0.82f, p)
        p.shader = null
        p.color = 0x88FFE2B0.toInt()
        for (i in 0 until 10) {
            val y = horizon + 18f + i * 26f
            val half = 120f - i * 9f + (i % 2) * 20f
            c.drawRoundRect(w * 0.5f - half, y, w * 0.5f + half, y + 6f, 3f, 3f, p)
        }
        // 沙滩
        val sand = Path().apply {
            moveTo(0f, h * 0.84f)
            cubicTo(w * 0.3f, h * 0.78f, w * 0.7f, h * 0.88f, w.toFloat(), h * 0.8f)
            lineTo(w.toFloat(), h.toFloat()); lineTo(0f, h.toFloat()); close()
        }
        p.shader = LinearGradient(0f, h * 0.8f, 0f, h.toFloat(), 0xFFF2CFA0.toInt(), 0xFFD9A86F.toInt(), Shader.TileMode.CLAMP)
        c.drawPath(sand, p)
        p.shader = null
        p.color = 0xCCFFFFFF.toInt()
        p.style = Paint.Style.STROKE
        p.strokeWidth = 6f
        p.strokeCap = Paint.Cap.ROUND
        val foam = Path().apply {
            moveTo(0f, h * 0.835f)
            cubicTo(w * 0.3f, h * 0.775f, w * 0.7f, h * 0.875f, w.toFloat(), h * 0.795f)
        }
        c.drawPath(foam, p)
        return bmp
    }

    private fun lightBulbDoodle(): Bitmap {
        val w = 900; val h = 700
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.TRANSPARENT)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = 14f
        }
        val cx = w / 2f; val cy = 300f
        // 灯泡
        p.color = 0xFFF0A21E.toInt()
        val bulb = Path().apply {
            moveTo(cx - 70f, cy + 120f)
            cubicTo(cx - 80f, cy + 60f, cx - 160f, cy + 20f, cx - 150f, cy - 70f)
            cubicTo(cx - 140f, cy - 170f, cx - 60f, cy - 210f, cx + 5f, cy - 208f)
            cubicTo(cx + 80f, cy - 206f, cx + 150f, cy - 160f, cx + 152f, cy - 70f)
            cubicTo(cx + 154f, cy + 15f, cx + 78f, cy + 58f, cx + 72f, cy + 122f)
        }
        c.drawPath(bulb, p)
        // 灯丝
        p.color = 0xFFFF2D55.toInt(); p.strokeWidth = 10f
        val fil = Path().apply {
            moveTo(cx - 45f, cy + 110f); lineTo(cx - 30f, cy - 20f)
            cubicTo(cx - 20f, cy - 60f, cx - 5f, cy - 10f, cx, cy - 40f)
            cubicTo(cx + 5f, cy - 10f, cx + 22f, cy - 60f, cx + 30f, cy - 20f)
            lineTo(cx + 45f, cy + 110f)
        }
        c.drawPath(fil, p)
        // 灯座
        p.color = 0xFF007AFF.toInt(); p.strokeWidth = 14f
        for (i in 0 until 3) c.drawLine(cx - 62f + i * 6f, cy + 150f + i * 32f, cx + 62f - i * 6f, cy + 150f + i * 32f, p)
        c.drawLine(cx - 24f, cy + 246f, cx + 24f, cy + 246f, p)
        // 光芒
        p.color = 0xFFAF52DE.toInt(); p.strokeWidth = 12f
        for (a in listOf(-160, -125, -90, -55, -20)) {
            val r = Math.toRadians(a.toDouble())
            val x1 = cx + 205f * Math.cos(r).toFloat(); val y1 = cy - 40f + 205f * Math.sin(r).toFloat()
            val x2 = cx + 265f * Math.cos(r).toFloat(); val y2 = cy - 40f + 265f * Math.sin(r).toFloat()
            c.drawLine(x1, y1, x2, y2, p)
        }
        return bmp
    }
}
