package com.ecut.campuspocket.data.calendar

import java.time.LocalDate

/**
 * 一个公历日期对应的中国农历日期。
 *
 * [yearGanZhi] 为干支年（如「丙午」），[zodiac] 为生肖（如「马」）；
 * [monthDay] 已包含闰月前缀与中文数字（如「闰六月十五」）。
 */
data class LunarDate(
    val year: Int,
    val month: Int,
    val day: Int,
    val isLeapMonth: Boolean,
    val monthName: String,
    val dayName: String,
    val yearGanZhi: String,
    val zodiac: String
) {
    /** 例：「冬月十五」「闰六月十五」「腊月廿八」。 */
    val monthDay: String get() = "$monthName$dayName"

    /** 例：「丙午马年」。 */
    val zodiacYear: String get() = "${yearGanZhi}${zodiac}年"

    /** 例：「农历丙午年冬月十五」。 */
    val fullText: String get() = "农历${yearGanZhi}年$monthDay"
}

/**
 * 纯本地、零联网的农历算法，覆盖 1901–2100 年。
 *
 * 压缩位表按 1900–2100 年排列，每个 `Int` 的约定：
 * - bit 16：当年闰月为大月（30 天）；
 * - bit 15..4：正月至腊月的大小月，1 表示 30 天；
 * - bit 3..0：闰月月份（0 表示无闰月）。
 *
 * 1901–2100 的位表由 .NET `ChineseLunisolarCalendar`（中国时区天文定朔）逐月核对生成，
 * 避免手抄常见农历表时容易出现的个别年份错位；1900 年补上标准年表，
 * 使 1901 年元旦到春节前的日期也能正确换算。
 */
object ChineseLunarCalendar {

    const val MIN_YEAR = 1901
    const val MAX_YEAR = 2100
    private const val TABLE_START_YEAR = 1900

    private const val LUNAR_MONTH_BIT = 0x10000
    private const val LEAP_DAYS_BIT = 0x10000

    private val BASE_EPOCH_DAY: Long = LocalDate.of(1900, 1, 31).toEpochDay()

    private val LUNAR_INFO = intArrayOf(
        0x04BD8, 0x04AE0, 0x0A570, 0x054D5, 0x0D260, 0x0D950, 0x16554, 0x056A0, 0x09AD0, 0x055D2,
        0x04AE0, 0x0A5B6, 0x0A4D0, 0x0D250, 0x1D255, 0x0B540, 0x0D6A0, 0x0ADA2, 0x095B0, 0x14977,
        0x04970, 0x0A4B0, 0x0B4B5, 0x06A50, 0x06D40, 0x1AB54, 0x02B60, 0x09570, 0x052F2, 0x04970,
        0x06566, 0x0D4A0, 0x0EA50, 0x16A95, 0x05AD0, 0x02B60, 0x186E3, 0x092E0, 0x1C8D7, 0x0C950,
        0x0D4A0, 0x1D8A6, 0x0B550, 0x056A0, 0x1A5B4, 0x025D0, 0x092D0, 0x0D2B2, 0x0A950, 0x0B557,
        0x06CA0, 0x0B550, 0x15355, 0x04DA0, 0x0A5B0, 0x14573, 0x052B0, 0x0A9A8, 0x0E950, 0x06AA0,
        0x0AEA6, 0x0AB50, 0x04B60, 0x0AAE4, 0x0A570, 0x05260, 0x0F263, 0x0D950, 0x05B57, 0x056A0,
        0x096D0, 0x04DD5, 0x04AD0, 0x0A4D0, 0x0D4D4, 0x0D250, 0x0D558, 0x0B540, 0x0B6A0, 0x195A6,
        0x095B0, 0x049B0, 0x0A974, 0x0A4B0, 0x0B27A, 0x06A50, 0x06D40, 0x0AF46, 0x0AB60, 0x09570,
        0x04AF5, 0x04970, 0x064B0, 0x074A3, 0x0EA50, 0x06B58, 0x05AC0, 0x0AB60, 0x096D5, 0x092E0,
        0x0C960, 0x0D954, 0x0D4A0, 0x0DA50, 0x07552, 0x056A0, 0x0ABB7, 0x025D0, 0x092D0, 0x0CAB5,
        0x0A950, 0x0B4A0, 0x0BAA4, 0x0AD50, 0x055D9, 0x04BA0, 0x0A5B0, 0x15176, 0x052B0, 0x0A930,
        0x07954, 0x06AA0, 0x0AD50, 0x05B52, 0x04B60, 0x0A6E6, 0x0A4E0, 0x0D260, 0x0EA65, 0x0D530,
        0x05AA0, 0x076A3, 0x096D0, 0x04AFB, 0x04AD0, 0x0A4D0, 0x1D0B6, 0x0D250, 0x0D520, 0x0DD45,
        0x0B5A0, 0x056D0, 0x055B2, 0x049B0, 0x0A577, 0x0A4B0, 0x0AA50, 0x1B255, 0x06D20, 0x0ADA0,
        0x14B63, 0x09370, 0x049F8, 0x04970, 0x064B0, 0x168A6, 0x0EA50, 0x06B20, 0x1A6C4, 0x0AAE0,
        0x092E0, 0x0D2E3, 0x0C960, 0x0D557, 0x0D4A0, 0x0DA50, 0x05D55, 0x056A0, 0x0A6D0, 0x055D4,
        0x052D0, 0x0A9B8, 0x0A950, 0x0B4A0, 0x0B6A6, 0x0AD50, 0x055A0, 0x0ABA4, 0x0A5B0, 0x052B0,
        0x0B273, 0x06930, 0x07337, 0x06AA0, 0x0AD50, 0x14B55, 0x04B60, 0x0A570, 0x054E4, 0x0D260,
        0x0E968, 0x0D520, 0x0DAA0, 0x16AA6, 0x056D0, 0x04AE0, 0x0A9D4, 0x0A4D0, 0x0D150, 0x0F252,
        0x0D520
    )

