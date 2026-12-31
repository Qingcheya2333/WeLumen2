package com.example.dx.feature.personal

import java.util.Calendar

object ChineseLunarCalendar {
    private const val MIN_YEAR = 1900
    private const val MAX_YEAR = 2100

    private val BASE_EPOCH_DAY: Long = solarToEpochDay(1900, 1, 31)

    private val LUNAR_INFO = intArrayOf(
        0x04bd8, 0x04ae0, 0x0a570, 0x054d5, 0x0d260, 0x0d950, 0x16554, 0x056a0, 0x09ad0, 0x055d2,
        0x04ae0, 0x0a5b6, 0x0a4d0, 0x0d250, 0x1d255, 0x0b540, 0x0d6a0, 0x0ada2, 0x095b0, 0x14977,
        0x04970, 0x0a4b0, 0x0b4b5, 0x06a50, 0x06d40, 0x1ab54, 0x02b60, 0x09570, 0x052f2, 0x04970,
        0x06566, 0x0d4a0, 0x0ea50, 0x06e95, 0x05ad0, 0x02b60, 0x186e3, 0x092e0, 0x1c8d7, 0x0c950,
        0x0d4a0, 0x1d8a6, 0x0b550, 0x056a0, 0x1a5b4, 0x025d0, 0x092d0, 0x0d2b2, 0x0a950, 0x0b557,
        0x06ca0, 0x0b550, 0x15355, 0x04da0, 0x0a5b0, 0x14573, 0x052b0, 0x0a9a8, 0x0e950, 0x06aa0,
        0x0aea6, 0x0ab50, 0x04b60, 0x0aae4, 0x0a570, 0x05260, 0x0f263, 0x0d950, 0x05b57, 0x056a0,
        0x096d0, 0x04dd5, 0x04ad0, 0x0a4d0, 0x0d4d4, 0x0d250, 0x0d558, 0x0b540, 0x0b6a0, 0x195a6,
        0x095b0, 0x049b0, 0x0a974, 0x0a4b0, 0x0b27a, 0x06a50, 0x06d40, 0x0af46, 0x0ab60, 0x09570,
        0x04af5, 0x04970, 0x064b0, 0x074a3, 0x0ea50, 0x06b58, 0x055c0, 0x0ab60, 0x096d5, 0x092e0,
        0x0c960, 0x0d954, 0x0d4a0, 0x0da50, 0x07552, 0x056a0, 0x0abb7, 0x025d0, 0x092d0, 0x0cab5,
        0x0a950, 0x0b4a0, 0x0baa4, 0x0ad50, 0x055d9, 0x04ba0, 0x0a5b0, 0x15176, 0x052b0, 0x0a930,
        0x07954, 0x06aa0, 0x0ad50, 0x05b52, 0x04b60, 0x0a6e6, 0x0a4e0, 0x0d260, 0x0ea65, 0x0d530,
        0x05aa0, 0x076a3, 0x096d0, 0x04afb, 0x04ad0, 0x0a4d0, 0x1d0b6, 0x0d250, 0x0d520, 0x0dd45,
        0x0b5a0, 0x056d0, 0x055b2, 0x049b0, 0x0a577, 0x0a4b0, 0x0aa50, 0x1b255, 0x06d20, 0x0ada0,
        0x14b63, 0x09370, 0x049f8, 0x04970, 0x064b0, 0x168a6, 0x0ea50, 0x06b20, 0x1a6c4, 0x0aae0,
        0x0a2e0, 0x0d2e3, 0x0c960, 0x0d557, 0x0d4a0, 0x0da50, 0x05d55, 0x056a0, 0x0a6d0, 0x055d4,
        0x052d0, 0x0a9b8, 0x0a950, 0x0b4a0, 0x0b6a6, 0x0ad50, 0x055a0, 0x0aba4, 0x0a5b0, 0x052b0,
        0x0b273, 0x06930, 0x07337, 0x06aa0, 0x0ad50, 0x14b55, 0x04b60, 0x0a570, 0x054e4, 0x0d160,
        0x0e968, 0x0d520, 0x0daa0, 0x16aa6, 0x056d0, 0x04ae0, 0x0a9d4, 0x0a2d0, 0x0d150, 0x0f252,
        0x0d520
    )

