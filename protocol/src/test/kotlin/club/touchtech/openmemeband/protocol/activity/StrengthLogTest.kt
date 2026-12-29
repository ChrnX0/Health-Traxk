package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Exercise
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Recorded
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Said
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
    fun `a set taken back on the wrist goes by its time and takes an empty exercise with it`() {
        fun wrist(kg: Double?, at: Long) = Entry(5, kg, at, wrist = true)
        val s = Session("s", 1, listOf(Exercise("Squat", listOf(wrist(50.0, 10), wrist(50.0, 20))), Exercise("Row", listOf(wrist(null, 30)))))
        fun without(at: Long) = StrengthLog.takeBack(s, Said(1, at), at)
        assertEquals(listOf(10L), without(20).exercises[0].sets.map { it.at })
        assertEquals(listOf("Squat"), without(30).exercises.map { it.name })
        assertEquals(s, without(99))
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
        assertEquals(listOf(1100L, 1101L), s.exercises.flatMap { it.sets }.map { it.at })
    }

    /** The wrist goes on saying the second that it wrote down, which another set may have had by the time its own got here. */
    @Test
    fun `what the wrist takes back is never a set of the phone`() {
        val phone = Session("s", 1000, listOf(Exercise("Squat", listOf(Entry(5, 50.0, 1100), Entry(5, 50.0, 1101)))))
        val said = Said(1000, 1100)
        // Also of one that was kept before what the wrist says was.
        for (set in listOf(Entry(8, 40.0, 1100, wrist = true), Entry(8, 40.0, 1100, wrist = true, said = said))) {
            val both = StrengthLog.add(phone, "Squat", set)
            assertEquals(set.copy(at = 1102), StrengthLog.ofWristAt(both, said, 1100))
            assertEquals(phone, StrengthLog.takeBack(both, said, 1100))
        }
        assertNull(StrengthLog.ofWristAt(phone, said, 1100))
        assertEquals(phone, StrengthLog.takeBack(phone, said, 1100), "it was already taken out here")
    }

    /** One that the wrist began at [start] and noted at [at], both by its own clock. */
    private fun wrist(start: Long, at: Long, by: Long = 0, estimated: Boolean = false) = Entry(8, 40.0, at + by, estimated, wrist = true, said = Said(start, at))

    @Test
    fun `the wrist takes its set back also when what had that second is gone`() {
        val phone = Session("s", 1000, listOf(Exercise("Squat", listOf(Entry(5, 50.0, 1100)))))
        val both = listOf(wrist(1000, 1100), wrist(1000, 1101)).fold(phone) { s, set -> StrengthLog.add(s, "Row", set) }
        assertEquals(listOf(1100L, 1101L, 1102L), both.exercises.flatMap { it.sets }.map { it.at })
        val left = StrengthLog.remove(both, "Squat", Entry(5, 50.0, 1100))
        assertEquals(listOf(Said(1000, 1101)), StrengthLog.takeBack(left, Said(1000, 1100), 1100).exercises.flatMap { it.sets }.map { it.said })
        assertEquals(listOf(Said(1000, 1100)), StrengthLog.takeBack(left, Said(1000, 1101), 1101).exercises.flatMap { it.sets }.map { it.said })
        val gone = StrengthLog.takeBack(left, Said(1000, 1100), 1100)
        assertEquals(gone, StrengthLog.takeBack(gone, Said(1000, 1100), 1100), "it was already taken out, and the next one is another")
    }

    /** The notes of the wrist get here when they can, and may be older than what is written down by then. */
    @Test
    fun `a set stands by its time, whenever it comes`() {
        val s = Session("s", 1000, listOf(Exercise("Squat", listOf(Entry(8, 60.0, 1100), Entry(8, 60.0, 1300))), Exercise("Row", listOf(Entry(8, 40.0, 1500)))))
        assertEquals(listOf(1100L, 1200L, 1300L), StrengthLog.add(s, "squat", Entry(8, 60.0, 1200)).exercises[0].sets.map { it.at })
        assertEquals(listOf("Squat", "Curl", "Row"), StrengthLog.add(s, "Curl", Entry(8, 10.0, 1400)).exercises.map { it.name })
        assertEquals(listOf("Squat", "Row", "Curl"), StrengthLog.add(s, "Curl", Entry(8, 10.0, 1600)).exercises.map { it.name })
    }

    // --- one workout, one session ---

    private val minutes = 60L

    /** One of a single exercise, with a set at each of the times [at]. */
    private fun session(start: Long, vararg at: Long, wrist: Boolean = false, name: String = "Squat") =
        Session(start.toString(), start, if (at.isEmpty()) emptyList() else listOf(Exercise(name, at.map { Entry(8, 60.0, it, wrist = wrist) })))

    @Test
    fun `a session is under way for two hours after its last set`() {
        val old = session(10_000, 10_100)
        val last = session(20_000, 20_060, 20_600)
        assertEquals(last, StrengthLog.underWay(listOf(last, old), 20_600))
        assertEquals(last, StrengthLog.underWay(listOf(old, last), 20_600 + 120 * minutes - 1))
        assertNull(StrengthLog.underWay(listOf(old, last), 20_600 + 120 * minutes))
        assertNull(StrengthLog.underWay(emptyList(), 20_600))
        assertEquals(session(20_000), StrengthLog.underWay(listOf(session(20_000)), 20_600), "one with no set yet, or no longer, goes by when it began")
        assertNull(StrengthLog.underWay(listOf(session(100_000, 100_060)), 20_600), "written down with a clock that was a day ahead")
        assertEquals(last, StrengthLog.underWay(listOf(old, last), 20_500), "the clock of the wrist may be a little ahead")
    }

    @Test
    fun `a set of the wrist goes into the session of its own workout`() {
        val own = session(20_000, 20_000, 20_600, wrist = true)
        val other = session(30_000, 30_000)
        assertEquals(own, StrengthLog.ofWrist(listOf(other, own), 20_000, 29_000), "by the start that the wrist says, whatever else there is")
        val known = other.copy(starts = listOf(20_000))
        assertEquals(known, StrengthLog.ofWrist(listOf(session(26_000, 26_000), known), 20_000, 26_000), "also when it goes by another start")
        assertEquals(session(20_000), StrengthLog.ofWrist(emptyList(), 20_000, 20_000), "the first one begins it")
    }

    @Test
    fun `a workout noted on the phone and on the wrist is one session`() {
        val phone = session(20_000, 20_060, 20_600)
        assertEquals(phone.copy(starts = listOf(21_000)), StrengthLog.ofWrist(listOf(session(10_000, 10_000), phone), 21_000, 21_000))
        assertEquals(phone.copy(starts = listOf(20_300)), StrengthLog.ofWrist(listOf(phone), 20_300, 20_300), "one between the others")
        val late = StrengthLog.ofWrist(listOf(phone), 18_000, 18_000)
        assertEquals(Session("18000", 18_000, phone.exercises, starts = listOf(20_000)), late, "one that began on the wrist, whose notes came later")
        assertEquals(listOf(true, true, false), listOf(18_000L, 20_000L, 19_000L).map(late::isOf))
        val again = StrengthLog.ofWrist(listOf(late.copy(note = "bom")), 18_000, 18_200)
        assertEquals(late.copy(note = "bom"), again, "and all of its sets go there")
    }

    @Test
    fun `another workout is another session`() {
        val phone = session(20_000, 20_060, 20_600)
        val far = 20_600 + 120 * minutes
        assertEquals(session(far), StrengthLog.ofWrist(listOf(phone), far, far), "two hours after the last set")
        assertEquals(phone.copy(starts = listOf(far - 1)), StrengthLog.ofWrist(listOf(phone), far - 1, far - 1))
        assertEquals(session(20_000 - 120 * minutes), StrengthLog.ofWrist(listOf(phone), 20_000 - 120 * minutes, 20_000 - 120 * minutes), "or before its start")
        val wrist = session(20_000, 20_000, wrist = true)
        assertEquals(session(20_300), StrengthLog.ofWrist(listOf(wrist), 20_300, 20_300), "whoever ended one on the wrist began another")
        val both = StrengthLog.add(phone, "Row", Entry(8, 40.0, 20_700, wrist = true))
        assertEquals(session(21_000), StrengthLog.ofWrist(listOf(both), 21_000, 21_000), "also when it had sets of the phone")
        val guessed = session(20_000).copy(exercises = listOf(Exercise("Squat", listOf(Entry(8, 60.0, 20_060, estimated = true)))))
        assertEquals(session(21_000), StrengthLog.ofWrist(listOf(guessed), 21_000, 21_000), "nobody knows when a guessed one was")
        assertEquals(session(21_000), StrengthLog.ofWrist(listOf(phone), 21_000, 21_000, estimated = true), "nor puts one among those that were known")
        val nearer = session(27_000, 27_000)
        assertEquals(Session("25000", 25_000, nearer.exercises, starts = listOf(27_000)), StrengthLog.ofWrist(listOf(phone, nearer), 25_000, 25_000), "of two it is the nearest one")
    }

    @Test
    fun `a page is of the session that it began, or of the one under way`() {
        val wrist = session(20_000, 20_000, 20_600, wrist = true)
        val old = session(10_000, 10_000)
        val all = listOf(old, wrist)
        assertEquals(old, StrengthLog.ofPage(all, 10_000, 21_000))
        assertEquals(wrist, StrengthLog.ofPage(all, 20_900, 21_000), "the wrist has one that this page didn't know of when it was opened")
        assertNull(StrengthLog.ofPage(all, 20_900, 21_000, alone = true), "unless a new one was asked for all the same")
        assertNull(StrengthLog.ofPage(all, 40_000, 40_100), "nothing is under way")
    }

    @Test
    fun `a set of the phone goes into the session of its page`() {
        val wrist = session(20_000, 20_000, 20_600, wrist = true)
        val old = session(10_000, 10_000)
        val all = listOf(old, wrist)
        assertEquals(old, StrengthLog.ofPhone(all, 10_000, 21_000))
        val joined = StrengthLog.ofPhone(all, 20_900, 21_000)
        assertEquals(wrist.copy(starts = listOf(20_900)), joined)
        assertEquals(joined, StrengthLog.ofPhone(listOf(old, joined), 20_900, 99_000), "the page stays with it")
        assertEquals(session(20_900), StrengthLog.ofPhone(all, 20_900, 21_000, alone = true))
        assertEquals(session(40_000), StrengthLog.ofPhone(all, 40_000, 40_000 + 15 * minutes))
        val late = 40_000 + 15 * minutes + 1
        assertEquals(session(late).copy(starts = listOf(40_000)), StrengthLog.ofPhone(all, 40_000, late), "a page left open for long began nothing")
    }

    @Test
    fun `two sessions joined are one`() {
        val phone = Session("1000", 1000, listOf(Exercise("Squat", listOf(warmUp(10, 20.0, 1100), Entry(8, 60.0, 1500))), Exercise("Row", listOf(Entry(8, 40.0, 1600)))), "ombro", listOf(900))
        val wrist = Session("1200", 1200, listOf(Exercise("squat", listOf(Entry(8, 60.0, 1200, wrist = true), Entry(8, 60.0, 1300, wrist = true))), Exercise("Curl", listOf(Entry(9, 10.0, 1550)))), "bom")
        val one = StrengthLog.join(wrist, phone)
        assertEquals(one, StrengthLog.join(phone, wrist), "whichever is said first")
        assertEquals(listOf("1000", "Squat", "Curl", "Row"), listOf(one.id) + one.exercises.map { it.name })
        assertEquals(1000, one.start)
        assertEquals(listOf(1100L, 1200L, 1300L, 1500L), one.exercises[0].sets.map { it.at })
        assertEquals(listOf(false, true, true, false), one.exercises[0].sets.map { it.wrist })
        assertEquals("ombro\nbom", one.note)
        assertEquals(listOf(900L, 1000L, 1200L), listOf(900L, 1000L, 1100L, 1200L).filter(one::isOf))
        assertEquals("bom", StrengthLog.join(phone.copy(note = " "), wrist).note)
        assertEquals("bom", StrengthLog.join(phone.copy(note = "bom"), wrist).note, "said twice is said once")
    }

    @Test
    fun `no set is lost when two are joined`() {
        val one = StrengthLog.join(session(1000, 1100, 1200), session(1100, 1100, 1200, 1300, wrist = true, name = "Row"))
        assertEquals(5, one.setCount)
        assertEquals(5, one.exercises.flatMap { it.sets }.map { it.at }.distinct().size, "each has a second of its own")
    }

    @Test
    fun `the session to join with is the nearest one of the same time of the day`() {
        val here = session(20_000, 20_060, 20_600)
        val before = session(10_000, 10_000, 15_000)
        val after = session(23_000, 23_100)
        val all = listOf(session(1, 1), after, here, before)
        assertEquals(after, StrengthLog.beside(all, here))
        assertEquals(before, StrengthLog.beside(all - after, here))
        assertEquals(here, StrengthLog.beside(all, before))
        assertNull(StrengthLog.beside(listOf(here, session(20_600 + 120 * minutes)), here), "another workout")
        assertEquals(session(20_300, 20_300), StrengthLog.beside(listOf(here, session(20_300, 20_300)), here), "one inside the other")
    }

    @Test
    fun `a session whose clock is put right is still known by its old start`() {
        val moved = StrengthLog.shift(session(5000, 5000, 5100, wrist = true), 4000, -1000, all = true)
        assertEquals("4000", moved.id)
        assertEquals(listOf(4000L, 4100L), moved.exercises.single().sets.map { it.at })
        assertEquals(true, moved.isOf(5000))
    }

    @Test
    fun `the clock of the wrist doesn't move the sets of the phone`() {
        val phone = session(4500, 4600)
        val both = StrengthLog.join(phone, session(5000, 5000, 5100, wrist = true, name = "Row"))
        val moved = StrengthLog.shift(both, 4700, -300, all = true, from = 5000)
        assertEquals(phone.exercises, moved.exercises.filter { it.name == "Squat" })
        assertEquals(listOf(4700L, 4800L), moved.exercises.single { it.name == "Row" }.sets.map { it.at })
        assertEquals(4500, moved.start)
        assertEquals(true, moved.isOf(4700))
        val further = StrengthLog.shift(both, 4000, -1000, all = true, from = 5000)
        assertEquals(4000, further.start, "a session begins with its first set at the latest")
        assertEquals(listOf(true, true), listOf(4500L, 4000L).map(further::isOf))
    }

    /** Two workouts whose sets came before the wrist knew what time it was. */
    @Test
    fun `what puts the clock of one workout right leaves the one that it was joined with alone`() {
        val one = Session("5000", 5000, listOf(Exercise("Squat", listOf(wrist(100, 100, 4900, estimated = true), wrist(100, 160, 4900, estimated = true)))))
        val other = Session("6000", 6000, listOf(Exercise("Row", listOf(wrist(500, 500, 5500, estimated = true), wrist(500, 560, 5500, estimated = true)))))
        val moved = StrengthLog.shift(StrengthLog.join(one, other), 5800, -200, all = false, from = 6000, said = 500)
        assertEquals(one.exercises, moved.exercises.filter { it.name == "Squat" })
        assertEquals(listOf(5800L, 5860L), moved.exercises.single { it.name == "Row" }.sets.map { it.at })
        val ahead = StrengthLog.join(session(4500, 4600), Session("5000", 5000, listOf(Exercise("Row", listOf(wrist(5000, 5000), wrist(5000, 5100))))))
        val both = StrengthLog.join(ahead, Session("5050", 5050, listOf(Exercise("Curl", listOf(wrist(5050, 5050), wrist(5050, 5150))))))
        val right = StrengthLog.shift(both, 4700, -300, all = true, from = 5000, said = 5000)
        assertEquals(listOf(listOf(4600L), listOf(4700L, 4800L), listOf(5050L, 5150L)), listOf("Squat", "Row", "Curl").map { name -> right.exercises.single { it.name == name }.sets.map { it.at } })
    }

    // --- written down once the session was over ---

    private fun later(at: Long, reps: Int = 8, kg: Double? = 60.0) = Entry(reps, kg, at, later = true)

    @Test
    fun `a set written down once its session was over stands after the others, and no rest is told of it`() {
        val yesterday = session(20_000, 20_060, 20_200)
        val more = StrengthLog.addLater(yesterday, "Row", Entry(10, 40.0, 99_000))
        assertEquals(yesterday.exercises + Exercise("Row", listOf(later(20_201, 10, 40.0))), more.exercises)
        assertEquals(mapOf(20_200L to 140), StrengthLog.rests(more), "nobody knows when it was done")
        val squat = StrengthLog.addLater(more, "squat", Entry(8, 60.0, 99_000))
        assertEquals(listOf(20_060L, 20_200L, 20_202L), squat.exercises.first { it.name == "Squat" }.sets.map { it.at })
        assertEquals(listOf(20_000L, 20_202L), listOf(squat.start, squat.end), "the session doesn't last until it was written down")
        assertEquals(listOf(true, false), listOf(squat.closed, yesterday.closed))
        val like = StrengthLog.addLater(yesterday, "Squat", Entry(8, 60.0, 20_060, wrist = true, said = Said(20_000, 20_060)))
        assertEquals(later(20_201), like.exercises.single().sets.last(), "one more like a set of the wrist is none of its own")
    }

    @Test
    fun `a whole session written down afterwards stands in the middle of its workout, in the order in which it was written`() {
        val begun = StrengthLog.addLater(session(20_000), "Squat", Entry(8, 60.0, 99_000), around = 21_800, count = 3)
        val whole = StrengthLog.addLater(StrengthLog.addLater(begun, "Row", Entry(10, 40.0, 99_000), around = 21_800, count = 2), "Squat", Entry(12, 50.0, 99_000), around = 21_800)
        assertEquals(
            listOf(Exercise("Squat", listOf(later(21_800), later(21_801), later(21_802), later(21_805, 12, 50.0))), Exercise("Row", listOf(later(21_803, 10, 40.0), later(21_804, 10, 40.0)))),
            whole.exercises,
        )
        assertEquals(emptyMap(), StrengthLog.rests(whole))
        assertEquals(false, whole.estimated, "which workout it was is known")
        assertEquals(listOf(8, 8, 8, 12), StrengthLog.previous(listOf(whole), "squat", 90_000)?.sets?.map { it.reps })
    }

    @Test
    fun `sets written down in one go are taken back together, and nothing else is`() {
        val before = StrengthLog.addLater(session(20_000, 20_060), "Row", Entry(10, 40.0, 0))
        fun StrengthLog.Session.times() = exercises.flatMap { it.sets }.map { it.at }
        val more = StrengthLog.addLater(before, "Row", Entry(10, 40.0, 0), count = 3)
        assertEquals(5, more.setCount)
        assertEquals(before, StrengthLog.without(more, more.times() - before.times().toSet()))
        assertEquals(session(20_000), StrengthLog.without(before, before.times()), "an exercise left with none goes too")
        assertEquals(before, StrengthLog.without(before, listOf(99_000)), "it is gone already")
    }

    @Test
    fun `nothing is under way after a set written down once it was over`() {
        val closed = StrengthLog.addLater(session(20_000, 20_060), "Squat", Entry(8, 60.0, 20_900))
        assertNull(StrengthLog.underWay(listOf(closed), 20_900))
        val again = StrengthLog.add(closed, "Squat", Entry(8, 60.0, 21_000))
        assertEquals(again, StrengthLog.underWay(listOf(again), 21_000), "until another one is done")
        assertEquals(emptyMap(), StrengthLog.rests(again).filterKeys { it != 21_000L })
    }

    @Test
    fun `sets written down after a session ended by hand leave it ended, and no earlier one comes back`() {
        val before = session(18_000, 18_060)
        val done = StrengthLog.finish(session(20_000, 20_060), 20_100)
        // Written down in the middle of a workout that went on after the person said they were done: its time is past that.
        val more = StrengthLog.addLater(done, "Squat", Entry(8, 60.0, 0), around = 20_900)
        assertEquals(true, more.ended)
        assertNull(StrengthLog.underWay(listOf(before, more), 20_950))
        assertEquals(false, StrengthLog.add(more, "Squat", Entry(8, 60.0, 21_000)).ended, "a set done since goes on with it")
    }

    @Test
    fun `the rest after a set is from when its movement ended, also once the clock of the wrist is put right`() {
        val counted = Session("20000", 20_000, listOf(Exercise("Row", listOf(Entry(9, 40.0, 20_060, stopped = 20_030, estimated = true, wrist = true), Entry(9, 40.0, 20_200, estimated = true, wrist = true)))))
        assertEquals(mapOf(20_200L to 170), StrengthLog.rests(counted))
        val right = StrengthLog.shift(counted, 20_100, 100, all = true)
        assertEquals(listOf(20_130L, null), right.exercises.single().sets.map { it.stopped })
        assertEquals(mapOf(20_300L to 170), StrengthLog.rests(right))
    }

    @Test
    fun `the summary of a session tells what it adds up to and what the same exercises did the last time`() {
        val before = Session("1000", 1000, listOf(Exercise("Squat", listOf(Entry(8, 50.0, 1000))), Exercise("Push-up", listOf(Entry(10, null, 1100)))))
        val now = Session(
            "90000", 90_000,
            listOf(
                Exercise("Squat", listOf(Entry(8, 20.0, 90_000, warmUp = true), Entry(8, 60.0, 90_120))),
                Exercise("Push-up", listOf(Entry(12, null, 90_300))),
                Exercise("Curl", listOf(Entry(10, 10.0, 90_600))),
            ),
        )
        val all = listOf(before, now)
        val summary = StrengthSummary.of(now, all, StrengthRecords.of(all))!!
        assertEquals(3, summary.sets)
        assertEquals(580.0, summary.volumeKg)
        assertEquals(600L, summary.seconds)
        assertEquals(listOf("Squat", "Push-up"), summary.records.map { it.first })
        assertEquals(StrengthSummary.Change(400.0, 480.0), summary.kg, "the curl is new")
        assertEquals(StrengthSummary.Change(10, 12), summary.reps)
        val later = StrengthLog.addLater(now, "Curl", Entry(10, 10.0, 0))
        assertNull(StrengthSummary.of(later, all, StrengthRecords.of(all))!!.seconds, "one has no time of its own")
        assertNull(StrengthSummary.of(Session("5", 5, emptyList()), all, emptyList()))
    }

    @Test
    fun `a set in between that has no time says nothing of the rest around it`() {
        val timed = session(20_000, 20_060, 20_200)
        val one = StrengthLog.join(timed, StrengthLog.addLater(session(20_050), "Row", Entry(10, 40.0, 0), around = 20_100))
        assertEquals(3, one.setCount)
        assertEquals(mapOf(20_200L to 140), StrengthLog.rests(one))
    }

    @Test
    fun `what the wrist noted isn't put among sets written down by hand afterwards`() {
        val byHand = StrengthLog.addLater(session(20_000), "Squat", Entry(8, 60.0, 0), around = 21_800, count = 3)
        assertEquals(session(20_300), StrengthLog.ofWrist(listOf(byHand), 20_300, 20_300), "they may be the same ones")
        val forgotten = StrengthLog.addLater(session(20_000, 20_060), "Squat", Entry(8, 60.0, 0))
        assertEquals(forgotten.copy(starts = listOf(20_300)), StrengthLog.ofWrist(listOf(forgotten), 20_300, 20_300), "one more at the end changes nothing")
        assertEquals(session(20_300).copy(starts = listOf(20_100)), StrengthLog.ofWrist(listOf(session(20_300).copy(starts = listOf(20_100))), 20_100, 20_400), "nor in one with no set yet")
    }

    @Test
    fun `a session is over once the workout in which its last set was done is`() {
        val s = session(20_000, 20_060, 20_600)
        fun over(after: Long, vararg recorded: Recorded, training: Boolean = false) = StrengthLog.isOver(s, s.start, 20_600 + after, recorded.toList(), training)
        assertEquals(false, over(119 * minutes), "with no workout recorded nobody can tell before two hours went by")
        assertEquals(true, over(120 * minutes))
        val workout = Recorded(19_990, 20_650)
        assertEquals(listOf(false, true), listOf(over(170, workout), over(171, workout)), "the last set is noted up to two minutes after the end")
        assertEquals(false, over(300, workout, training = true), "another one was begun since")
        assertEquals(true, over(120 * minutes, workout, training = true), "but not of this session")
        assertEquals(listOf(true, false), listOf(over(300, Recorded(19_990, 20_480)), over(300, Recorded(19_990, 20_479))), "whoever noted sets after the end went on")
        assertEquals(false, over(300, Recorded(18_000, 20_030)), "the way to the gym")
        assertEquals(true, StrengthLog.isOver(StrengthLog.addLater(s, "Squat", Entry(8, 60.0, 0)), s.start, 20_601), "it was said")
        val guessed = s.copy(exercises = listOf(Exercise("Squat", listOf(Entry(8, 60.0, 20_600, estimated = true)))))
        assertEquals(listOf(false, true), listOf(300L, 120 * minutes).map { StrengthLog.isOver(guessed, s.start, 20_600 + it, listOf(workout)) }, "a guess can't be held against a workout")
    }

    @Test
    fun `the first set after a run isn't one of that run, though sets may be noted in any workout`() {
        val s = session(20_600, 20_600)
        fun over(now: Long, run: Recorded) = StrengthLog.isOver(s, s.start, now, listOf(run))
        assertEquals(false, over(20_900, Recorded(19_000, 20_590, sets = false)), "what began as it ended goes on")
        val free = Recorded(20_000, 20_650, sets = false)
        assertEquals(listOf(false, true), listOf(20_650L, 20_651L).map { over(it, free) }, "one recorded as something else ends with that")
    }

    @Test
    fun `with no set yet, a session is over when it stands in a workout that has ended`() {
        fun over(session: Session?, start: Long, now: Long, training: Boolean = false) = StrengthLog.isOver(session, start, now, listOf(Recorded(20_000, 21_000)), training)
        assertEquals(listOf(true, true), listOf(20_000L, 20_500L).map { over(null, it, 21_060) }, "opened to write that one down, or left open in it")
        assertEquals(true, over(null, 20_000, 30_000, training = true), "also while another one goes on")
        assertEquals(false, over(null, 21_010, 21_060), "a new one, begun right after it")
        assertEquals(false, over(null, 21_010, 90_000), "a page that was only left open says nothing of yesterday")
        val noted = session(30_000).copy(note = "Ombro doeu")
        assertEquals(listOf(false, true), listOf(119, 120).map { over(noted, 30_000, 30_000 + it * minutes) }, "one that is kept for its note was then")
        assertEquals(true, over(session(20_000), 20_000, 21_060), "one whose only set was taken out")
    }

    @Test
    fun `whoever says that they go on is believed, until another workout ends, a set is written down later or two hours went by`() {
        val ended = Recorded(20_000, 21_000)
        fun over(session: Session?, said: Long? = 21_010, now: Long = 21_300, recorded: Recorded = ended) = StrengthLog.isOver(session, 20_500, now, listOf(recorded), goesOn = said)
        assertEquals(listOf(true, false), listOf(null, 21_010L).map { over(null, it) }, "with no set yet")
        val next = session(20_500, 21_050)
        assertEquals(listOf(true, false), listOf(null, 21_010L).map { over(next, it) }, "nor is the next set one of the workout that had ended")
        val mistaken = StrengthLog.addLater(session(20_500, 20_600), "Squat", Entry(8, 60.0, 0))
        assertEquals(listOf(true, false), listOf(null, 21_010L).map { over(mistaken, it) }, "one written down before that was a mistake")
        assertEquals(true, over(StrengthLog.addLater(next, "Squat", Entry(8, 60.0, 0))), "one since is what holds")
        assertEquals(true, over(next, recorded = Recorded(21_030, 21_100)))
        assertEquals(true, over(next, now = 21_050 + 120 * minutes))
    }

    @Test
    fun `only whoever may be training still can say so`() {
        val ended = Recorded(20_000, 21_000)
        fun may(session: Session?, start: Long, now: Long = 21_300) = StrengthLog.mayGoOn(session, start, now, listOf(ended))
        val noted = session(20_000, 20_060, 20_600)
        assertEquals(true, may(noted, 20_000), "sets were noted as they were done, in a session that began with the workout, as that of the wrist does")
        assertEquals(listOf(true, false), listOf(119, 120).map { may(noted, 20_000, 20_600 + it * minutes) }, "after two hours nobody is any more")
        assertEquals(listOf(true, false), listOf(119, 120).map { may(null, 20_500, 20_500 + it * minutes) }, "a page left open in it")
        assertEquals(false, may(null, 20_000), "whoever comes from the workout knows that it is over")
        assertEquals(false, may(StrengthLog.addLater(session(20_000), "Squat", Entry(8, 60.0, 0), around = 21_000), 20_000), "also once its sets are written down")
    }

    @Test
    fun `what is written down once a session was over begins with it, however long ago that was`() {
        assertEquals(session(20_000), StrengthLog.ofPhone(emptyList(), 20_000, 99_000, alone = true, over = true))
        assertEquals(session(99_000).copy(starts = listOf(20_000)), StrengthLog.ofPhone(emptyList(), 20_000, 99_000, alone = true), "one that goes on begins now")
        val going = session(20_000, 20_060, 20_600)
        assertEquals(going.copy(starts = listOf(20_100)), StrengthLog.ofPhone(listOf(going), 20_100, 21_000, over = true), "the page goes on being about it, though nothing is under way any more")
    }

    @Test
    fun `a workout with no set written down is told from the others`() {
        val first = Recorded(20_000, 22_000)
        val second = Recorded(23_000, 25_000)
        fun without(vararg sessions: Session) = StrengthLog.unwritten(sessions.toList(), listOf(first, second))
        assertEquals(listOf(first, second), without())
        assertEquals(listOf(second), without(session(20_010, 20_060, 21_900)))
        assertEquals(listOf(first), without(session(23_010, 23_060)), "one in the other workout is of that one, however near")
        assertEquals(emptyList(), without(session(20_010, 20_060, 24_000)), "one session may go over both")
        assertEquals(listOf(listOf(second), emptyList()), listOf(22_120L, 22_121L).map { without(session(it, it)) }, "after two minutes it may be of either")
        assertEquals(listOf(first), without(session(29_200, 29_200)), "it is less than two hours from the end of one of them only")
        assertEquals(listOf(first, second), without(session(32_200, 32_200)), "and from none")
        assertEquals(listOf(second), without(StrengthLog.addLater(session(20_000), "Squat", Entry(8, 60.0, 0), around = 21_000)))
        assertEquals(listOf(first, second), without(session(20_010).copy(note = "Ombro doeu")), "a note is no set")
        val guessed = Session("g", 21_000, listOf(Exercise("Squat", listOf(Entry(8, 60.0, 21_000, estimated = true)))))
        assertEquals(emptyList(), without(guessed), "with a guess for its time it may be of either")
    }

    @Test
    fun `nobody is asked for the sets of a run, and those noted in one are of it`() {
        val run = Recorded(20_000, 22_000, sets = false)
        val lifted = Recorded(23_000, 25_000)
        assertEquals(listOf(lifted), StrengthLog.unwritten(emptyList(), listOf(run, lifted)))
        assertEquals(listOf(lifted), StrengthLog.unwritten(listOf(session(20_010, 20_060)), listOf(run, lifted)), "then they aren't of the other")
        assertEquals(emptyList(), StrengthLog.unwritten(listOf(session(22_010, 22_010)), listOf(run, lifted)), "just after it they may be")
    }

    /** The last set of a workout is noted until two minutes after its end, and those of later stand after it, a second each. */
    @Test
    fun `a set written down later is of the workout of the one that it stands after`() {
        val timed = session(20_010, 20_060, 22_119)
        val more = StrengthLog.addLater(timed, "Row", Entry(10, 40.0, 0), count = 3)
        assertEquals(more, StrengthLog.doneFrom(more, 19_880, 22_120))
        val twice = StrengthLog.addLater(session(20_010, 20_060, 25_000), "Row", Entry(10, 40.0, 0), count = 2)
        assertEquals(listOf(listOf(20_060L)), StrengthLog.doneFrom(twice, 19_880, 22_120).exercises.map { e -> e.sets.map { it.at } }, "they are of the next workout")
        assertEquals(listOf(listOf(25_000L), listOf(25_001L, 25_002L)), StrengthLog.doneFrom(twice, 24_000, 26_000).exercises.map { e -> e.sets.map { it.at } })
        val untimed = StrengthLog.addLater(session(20_010), "Row", Entry(10, 40.0, 0), around = 21_000, count = 2)
        assertEquals(listOf(untimed, untimed.copy(exercises = emptyList())), listOf(20_000L to 22_000L, 23_000L to 24_000L).map { (from, to) -> StrengthLog.doneFrom(untimed, from, to) }, "with none before it goes by where it was put")
    }

    @Test
    fun `a session that has only a note is the one that the sets of its workout go into`() {
        val workout = Recorded(20_000, 22_000)
        val noted = session(20_120).copy(note = "Ombro doeu")
        assertEquals(noted, StrengthLog.emptyIn(listOf(session(20_010, 20_060), noted), workout))
        assertNull(StrengthLog.emptyIn(listOf(session(20_010, 20_060), session(19_999).copy(note = "Antes"), session(22_001).copy(note = "Depois")), workout))
    }

    @Test
    fun `a set written down later goes along when the clock of the wrist is put right`() {
        val wrist = session(5000, 5000, 5100, wrist = true)
        val more = StrengthLog.addLater(wrist, "Row", Entry(8, 40.0, 0))
        val moved = StrengthLog.shift(more, 4000, -1000, all = true)
        assertEquals(listOf(4000L, 4100L, 4101L), moved.exercises.flatMap { it.sets }.map { it.at })
        assertEquals(listOf(true, true, false), moved.exercises.flatMap { it.sets }.map { it.estimated }, "it has no time to be guessed")
        assertEquals(true, moved.closed)
        val phone = StrengthLog.addLater(session(4500, 4600), "Curl", Entry(8, 10.0, 0))
        val both = StrengthLog.shift(StrengthLog.join(phone, session(5000, 5000, 5100, wrist = true, name = "Row")), 4700, -300, all = true, from = 5000)
        assertEquals(phone.exercises, both.exercises.filter { it.name != "Row" }, "but not from beside a set of the phone")
    }

    @Test
    fun `as many sets alike as came in a row the last time are offered at once`() {
        val last = Session("a", 100, listOf(Exercise("Squat", listOf(warmUp(15, 30.0, 110), warmUp(15, 30.0, 120), Entry(8, 60.0, 130), Entry(8, 60.0, 140), Entry(6, 60.0, 150)))))
        fun alike(vararg sets: Entry, warmUp: Boolean? = null) = StrengthLog.alike(listOf(last), empty.copy(exercises = listOf(Exercise("Squat", sets.toList()))), " squat", warmUp)
        val warm = arrayOf(warmUp(15, 30.0, 1001), warmUp(15, 30.0, 1002))
        assertEquals(2, alike(), "the warm-ups")
        assertEquals(2, alike(warmUp = false), "or none")
        assertEquals(1, alike(warm[0]))
        assertEquals(2, alike(*warm))
        assertEquals(1, alike(*warm, Entry(8, 60.0, 1003)))
        assertEquals(1, alike(*warm, Entry(8, 60.0, 1003), Entry(8, 60.0, 1004)), "the last one was another")
        assertEquals(1, alike(*warm, Entry(8, 62.5, 1003)), "with another load nothing says how many")
        assertEquals(1, alike(*warm, Entry(8, 60.0, 1003), Entry(8, 60.0, 1004), Entry(8, 60.0, 1005)), "nor when all are done")
        assertEquals(1, StrengthLog.alike(emptyList(), empty, "Row"))
    }

    @Test
    fun `whoever says that they are done ends the session at once`() {
        val s = session(20_000, 20_060, 20_600)
        val done = StrengthLog.finish(s, 20_700)
        fun over(session: Session, training: Boolean = false) = StrengthLog.isOver(session, 20_000, 20_701, training = training)
        assertEquals(listOf(false, true), listOf(over(s), over(done)))
        assertEquals(true, over(done, training = true), "a workout that goes on is another one by then")
        assertEquals(listOf(s, null), listOf(s, done).map { StrengthLog.underWay(listOf(it), 20_701) })
        assertEquals(true, StrengthLog.mayGoOn(done, 20_000, 20_701, emptyList()), "it may have been a mistake")
        assertEquals(s, StrengthLog.resume(done))
        val again = StrengthLog.finish(StrengthLog.resume(done), 20_900)
        assertEquals(true, StrengthLog.isOver(again, 20_000, 20_901, goesOn = 20_800), "whoever went on after all is done once they say so again")
    }

    @Test
    fun `a set done after that goes on with the session`() {
        val done = StrengthLog.finish(session(20_000, 20_060, 20_600), 20_700)
        val more = StrengthLog.add(done, "Squat", Entry(8, 60.0, 20_900))
        assertEquals(more, StrengthLog.underWay(listOf(more), 20_901))
        assertEquals(false, StrengthLog.isOver(more, 20_000, 20_901))
        val late = StrengthLog.add(done, "Squat", Entry(8, 60.0, 20_650, wrist = true))
        assertEquals(true, StrengthLog.isOver(late, 20_000, 20_901), "one that was done before it only came late")
        assertEquals(true, StrengthLog.isOver(StrengthLog.addLater(done, "Squat", Entry(8, 60.0, 0)), 20_000, 20_901), "and one written down later has no time")
    }

    @Test
    fun `whoever ends a session isn't put back into the one before it`() {
        val before = session(20_000, 20_060)
        val last = session(20_300, 20_360, name = "Row")
        assertEquals(last, StrengthLog.underWay(listOf(before, last), 20_400))
        val done = StrengthLog.finish(last, 20_400)
        assertNull(StrengthLog.underWay(listOf(before, done), 20_401))
        assertNull(StrengthLog.ofPage(listOf(before, done), 20_401, 20_401), "what is noted next begins one of its own")
        val more = StrengthLog.add(before, "Squat", Entry(8, 60.0, 20_500))
        assertEquals(more, StrengthLog.underWay(listOf(more, done), 20_501), "unless somebody goes on with that one")
    }

    @Test
    fun `a session ends though its last set stands a second ahead`() {
        val s = StrengthLog.add(session(20_000, 20_060), "Squat", Entry(6, 60.0, 20_060))
        assertEquals(true, StrengthLog.isOver(StrengthLog.finish(s, 20_060), 20_000, 20_061), "two that were noted in the same second")
    }

    @Test
    fun `a page goes on being of the session that was ended on it`() {
        val going = session(20_000, 20_060, 20_600)
        val done = StrengthLog.finish(going, 20_700, start = 20_650)
        assertEquals(done, StrengthLog.ofPage(listOf(done), 20_650, 20_701), "it was found there as the one under way, and that it isn't any more")
        assertEquals(listOf(20_650L), StrengthLog.finish(StrengthLog.resume(done), 20_800, start = 20_650).starts)
        assertEquals(emptyList(), StrengthLog.finish(going, 20_700).starts)
    }

    @Test
    fun `a page stays with the session under way that was ended elsewhere since`() {
        val done = StrengthLog.finish(session(20_000, 20_060, 20_600, wrist = true), 20_700)
        assertEquals(done, StrengthLog.ofPage(listOf(done), 19_900, 20_701), "the wrist had begun it with the page open")
        assertEquals(done, StrengthLog.ofPage(listOf(done), 20_650, 99_000), "however long ago that was")
        assertNull(StrengthLog.ofPage(listOf(done), 20_700, 20_701), "it was over when this one was opened")
        assertNull(StrengthLog.ofPage(listOf(done), 19_900, 20_701, alone = true), "a page of its own was never of that one")
        val next = session(20_800, 20_860, name = "Row")
        assertEquals(next, StrengthLog.ofPage(listOf(done, next), 20_650, 20_900), "another one goes on by now")
        val last = StrengthLog.finish(next, 20_900)
        assertEquals(last, StrengthLog.ofPage(listOf(last, done), 20_650, 20_901), "and it was of the last one")
        assertEquals(listOf(20_650L), StrengthLog.ofPhone(listOf(done), 20_650, 20_800, over = true).starts, "what was forgotten goes there")
    }

    @Test
    fun `a workout begun on the wrist after a session was ended is another session`() {
        val done = StrengthLog.finish(session(20_000, 20_060, 20_600), 20_700)
        assertEquals(Session("20800", 20_800, emptyList()), StrengthLog.ofWrist(listOf(done), 20_800, 20_900))
        assertEquals(listOf(20_010L), StrengthLog.ofWrist(listOf(done), 20_010, 20_900).starts, "one that went on by then is of it, and so are its sets")
    }

    @Test
    fun `two sessions joined are over only when both are`() {
        val first = StrengthLog.finish(session(20_000, 20_060), 20_100)
        val second = session(20_300, 20_360, name = "Row")
        fun over(one: Session, other: Session) = StrengthLog.isOver(StrengthLog.join(one, other), 20_000, 20_500)
        assertEquals(true, over(first, StrengthLog.finish(second, 20_400)))
        assertEquals(false, over(first, second), "the last one goes on")
        assertEquals(true, over(session(20_000, 20_060), StrengthLog.finish(second, 20_400)), "nothing came after it")
    }

    @Test
    fun `a session that was ended stays so when the clock of the wrist is put right`() {
        val wrist = StrengthLog.finish(session(5000, 5000, 5100, wrist = true), 5150)
        assertEquals(true, StrengthLog.isOver(StrengthLog.shift(wrist, 5300, 300, all = true), 5300, 5500))
        val more = StrengthLog.add(wrist, "Squat", Entry(8, 60.0, 5200, wrist = true))
        assertEquals(false, StrengthLog.isOver(StrengthLog.shift(more, 5300, 300, all = true), 5300, 5600), "nor does it end one that went on")
    }
}
