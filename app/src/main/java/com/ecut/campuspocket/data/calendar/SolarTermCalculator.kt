package com.ecut.campuspocket.data.calendar

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.MonthDay
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.math.sin

/** 一个二十四节气的名称、传统习俗与简短时令建议。 */
data class SolarTerm(
    val name: String,
    val custom: String,
    val advice: String
)

/** 节气在这一年落下的公历日期。 */
data class SolarTermOccurrence(
    val term: SolarTerm,
    val date: LocalDate
)

/**
 * 二十四节气天文定气计算器。
 *
 * 按太阳视黄经每 15° 一个节气求解（小寒 285°、冬至 270°），用 Meeus 低精度
 * 太阳位置公式 + 牛顿迭代定位节气时刻，再换算到中国标准时间（UTC+8）的日期。
 * 2024–2035 年的结果与权威历书逐项核对一致；不依赖网络、不依赖任何后端。
 */
object SolarTermCalculator {

    private const val JULIAN_UNIX_EPOCH = 2440587.5
    private const val MILLIS_PER_DAY = 86_400_000.0
    private const val SOLAR_MOTION_DEG_PER_DAY = 0.98564736
    private const val DEG_TO_RAD = PI / 180.0
    private val CHINA_OFFSET: ZoneOffset = ZoneOffset.ofHours(8)

    private val TERMS = listOf(
        SolarTerm("小寒", "三九严寒，喝腊八粥、吃糯米饭，围炉温补。", "戴好帽子围巾，晨起动作放缓，室内定时通风。"),
        SolarTerm("大寒", "大寒迎年，扫尘备年货、吃消寒糕，冬藏收尾。", "一年最冷时段，护好头颈与腰腹，别急着减衣。"),
        SolarTerm("立春", "咬春迎新，吃春饼、萝卜，咬住一年的好彩头。", "乍暖还寒，早晚加件外套，适合舒展身心。"),
        SolarTerm("雨水", "春雨润物，回娘家、吃春芽，盼一年风调雨顺。", "湿气渐重，带伞防雨，少碰生冷，别急着减衣。"),
        SolarTerm("惊蛰", "春雷惊百虫，吃梨润燥、炒虫祈丰。", "春困来袭，规律作息，过敏体质注意防护。"),
        SolarTerm("春分", "昼夜平分，竖蛋、吃春菜，踏青放鸢正当时。", "冷暖交替，饮食寒热均衡，适度户外舒展。"),
        SolarTerm("清明", "踏青思亲，扫墓插柳、吃青团，慎终追远。", "春雨湿衣，出行带伞；花粉渐多，注意防护。"),
        SolarTerm("谷雨", "雨生百谷，赏牡丹、喝谷雨茶，祛湿健脾。", "空气潮湿，注意防潮，过敏人群减少接触花粉。"),
        SolarTerm("立夏", "迎夏尝新，挂蛋、吃乌米饭，午间小憩养心。", "气温升高，清淡饮食，户外注意补水防晒。"),
        SolarTerm("小满", "麦粒渐满，吃苦菜、祭车神，盼夏收丰盈。", "湿热渐盛，饮食清爽，别贪凉饮冷。"),
        SolarTerm("芒种", "忙种忙收，煮青梅、送花神，一分耕耘一分收获。", "暑气渐重，及时补水，午后户外注意休息。"),
        SolarTerm("夏至", "夏至吃面、尝新，阳气最盛，昼长夜短。", "午间避暑，多喝水，别长时间暴晒。"),
        SolarTerm("小暑", "食新、晒书、吃藕，寻一处清凉消暑。", "高温将至，备好防晒与饮水，午睡养神。"),
        SolarTerm("大暑", "喝伏茶、吃仙草、送大暑船，静心度盛夏。", "高温高湿，尽量避开正午户外，及时补水和电解质。"),
        SolarTerm("立秋", "啃秋贴秋膘，吃西瓜、称人，暑气未消秋意渐起。", "早晚转凉，白天仍需防暑，润燥少吃辛辣。"),
        SolarTerm("处暑", "出暑迎秋，吃鸭子、放河灯，早睡早起解秋乏。", "昼夜温差拉开，早晚添衣，注意补水润燥。"),
        SolarTerm("白露", "露凝而白，吃龙眼、饮白露茶，护好腹背。", "早晚明显转凉，出门带件薄外套，少露脚踝。"),
        SolarTerm("秋分", "昼夜均分，竖蛋、吃秋菜、祭月，收获与感恩同在。", "冷空气渐多，适度秋练，饮食润燥均衡。"),
        SolarTerm("寒露", "露气寒冷，登高赏菊、吃芝麻，深秋意浓。", "足部保暖，早晚添衣，防秋燥多喝温水。"),
        SolarTerm("霜降", "霜降吃柿子、赏红叶、进补，秋收冬藏。", "早晚寒凉，护胃润燥，及时添衣防感冒。"),
        SolarTerm("立冬", "立冬补冬，吃饺子、羊肉汤，藏养阳气。", "气温走低，早睡晚起，头颈腰腹注意保暖。"),
        SolarTerm("小雪", "腌菜、晒鱼干、吃糍粑，雪意初临。", "室内保暖也要通风，外出注意防寒防滑。"),
        SolarTerm("大雪", "赏雪、腌肉、吃红薯粥，仲冬添衣。", "雨雪渐多，路面易滑，出门穿防滑鞋，注意保暖。"),
        SolarTerm("冬至", "冬至大如年，北方吃饺子、南方吃汤圆，进入数九。", "数九寒天开始，头颈手脚重点保暖，早睡养阳。")
    )

