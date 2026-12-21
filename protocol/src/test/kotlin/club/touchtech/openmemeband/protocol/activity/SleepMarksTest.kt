package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.SleepMarks.Kind
import club.touchtech.openmemeband.protocol.activity.SleepMarks.Mark
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SleepMarksTest {
    private val nap = Mark(10_000, 13_600, Kind.HIDDEN)

    @Test
    fun `a mark follows its session when a sync moves the edges`() {
        assertEquals(nap, SleepMarks.find(listOf(nap), 10_000, 13_600))
        assertEquals(nap, SleepMarks.find(listOf(nap), 9_800, 13_900))
    }

    @Test
    fun `a mark on a nap never reaches a night around it`() {
        assertNull(SleepMarks.find(listOf(nap), 8_000, 36_000))
        assertNull(SleepMarks.find(listOf(nap), 10_000, 36_000))
        assertNull(SleepMarks.find(listOf(nap), 13_600, 17_000))
    }

    @Test
    fun `the exact session wins over a near one`() {
        val near = Mark(9_900, 13_600, Kind.NAP)
        assertEquals(nap, SleepMarks.find(listOf(near, nap), 10_000, 13_600))
    }
}
