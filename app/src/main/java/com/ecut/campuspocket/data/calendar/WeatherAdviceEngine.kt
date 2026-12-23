package com.ecut.campuspocket.data.calendar

import com.ecut.campuspocket.data.remote.weather.WeatherSnapshot
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 纯本地天气生活建议引擎。
 *
 * 只读取 [WeatherSnapshot] 中已经清洗过的实况 / 今日高低温 / WMO 气象码 / 降水 / 风速，
 * 按「安全风险 → 雨雪 → 高低温 → 昼夜温差 → 大风 → 紫外线 → 穿衣」的优先级，
 * 输出最多两条精炼、可执行的建议。
 */
object WeatherAdviceEngine {

    private val RAIN_CODES = setOf(
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82
    )
    private val SNOW_CODES = setOf(71, 73, 75, 77, 85, 86)
    private val THUNDER_CODES = setOf(95, 96, 99)

    /**
     * @param snapshot 当前天气快照；null 或字段缺失时给出温和的兜底提醒
     * @param date 取哪一天的逐日预报作为「今日」高低温
     * @param maxSuggestions 最多返回几条，默认 2
     */
    fun suggestions(
        snapshot: WeatherSnapshot?,
        date: LocalDate = LocalDate.now(),
        maxSuggestions: Int = 2
    ): List<String> {
        if (snapshot == null) {
            return listOf("天气数据暂未更新，出门前看一眼窗外，备件薄外套更稳妥。")
        }
        if (maxSuggestions <= 0) return emptyList()

        val now = snapshot.now
        val today = snapshot.daily.firstOrNull { it.date == date }
            ?: snapshot.daily.firstOrNull()
        val code = now?.weatherCode ?: today?.weatherCode ?: 2
        val currentTemp = now?.temperature
        val apparent = now?.apparentTemperature ?: currentTemp
        val maxTemp = today?.maxTemperature
        val minTemp = today?.minTemperature
        val range = if (maxTemp != null && minTemp != null && maxTemp >= minTemp) {
            maxTemp - minTemp
        } else {
            null
        }
        val tempForClothing = currentTemp
            ?: if (maxTemp != null && minTemp != null) (maxTemp + minTemp) / 2.0 else null

        val isThunder = code in THUNDER_CODES
        val isSnow = code in SNOW_CODES || (now?.snowfall ?: 0.0) > 0.0
        val isRain = code in RAIN_CODES ||
            (now?.precipitation ?: 0.0) > 0.0 ||
            (today?.precipitationProbabilityMax ?: 0) >= 40
        val isHeat = (currentTemp ?: Double.NEGATIVE_INFINITY) >= 35.0 ||
            (apparent ?: Double.NEGATIVE_INFINITY) >= 35.0 ||
            (maxTemp ?: Double.NEGATIVE_INFINITY) >= 35.0
        val isCold = (currentTemp ?: Double.POSITIVE_INFINITY) <= 2.0 ||
            (apparent ?: Double.POSITIVE_INFINITY) <= 0.0 ||
            (minTemp ?: Double.POSITIVE_INFINITY) <= 0.0
        val isWindy = (now?.windSpeed ?: 0.0) >= 8.0 ||
            (now?.windGust ?: 0.0) >= 13.9
        val isStrongUv = (now?.uvIndex ?: 0.0) >= 6.0

        val candidates = ArrayList<Pair<Int, String>>(9)
        if (isThunder) {
            candidates += 100 to "雷暴大风，尽量避开树下、广告牌和空旷地带，雷雨时先在室内暂避。"
        } else if (isSnow) {
            val icy = (currentTemp ?: 0.0) <= 1.0 || (minTemp ?: 0.0) <= 0.0
            candidates += 90 to if (icy) {
                "有雪，带伞并穿防滑鞋，注意路面结冰，慢行不赶路。"
            } else {
                "有雪，带伞并穿防滑鞋，留意路面湿滑。"
            }
        } else if (isRain) {
            candidates += 85 to "有雨，带伞出门；路面湿滑，步行和骑行都慢一点。"
        }
        if (isHeat) {
            candidates += 80 to "高温天气，穿轻薄透气衣物，遮阳补水，尽量避开正午长时间户外。"
        }
        if (isCold) {
            candidates += 75 to clothingForCold(currentTemp, minTemp, apparent)
        }
        if (range != null && range >= 10.0) {
            val rangeText = String.format(Locale.US, "%.0f", range)
            candidates += 70 to "昼夜温差 ${rangeText}℃，建议叠穿，早晚加件外套，中午方便脱。"
        }
        if (isWindy) {
            candidates += 60 to "风力较大，穿防风外套，骑行与高空作业注意安全。"
        }
        if (isStrongUv) {
            candidates += 55 to "紫外线较强，外出做好防晒，长时间户外记得补涂。"
        }
        // 高低温与温差提示里已经包含穿衣信息，避免重复堆叠。
        if (!isHeat && !isCold && tempForClothing != null) {
            candidates += 40 to clothingForMild(tempForClothing)
        }

        val ordered = candidates.sortedByDescending { it.first }
        val result = ArrayList<String>(maxSuggestions)
        for ((_, text) in ordered) {
            if (text.isNotBlank() && result.none { it == text }) {
                result += text
                if (result.size >= maxSuggestions) break
            }
        }
        if (result.isEmpty()) {
            result += if (tempForClothing != null) {
                clothingForMild(tempForClothing)
            } else {
                "天气较为平稳，出门前留意温度变化，随身带件薄外套。"
            }
        }
        return result
    }

    /** 低温天气的穿衣提醒；温度缺失时给出通用防寒建议。 */
    private fun clothingForCold(
        currentTemp: Double?,
        minTemp: Double?,
        apparent: Double?
    ): String {
        val reference = currentTemp ?: minTemp ?: apparent
        return when {
            reference == null -> "气温较低，穿羽绒服或厚外套，注意防寒保暖。"
            reference <= -5.0 -> "严寒，厚羽绒服、帽子、围巾和手套都要备上，减少长时间户外停留。"
            reference <= 4.0 -> "气温较低，穿羽绒服或厚外套，护好头颈与手脚。"
            else -> "早晚偏冷，毛衣加外套，别让温差钻了空子。"
        }
    }

    /** 温和天气下的穿衣厚度建议。 */
    private fun clothingForMild(temp: Double): String = when {
        temp >= 30.0 -> "天气炎热，短袖等轻薄透气衣物更舒服，注意防晒补水。"
        temp >= 24.0 -> "体感偏热，短袖或薄衬衫即可，室内可备一件薄外套。"
        temp >= 18.0 -> "温度宜人，薄长袖或针织开衫刚刚好。"
        temp >= 12.0 -> "有些凉意，卫衣或夹克更稳妥。"
        temp >= 5.0 -> "气温偏低，毛衣加厚外套，早晚别着凉。"
        else -> "天冷，羽绒服或棉服配好围巾，注意保暖。"
    }
}
