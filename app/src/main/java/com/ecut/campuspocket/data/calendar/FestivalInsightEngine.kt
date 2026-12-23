package com.ecut.campuspocket.data.calendar

import java.time.LocalDate
import java.time.MonthDay

/** 限时节日主题；默认永远是常规液态玻璃主题。 */
enum class SeasonalTheme(val displayName: String, val capsuleLabel: String) {
    NONE("常规主题", ""),
    CHRISTMAS("圣诞限定", "圣诞限定"),
    LUNAR_NEW_YEAR("新春限定", "新春限定")
}

/**
 * 一个节日（或节日中的某一天）的展示信息。
 *
 * [badge] 是首页「农历日期 · 徽标」后面的短词；[previewable] 控制它是否参与
 * 临近 1–3 天的温和预告（例如节礼日、腊月廿八只作为当日氛围，不抢预告的叙事）。
 */
data class FestivalInfo(
    val id: String,
    val title: String,
    val badge: String,
    val greeting: String,
    val custom: String,
    val previewable: Boolean = true
)

/** 未来 1–3 天内将到来的节日 / 节气。 */
data class UpcomingInsight(
    val date: LocalDate,
    val title: String,
    val daysUntil: Int,
    val custom: String,
    val isSolarTerm: Boolean
)

/**
 * 首页问候与弹窗所需的完整日历洞察。
 *
 * [seasonalTheme] 是**生效后**的主题（用户关闭开关或不在窗口内时为 [SeasonalTheme.NONE]）；
 * [seasonalWindowActive] 只表示日期是否处于限定窗口，用于弹窗里的「开启 / 关闭」按钮。
 */
data class CalendarInsight(
    val date: LocalDate,
    val lunar: LunarDate,
    val festival: FestivalInfo?,
    val solarTerm: SolarTerm?,
    val upcoming: List<UpcomingInsight>,
    val seasonalTheme: SeasonalTheme,
    val seasonalWindowActive: Boolean,
    val badge: String,
    val lunarBadgeLine: String,
    val greeting: String,
    val summaryCustom: String,
    val previewText: String?
) {
    /** 首页一行深度问候：节日 / 节气问候 + 第一条天气生活建议。 */
    fun greetingWith(weatherAdvice: List<String>): String {
        val tip = weatherAdvice.firstOrNull { it.isNotBlank() }
        return if (tip == null) greeting else "$greeting · $tip"
    }
}

/**
 * 纯本地节日、节气、习俗与限时主题引擎，零联网、零后端。
 *
 * 支持：
 * - 公历固定节日：元旦、劳动节、教师节、国庆、平安夜、圣诞节、节礼日；
 * - 农历节日：腊八、小年、除夕、春节（初一至初七每日不同年俗）、元宵、龙抬头、
 *   端午、七夕、中秋、重阳；
 * - 节气节日：清明；
 * - 临近 1–3 天的温和预告，以及圣诞 / 农历新年限时主题的日期窗口判断。
 */
object FestivalInsightEngine {

    private val FIXED_FESTIVALS: Map<MonthDay, FestivalInfo> = mapOf(
        MonthDay.of(1, 1) to FestivalInfo(
            id = "new_year_day",
            title = "元旦",
            badge = "元旦",
            greeting = "新年伊始，万事可期",
            custom = "元旦是公历新年的第一天，人们互道祝福、写下新年心愿，把旧岁轻轻收好。"
        ),
        MonthDay.of(5, 1) to FestivalInfo(
            id = "labor_day",
            title = "劳动节",
            badge = "劳动节",
            greeting = "劳动创造美好，节日快乐",
            custom = "五一劳动节，致敬每一份认真生活、努力工作的你；也别忘了给自己放个假。"
        ),
        MonthDay.of(9, 10) to FestivalInfo(
            id = "teachers_day",
            title = "教师节",
            badge = "教师节",
            greeting = "师恩如光，教师节快乐",
            custom = "一支粉笔、三尺讲台，教师节记得向曾照亮你的人道一声谢谢。"
        ),
        MonthDay.of(10, 1) to FestivalInfo(
            id = "national_day",
            title = "国庆节",
            badge = "国庆",
            greeting = "山河锦绣，国庆快乐",
            custom = "金秋十月，家国同庆；趁着假期看看山河，也好好休息。"
        ),
        MonthDay.of(12, 24) to FestivalInfo(
            id = "christmas_eve",
            title = "平安夜",
            badge = "平安夜",
            greeting = "平安夜，愿灯火温暖归途",
            custom = "平安夜在圣诞前夕，人们点亮灯烛、互赠苹果，愿平安与温暖如约而至。"
        ),
        MonthDay.of(12, 25) to FestivalInfo(
            id = "christmas",
            title = "圣诞节",
            badge = "圣诞节",
            greeting = "圣诞快乐，愿你被温暖与惊喜包围",
            custom = "圣诞节是冬日里明亮的节日，挂起松枝与彩灯，与重要的人交换礼物和祝福。"
        ),
        MonthDay.of(12, 26) to FestivalInfo(
            id = "boxing_day",
            title = "节礼日",
            badge = "节礼日",
            greeting = "节礼日，把圣诞的暖意再延长一天",
            custom = "节礼日是圣诞季的延续，拆开礼物、分享余温，把冬日的心意送给身边的人。",
            previewable = false
        )
    )

