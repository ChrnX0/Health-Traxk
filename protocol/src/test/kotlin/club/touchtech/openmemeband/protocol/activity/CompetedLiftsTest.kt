package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Lift
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Lift.BENCH_PRESS
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Lift.DEADLIFT
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Lift.SQUAT
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompetedLiftsTest {
    private fun people(lift: Lift, sex: Int, age: Int, kg: Number) = assertNotNull(CompetedLifts.people(lift, sex, age, kg.toDouble()), "$lift of $sex at $age, $kg kg")

    /** Where a load that was lifted once stands. */
    private fun CompetedLifts.People.once(kg: Double): Place = place(kg, 1, lifted = kg)

    /** Every age, and body weights from end to end of those with enough people. */
    private fun everyone(): List<CompetedLifts.People> = (1..2).flatMap { sex ->
        CompetedLifts.AGES.flatMap { age -> assertNotNull(CompetedLifts.weights(sex, age)).step(4).flatMap { kg -> Lift.entries.map { people(it, sex, age, kg) } } }
    }

    /** What tools/strength/marks.py printed with the table, to a tenth, and next to it what the people within 4% of that weight lifted. */
    @Test
    fun `the marks are those of the script that made the table, and near what people of that weight lifted`() {
        val shares = listOf(5, 10, 25, 50, 75, 90, 95)
        fun check(lift: Lift, sex: Int, age: Int, kg: Int, marks: List<Double>, lifted: List<Double>) {
            val told = shares.map(people(lift, sex, age, kg)::mark)
            told.zip(marks).forEach { (a, b) -> assertEquals(b, a, 0.1, "$lift $sex $age $kg: $told") }
            told.zip(lifted).forEach { (a, b) -> assertEquals(1.0, a / b, 0.05, "$lift $sex $age $kg: $told, and they lifted $lifted") }
        }
        check(BENCH_PRESS, 1, 42, 78, listOf(84.1, 92.6, 106.5, 122.3, 138.4, 153.8, 163.6), listOf(85.0, 92.5, 105.0, 120.0, 135.0, 147.5, 160.4))
        check(SQUAT, 1, 40, 78, listOf(120.2, 133.4, 154.1, 176.9, 200.0, 221.5, 234.5), listOf(117.5, 132.5, 152.5, 172.5, 195.0, 215.0, 225.5))
        check(DEADLIFT, 1, 44, 78, listOf(148.7, 162.9, 184.6, 208.2, 232.0, 254.7, 268.6), listOf(146.1, 160.0, 182.5, 200.0, 226.9, 250.0, 260.0))
        check(SQUAT, 1, 20, 75, listOf(136.2, 148.7, 168.0, 188.8, 209.5, 228.4, 239.6), listOf(137.5, 150.0, 167.5, 187.5, 210.0, 227.5, 240.0))
        check(DEADLIFT, 1, 19, 120, listOf(180.2, 195.4, 218.3, 242.8, 267.2, 290.3, 304.2), listOf(183.7, 200.0, 220.0, 245.0, 270.0, 291.6, 307.5))
        check(BENCH_PRESS, 1, 63, 95, listOf(80.3, 89.1, 103.8, 120.6, 137.9, 154.7, 165.3), listOf(80.0, 90.0, 102.5, 120.0, 137.6, 152.5, 159.6))
        check(BENCH_PRESS, 2, 30, 70, listOf(43.6, 47.9, 56.1, 66.0, 77.5, 89.0, 96.5), listOf(44.6, 47.5, 55.0, 65.0, 77.5, 90.0, 100.0))
        check(SQUAT, 2, 24, 58, listOf(76.5, 84.9, 98.7, 113.9, 129.4, 144.0, 152.5), listOf(79.0, 85.0, 100.0, 115.0, 130.0, 142.9, 152.5))
        check(DEADLIFT, 2, 60, 72, listOf(78.3, 86.4, 100.5, 116.7, 133.6, 149.7, 159.6), listOf(75.0, 82.5, 97.5, 115.0, 128.2, 142.8, 155.0))
    }

    @Test
    fun `for any age and weight, more people can't lift a heavier load, and each mark stands where it says`() = everyone().forEach { people ->
        val shares = 5..95 step 5
        val marks = shares.map(people::mark)
        assertEquals(marks.sorted().distinct(), marks)
        assertEquals(shares.map { Place(it, it) }, marks.map { people.once(it) })
    }

    @Test
    fun `under the lowest mark and over the highest it tells only that it is so`() = everyone().forEach { people ->
        assertEquals(Place(0, 0), people.once(people.mark(5) * 0.98))
        assertEquals(Place(100, 100), people.once(people.mark(95) * 1.02))
    }

    @Test
    fun `ages go by the bands of the sport, and nobody stands among people of another`() {
        assertEquals(40..44, people(SQUAT, 1, 40, 78).ages)
        assertEquals(40..44, people(SQUAT, 1, 44, 78).ages)
        assertEquals(18..19, people(SQUAT, 2, 19, 60).ages)
        assertEquals(70..74, people(SQUAT, 2, 74, 60).ages)
        assertNull(CompetedLifts.people(SQUAT, 1, 17, 78.0))
        assertNull(CompetedLifts.people(SQUAT, 1, 75, 78.0))
        assertNull(CompetedLifts.weights(1, 75))
        assertNull(CompetedLifts.people(SQUAT, 0, 42, 78.0))
        assertNull(CompetedLifts.weights(3, 42))
    }

    @Test
    fun `body weights with too few people aren't compared`() {
        assertEquals(57..165, CompetedLifts.weights(1, 42))
        assertNotNull(CompetedLifts.people(DEADLIFT, 1, 42, 57.0))
        assertNotNull(CompetedLifts.people(DEADLIFT, 1, 42, 165.0))
        assertNull(CompetedLifts.people(DEADLIFT, 1, 42, 56.9))
        assertNull(CompetedLifts.people(DEADLIFT, 1, 42, 165.1))
        assertEquals(58..74, CompetedLifts.weights(2, 72))
    }

    /** At 80% of what they can lift once people differ by 2.51 repetitions, and at 60% by 4.36 (Nuzzo and others, 2024, doi:10.1007/s40279-023-01937-7). */
    @Test
    fun `the more repetitions, the less they tell of what can be lifted once`() {
        assertEquals(0.0, CompetedLifts.error(1))
        // 5 repetitions are 88.9% of it: 1.96 repetitions to each side, out of 32.
        assertEquals(0.061, CompetedLifts.error(5), 0.0005)
        // 10 are 75%: 2.88 out of 27.
        assertEquals(0.107, CompetedLifts.error(10), 0.0005)
        assertEquals((1..10).map(CompetedLifts::error).sorted(), (1..10).map(CompetedLifts::error))
    }

    @Test
    fun `a load that was estimated stands between two places, as far apart as it may be off`() {
        val people = people(BENCH_PRESS, 1, 42, 78)
        val once = people.once(112.0)
        val five = people.place(112.0, 5, lifted = 99.5)
        assertEquals(once.least, once.most)
        assertTrue(five.least < once.least && once.most < five.most, "$once $five")
        assertEquals(Place(people.once(112.0 * (1 - CompetedLifts.error(5))).least, people.once(112.0 * (1 + CompetedLifts.error(5))).most), five)
        // One end may be out of what the marks tell.
        assertEquals(0, people.place(people.mark(5), 5, lifted = 0.0).least)
        assertEquals(100, people.place(people.mark(95), 5, lifted = 0.0).most)
    }

    /** Two repetitions with 100 kg make 102.9 kg, give or take 4.5%. By that alone, 100 kg might be too much for somebody who has just lifted it twice. */
    @Test
    fun `nobody stands under what they have lifted`() {
        val people = people(BENCH_PRESS, 1, 42, 78)
        val twice = 100.0 * 36 / 35
        assertEquals(Place(people.once(100.0).least, people.once(twice * (1 + CompetedLifts.error(2))).most), people.place(twice, 2, lifted = 100.0))
        // One repetition of another day may tell more than the five that the estimate is from.
        assertEquals(people.once(100.0).least, people.place(101.0, 5, lifted = 100.0).least)
        // In whole kilograms, as it is told, a load may be a little less than what was lifted.
        assertEquals(people.once(122.4), people.place(122.0, 1, lifted = 122.4))
    }

    @Test
    fun `an exercise is one of the three by the name that people give it`() {
        val names = mapOf(
            SQUAT to listOf("Agachamento livre", "agachamento com barra", "Agachamento livre com barra", "AGACHAMENTO LIVRE (barra)", "Squat", "Back squat", "Barbell squat", "Barbell back squat", "Low bar squat", "High-bar squat"),
            BENCH_PRESS to listOf("Supino reto", "Supino com barra", "Supino reto com barra", "supino reto barra", "Bench press", "Barbell bench press", "Flat bench press", "Flat barbell bench press"),
            DEADLIFT to listOf("Levantamento terra", "Levantamento Terra Sumô", "Terra", "Terra sumô", "Levantamento terra com barra", "Levantamento terra convencional", "Deadlift", "Sumo deadlift", "Conventional deadlift", "Barbell deadlift", "Deadlifts"),
        )
        names.forEach { (lift, all) -> all.forEach { assertEquals(lift, CompetedLifts.named(it), it) } }
    }

    @Test
    fun `another way of doing it, or a name that may be anything, is not taken for one of them`() {
        val others = listOf(
            "Supino inclinado", "Supino reto com halteres", "Supino na máquina", "Supino fechado", "Supino declinado", "Agachamento búlgaro", "Agachamento frontal", "Agachamento com halter",
            "Agachamento no Smith", "Agachamento hack", "Agachamento sumô", "Levantamento terra romeno", "Stiff", "Romanian deadlift", "Dumbbell bench press", "Bulgarian split squat",
            "Stiff-leg deadlift", "Close-grip bench press", "Incline bench press", "Bench dip", "Front squat", "Goblet squat", "Smith machine squat", "Hack squat", "Sumo squat",
            "Trap bar deadlift", "Levantamento terra com halteres", "Agachamento na parede", "Supino reto no Smith", "Box squat",
        )
        others.forEach { name ->
            assertNull(CompetedLifts.named(name), name)
            assertFalse(CompetedLifts.mayBe(name), name)
        }
        listOf("Leg press", "Rosca direta", "Elevação lateral", "").forEach { assertFalse(CompetedLifts.mayBe(it), it) }
        listOf("Supino", "Agachamento", "Supino do Zé", "Agachamento pesado", "Bench").forEach { name ->
            assertNull(CompetedLifts.named(name), name)
            assertTrue(CompetedLifts.mayBe(name), name)
        }
        listOf("Supino reto", "Squat", "Terra").forEach { assertTrue(CompetedLifts.mayBe(it), it) }
    }
}
