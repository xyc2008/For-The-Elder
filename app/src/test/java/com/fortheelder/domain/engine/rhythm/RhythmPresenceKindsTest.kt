package com.fortheelder.domain.engine.rhythm

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 「哪几种信号算人在场」这条判据的单一出处。
 *
 * 采集端把这五种信号一视同仁地记进库里（见 `RhythmBroadcasts.actionableActions`），
 * 分开它们的只有 [RhythmKind.isPresence] 这一道过滤。在此之前，推断用例里出现过的
 * 信号只有亮屏、解锁、插电三种，**灭屏与拔电一条也没进过**——而这两种恰恰每天都来：
 * 手机一天要灭屏几十次，睡前还要拔一次电。把它们误算成在场，睡前时刻会直接漂到最后
 * 一次灭屏那一刻，而现有的用例一条都不会因此变红（`只有插电信号不构成在场` 用的是
 * 插电、且只有 2 条，判成无效天靠的是「每天最少 20 条」那道门槛，不是这道过滤）。
 *
 * 所以这里分两层钉：枚举层钉「哪几个算」，行为层钉「不算的那几个进了推断也不改画像」。
 */
class RhythmPresenceKindsTest {

    private val config = RhythmConfig()
    private val inference = RhythmInference(config)

    /** 固定下来才能对时刻做断言。 */
    private val firstDay: LocalDate = LocalDate.of(2026, 5, 4)

    /** 一个作息日的起点，与 [RhythmConfig.cutoverHour] 一致。 */
    private val dayStart: LocalTime = LocalTime.of(config.cutoverHour, 0)

    private fun dayOf(index: Int): LocalDate = firstDay.plusDays(index.toLong())

    /** 第 [bucket] 个桶的起点，放一条 [kind] 信号。 */
    private fun at(date: LocalDate, bucket: Int, kind: RhythmKind): RhythmSignal =
        RhythmSignal(
            LocalDateTime.of(date, dayStart).plusMinutes(bucket.toLong() * config.bucketMinutes),
            kind,
        )

    /** 06:30 起、22:30 止，桶 5..37 各一条，共 33 条——高于每天最少 20 条那道门槛。 */
    private fun regularDay(date: LocalDate, kind: RhythmKind = RhythmKind.SCREEN_ON): List<RhythmSignal> =
        (5..37).map { bucket -> at(date, bucket, kind) }

    private fun ready(result: RhythmResult): DailyRhythm = when (result) {
        is RhythmResult.Ready -> result.rhythm
        else -> throw AssertionError("期望 RhythmResult.Ready，实际是 $result")
    }

    // ---------- 枚举层：哪几个算 ----------

    @Test
    fun `在场信号就是亮屏与解锁两种`() {
        assertEquals(
            listOf(RhythmKind.SCREEN_ON, RhythmKind.USER_PRESENT),
            RhythmKind.entries.filter { it.isPresence },
        )
    }

    @Test
    fun `不算在场的是灭屏、插电、拔电三种`() {
        assertEquals(
            listOf("SCREEN_OFF", "CHARGING_START", "CHARGING_END"),
            RhythmKind.entries.filterNot { it.isPresence }.map { it.name },
        )
    }

    @Test
    fun `枚举里多出一种信号时必须先决定它算不算在场`() {
        assertEquals(
            "往 RhythmKind 里加信号时，要同时决定它算不算在场、并改这条用例",
            listOf("SCREEN_ON", "SCREEN_OFF", "USER_PRESENT", "CHARGING_START", "CHARGING_END"),
            RhythmKind.entries.map { it.name },
        )
    }

    // ---------- 行为层：不算的那些进来也不改画像 ----------

    @Test
    fun `一整天密集的灭屏、插电、拔电信号一条也不算在场`() {
        // 三天每天 33 条，远高于「每天最少 20 条」那道门槛，
        // 所以这三天被判成无效天只能是因为这些信号不算在场，不是因为信号太少。
        for (kind in listOf(RhythmKind.SCREEN_OFF, RhythmKind.CHARGING_START, RhythmKind.CHARGING_END)) {
            val signals = (0..2).flatMap { index -> regularDay(dayOf(index), kind) }

            assertEquals(
                "${kind.name} 不该被算成在场",
                RhythmResult.Gathering(0, 3),
                inference.infer(signals),
            )
        }
    }

    @Test
    fun `睡后的灭屏与拔电信号不会把睡前时刻往后拖`() {
        val baseline = (0..2).flatMap { index -> regularDay(dayOf(index)) }
        // 23:00 灭屏、23:30 拔电，都落在同一个作息日里（凌晨 4 点分界）。
        val afterSleep = (0..2).flatMap { index ->
            listOf(
                at(dayOf(index), 38, RhythmKind.SCREEN_OFF),
                at(dayOf(index), 39, RhythmKind.CHARGING_END),
            )
        }

        val rhythm = ready(inference.infer(baseline + afterSleep))

        assertEquals(LocalTime.of(6, 30), rhythm.wakeAt)
        assertEquals("睡前时刻只由在场信号决定：${rhythm.sleepAt}", LocalTime.of(22, 30), rhythm.sleepAt)
        assertEquals(3, rhythm.sampleDays)
        assertEquals(ready(inference.infer(baseline)), rhythm)
    }
}
