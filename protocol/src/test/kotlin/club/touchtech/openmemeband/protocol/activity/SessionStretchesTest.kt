package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.SessionStretches.Minute
import club.touchtech.openmemeband.protocol.activity.SessionStretches.Session
import club.touchtech.openmemeband.protocol.activity.SessionStretches.Stretch
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SessionStretchesTest {
    private val hour = 1_799_996_400L

    private fun minutes(from: Long, count: Int, steps: Int? = 10, metres: Double? = 8.0, kcal: Double? = 2.0) =
        List(count) { Minute(from + it * 60L, steps, metres, kcal) }

    /** What is there of [from]..[to], in seconds after the hour. */
    private fun List<Stretch>.within(from: Long, to: Long) = filter { it.start - hour >= from && it.end - hour <= to }

    private fun List<Stretch>.edges() = map { (it.start - hour).toInt() } + (last().end - hour).toInt()

    @Test
    fun aDayWithoutSessionsGoesInQuartersOfAnHour() {
        val made = SessionStretches.split(minutes(hour, 20), emptyList())
        assertEquals(listOf(Stretch(hour, hour + 900, 150, 120.0, 30.0, false), Stretch(hour + 900, hour + 1_800, 50, 40.0, 10.0, false)), made)
    }

    @Test
    fun aSessionAddsUpToWhatItSaysAndNothingElseReachesIntoIt() {
        val made = SessionStretches.split(minutes(hour, 45), listOf(Session(hour + 330, hour + 1_950, steps = 268, metres = 400.0, kcal = 70.0)))
        assertEquals(listOf(0, 330, 900, 1_800, 1_950, 2_700), made.edges())
        // 26 whole minutes count 260, and the two it shares may give up to ten more each.
        assertEquals(listOf(56, 94, 150, 24, 126), made.map { it.steps })
        val session = made.within(330, 1_950)
        assertEquals(400.0, session.sumOf { it.metres }, 1e-9)
        assertEquals(70.0, session.sumOf { it.kcal }, 1e-9)
        assertEquals(listOf(44.0, 100.0), (made - session.toSet()).map { it.metres })
        assertEquals(listOf(11.0, 25.0), (made - session.toSet()).map { it.kcal })
        assertEquals(listOf(false, true, true, true, false), made.map { it.kcalTold })
    }

    @Test
    fun whatASessionDoesntSayItsMinutesTell() {
        val session = SessionStretches.split(minutes(hour, 45), listOf(Session(hour + 330, hour + 1_950))).within(330, 1_950)
        assertEquals(270, session.sumOf { it.steps })
        assertEquals(216.0, session.sumOf { it.metres }, 1e-9)
        assertEquals(54.0, session.sumOf { it.kcal }, 1e-9)
        assertTrue(session.none { it.kcalTold })
    }

    @Test
    fun whatItSaysIsSharedOutAsItsMinutesWere() {
        // Four times as far in its second quarter of an hour as in the first.
        val run = minutes(hour, 15, metres = 50.0) + minutes(hour + 900, 15, metres = 200.0)
        assertEquals(listOf(800.0, 3_200.0), SessionStretches.split(run, listOf(Session(hour, hour + 1_800, metres = 4_000.0))).map { it.metres })
        // A ride's minutes count no distance: then by the time alone.
        val ride = minutes(hour, 30, metres = 0.0)
        assertEquals(listOf(4_000.0, 4_000.0), SessionStretches.split(ride, listOf(Session(hour, hour + 1_800, metres = 8_000.0))).map { it.metres })
    }

    @Test
    fun stepsAreNeitherLostNorMadeUp() {
        // More than its minutes can hold, and fewer than they have for sure: walking about in a pause counts for the day.
        for (own in listOf(0, 259, 261, 279, 281, 5_000)) {
            val made = SessionStretches.split(minutes(hour, 45), listOf(Session(hour + 330, hour + 1_950, steps = own)))
            assertEquals(450, made.sumOf { it.steps }, "own $own")
            assertEquals(own.coerceIn(260, 280), made.within(330, 1_950).sumOf { it.steps }, "own $own")
        }
    }

    @Test
    fun whatItKnowsOfItsMissingMinutesGoesToTheirTime() {
        // Nothing of 10 to 20 minutes after the hour.
        val known = minutes(hour, 10) + minutes(hour + 1_200, 20)
        val made = SessionStretches.split(known, listOf(Session(hour + 330, hour + 1_950, steps = 900, metres = 736.0)))
        assertEquals(900, made.within(330, 1_950).sumOf { it.steps })
        assertEquals(736.0, made.within(330, 1_950).sumOf { it.metres }, 1e-9)
        // Its other minutes count 170 steps and 136 metres: five of the missing ones are in each quarter of an hour, and have half of the rest.
        assertEquals(listOf(55, 410, 465, 25, 75), made.map { it.steps })
        assertEquals(listOf(44.0, 336.0, 380.0, 20.0, 60.0), made.map { it.metres })
        val nothing = SessionStretches.split(emptyList(), listOf(Session(hour, hour + 1_800, steps = 900, metres = 700.0)))
        assertEquals(listOf(Stretch(hour, hour + 900, 450, 350.0, 0.0, false), Stretch(hour + 900, hour + 1_800, 450, 350.0, 0.0, false)), nothing)
    }

    @Test
    fun aSessionInsideOneMinuteAndTwoThatShareAMinute() {
        val walk = minutes(hour, 15, steps = 60)
        val short = SessionStretches.split(walk, listOf(Session(hour + 130, hour + 150)))
        assertEquals(listOf(0, 130, 150, 900), short.edges())
        assertEquals(listOf(130, 20, 750), short.map { it.steps })
        val two = SessionStretches.split(walk, listOf(Session(hour + 60, hour + 140), Session(hour + 160, hour + 240)))
        assertEquals(listOf(60, 80, 20, 80, 660), two.map { it.steps })
        val touching = SessionStretches.split(walk, listOf(Session(hour + 60, hour + 140, steps = 60), Session(hour + 140, hour + 240, steps = 60)))
        assertEquals(listOf(0, 60, 140, 240, 900), touching.edges())
        assertEquals(900, touching.sumOf { it.steps })
    }

    @Test
    fun sessionsOverEachOtherAreTakenOnce() {
        val made = SessionStretches.split(
            minutes(hour, 60),
            listOf(Session(hour + 1_200, hour + 2_400, metres = 900.0), Session(hour + 600, hour + 1_800, metres = 700.0), Session(hour + 900, hour + 1_000, metres = 50.0), Session(hour, hour)),
        )
        assertEquals(listOf(0, 600, 900, 1_800, 2_400, 2_700, 3_600), made.edges())
        assertEquals(700.0, made.within(600, 1_800).sumOf { it.metres }, 1e-9)
        assertEquals(80.0, made.within(1_800, 2_400).sumOf { it.metres }, 1e-9, "its own would count what they share twice")
    }

    @Test
    fun caloriesOfTheRestOfTheDayMakeRoomForWhatTheSessionSays() {
        val day = minutes(hour, 60, kcal = 5.0)
        fun share(shown: Double, own: Double?) = SessionStretches.kcalShare(shown, SessionStretches.split(day, listOf(Session(hour + 600, hour + 1_800, kcal = own))))
        // 300 by the minutes, 240 here: 80 of them the session's, 160 for the 200 the other minutes say.
        assertEquals(0.8, share(240.0, 80.0), 1e-9)
        assertEquals(0.8, share(240.0, null), 1e-9)
        assertEquals(1.0, share(900.0, 80.0), "never more than was counted")
        assertEquals(60.0 / 280, share(60.0, 80.0), 1e-9, "a day not added up yet")
        assertEquals(1.0, SessionStretches.kcalShare(60.0, emptyList()), "nothing counted")
    }

    @Test
    fun whateverTheDayNothingOverlapsAndEveryStepIsThere() {
        var complete = 0
        repeat(3_000) { seed ->
            val random = Random(seed)
            val gaps = seed % 2 == 0
            val minutes = (0 until 120).filter { !gaps || random.nextInt(10) > 0 }.map {
                Minute(hour + it * 60L, random.nextInt(0, 180).takeIf { !gaps || random.nextInt(12) > 0 }, random.nextDouble(0.0, 90.0), random.nextDouble(0.0, 12.0))
            }
            val sessions = List(random.nextInt(0, 5)) {
                val start = hour + random.nextLong(-600, 7_000)
                Session(
                    start, start + random.nextLong(0, 3_000), random.nextInt(0, 4_000).takeIf { random.nextBoolean() },
                    random.nextDouble(1.0, 9_000.0).takeIf { random.nextBoolean() }, random.nextDouble(1.0, 900.0).takeIf { random.nextBoolean() },
                )
            }
            val made = SessionStretches.split(minutes, sessions)
            assertTrue(made.all { it.start < it.end && it.steps >= 0 && it.metres >= 0 && it.kcal >= 0 }, "seed $seed: $made")
            assertTrue(made.zipWithNext().all { (a, b) -> a.end <= b.start }, "seed $seed: one over another in $made")
            assertTrue(made.all { it.start / 900 == (it.end - 1) / 900 }, "seed $seed: out of its quarter in $made")
            val counted = minutes.groupBy { it.time / 900 }.mapValues { (_, there) -> there.sumOf { it.steps ?: 0 } }
            val told = made.groupBy { it.start / 900 }.mapValues { (_, there) -> there.sumOf { it.steps } }
            assertTrue(counted.all { (quarter, steps) -> (told[quarter] ?: 0) >= steps }, "seed $seed: steps lost")
            if (!gaps && sessions.all { it.start >= hour && it.end <= hour + 7_200 }) {
                complete++
                assertEquals(counted, told, "seed $seed: steps made up")
            }
            val real = sessions.filter { it.end > it.start }
            // Of one that no other shares time with.
            for (s in real) if (real.none { it !== s && it.start < s.end && it.end > s.start }) {
                assertTrue(made.none { it.start < s.start && it.end > s.start || it.start < s.end && it.end > s.end }, "seed $seed: not cut at $s in $made")
                val own = made.filter { it.start >= s.start && it.end <= s.end }
                s.metres?.let { assertEquals(it, own.sumOf { p -> p.metres }, 1e-6, "seed $seed: metres of $s") }
                s.kcal?.let { assertEquals(it, own.sumOf { p -> p.kcal }, 1e-6, "seed $seed: calories of $s") }
            }
            val alone = minutes.filter { m -> real.none { it.start < m.time + 60 && it.end > m.time } }
            val between = made.filter { p -> real.none { it.start < p.end && it.end > p.start } }
            assertTrue(between.sumOf { it.kcal } >= alone.sumOf { it.kcal!! } - 1e-6, "seed $seed: calories lost")
        }
        assertTrue(complete > 500, "only $complete days with every minute")
    }
}
