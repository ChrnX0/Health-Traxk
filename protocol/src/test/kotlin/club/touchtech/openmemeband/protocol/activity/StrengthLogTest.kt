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
        assertEquals(listOf("Squat"), StrengthLog.remove(s, "Row", Entry(10, 40.0, 1200)).exercises.map { it.name })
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

    @Test
    fun `a set goes by its time and takes an empty exercise with it`() {
        val s = Session("s", 1, listOf(Exercise("Squat", listOf(Entry(5, 50.0, 10), Entry(5, 50.0, 20))), Exercise("Row", listOf(Entry(8, null, 30)))))
        assertEquals(listOf(10L), StrengthLog.removeAt(s, 20).exercises[0].sets.map { it.at })
        assertEquals(listOf("Squat"), StrengthLog.removeAt(s, 30).exercises.map { it.name })
        assertEquals(s, StrengthLog.removeAt(s, 99))
    }

    /** Two alike were possible before a set's time was made its own. */
    @Test
    fun `a set goes by what it is, one alone`() {
        val twice = Session("s", 1, listOf(Exercise("Squat", listOf(Entry(5, 50.0, 10), Entry(5, 50.0, 10), Entry(6, 50.0, 10))), Exercise("Row", listOf(Entry(5, 50.0, 10)))))
        val left = StrengthLog.remove(twice, "Squat", Entry(5, 50.0, 10))
        assertEquals(listOf(5, 6), left.exercises[0].sets.map { it.reps })
        assertEquals(1, left.exercises[1].sets.size)
        assertEquals(twice, StrengthLog.remove(twice, "Squat", Entry(5, 50.0, 11)))
    }

    @Test
    fun `the last exercises come newest first with their latest set`() {
        val old = Session("a", 1, listOf(Exercise("Squat", listOf(Entry(5, 50.0, 10))), Exercise("Row", listOf(Entry(8, null, 30)))))
        val new = Session("b", 100, listOf(Exercise("squat ", listOf(Entry(5, 55.0, 110), Entry(4, 60.0, 120)))))
        assertEquals(listOf(Exercise("squat", listOf(Entry(4, 60.0, 120))), Exercise("Row", listOf(Entry(8, null, 30)))), StrengthLog.recent(listOf(old, new), 5))
        assertEquals(1, StrengthLog.recent(listOf(old, new), 1).size)
    }

    @Test
    fun `a pause between an estimated and a measured set isn't known`() {
        val sets = listOf(StrengthLog.Entry(8, null, 100, true), StrengthLog.Entry(8, null, 160, true), StrengthLog.Entry(8, null, 200))
        val session = StrengthLog.Session("100", 100, listOf(StrengthLog.Exercise("Row", sets)))
        assertEquals(mapOf(160L to 60), StrengthLog.rests(session))
        val moved = StrengthLog.shift(session, 90, -10, all = false)
        assertEquals("90", moved.id)
        assertEquals(listOf(90L, 150L, 200L), moved.exercises.single().sets.map { it.at })
    }

    @Test
    fun `two sets in the same second are two sets`() {
        val s = StrengthLog.add(StrengthLog.add(empty, "Squat", Entry(8, 60.0, 1100)), "Row", Entry(10, 40.0, 1100))
        assertEquals(1, StrengthLog.removeAt(s, 1100).setCount)
    }
}