    private const val QINGMING_ID = "qingming"
    private val QINGMING = FestivalInfo(
        id = QINGMING_ID,
        title = "清明",
        badge = "清明",
        greeting = "清明寄思，踏青向春",
        custom = "清明既是节气也是节日，扫墓祭祖、踏青插柳，在追思里珍惜眼前春光。"
    )

    private const val SPRING_FESTIVAL_ID = "spring_festival"

    private data class SpringDay(
        val badge: String,
        val greeting: String,
        val custom: String
    )

    private val SPRING_DAYS = listOf(
        SpringDay("初一", "新春大吉，万事顺意", "初一拜年，给长辈亲友送上祝福，说吉祥话、发压岁钱，开门纳福迎新岁。"),
        SpringDay("回门", "初二回门，亲情团圆", "初二回门日，出嫁的女儿带着家人回娘家，吃一顿热热闹闹的团圆饭。"),
        SpringDay("赤口", "初三赤口，安静纳福", "初三称赤口日，传统上少外出、不口角，适合在家休息，给忙碌按下暂停。"),
        SpringDay("迎灶", "初四迎灶，家宅安宁", "初四迎灶神、接五路，整理供品、打扫庭院，把日子过得井井有条。"),
        SpringDay("迎财神", "初五迎财神，财源广进", "初五破五、迎财神，吃饺子、放鞭炮，也把新一年的目标郑重写下。"),
        SpringDay("送穷", "初六送穷，清爽启程", "初六送穷神、启市开张，扫走旧日尘埃，带着清爽的心情重新出发。"),
        SpringDay("人日", "初七人日，平安顺遂", "初七是人的生日，吃七宝羹、戴人胜，愿这一年身心安康、诸事顺遂。")
    )

    private val LABY = FestivalInfo(
        id = "laba",
        title = "腊八节",
        badge = "腊八",
        greeting = "腊八粥暖，年味渐浓",
        custom = "腊八节喝腊八粥、泡腊八蒜，一碗热粥把年的序幕慢慢熬开。"
    )
    private val XIAONIAN = FestivalInfo(
        id = "xiaonian",
        title = "小年",
        badge = "小年",
        greeting = "小年纳福，扫尘迎新",
        custom = "小年祭灶王、扫尘土、备年货，从这一天起，年味一天比一天浓。"
    )
    private val PRE_NEW_YEAR_28 = FestivalInfo(
        id = "pre_new_year_28",
        title = "腊月廿八",
        badge = "年味渐浓",
        greeting = "腊月廿八，年味渐浓",
        custom = "腊月廿八发面蒸馍、贴花花，把屋子装点成新年的模样。",
        previewable = false
    )
    private val PRE_NEW_YEAR_29 = FestivalInfo(
        id = "pre_new_year_29",
        title = "小除夕",
        badge = "小除夕",
        greeting = "小除夕，备年忙",
        custom = "腊月廿九称小除夕，置办年货、挂灯笼，只等团圆的钟声敲响。",
        previewable = false
    )
    private val NEW_YEAR_EVE = FestivalInfo(
        id = "new_year_eve",
        title = "除夕",
        badge = "除夕",
        greeting = "除夕团圆，守岁迎新",
        custom = "除夕是农历年的最后一夜，贴春联、吃团圆饭、守岁，把旧岁温柔收尾。"
    )
    private val LANTERN_FESTIVAL = FestivalInfo(
        id = "lantern",
        title = "元宵节",
        badge = "元宵",
        greeting = "灯火可亲，元宵快乐",
        custom = "正月十五闹元宵，赏花灯、猜灯谜、吃汤圆，把年味收进一轮圆月里。"
    )
    private val DRAGON_HEAD = FestivalInfo(
        id = "dragon_head",
        title = "龙抬头",
        badge = "龙抬头",
        greeting = "二月二，龙抬头，鸿运当头",
        custom = "二月二剃龙头、吃龙须面，春耕开始，愿一年精神抖擞、抬头见喜。"
    )
    private val DRAGON_BOAT = FestivalInfo(
        id = "dragon_boat",
        title = "端午节",
        badge = "端午",
        greeting = "端午安康，粽叶飘香",
        custom = "端午节包粽子、挂艾草、赛龙舟，在仲夏里祈求平安与健康。"
    )
    private val QIXI = FestivalInfo(
        id = "qixi",
        title = "七夕",
        badge = "七夕",
        greeting = "七夕相逢，愿有爱可依",
        custom = "七夕又称乞巧节，女孩们穿针乞巧、遥望星河，愿心意有回响。"
    )
    private val MID_AUTUMN = FestivalInfo(
        id = "mid_autumn",
        title = "中秋节",
        badge = "中秋",
        greeting = "月圆人圆，中秋安康",
        custom = "中秋节赏月、吃月饼、话团圆，一轮明月照见思念与相聚。"
    )
    private val DOUBLE_NINTH = FestivalInfo(
        id = "double_ninth",
        title = "重阳节",
        badge = "重阳",
        greeting = "九九重阳，久久安康",
        custom = "重阳节登高、赏菊、敬老，把最长情的祝福送给家中长辈。"
    )