    private val MONTH_NAMES = arrayOf(
        "正月", "二月", "三月", "四月", "五月", "六月",
        "七月", "八月", "九月", "十月", "冬月", "腊月"
    )

    private val DAY_NAMES = arrayOf(
        "初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
        "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
        "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十"
    )

    private val HEAVENLY_STEMS = charArrayOf('甲', '乙', '丙', '丁', '戊', '己', '庚', '辛', '壬', '癸')
    private val EARTHLY_BRANCHES = charArrayOf('子', '丑', '寅', '卯', '辰', '巳', '午', '未', '申', '酉', '戌', '亥')
    private val ZODIAC = charArrayOf('鼠', '牛', '虎', '兔', '龙', '蛇', '马', '羊', '猴', '鸡', '狗', '猪')

    /** 将公历日期换算为农历；仅支持 1901-01-01 至 2100-12-31。 */
    fun fromSolar(date: LocalDate): LunarDate {
        require(date.year in MIN_YEAR..MAX_YEAR) {
            "农历算法仅覆盖 $MIN_YEAR–$MAX_YEAR 年，收到 $date"
        }

        var offset = date.toEpochDay() - BASE_EPOCH_DAY
        var lunarYear = TABLE_START_YEAR
        require(offset >= 0) { "日期早于农历算法基准日：$date" }

        while (lunarYear < MAX_YEAR && offset >= daysInYear(lunarYear)) {
            offset -= daysInYear(lunarYear)
            lunarYear++
        }
        require(offset >= 0 && offset < daysInYear(lunarYear)) {
            "日期超出农历算法覆盖范围：$date"
        }

        val leapMonth = leapMonth(lunarYear)
        var month = 1
        var isLeap = false
        var day = offset.toInt() + 1
        while (month <= 12) {
            val monthDays = daysInMonth(lunarYear, month)
            if (offset < monthDays) {
                day = offset.toInt() + 1
                break
            }
            offset -= monthDays
            if (month == leapMonth) {
                val leapDays = leapMonthDays(lunarYear)
                if (offset < leapDays) {
                    isLeap = true
                    day = offset.toInt() + 1
                    break
                }
                offset -= leapDays
            }
            month++
        }

        val stemIndex = ((lunarYear - 4) % 10 + 10) % 10
        val branchIndex = ((lunarYear - 4) % 12 + 12) % 12
        val ganZhi = "${HEAVENLY_STEMS[stemIndex]}${EARTHLY_BRANCHES[branchIndex]}"
        return LunarDate(
            year = lunarYear,
            month = month,
            day = day,
            isLeapMonth = isLeap,
            monthName = (if (isLeap) "闰" else "") + MONTH_NAMES[month - 1],
            dayName = DAY_NAMES[day - 1],
            yearGanZhi = ganZhi,
            zodiac = ZODIAC[branchIndex].toString()
        )
    }

    /**
     * 是否除夕。
     *
     * 除夕的定义唯一且不依赖腊月大小：**次日为正月初一**。
     * 因此腊月三十（大月）和腊月廿九（小月）都会被准确识别。
     */
    fun isLunarNewYearEve(date: LocalDate): Boolean {
        val next = runCatching { fromSolar(date.plusDays(1)) }.getOrNull() ?: return false
        return next.month == 1 && next.day == 1 && !next.isLeapMonth
    }

    /** 某农历年的闰月月份（1–12）；无闰月返回 0。 */
    fun leapMonth(year: Int): Int {
        if (year !in TABLE_START_YEAR..MAX_YEAR) return 0
        return LUNAR_INFO[year - TABLE_START_YEAR] and 0xF
    }

    /** 某农历年闰月的天数；无闰月返回 0。 */
    fun leapMonthDays(year: Int): Int {
        if (leapMonth(year) == 0) return 0
        return if (LUNAR_INFO[year - TABLE_START_YEAR] and LEAP_DAYS_BIT != 0) 30 else 29
    }

    /** 某农历年第 [month] 个正月的天数（29 或 30）。 */
    fun daysInMonth(year: Int, month: Int): Int {
        require(month in 1..12) { "农历月份必须在 1..12，收到 $month" }
        if (year !in TABLE_START_YEAR..MAX_YEAR) return 29
        val info = LUNAR_INFO[year - TABLE_START_YEAR]
        return if (info and (LUNAR_MONTH_BIT shr month) != 0) 30 else 29
    }

    /** 某农历年的总天数（含闰月）。 */
    fun daysInYear(year: Int): Int {
        if (year !in TABLE_START_YEAR..MAX_YEAR) return 0
        var total = 348
        val info = LUNAR_INFO[year - TABLE_START_YEAR]
        for (month in 1..12) {
            if (info and (LUNAR_MONTH_BIT shr month) != 0) total++
        }
        return total + leapMonthDays(year)
    }
}
