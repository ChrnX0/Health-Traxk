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
    fun `a set taken back on the wrist goes by its time and takes an empty exercise with it`() {
        fun wrist(kg: Double?, at: Long) = Entry(5, kg, at, wrist = true)
        val s = Session("s", 1, listOf(Exercise("Squat", listOf(wrist(50.0, 10), wrist(50.0, 20))), Exercise("Row", listOf(wrist(null, 30)))))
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
        assertEquals(listOf(1100L, 1101L), s.exercises.flatMap { it.sets }.map { it.at })
    }

    /** The wrist goes on saying the second that it wrote down, which another set may have had by the time its own got here. */
    @Test
    fun `what the wrist takes back is never a set of the phone`() {
        val phone = Session("s", 1000, listOf(Exercise("Squat", listOf(Entry(5, 50.0, 1100), Entry(5, 50.0, 1101)))))
        val both = StrengthLog.add(phone, "Squat", Entry(8, 40.0, 1100, wrist = true))
        assertEquals(Entry(8, 40.0, 1102, wrist = true), StrengthLog.ofWristAt(both, 1100))
        assertEquals(phone, StrengthLog.removeAt(both, 1100))
        assertNull(StrengthLog.ofWristAt(phone, 1100))
        assertEquals(phone, StrengthLog.removeAt(phone, 1100), "it was already taken out here")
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
}