    /** 首页、设置页和弹窗统一调用的入口。 */
    fun insight(date: LocalDate, seasonalThemeEnabled: Boolean = true): CalendarInsight {
        val lunar = ChineseLunarCalendar.fromSolar(date)
        val term = SolarTermCalculator.termOn(date)?.term
        val windowTheme = seasonalWindowTheme(date, lunar)
        val festival = festivalFor(date, lunar, term)
        val upcoming = buildUpcoming(date, festival)
        val preview = previewText(upcoming)
        val badge = when {
            festival != null -> festival.badge
            windowTheme != SeasonalTheme.NONE -> seasonalDayLabel(date, lunar, windowTheme) ?: lunar.zodiacYear
            term != null -> term.name
            else -> lunar.zodiacYear
        }
        val effectiveTheme = if (seasonalThemeEnabled) windowTheme else SeasonalTheme.NONE
        val greeting = when {
            festival != null -> festival.greeting
            term != null -> termGreeting(term)
            preview != null -> previewGreeting(preview, windowTheme)
            else -> "新的一天，愿你所遇皆温柔"
        }
        val summaryCustom = festival?.custom
            ?: term?.custom
            ?: upcoming.firstOrNull()?.custom
            ?: "今天没有特别的节气或节日，按自己的节奏，好好生活。"
        return CalendarInsight(
            date = date,
            lunar = lunar,
            festival = festival,
            solarTerm = term,
            upcoming = upcoming,
            seasonalTheme = effectiveTheme,
            seasonalWindowActive = windowTheme != SeasonalTheme.NONE,
            badge = badge,
            lunarBadgeLine = "${lunar.monthDay} · $badge",
            greeting = greeting,
            summaryCustom = summaryCustom,
            previewText = preview
        )
    }

    /** 生效的节日主题；[enabled] 为 false 时强制返回 [SeasonalTheme.NONE]。 */
    fun seasonalTheme(date: LocalDate, enabled: Boolean = true): SeasonalTheme {
        if (!enabled) return SeasonalTheme.NONE
        return seasonalWindowTheme(date, ChineseLunarCalendar.fromSolar(date))
    }

    /**
     * 圣诞主题：公历 12 月 23 日至 12 月 26 日（圣诞前夕、平安夜、圣诞节、节礼日）。
     * 农历新年主题：腊月廿八（含除夕）至正月初七，以及正月十五元宵节当日。
     */
    fun seasonalWindowActive(date: LocalDate): Boolean =
        seasonalWindowTheme(date, ChineseLunarCalendar.fromSolar(date)) != SeasonalTheme.NONE

    /** 窗口内的当日氛围词；不在窗口内或没有更具体的词时返回 null。 */
    fun seasonalDayLabel(date: LocalDate): String? {
        val lunar = ChineseLunarCalendar.fromSolar(date)
        return seasonalDayLabel(date, lunar, seasonalWindowTheme(date, lunar))
    }

    private fun seasonalWindowTheme(date: LocalDate, lunar: LunarDate): SeasonalTheme {
        if (date.monthValue == 12 && date.dayOfMonth in 23..26) {
            return SeasonalTheme.CHRISTMAS
        }
        if (!lunar.isLeapMonth) {
            val beforeOrAtNewYear = lunar.month == 12 && lunar.day in 28..30
            val firstSevenDays = lunar.month == 1 && lunar.day in 1..7
            val lanternDay = lunar.month == 1 && lunar.day == 15
            if (beforeOrAtNewYear || firstSevenDays || lanternDay) {
                return SeasonalTheme.LUNAR_NEW_YEAR
            }
        }
        return SeasonalTheme.NONE
    }

