package com.ecut.campuspocket.data.grades

import com.ecut.campuspocket.data.local.GradeEntity

/**
 * 教务出分提醒的「增量筛选 / 去重」纯决策层。
 *
 * ## 为什么独立成纯函数
 *
 * 后台每 15 分钟巡检一次，但这套判断有四条互相纠缠的边界：
 *
 * 1. **首次基线**：用户第一次开启提醒（或本机早有一整个学期的旧成绩）时，
 *    如果直接把「本地没有的成绩」当成新出分推送，一次会弹十几门 —— 必须先把
 *    现有成绩全部登记为已通知（seed），本轮不推任何通知。
 * 2. **增量对比**：真正的「新出分」= 同步后存在、同步前本地没有的成绩 key。
 * 3. **跨轮去重**：同一门课在下一轮巡检里仍然「本地已存在」，本不该再推；
 *    但教务偶尔会换 `row_id`，此时 key 变了而课程没变，靠已通知集合兜底。
 * 4. **系统限流**：一次出分可能十几门，必须截断上限，否则通知被系统折叠或限流。
 *
 * 本对象不触碰 `Context` / `SharedPreferences` / 网络：只接收「同步前的 key 集合」、
 * 「同步后的成绩列表」、「是否已建立基线」、「已通知过的 key 集合」，返回一个可执行计划。
 * 真正的 `markNotified` 写入与 `notifyNewGrade` 推送仍由 `CampusAlertWorker` 完成。
 */
object GradeAlertDiff {

    /**
     * 单轮最多推送多少条出分通知。
     *
     * 超过这个数量时只推前 N 门（按教务返回顺序），剩余数量在日志中体现；
     * 这样既不会因为系统通知限流丢掉关键信息，也不会一次炸屏。
     */
    const val MAX_NOTIFY_PER_ROUND = 5

    /**
     * 一次巡检的处置计划。
     *
     * @property seedKeys 首次建立基线时应当登记为「已通知」的 key（本轮不推通知）。
     * @property notifyGrades 本轮真正需要推送的成绩（已去重、已截断）。
     * @property suppressedCount 因超出 [MAX_NOTIFY_PER_ROUND] 而未推送的条数。
     */
    data class Plan(
        val seedKeys: List<String> = emptyList(),
        val notifyGrades: List<GradeEntity> = emptyList(),
        val suppressedCount: Int = 0
    ) {
        /** 本轮是否什么都不用做（既不需要 seed，也没有要推送的成绩）。 */
        val isEmpty: Boolean get() = seedKeys.isEmpty() && notifyGrades.isEmpty()
    }

    /**
     * 计算本轮处置计划。
     *
     * @param existingKeys 同步**前**本地已有的成绩 key 集合。
     * @param latestGrades 同步**后**读取到的成绩列表（可能是空列表 = 教务这次没返回）。
     * @param seeded 是否已经建立过基线（对应 `AppPreferences.gradeAlertsSeeded`）。
     * @param alreadyNotifiedKeys 历史上已经推送过的成绩 key（对应 `BUCKET_GRADE` 桶）。
     * @param maxNotifications 本轮推送上限，默认 [MAX_NOTIFY_PER_ROUND]。
     */
    fun plan(
        existingKeys: Collection<String>,
        latestGrades: List<GradeEntity>,
        seeded: Boolean,
        alreadyNotifiedKeys: Collection<String> = emptyList(),
        maxNotifications: Int = MAX_NOTIFY_PER_ROUND
    ): Plan {
        // 教务返回空列表：既不可能有新出分，也不该用空列表去覆盖基线。
        if (latestGrades.isEmpty()) return Plan()

        // 同一轮内按 key 去重（保留教务返回的先后顺序）；
        // 空 key 直接丢弃：它既无法去重，也无法在通知里定位是哪门课。
        val deduped = LinkedHashMap<String, GradeEntity>()
        latestGrades.forEach { grade ->
            if (grade.key.isNotBlank() && grade.key !in deduped) deduped[grade.key] = grade
        }
        if (deduped.isEmpty()) return Plan()

        // 首次基线：把现有成绩全部登记为已通知，本轮一条都不推（防旧成绩轰炸）。
        if (existingKeys.isEmpty() && !seeded) {
            return Plan(seedKeys = deduped.keys.toList())
        }

        val existing = existingKeys.toSet()
        val notified = alreadyNotifiedKeys.toSet()
        val candidates = findNewlyPublishedGrades(deduped.values, existing, notified)
        if (candidates.isEmpty()) return Plan()

        val limit = maxNotifications.coerceAtLeast(0)
        val picked = if (limit == 0) emptyList() else candidates.take(limit)
        return Plan(
            notifyGrades = picked,
            suppressedCount = candidates.size - picked.size
        )
    }

    /**
     * 从同步后的成绩里筛出「本轮真正需要推送」的集合（不做截断）。
     *
     * 判定条件：key 不在同步前的本地集合里，且不在历史上已推送过的集合里。
     * 抽成独立函数是为了让「首次基线 / 增量 / 去重」三条规则都能被单测直接断言。
     */
    fun findNewlyPublishedGrades(
        latestGrades: Collection<GradeEntity>,
        existingKeys: Collection<String>,
        alreadyNotifiedKeys: Collection<String> = emptyList()
    ): List<GradeEntity> {
        if (latestGrades.isEmpty()) return emptyList()
        val existing = existingKeys.toSet()
        val notified = alreadyNotifiedKeys.toSet()
        val seen = mutableSetOf<String>()
        return latestGrades.filter { grade ->
            grade.key.isNotBlank() &&
                grade.key !in existing &&
                grade.key !in notified &&
                seen.add(grade.key)
        }
    }
}
