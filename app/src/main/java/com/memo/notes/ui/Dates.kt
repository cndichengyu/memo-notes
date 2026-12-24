package com.memo.notes.ui

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.round

/** 与 iOS 备忘录一致的日期显示与分组（ThreadLocal 复用 Calendar，零高频对象分配，线程安全） */
object Dates {
    private val weekdays = arrayOf("星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六")

    private val localCal = object : ThreadLocal<Calendar>() {
        override fun initialValue(): Calendar = Calendar.getInstance()
    }

    private fun cal(): Calendar {
        val c = localCal.get() ?: Calendar.getInstance().also { localCal.set(it) }
        val tz = TimeZone.getDefault()
        if (c.timeZone.id != tz.id) c.timeZone = tz
        return c
    }

    private fun dayStart(c: Calendar, ts: Long): Long {
        c.timeInMillis = ts
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    private fun daysBetween(c: Calendar, ts: Long, now: Long): Int {
        val nowStart = dayStart(c, now)
        val tsStart = dayStart(c, ts)
        return round((nowStart - tsStart) / 86_400_000.0).toInt()
    }

    private fun two(n: Int) = if (n < 10) "0$n" else "$n"

    /** 列表行里的日期：今天显示时间，昨天，一周内星期几，否则 yyyy/M/d */
    fun rowLabel(ts: Long, now: Long = System.currentTimeMillis()): String {
        val c = cal()
        val d = daysBetween(c, ts, now)
        c.timeInMillis = ts
        return when (d) {
            0 -> "${two(c.get(Calendar.HOUR_OF_DAY))}:${two(c.get(Calendar.MINUTE))}"
            1 -> "昨天"
            in 2..6 -> weekdays[c.get(Calendar.DAY_OF_WEEK) - 1]
            else -> if (d < 0) "${two(c.get(Calendar.HOUR_OF_DAY))}:${two(c.get(Calendar.MINUTE))}"
            else "${c.get(Calendar.YEAR)}/${c.get(Calendar.MONTH) + 1}/${c.get(Calendar.DAY_OF_MONTH)}"
        }
    }

    /** 分组标题：今天 / 昨天 / 前 7 天 / 前 30 天 / M月（今年）/ yyyy年 */
    fun section(ts: Long, now: Long = System.currentTimeMillis()): String {
        val c = cal()
        val d = daysBetween(c, ts, now)
        c.timeInMillis = now
        val nowYear = c.get(Calendar.YEAR)
        c.timeInMillis = ts
        return when {
            d <= 0 -> "今天"
            d == 1 -> "昨天"
            d < 7 -> "前 7 天"
            d < 30 -> "前 30 天"
            c.get(Calendar.YEAR) == nowYear -> "${c.get(Calendar.MONTH) + 1}月"
            else -> "${c.get(Calendar.YEAR)}年"
        }
    }

    /** 编辑页顶部：2026年12月16日 14:59 */
    fun header(ts: Long): String {
        val c = cal()
        c.timeInMillis = ts
        return "${c.get(Calendar.YEAR)}年${c.get(Calendar.MONTH) + 1}月${c.get(Calendar.DAY_OF_MONTH)}日 " +
            "${two(c.get(Calendar.HOUR_OF_DAY))}:${two(c.get(Calendar.MINUTE))}"
    }

    fun daysLeft(deleted: Long, now: Long = System.currentTimeMillis()): Int =
        (30 - daysBetween(cal(), deleted, now)).coerceAtLeast(0)
}
