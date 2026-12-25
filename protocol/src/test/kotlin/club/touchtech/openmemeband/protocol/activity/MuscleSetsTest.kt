package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.ExerciseMuscles.Trained
import club.touchtech.openmemeband.protocol.activity.MuscleSets.Part
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Exercise
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Session
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MuscleSetsTest {
    private val zone = ZoneId.of("America/Sao_Paulo")

    /** A Monday. */
    private val monday = LocalDate.of(2026, 12, 7)

    /** A session on [day] at [hour], with so many sets of each exercise. */
    private fun session(day: LocalDate, vararg exercises: Pair<String, Int>, hour: Int = 18): Session {
        val start = day.atTime(hour, 0).atZone(zone).toEpochSecond()
        return Session(start.toString(), start, exercises.mapIndexed { i, (name, sets) -> Exercise(name, List(sets) { Entry(10, 40.0, start + 600L * i + 90L * it) }) })
    }

    private fun weeks(vararg sessions: Session, today: LocalDate = monday.plusDays(6), firstDay: DayOfWeek = DayOfWeek.MONDAY, trains: (String) -> Trained? = ExerciseMuscles::of) =
        MuscleSets.weeks(sessions.toList(), today, firstDay, zone, trains)

    private fun week(vararg sessions: Session, trains: (String) -> Trained? = ExerciseMuscles::of) = weeks(*sessions, trains = trains).last()

    /** The sets of each muscle that had any. */
    private fun MuscleSets.Week.told() = got.associate { it.muscle to it.halves / 2.0 }

    @Test
    fun `a set counts whole for the muscles that do the work and half for those that help`() {
        val week = week(session(monday, "Supino reto" to 4, "Tríceps corda" to 3))
        assertEquals(7, week.sets)
        assertEquals(mapOf(Muscle.CHEST to 4.0, Muscle.SHOULDERS to 2.0, Muscle.TRICEPS to 5.0), week.told())
        val triceps = assertNotNull(week.of(Muscle.TRICEPS))
        assertEquals(listOf(Part("Tríceps corda", 3)), triceps.main)
        assertEquals(listOf(Part("Supino reto", 4)), triceps.help)
        assertNull(week.of(Muscle.BACK))
    }

    @Test
    fun `a muscle was trained on the days with sets of its own, not on those when it only helped`() {
        val week = week(session(monday, "Supino" to 3), session(monday.plusDays(2), "Supino" to 3, "Desenvolvimento" to 3), session(monday.plusDays(4), "Tríceps testa" to 2))
        assertEquals(2, week.of(Muscle.CHEST)?.days)
        assertEquals(1, week.of(Muscle.SHOULDERS)?.days)
        assertEquals(1, week.of(Muscle.TRICEPS)?.days)
        assertEquals(0, week(session(monday, "Supino" to 3)).of(Muscle.TRICEPS)?.days)
    }

    @Test
    fun `two sessions of one day are one day, and one past midnight is of the day it began`() {
        assertEquals(1, week(session(monday, "Supino" to 3, hour = 7), session(monday, "Crucifixo" to 3)).of(Muscle.CHEST)?.days)
        val late = monday.plusDays(6)
        val past = session(late, "Supino" to 3, hour = 23).let { s -> s.copy(exercises = s.exercises.map { e -> e.copy(sets = e.sets.map { it.copy(at = it.at + 3_600) }) }) }
        assertEquals(listOf(3), weeks(past, today = late).map { it.sets })
    }

    @Test
    fun `a week asks about ten muscles and tells the others only when something trained them`() {
        val week = week(session(monday, "Agachamento" to 4, "Rosca punho" to 2))
        assertEquals(setOf(Muscle.QUADS, Muscle.GLUTES, Muscle.ADDUCTORS, Muscle.FOREARMS), week.told().keys)
        assertEquals(listOf(Muscle.CHEST, Muscle.BACK, Muscle.SHOULDERS, Muscle.BICEPS, Muscle.TRICEPS, Muscle.ABS, Muscle.HAMSTRINGS, Muscle.CALVES), week.none)
        assertEquals(10, Muscle.entries.count { it.asked })
        assertEquals(week.got.map { it.muscle }.sorted(), week.got.map { it.muscle }, "always in the same order")
    }

    @Test
    fun `an exercise of no known muscle is told apart, until someone says what it trains`() {
        val done = session(monday, "Supino" to 3, "Coisa nova" to 4)
        val week = week(done)
        assertEquals(7, week.sets, "its sets were done all the same")
        assertEquals(listOf(Part("Coisa nova", 4)), week.unknown)
        assertEquals(setOf(Muscle.CHEST, Muscle.SHOULDERS, Muscle.TRICEPS), week.told().keys)

        val told = week(done) { if (it == "Coisa nova") Trained(setOf(Muscle.CALVES)) else ExerciseMuscles.of(it) }
        assertEquals(emptyList(), told.unknown)
        assertEquals(4.0, told.told()[Muscle.CALVES])

        val nothing = week(done) { if (it == "Coisa nova") Trained(emptySet()) else ExerciseMuscles.of(it) }
        assertEquals(emptyList(), nothing.unknown, "that it trains none of them is an answer too")
        assertEquals(week.told(), nothing.told())
    }

    @Test
    fun `weeks go from the one of the first session to this one, the empty ones too`() {
        val weeks = weeks(session(monday.minusWeeks(3).plusDays(1), "Supino" to 2), session(monday.plusDays(1), "Supino" to 5))
        assertEquals(listOf(2, 0, 0, 5), weeks.map { it.sets })
        assertEquals(listOf(1, 0, 0, 1), weeks.map { it.sessions })
        assertEquals(TrendWindow(monday, monday.plusDays(6)), weeks.last().window)
        assertEquals(10, weeks[1].none.size)
        assertEquals(listOf(0), weeks().map { it.sets }, "with nothing written down there is still this week")
    }

    @Test
    fun `a session kept for its note alone is none of training`() {
        val noted = session(monday).copy(note = "Ombro doendo")
        val week = week(noted, session(monday.plusDays(1), "Supino" to 3))
        assertEquals(1, week.sessions)
        assertEquals(3, week.sets)
        assertEquals(listOf(0), weeks(noted).map { it.sessions })
    }

    @Test
    fun `a week begins on the day that the person's does`() {
        val sunday = session(monday.minusDays(1), "Supino" to 3)
        assertEquals(listOf(3, 0), weeks(sunday).map { it.sets })
        assertEquals(listOf(3), weeks(sunday, today = monday.plusDays(5), firstDay = DayOfWeek.SUNDAY).map { it.sets })
    }

    @Test
    fun `an exercise is one whatever the case it was written in, and has the name it was given last`() {
        val week = week(session(monday, "supino reto" to 2), session(monday.plusDays(3), "Supino Reto " to 3))
        assertEquals(listOf(Part("Supino Reto", 5)), week.of(Muscle.CHEST)?.main)
    }

    @Test
    fun `the exercises of a muscle come from the one with the most sets to the one with the fewest`() {
        val chest = week(session(monday, "Crucifixo" to 2, "Supino" to 5, "Flexão" to 2)).of(Muscle.CHEST)
        assertEquals(listOf(Part("Supino", 5), Part("Crucifixo", 2), Part("Flexão", 2)), chest?.main)
    }

    @Test
    fun `a warm-up is no set of a muscle, and a session of warm-ups alone is none of training`() {
        fun warmedUp(s: Session, sets: Int) = s.copy(exercises = s.exercises.map { e -> e.copy(sets = e.sets.mapIndexed { i, set -> set.copy(warmUp = i < sets) }) })
        val week = week(warmedUp(session(monday, "Supino" to 5, "Coisa nova" to 3), 2), warmedUp(session(monday.plusDays(2), "Supino" to 2), 2))
        assertEquals(4, week.sets)
        assertEquals(1, week.sessions)
        val chest = assertNotNull(week.of(Muscle.CHEST))
        assertEquals(listOf(Part("Supino", 3)), chest.main)
        assertEquals(1, chest.days)
        assertEquals(listOf(Part("Coisa nova", 1)), week.unknown)
    }

    @Test
    fun `any log adds up to what counting it set by set gives`() {
        val names = listOf("Supino", "Remada", "Agachamento", "Stiff", "Rosca", "Prancha", "Paralelas", "Coisa nova", "Barra fixa", "Desenvolvimento")
        repeat(200) { seed ->
            val random = Random(seed)
            val sessions = List(random.nextInt(1, 20)) { session(monday.plusDays(random.nextLong(-40, 7)), *Array(random.nextInt(1, 5)) { names.random(random) to random.nextInt(1, 6) }, hour = random.nextInt(24)) }
            val weeks = weeks(*sessions.toTypedArray())
            assertEquals(sessions.sumOf { it.setCount }, weeks.sumOf { it.sets }, "seed $seed")
            val each = sessions.flatMap { s -> s.exercises.flatMap { e -> List(e.sets.size) { e.name } } }
            for (muscle in Muscle.entries) {
                val main = each.count { muscle in ExerciseMuscles.of(it)?.main.orEmpty() }
                val help = each.count { muscle in ExerciseMuscles.of(it)?.help.orEmpty() }
                assertEquals(main + help / 2.0, weeks.sumOf { it.of(muscle)?.halves ?: 0 } / 2.0, "seed $seed, $muscle")
            }
            assertEquals(each.count { ExerciseMuscles.of(it) == null }, weeks.sumOf { w -> w.unknown.sumOf { it.sets } }, "seed $seed")
        }
    }
}
