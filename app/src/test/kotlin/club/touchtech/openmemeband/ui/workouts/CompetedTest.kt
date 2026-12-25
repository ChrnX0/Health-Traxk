package club.touchtech.openmemeband.ui.workouts

import club.touchtech.openmemeband.health.CompetedLiftStore.Answer
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Lift
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Place
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.StrengthRecords
import club.touchtech.openmemeband.protocol.activity.Weighing
import club.touchtech.openmemeband.protocol.activity.Weights
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.workouts.Competed.Lacks
import club.touchtech.openmemeband.ui.workouts.Competed.Missing
import club.touchtech.openmemeband.ui.workouts.Competed.Rung
import club.touchtech.openmemeband.ui.workouts.Competed.Stands
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the page of an exercise is told of the people who compete in it. */
class CompetedTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2026, 3, 10)

    private fun at(day: LocalDate, hour: Int = 12): Long = day.atTime(hour, 0).atZone(zone).toEpochSecond()

    /** A session for each of [days], with sets such as "5x90 12x60", or "20" for no load. */
    private fun exercise(name: String, vararg days: Pair<LocalDate, String>): StrengthRecords.Exercise = StrengthRecords.of(
        days.map { (day, sets) ->
            val entries = sets.split(" ").mapIndexed { i, set -> (set + "x").split("x").let { (reps, kg) -> StrengthLog.Entry(reps.toInt(), kg.toDoubleOrNull(), at(day) + 60 * i) } }
            StrengthLog.Session("$day", at(day), listOf(StrengthLog.Exercise(name, entries)))
        },
    ).single()

    /** A man of 40 on [day], who weighs 78 kg, if nothing else is said. */
    private fun person(birthday: LocalDate = LocalDate.of(1985, 5, 20), sex: Int = 1) = UserProfile(heightCm = 178, weightKg = 78f, birthday = birthday, sex = sex)

    private val typed = Weights(typed = Weighing(78f, at(day.minusYears(1))))

    private fun compared(
        e: StrengthRecords.Exercise, answer: Answer? = null, profile: UserProfile? = person(), weights: Weights = typed, measured: List<Weighing> = emptyList(),
    ): Competed = Competed.of(e, answer, profile, weights, { measured }, zone)

    private fun stands(e: StrengthRecords.Exercise, profile: UserProfile = person(), weights: Weights = typed, measured: List<Weighing> = emptyList()): Stands =
        compared(e, profile = profile, weights = weights, measured = measured).result as Stands

    /** 5 x 80 kg make 90 kg: for a man of 40 and 78 kg the script that made the table puts 90 kg over 9 in 100, and one error to each side over 5 and over 13. */
    @Test
    fun `the record stands among people of the same sex, age and weight, as far apart as the estimate may be off`() {
        val s = stands(exercise("Supino reto", day.minusDays(30) to "5x70", day to "8x60 5x80"))
        assertEquals(Place(5, 13), s.place)
        assertTrue(s.man)
        assertEquals(40..44, s.ages)
        assertEquals(90, s.kg)
        assertEquals(at(day), s.record)
        assertEquals(Weighing(78f, at(day.minusYears(1))), s.weight)
    }

    /** Its marks of 10, 25, 50, 75 and 90 in 100 are 92.6, 106.5, 122.3, 138.4 and 153.8 kg. */
    @Test
    fun `the loads that they lift go from the heaviest down, with the person's own in its place`() {
        fun rungs(sets: String) = stands(exercise("Supino reto", day to sets)).rungs
        assertEquals(listOf(Rung(90, 154), Rung(75, 138), Rung(50, 122), Rung(25, 107), Rung(10, 93), Rung(null, 90)), rungs("5x80"))
        assertEquals(listOf(Rung(90, 154), Rung(75, 138), Rung(50, 122), Rung(25, 107), Rung(null, 101), Rung(10, 93)), rungs("5x90"))
        assertEquals(Rung(null, 160), rungs("1x160").first())
        // Of two that read the same, the person's is the one on top: they lift as much.
        assertEquals(listOf(Rung(75, 138), Rung(null, 122), Rung(50, 122)), rungs("1x122").subList(1, 4))
    }

    @Test
    fun `one repetition is no estimate, and has one place`() {
        val s = stands(exercise("Supino reto", day to "1x100"))
        assertEquals(Place(17, 17), s.place)
        assertEquals(100, s.kg)
    }

    @Test
    fun `nobody stands under what they lifted, on another day too`() {
        // Five repetitions with 90 kg make 101 kg, and the low end of that is 95 kg.
        val s = stands(exercise("Supino reto", day.minusDays(30) to "1x100", day to "5x90"))
        assertEquals(17, s.place.least)
        assertTrue("${s.place}", s.place.most > 17)
    }

    @Test
    fun `age and weight are those of the day of the record`() {
        val e = exercise("Supino reto", day to "5x80")
        assertEquals(35..39, stands(e, person(birthday = day.minusYears(40).plusDays(1))).ages)
        assertEquals(40..44, stands(e, person(birthday = day.minusYears(40))).ages)
        val before = Weighing(70f, at(day.minusDays(5)), "com.scale")
        val after = Weighing(95f, at(day.plusDays(1)), "com.scale")
        assertEquals(before, stands(e, weights = Weights(typed.typed, after), measured = listOf(after, before)).weight)
        // Lighter people lift less, so the same load stands higher among them.
        assertTrue(stands(e, measured = listOf(before)).place.most > stands(e).place.most)
        // One weighed on the same day, after the session, tells of that day.
        val evening = Weighing(77f, at(day, hour = 22), "com.scale")
        assertEquals(evening, stands(e, measured = listOf(evening, before)).weight)
    }

    /** For a woman of 24 and 58 kg the marks of the squat are 84.9, 98.7, 113.9, 129.4 and 144.0 kg. */
    @Test
    fun `women stand among women`() {
        val woman = person(birthday = day.minusYears(24), sex = 2)
        val s = stands(exercise("Agachamento livre", day to "1x100"), woman, Weights(Weighing(58f, at(day))))
        assertFalse(s.man)
        assertEquals(20..24, s.ages)
        assertEquals(listOf(144, 129, 114, 100, 99, 85), s.rungs.map { it.kg })
    }

    @Test
    fun `what is missing is told one at a time, first what nothing else would make up for`() {
        val e = exercise("Supino reto", day to "5x80")
        assertEquals(Lacks(Missing.ESTIMATE), compared(exercise("Supino reto", day to "12x80 15x60"), profile = null).result)
        assertEquals(Lacks(Missing.PROFILE), compared(e, profile = null, weights = Weights()).result)
        assertEquals(Lacks(Missing.AGE), compared(e, profile = person(birthday = day.minusYears(75)), weights = Weights(Weighing(300f, 0))).result)
        assertEquals(Lacks(Missing.AGE), compared(e, profile = person(birthday = day.minusYears(18).plusDays(1))).result)
        assertEquals(Lacks(Missing.WEIGHT, 57..165), compared(e, weights = Weights(Weighing(180f, 0))).result)
    }

    /** Twelve repetitions tell of no maximum, so what an older and lighter set tells may be far under it. */
    @Test
    fun `an estimate under what was lifted since is none`() {
        assertEquals(Lacks(Missing.ESTIMATE), compared(exercise("Supino reto", day.minusDays(300) to "5x80", day to "12x100")).result)
        assertEquals(90, stands(exercise("Supino reto", day.minusDays(300) to "5x80", day to "12x85")).kg)
    }

    @Test
    fun `the lift is the one that the person said, or the one that the name tells`() {
        fun lift(name: String, answer: Answer? = null) = compared(exercise(name, day to "5x80"), answer).let { it.lift to it.said }
        assertEquals(Lift.BENCH_PRESS to false, lift("Supino reto"))
        assertEquals(null to false, lift("Supino"))
        assertEquals(Lift.BENCH_PRESS to true, lift("Supino", Answer(Lift.BENCH_PRESS)))
        assertEquals(Lift.DEADLIFT to true, lift("Agachamento livre", Answer(Lift.DEADLIFT)))
        assertEquals(null to true, lift("Supino reto", Answer(null)))
        assertNull(compared(exercise("Supino reto", day to "5x80"), Answer(null)).result)
        assertNull(compared(exercise("Supino", day to "5x80")).result)
    }

    @Test
    fun `the person is asked only of an exercise that may be one of the lifts`() {
        fun asked(name: String, sets: String = "5x80", answer: Answer? = null) = compared(exercise(name, day to sets), answer).asked
        listOf("Supino reto", "Supino", "Agachamento", "Coisa nova").forEach { assertTrue(it, asked(it)) }
        listOf("Rosca direta", "Supino inclinado", "Supino reto com halteres", "Leg press").forEach { assertFalse(it, asked(it)) }
        // What they said before can be taken back, whatever the name.
        assertTrue(asked("Rosca direta", answer = Answer(Lift.SQUAT)))
        // Without a load there is nothing to compare.
        assertFalse(asked("Agachamento livre", sets = "30 25"))
        assertNull(compared(exercise("Agachamento livre", day to "30 25"), Answer(Lift.SQUAT)).lift)
    }
}