    private fun seasonalDayLabel(
        date: LocalDate,
        lunar: LunarDate,
        theme: SeasonalTheme
    ): String? = when (theme) {
        SeasonalTheme.CHRISTMAS -> when (date.dayOfMonth) {
            23 -> "圣诞前夕"
            24 -> "平安夜"
            25 -> "圣诞节"
            26 -> "节礼日"
            else -> null
        }
        SeasonalTheme.LUNAR_NEW_YEAR -> when {
            lunar.month == 12 && lunar.day == 28 -> "年味渐浓"
            lunar.month == 12 && lunar.day == 29 ->
                if (ChineseLunarCalendar.isLunarNewYearEve(date)) "除夕" else "小除夕"
            lunar.month == 12 && lunar.day == 30 -> "除夕"
            lunar.month == 1 && lunar.day == 1 -> lunar.zodiacYear
            lunar.month == 1 && lunar.day in 2..7 -> "春节"
            lunar.month == 1 && lunar.day == 15 -> "元宵"
            else -> null
        }
        SeasonalTheme.NONE -> null
    }

    private fun festivalFor(
        date: LocalDate,
        lunar: LunarDate,
        term: SolarTerm?
    ): FestivalInfo? {
        FIXED_FESTIVALS[MonthDay.from(date)]?.let { return it }
        if (term?.name == "清明") return QINGMING
        if (lunar.isLeapMonth) return null

        if (lunar.month == 12) {
            if (ChineseLunarCalendar.isLunarNewYearEve(date)) return NEW_YEAR_EVE
            when (lunar.day) {
                8 -> return LABY
                23 -> return XIAONIAN
                28 -> return PRE_NEW_YEAR_28
                29 -> return PRE_NEW_YEAR_29
            }
        }
        if (lunar.month == 1) {
            if (lunar.day in 1..7) {
                val day = SPRING_DAYS[lunar.day - 1]
                return FestivalInfo(
                    id = SPRING_FESTIVAL_ID,
                    title = "春节",
                    badge = if (lunar.day == 1) lunar.zodiacYear else day.badge,
                    greeting = day.greeting,
                    custom = day.custom
                )
            }
            if (lunar.day == 15) return LANTERN_FESTIVAL
        }
        return when (lunar.month to lunar.day) {
            2 to 2 -> DRAGON_HEAD
            5 to 5 -> DRAGON_BOAT
            7 to 7 -> QIXI
            8 to 15 -> MID_AUTUMN
            9 to 9 -> DOUBLE_NINTH
            else -> null
        }
    }

    private fun buildUpcoming(
        date: LocalDate,
        todayFestival: FestivalInfo?
    ): List<UpcomingInsight> {
        val result = ArrayList<UpcomingInsight>(3)
        for (offset in 1..3) {
            val target = date.plusDays(offset.toLong())
            val lunar = runCatching { ChineseLunarCalendar.fromSolar(target) }.getOrNull() ?: continue
            val term = SolarTermCalculator.termOn(target)?.term
            val festival = festivalFor(target, lunar, term)
            val candidate: UpcomingInsight? = when {
                // 春节初一至初七共享「春节」标题：身处其中时不再预告自己。
                festival != null && festival.previewable && festival.title != todayFestival?.title ->
                    UpcomingInsight(
                        date = target,
                        title = festival.title,
                        daysUntil = offset,
                        custom = festival.custom,
                        isSolarTerm = false
                    )
                festival != null -> null
                term != null -> UpcomingInsight(
                    date = target,
                    title = term.name,
                    daysUntil = offset,
                    custom = term.custom,
                    isSolarTerm = true
                )
                else -> null
            }
            if (candidate != null && result.none { it.title == candidate.title }) {
                result += candidate
            }
        }
        return result
    }

    private fun previewText(upcoming: List<UpcomingInsight>): String? {
        if (upcoming.isEmpty()) return null
        val titles = upcoming.map { it.title }
        val joined = when (titles.size) {
            1 -> titles[0]
            2 -> "${titles[0]}与${titles[1]}"
            else -> titles.dropLast(1).joinToString("、") + "与" + titles.last()
        }
        return "${joined}将至"
    }

    private fun previewGreeting(preview: String, theme: SeasonalTheme): String = when (theme) {
        SeasonalTheme.CHRISTMAS -> "$preview，愿灯火与祝福如约而至"
        SeasonalTheme.LUNAR_NEW_YEAR -> "$preview，年味渐浓，归期可期"
        SeasonalTheme.NONE -> "$preview，提前道一声问候"
    }

    private fun termGreeting(term: SolarTerm): String {
        val flavor = term.custom.substringAfter("，", term.custom).substringBefore("，")
        return "${term.name}已至，$flavor"
    }
}