    private val MONTH_NAMES = arrayOf(
        "", "正月", "二月", "三月", "四月", "五月", "六月",
        "七月", "八月", "九月", "十月", "冬月", "腊月"
    )

    private val DAY_NAMES = arrayOf(
        "",
        "初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
        "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
        "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十"
    )

    fun leapMonth(year: Int): Int {
        if (year !in MIN_YEAR..MAX_YEAR) return 0
        return LUNAR_INFO[year - MIN_YEAR] and 0xF
    }

    fun leapMonthDays(year: Int): Int {
        if (leapMonth(year) == 0) return 0
        return if ((LUNAR_INFO[year - MIN_YEAR] and 0x10000) != 0) 30 else 29
    }

    fun monthDays(year: Int, month: Int): Int {
        if (year !in MIN_YEAR..MAX_YEAR || month !in 1..12) return 29
        return if ((LUNAR_INFO[year - MIN_YEAR] and (0x10000 shr month)) != 0) 30 else 29
    }

    fun yearDays(year: Int): Int {
        var sum = 348
        val info = LUNAR_INFO[year - MIN_YEAR]
        var mask = 0x8000
        while (mask > 0x8) {
            if ((info and mask) != 0) sum += 1
            mask = mask shr 1
        }
        return sum + leapMonthDays(year)
    }

    fun lunarToEpochDay(lunarYear: Int, lunarMonth: Int, lunarDay: Int, isLeap: Boolean = false): Long {
        val y = lunarYear.coerceIn(MIN_YEAR, MAX_YEAR)
        val m = lunarMonth.coerceIn(1, 12)
        var offset = 0L
        for (yr in MIN_YEAR until y) {
            offset += yearDays(yr)
        }
        val lm = leapMonth(y)
        for (mo in 1 until m) {
            offset += monthDays(y, mo)
            if (lm > 0 && mo == lm) {
                offset += leapMonthDays(y)
            }
        }
        if (isLeap && lm == m) {
            offset += monthDays(y, m)
        }
        val maxD = if (isLeap && lm == m) leapMonthDays(y) else monthDays(y, m)
        offset += (lunarDay.coerceIn(1, maxD) - 1)
        return BASE_EPOCH_DAY + offset
    }

    fun solarToEpochDay(year: Int, month: Int, day: Int): Long {
        val y = year.toLong()
        val m = month.toLong()
        val d = day.toLong()
        val adjY = if (m <= 2) y - 1 else y
        val era = if (adjY >= 0) adjY / 400 else (adjY - 399) / 400
        val yoe = adjY - era * 400
        val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }

    fun epochDayToSolar(epochDay: Long): Triple<Int, Int, Int> {
        val z = epochDay + 719468
        val era = if (z >= 0) z / 146097 else (z - 146096) / 146097
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        var y = yoe + era * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = mp + (if (mp < 10) 3 else -9)
        if (m <= 2) y += 1
        return Triple(y.toInt(), m.toInt(), d.toInt())
    }

    fun todayEpochDay(): Long {
        val cal = Calendar.getInstance()
        return solarToEpochDay(
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    fun formatLunarLabel(month: Int, day: Int, isLeap: Boolean = false): String {
        val mStr = MONTH_NAMES.getOrElse(month.coerceIn(1, 12)) { "${month}月" }
        val dStr = DAY_NAMES.getOrElse(day.coerceIn(1, 30)) { "${day}日" }
        return if (isLeap) "农历闰$mStr$dStr" else "农历$mStr$dStr"
    }

    fun nextYearlyLunarEpochDay(lunarMonth: Int, lunarDay: Int, todayEpochDay: Long): Long {
        val (solarY, _, _) = epochDayToSolar(todayEpochDay)
        for (candYear in (solarY - 1)..(solarY + 2)) {
            if (candYear !in MIN_YEAR..MAX_YEAR) continue
            val ed = lunarToEpochDay(candYear, lunarMonth, lunarDay, isLeap = false)
            if (ed >= todayEpochDay) return ed
        }
        return lunarToEpochDay(solarY + 1, lunarMonth, lunarDay, isLeap = false)
    }
}
