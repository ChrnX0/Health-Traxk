package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Exercise
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StrengthLogTest {
    private val empty = Session("s", 1000, emptyList())

    @Test
    fun `sets go to their exercise whatever the case`() {
        val s = StrengthLog.add(StrengthLog.add(StrengthLog.add(empty, "Squat ", Entry(8, 60.0, 1100)), "Row", Entry(10, 40.0, 1200)), "squat", Entry(6, 65.0, 1300))
        assertEquals(listOf("Squat", "Row"), s.exercises.map { it.name })
        assertEquals(2, s.exercises[0].sets.size)
        assertEquals(3, s.setCount)
        assertEquals(1300, s.end)
        assertEquals(mapOf(1200L to 100, 1300L to 100), StrengthLog.rests(s))
        assertEquals(listOf("squat"), StrengthLog.remove(s, 1, 0).exercises.map { it.name.lowercase() })
    }

    @Test
    fun `body weight is not zero kilograms`() {
        assertNull(StrengthLog.volumeKg(listOf(Entry(12, null, 1))))
        assertEquals(500.0, StrengthLog.volumeKg(listOf(Entry(12, null, 1), Entry(10, 50.0, 2))))
        assertEquals(12.5, StrengthLog.parseKg(" 12,5 "))
        assertNull(StrengthLog.parseKg("0"))
        assertNull(StrengthLog.parseKg("abc"))
    }

    @Test
    fun `a long break is not rest and the last time is found`() {
        val old = Session("a", 100, listOf(Exercise("Squat", listOf(Entry(5, 50.0, 110)))))
        val newer = Session("b", 5000, listOf(Exercise("SQUAT", listOf(Entry(5, 55.0, 5010), Entry(5, 55.0, 9000)))))
        assertEquals(emptyMap(), StrengthLog.rests(newer))
        assertEquals(newer.exercises[0], StrengthLog.previous(listOf(old, newer), "squat", 10_000))
        assertEquals(old.exercises[0], StrengthLog.previous(listOf(old, newer), "squat", 5000))
        assertNull(StrengthLog.previous(listOf(old, newer), "Row", 10_000))
    }
}
