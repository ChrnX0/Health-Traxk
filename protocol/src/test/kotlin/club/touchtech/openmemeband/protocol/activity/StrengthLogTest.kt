package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Exercise
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StrengthLogTest {
    private val empty = Session("s", 1000, emptyList())

    private fun warmUp(reps: Int, kg: Double, at: Long) = Entry(reps, kg, at, warmUp = true)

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
    fun `a set put right keeps its place, one alone, and takes nobody else's`() {
        val s = Session("s", 1, listOf(Exercise("Squat", listOf(Entry(5, 50.0, 10), Entry(5, 500.0, 20), Entry(5, 50.0, 30))), Exercise("Row", listOf(Entry(5, 500.0, 20)))))
        val right = StrengthLog.replace(s, "Squat", Entry(5, 500.0, 20), Entry(6, 50.0, 20))
        assertEquals(listOf(Entry(5, 50.0, 10), Entry(6, 50.0, 20), Entry(5, 50.0, 30)), right.exercises[0].sets)
        assertEquals(s.exercises[1], right.exercises[1])
        assertEquals(s, StrengthLog.replace(s, "Squat", Entry(9, 9.0, 9), Entry(6, 50.0, 9)), "one that isn't there any more doesn't come back")
        val twice = Session("s", 1, listOf(Exercise("Squat", listOf(Entry(5, 50.0, 10), Entry(5, 50.0, 10)))))
        assertEquals(listOf(8, 5), StrengthLog.replace(twice, "Squat", Entry(5, 50.0, 10), Entry(8, 50.0, 10)).exercises[0].sets.map { it.reps })
    }

    @Test
    fun `a warm-up is no work`() {
        val s = Session("s", 1, listOf(Exercise("Squat", listOf(warmUp(10, 20.0, 10), Entry(8, 60.0, 20))), Exercise("Row", listOf(warmUp(10, 10.0, 30)))), "joelho")
        assertEquals(Session("s", 1, listOf(Exercise("Squat", listOf(Entry(8, 60.0, 20)))), "joelho"), s.work())
        assertEquals(3, s.setCount, "and yet it was done")
        assertEquals(480.0, StrengthLog.volumeKg(s.exercises.flatMap { it.sets }))
        assertNull(StrengthLog.volumeKg(s.exercises[1].sets))
    }

    @Test
    fun `the last exercises come newest first with their latest set`() {
        val old = Session("a", 1, listOf(Exercise("Squat", listOf(Entry(5, 50.0, 10))), Exercise("Row", listOf(Entry(8, null, 30)))))
        val new = Session("b", 100, listOf(Exercise("squat ", listOf(Entry(5, 55.0, 110), Entry(4, 60.0, 120)))))
        assertEquals(listOf(Exercise("squat", listOf(Entry(4, 60.0, 120))), Exercise("Row", listOf(Entry(8, null, 30)))), StrengthLog.recent(listOf(old, new), 5))
        assertEquals(1, StrengthLog.recent(listOf(old, new), 1).size)
        val warming = Session("c", 200, listOf(Exercise("Row", listOf(warmUp(10, 10.0, 210))), Exercise("Curl", listOf(warmUp(12, 5.0, 220)))))
        assertEquals(
            listOf(Exercise("Curl", listOf(warmUp(12, 5.0, 220))), Exercise("Row", listOf(Entry(8, null, 30))), Exercise("squat", listOf(Entry(4, 60.0, 120)))),
            StrengthLog.recent(listOf(old, new, warming), 5), "not from a warm-up, unless there is nothing else",
        )
    }

    @Test
    fun `an exercise starts from its first set of the last time, and goes on through them while the loads are the same`() {
        val last = Session("a", 1, listOf(Exercise("Squat", listOf(Entry(12, 40.0, 10), Entry(10, 50.0, 20), Entry(8, 60.0, 30)))))
        val older = Session("b", 0, listOf(Exercise("Squat", listOf(Entry(5, 90.0, 0)))))
        fun next(vararg sets: Entry) = StrengthLog.next(listOf(older, last), empty.copy(exercises = listOf(Exercise("squat", sets.toList()))), " Squat")
        assertEquals(Entry(12, 40.0, 10), next())
        assertEquals(Entry(10, 50.0, 20), next(Entry(12, 40.0, 1010)))
        assertEquals(Entry(8, 60.0, 30), next(Entry(11, 40.0, 1010), Entry(12, 50.0, 1020)), "whatever the repetitions")
        assertEquals(Entry(8, 60.0, 30), next(Entry(12, 50.0, 1020), Entry(11, 40.0, 1010)), "by the time of each")
        assertEquals(Entry(7, 60.0, 1030), next(Entry(12, 40.0, 1010), Entry(10, 50.0, 1020), Entry(7, 60.0, 1030)), "with none left it is the last one done")
        assertEquals(Entry(12, 45.0, 1010), next(Entry(12, 45.0, 1010)), "another load, another workout")
        assertEquals(Entry(10, 50.0, 1020), next(Entry(12, 45.0, 1010), Entry(10, 50.0, 1020)), "until its end")
    }

    @Test
    fun `the warm-ups of the last time come first, and then its sets`() {
        val last = Session("a", 1, listOf(Exercise("Squat", listOf(warmUp(10, 20.0, 10), warmUp(8, 40.0, 20), Entry(8, 60.0, 30), Entry(8, 60.0, 40), Entry(6, 60.0, 50)))))
        fun next(vararg sets: Entry, warmUp: Boolean? = null) = StrengthLog.next(listOf(last), empty.copy(exercises = listOf(Exercise("Squat", sets.toList()))), "squat", warmUp)
        val first = warmUp(10, 20.0, 1010)
        assertEquals(warmUp(10, 20.0, 10), next())
        assertEquals(warmUp(8, 40.0, 20), next(first))
        assertEquals(warmUp(10, 25.0, 1010), next(warmUp(10, 25.0, 1010)), "another load, another warm-up")
        assertEquals(Entry(8, 60.0, 30), next(first, warmUp(8, 45.0, 1020)), "and the same sets all the same")
        assertEquals(Entry(8, 60.0, 30), next(first, warmUp = false), "one warm-up was enough today")
        assertEquals(Entry(8, 60.0, 40), next(Entry(8, 60.0, 1010)), "none was, and nobody is asked for it again")
        assertEquals(Entry(6, 60.0, 50), next(first, Entry(8, 60.0, 1020), Entry(8, 60.0, 1030)))
        assertEquals(Entry(8, 62.5, 1020), next(first, Entry(8, 62.5, 1020)))
        assertEquals(warmUp(8, 40.0, 20), next(first, Entry(8, 60.0, 1020), warmUp = true))
        assertEquals(warmUp(8, 40.0, 1030), next(first, warmUp(8, 40.0, 1030), warmUp = true), "with none left it is the last one done")
    }

    @Test
    fun `a time when an exercise was only warmed up for isn't its last time`() {
        val did = Exercise("Squat", listOf(Entry(8, 60.0, 30)))
        val only = Exercise("Squat", listOf(warmUp(10, 20.0, 110)))
        assertEquals(did, StrengthLog.previous(listOf(Session("a", 1, listOf(did)), Session("b", 100, listOf(only))), "squat", 1000))
        assertEquals(only, StrengthLog.previous(listOf(Session("b", 100, listOf(only))), "squat", 1000), "unless it never was more")
    }

    @Test
    fun `nobody is told to warm up who never did`() {
        val last = Session("a", 1, listOf(Exercise("Squat", listOf(Entry(8, 60.0, 30)))))
        fun next(vararg sets: Entry, warmUp: Boolean? = null) = StrengthLog.next(listOf(last), empty.copy(exercises = listOf(Exercise("Squat", sets.toList()))), "squat", warmUp)
        assertEquals(Entry(8, 60.0, 30), next(warmUp(10, 20.0, 1010)))
        assertNull(next(warmUp = true), "and the load of the work is not one to warm up with")
        assertEquals(Entry(10, 20.0, 1010), StrengthLog.next(emptyList(), empty.copy(exercises = listOf(Exercise("Squat", listOf(warmUp(10, 20.0, 1010))))), "squat"))
    }

    @Test
    fun `an exercise never done has nothing to start from but its own sets`() {
        val last = Session("a", 1, listOf(Exercise("Row", listOf(Entry(12, null, 10)))))
        assertNull(StrengthLog.next(listOf(last), empty, "Squat"))
        assertEquals(Entry(9, 70.0, 1020), StrengthLog.next(listOf(last), empty.copy(exercises = listOf(Exercise("Squat", listOf(Entry(8, 70.0, 1010), Entry(9, 70.0, 1020))))), "squat"))
        assertEquals(Entry(12, null, 10), StrengthLog.next(listOf(last, Session("c", 5000, listOf(Exercise("Row", listOf(Entry(1, 1.0, 5000)))))), empty, "row"), "not from a later session")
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