    /** 各节气靠近的通常日期，仅用于给牛顿迭代一个稳定的起点。 */
    private val APPROX_DATES = arrayOf(
        MonthDay.of(1, 5), MonthDay.of(1, 20), MonthDay.of(2, 4), MonthDay.of(2, 19),
        MonthDay.of(3, 5), MonthDay.of(3, 20), MonthDay.of(4, 4), MonthDay.of(4, 19),
        MonthDay.of(5, 5), MonthDay.of(5, 20), MonthDay.of(6, 5), MonthDay.of(6, 21),
        MonthDay.of(7, 7), MonthDay.of(7, 22), MonthDay.of(8, 7), MonthDay.of(8, 23),
        MonthDay.of(9, 7), MonthDay.of(9, 23), MonthDay.of(10, 8), MonthDay.of(10, 23),
        MonthDay.of(11, 7), MonthDay.of(11, 22), MonthDay.of(12, 7), MonthDay.of(12, 21)
    )

    private val yearCache = ConcurrentHashMap<Int, List<SolarTermOccurrence>>()

    /** 某一年全部二十四节气（按日期升序）。 */
    fun termsOf(year: Int): List<SolarTermOccurrence> {
        require(year in ChineseLunarCalendar.MIN_YEAR..ChineseLunarCalendar.MAX_YEAR) {
            "节气算法仅覆盖 ${ChineseLunarCalendar.MIN_YEAR}–${ChineseLunarCalendar.MAX_YEAR} 年"
        }
        return yearCache.getOrPut(year) {
            TERMS.mapIndexed { index, term ->
                SolarTermOccurrence(term = term, date = dateOfTerm(year, index))
            }.sortedBy { it.date }
        }
    }

    /** 当日节气；没有则返回 null。 */
    fun termOn(date: LocalDate): SolarTermOccurrence? {
        if (date.year !in ChineseLunarCalendar.MIN_YEAR..ChineseLunarCalendar.MAX_YEAR) return null
        return termsOf(date.year).firstOrNull { it.date == date }
    }

    /**
     * 近 [days] 天内即将到来的节气（默认 3 天，不含当日）。
     *
     * 需要当日节气时先调用 [termOn]；这样「今日」与「预告」不会重复展示。
     */
    fun upcomingTerms(date: LocalDate, days: Int = 3): List<SolarTermOccurrence> {
        if (days <= 0) return emptyList()
        val result = ArrayList<SolarTermOccurrence>(days)
        for (offset in 1..days) {
            val target = date.plusDays(offset.toLong())
            termOn(target)?.let(result::add)
        }
        return result
    }

    /** 某个节气在指定年份的落点日期。 */
    private fun dateOfTerm(year: Int, index: Int): LocalDate {
        val targetLongitude = ((285 + index * 15) % 360).toDouble()
        val approx = APPROX_DATES[index]
        var julianDay = julianDayAtUtcMidnight(year, approx.monthValue, approx.dayOfMonth)
        repeat(16) {
            val diff = signedDegreeDifference(
                targetLongitude,
                apparentSolarLongitude(julianDay)
            )
            if (abs(diff) < 1e-7) return@repeat
            julianDay += diff / SOLAR_MOTION_DEG_PER_DAY
        }
        return julianDayToLocalDate(julianDay)
    }

    private fun julianDayAtUtcMidnight(year: Int, month: Int, day: Int): Double {
        val millis = LocalDateTime.of(year, month, day, 0, 0)
            .toInstant(ZoneOffset.UTC)
            .toEpochMilli()
        return millis / MILLIS_PER_DAY + JULIAN_UNIX_EPOCH
    }

    private fun julianDayToLocalDate(julianDay: Double): LocalDate {
        val millis = ((julianDay - JULIAN_UNIX_EPOCH) * MILLIS_PER_DAY).roundToLong()
        return Instant.ofEpochMilli(millis).atOffset(CHINA_OFFSET).toLocalDate()
    }

    /** Meeus 低精度太阳视黄经（度）。 */
    private fun apparentSolarLongitude(julianDay: Double): Double {
        val t = (julianDay - 2451545.0) / 36525.0
        val meanLongitude = 280.46646 + 36000.76983 * t + 0.0003032 * t * t
        val meanAnomaly = 357.52911 + 35999.05029 * t - 0.0001537 * t * t
        val m = meanAnomaly * DEG_TO_RAD
        val center =
            (1.914602 - 0.004817 * t - 0.000014 * t * t) * sin(m) +
                (0.019993 - 0.000101 * t) * sin(2 * m) +
                0.000289 * sin(3 * m)
        val trueLongitude = meanLongitude + center
        val omega = (125.04 - 1934.136 * t) * DEG_TO_RAD
        return normalizeDegrees(trueLongitude - 0.00569 - 0.00478 * sin(omega))
    }

    private fun normalizeDegrees(value: Double): Double {
        var result = value % 360.0
        if (result < 0) result += 360.0
        return result
    }

    /** 把两个黄经之差收敛到 (-180, 180]，供牛顿迭代判断应该向前还是向后修正。 */
    private fun signedDegreeDifference(target: Double, actual: Double): Double {
        var diff = (target - actual) % 360.0
        if (diff > 180.0) diff -= 360.0
        if (diff < -180.0) diff += 360.0
        return diff
    }
}
