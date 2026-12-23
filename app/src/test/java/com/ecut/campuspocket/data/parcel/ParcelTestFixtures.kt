package com.ecut.campuspocket.data.parcel

import java.io.File

/**
 * JVM 单测公共夹具：从 `app/src/main/assets/parcel_rules.json` 读取与线上完全一致的规则资产
 * （不复制一份测试规则，避免规则漂移），并缓存解析结果。
 */
internal object ParcelTestFixtures {

    val rulesJson: String by lazy(LazyThreadSafetyMode.NONE) { loadRulesJson() }

    val rules: ParcelRules by lazy(LazyThreadSafetyMode.NONE) { ParcelRulesConfig.parse(rulesJson) }

    val normalizer: StationNormalizer by lazy(LazyThreadSafetyMode.NONE) {
        StationNormalizer(rules.defaultStationAliases)
    }

    val detector: CarrierDetector by lazy(LazyThreadSafetyMode.NONE) { CarrierDetector(rules) }

    val parser: ParcelTextParser by lazy(LazyThreadSafetyMode.NONE) {
        ParcelTextParser(rules, normalizer)
    }

    private fun loadRulesJson(): String {
        mainSourceFile("assets/parcel_rules.json")?.let { return it.readText(Charsets.UTF_8) }
        ParcelTestFixtures::class.java.classLoader?.getResourceAsStream("parcel_rules.json")?.use { stream ->
            return stream.readBytes().toString(Charsets.UTF_8)
        }
        error("找不到 app/src/main/assets/parcel_rules.json（user.dir=${System.getProperty("user.dir")}）")
    }

    /**
     * 在 Gradle 单测的多种工作目录（模块目录 / 仓库根 / 构建缓存目录）下定位主源文件。
     * [relativeToMain] 例如 `assets/parcel_rules.json` 或 `java/com/ecut/.../Glass.kt`。
     */
    fun mainSourceFile(relativeToMain: String): File? {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        val tried = mutableListOf<String>()
        repeat(8) {
            val current = dir ?: return@repeat
            for (prefix in listOf("src/main/", "app/src/main/")) {
                val candidate = File(current, prefix + relativeToMain)
                tried += candidate.absolutePath
                if (candidate.isFile) return candidate
            }
            dir = current.parentFile
        }
        return null
    }
}
