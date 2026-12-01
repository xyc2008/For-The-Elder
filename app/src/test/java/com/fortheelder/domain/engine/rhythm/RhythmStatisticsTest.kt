package com.fortheelder.domain.engine.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 两个统计地基：[medianOf] 与 [medianAbsoluteDeviation]。
 *
 * 它们不直接露面，只在 [RhythmInference] 里定「几点起、几点睡、插电何时算数」——
 * 可它们各带一条反直觉的规矩，而这两条规矩此前一条机器账都没有：
 *
 * 1. 偶数个样本不取两数平均，取靠前的那一个。这条不是洁癖：被喂进来的往往是
 *    「作息日内的分钟偏移」，两个贴着子夜的时刻若取平均，会算出一个正午。
 * 2. 中位绝对偏差要**超过一半**的日子偏离中位数才会离开零。这正是它胜过标准差的
 *    地方——偶尔熬一次夜不该毁掉整周的判断。
 *
 * 所以这里不测「大概对」，逐条把这两条规矩钉成具体数值。
 */
class RhythmStatisticsTest {

    // ---------- 中位数 ----------

    @Test
    fun `奇数个样本取正中那一个`() {
        assertEquals(20, medianOf(listOf(10, 20, 30)))
        assertEquals(150, medianOf(listOf(140, 145, 150, 155, 160)))
    }

    @Test
    fun `偶数个样本取靠前的中位而不是两数平均`() {
        // 四个样本时两数平均是 25，靠前的中位是 20 —— 这里必须是 20。
        assertEquals(20, medianOf(listOf(10, 20, 30, 40)))
        assertNotEquals(25, medianOf(listOf(10, 20, 30, 40)))
    }

    @Test
    fun `两个贴着子夜的时刻不会被平均成中午`() {
        // 01:00 与 23:00 的时钟分钟。取平均是 720 分钟，也就是 12:00 正午；
        // 靠前的中位是 60 分钟，也就是 01:00 —— 两个近子夜时刻里更早的那个。
        assertEquals(60, medianOf(listOf(60, 1380)))
        assertNotEquals(720, medianOf(listOf(60, 1380)))
    }

    // ---------- 中位绝对偏差 ----------

    @Test
    fun `五天作息的偏差就是中位绝对偏差`() {
        // 起床偏移 06:20 / 06:25 / 06:30 / 06:35 / 06:40（分界 4 点）。
        // 中位数 150；各点偏差 10/5/0/5/10，其中位数是 5。
        assertEquals(5, medianAbsoluteDeviation(listOf(140, 145, 150, 155, 160)))
    }

    @Test
    fun `一周里偶尔熬一次夜压不动中位绝对偏差`() {
        val steady = listOf(140, 145, 150, 155, 160)
        // 多出一个熬到凌晨三点的夜里（1380）。
        val withOwl = steady + 1380

        assertEquals(5, medianAbsoluteDeviation(steady))
        assertEquals(
            "多一个离群值不该改变偏差判断",
            medianAbsoluteDeviation(steady),
            medianAbsoluteDeviation(withOwl),
        )
    }

    @Test
    fun `多数日子一致时偏差为零`() {
        // 四天 06:00（120）、三天 07:00（180）：中位数 120，偏差里四个零，
        // 其中位数仍是零。超过一半的日子在中位数上，就判成稳定。
        assertEquals(0, medianAbsoluteDeviation(listOf(120, 120, 120, 120, 180, 180, 180)))
        assertEquals(0, medianAbsoluteDeviation(listOf(7, 7, 7)))
    }
}
