package com.ecut.campuspocket.data.parcel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 驿站名归一化：内置清洗、别名重组、用户自定义别名覆盖。 */
class StationNormalizerTest {

    private val normalizer = ParcelTestFixtures.normalizer

    @Test
    fun `cleans brackets punctuation, school noise and province city district prefixes`() {
        assertEquals("广兰校区菜鸟驿站", normalizer.normalize("菜鸟驿站（东华理工广兰校区店）"))
        assertEquals("广兰校区菜鸟驿站", normalizer.normalize("【广兰校区】菜鸟驿站"))
        assertEquals("广兰校区菜鸟驿站", normalizer.normalize("  菜鸟驿站 · 广兰校区  "))
        assertEquals("南区菜鸟驿站", normalizer.normalize("南昌市青山湖区东华理工南区菜鸟驿站（南门店）"))
        assertEquals("", normalizer.normalize("   "))
        assertEquals("", normalizer.normalize(null))
    }

    @Test
    fun `maps brands and locations to canonical station names`() {
        assertEquals("广兰校区菜鸟驿站", normalizer.normalize("广兰校区菜鸟驿站"))
        assertEquals("北门妈妈驿站", normalizer.normalize("东华理工北门妈妈驿站店"))
        assertEquals("南区兔喜快递超市", normalizer.normalize("兔喜生活（南区店）"))
        assertEquals("丰巢快递柜", normalizer.normalize("丰巢"))
        assertEquals("北门丰巢快递柜", normalizer.normalize("丰巢智能柜（北门店）"))
        assertEquals("北门中邮速递易", normalizer.normalize("速递易（北门）"))
        assertEquals("西区近邻宝快递柜", normalizer.normalize("近邻宝（西区）"))
        assertEquals("南区多多驿站", normalizer.normalize("多多驿站(南区)"))
        assertEquals("南区快递超市", normalizer.normalize("南区快递超市"))
        assertEquals("南区驿站", normalizer.normalize("南区驿站"))
        // 未知地点品牌（东门快递柜）不被压缩成只剩品牌，保留地点信息。
        assertEquals("东门快递柜", normalizer.normalize("东门快递柜"))
    }

    @Test
    fun `normalization is idempotent and treats equivalent writings as the same station`() {
        val samples = listOf(
            "广兰校区菜鸟驿站",
            "菜鸟驿站(东华理工广兰校区店)",
            "【广兰校区】菜鸟驿站",
            "南昌市东华理工广兰校区菜鸟驿站"
        )
        val canonical = samples.map { normalizer.normalize(it) }
        assertTrue(canonical.all { it == "广兰校区菜鸟驿站" })
        for (value in canonical) {
            assertEquals(value, normalizer.normalize(value))
        }
        assertTrue(normalizer.stationsCompatible("广兰校区菜鸟驿站", "菜鸟驿站（东华理工广兰校区店）"))
        assertTrue(normalizer.stationsCompatible(null, "南区菜鸟驿站"))
        assertFalse(normalizer.stationsCompatible("南区菜鸟驿站", "北门菜鸟驿站"))
    }

    @Test
    fun `user aliases override built in canonical names`() {
        val custom = normalizer.withUserAliases(
            mapOf(
                "南区菜鸟驿站" to "南苑驿站",
                "北门" to "北门快递点"
            )
        )
        // 完整归一化名命中用户别名：优先级最高。
        assertEquals("南苑驿站", custom.normalize("菜鸟驿站（东华理工南区店）"))
        // 用户关键词命中（北门 → 北门快递点）覆盖内置的「地点 + 品牌」重组结果。
        assertEquals("北门快递点", custom.normalize("北门菜鸟驿站"))
        // 未命中的驿站保持内置规则。
        assertEquals("广兰校区菜鸟驿站", custom.normalize("菜鸟驿站（东华理工广兰校区店）"))
        // 用户别名表为空 / 值空白时被忽略，不破坏内置规则。
        val blankAliases = normalizer.withUserAliases(mapOf("  " to "无效", "南区" to "  "))
        assertEquals("南区菜鸟驿站", blankAliases.normalize("南区菜鸟驿站"))
    }
}
