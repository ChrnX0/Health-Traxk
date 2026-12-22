package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SleepNeedTest {
    private val today = 20_000L

    private fun nights(vararg minutes: Int?) = minutes.toList().mapIndexedNotNull { i, m ->
        m?.let { SleptDay(today - minutes.size + 1 + i, it) }
    }

    @Test
    fun `the need is the user's own median`() {
        val need = assertNotNull(SleepNeed.of(nights(*Array(30) { if (it % 2 == 0) 450 else 480 }), today))
        assertEquals(465, need.minutes)
        assertEquals(SleepNeed.Basis.HABIT, need.basis)
    }

    @Test
    fun `a short habit is not taken for the need`() {
        val need = assertNotNull(SleepNeed.of(nights(*Array(30) { 340 }), today))
        assertEquals(420, need.minutes)
        assertEquals(340, need.habitMinutes)
        assertEquals(SleepNeed.Basis.RAISED, need.basis)
        assertEquals(SleepNeed.Basis.LOWERED, SleepNeed.of(nights(*Array(30) { 640 }), today)?.basis)
    }

    @Test
    fun `needs two weeks and looks back ninety days`() {
        assertNull(SleepNeed.of(nights(*Array(13) { 450 }), today))
        // Old nights and future ones don't count.
        val old = List(60) { SleptDay(today - 90 - it, 300) } + SleptDay(today + 1, 300)
        assertNull(SleepNeed.of(old + nights(*Array(13) { 450 }), today))
    }

    @Test
    fun `sleeping in on free days is reported`() {
        val days = List(28) { SleptDay(today - it, if (it % 7 < 2) 540 else 430, free = it % 7 < 2) }
        assertEquals(110, SleepNeed.of(days, today)?.freeDayExtraMinutes)
        assertNull(SleepNeed.of(days.map { it.copy(free = null) }, today)?.freeDayExtraMinutes)
    }

    @Test
    fun `debt adds up and longer nights pay it back`() {
        val need = assertNotNull(SleepNeed.of(nights(*Array(30) { 480 }), today))
        val debt = assertNotNull(SleepDebt.of(nights(*Array(14) { if (it < 10) 420 else 510 }), need, today))
        assertEquals(10 * 60 - 4 * 30, debt.minutes)
        assertEquals(34, debt.perDayMinutes)
        assertEquals(60, debt.days.first())
        assertEquals(-30, debt.days.last())
        assertEquals(MetricQuality.Grade.GOOD, debt.quality.grade)
    }

    @Test
    fun `no debt when sleeping enough`() {
        val need = assertNotNull(SleepNeed.of(nights(*Array(30) { 480 }), today))
        val debt = assertNotNull(SleepDebt.of(nights(*Array(14) { 500 }), need, today))
        assertEquals(0, debt.minutes)
        assertEquals(-20, debt.perDayMinutes)
    }

    @Test
    fun `an unrecorded night is unknown and not a night without sleep`() {
        val need = assertNotNull(SleepNeed.of(nights(*Array(30) { 480 }), today))
        val some = nights(450, null, 450, 450, null, 450, 450, 450, 450, null, 450, 450, 450, 450)
        val debt = assertNotNull(SleepDebt.of(some, need, today))
        assertEquals(11 * 30, debt.minutes)
        assertEquals(30, debt.perDayMinutes)
        assertNull(debt.days[1])
        assertEquals(MetricQuality.Grade.FAIR, debt.quality.grade)
        assertNull(SleepDebt.of(some.drop(2), need, today))
    }
}
