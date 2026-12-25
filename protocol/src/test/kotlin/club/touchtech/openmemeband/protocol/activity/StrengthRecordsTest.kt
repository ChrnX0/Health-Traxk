package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Exercise
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Session
import club.touchtech.openmemeband.protocol.activity.StrengthRecords.Best
import club.touchtech.openmemeband.protocol.activity.StrengthRecords.Kind
import club.touchtech.openmemeband.protocol.activity.StrengthRecords.Lift
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StrengthRecordsTest {
    private val day = 86_400L

    /** "8x60 8x60 5x70 12" on day [on]: repetitions times kilograms, or repetitions alone for the body's own weight. "w10x20" is a warm-up. */
    private fun sets(on: Int, text: String, from: Int = 0): List<Entry> = text.split(" ").mapIndexed { i, set ->
        val (reps, kg) = (set.removePrefix("w") + "x").split("x")
        Entry(reps.toInt(), kg.toDoubleOrNull(), on * day + from + 60 * i, warmUp = set.startsWith("w"))
    }

    private fun session(on: Int, vararg exercises: Pair<String, String>) =
        Session((on * day).toString(), on * day, exercises.mapIndexed { i, (name, sets) -> Exercise(name, sets(on, sets, from = 3_600 * i)) })

    private fun bench(on: Int, sets: String) = session(on, "Supino" to sets)

    private fun List<Session>.only() = StrengthRecords.of(this).single()

    private fun StrengthRecords.Exercise.marks(kind: Kind) = records.firstOrNull { it.kind == kind }?.marks?.map { it.start / day to it.value }

    @Test
    fun `an exercise has its heaviest load, its best set and its best session`() {
        val bench = listOf(bench(1, "8x60 8x60"), bench(2, "3x70 10x55"), bench(3, "8x62.5 8x62.5 8x62.5")).only()
        assertEquals("Supino", bench.name)
        assertEquals(3, bench.days.size)
        assertEquals(listOf(1L to 60_00, 2L to 70_00), bench.marks(Kind.LOAD))
        assertEquals(listOf(1L to 480_00, 2L to 550_00), bench.marks(Kind.SET_VOLUME), "8 x 60, then 10 x 55; 8 x 62.5 is 500")
        assertEquals(listOf(1L to 960_00, 3L to 1_500_00), bench.marks(Kind.SESSION_VOLUME))
        assertNull(bench.marks(Kind.SET_REPS), "with a load on it, the repetitions alone say nothing")
    }

    @Test
    fun `body weight has repetitions and no kilograms`() {
        val pull = listOf(session(1, "Barra fixa" to "8 6 5"), session(2, "barra fixa " to "10 5"), session(3, "Barra Fixa" to "9 8 7")).only()
        assertEquals("Barra Fixa", pull.name, "as it was written the last time")
        assertEquals(listOf(1L to 8, 2L to 10), pull.marks(Kind.SET_REPS))
        assertEquals(listOf(1L to 19, 3L to 24), pull.marks(Kind.SESSION_REPS))
        for (kind in listOf(Kind.LOAD, Kind.ONE_REP_MAX, Kind.SET_VOLUME, Kind.SESSION_VOLUME)) assertNull(pull.marks(kind), "$kind")
        assertEquals(emptyList(), pull.lifts)
    }

    @Test
    fun `an exercise done both ways has the records of both`() {
        val dips = listOf(session(1, "Paralelas" to "12 6x10")).only()
        assertEquals(listOf(1L to 12), dips.marks(Kind.SET_REPS), "the set with ten kilograms more is another thing")
        assertEquals(listOf(1L to 12), dips.marks(Kind.SESSION_REPS))
        assertEquals(listOf(1L to 10_00), dips.marks(Kind.LOAD))
    }

    @Test
    fun `the most that could be lifted once is worked out from sets of ten or fewer`() {
        assertEquals(100.0, StrengthRecords.oneRepMax(100.0, 1))
        // Brzycki: 100 kg for 5 is 112.5 kg for 1, and for 10 it is 133.3 kg.
        assertEquals(112.5, StrengthRecords.oneRepMax(100.0, 5))
        assertEquals(133.3, assertNotNull(StrengthRecords.oneRepMax(100.0, 10)), 0.05)
        assertNull(StrengthRecords.oneRepMax(100.0, 11), "with more than ten, no equation gets near")
        assertNull(StrengthRecords.oneRepMax(100.0, 0))
        val bench = listOf(bench(1, "15x50 20x40"), bench(2, "5x60 8x55")).only()
        assertEquals(listOf(2L), bench.marks(Kind.ONE_REP_MAX)?.map { it.first })
        assertEquals(Best(68_28, Entry(8, 55.0, 2 * day + 60)), StrengthRecords.best(bench.days[1].sets, Kind.ONE_REP_MAX), "8 x 55 is worth more than 5 x 60, which is 67.5")
        assertNull(StrengthRecords.best(bench.days[0].sets, Kind.ONE_REP_MAX))
    }

    @Test
    fun `an estimate that reads the same is no new record`() {
        // 60 x 36 / 32 = 67.5 and 61 x 36 / 32 = 68.6: 68 and 69 kg. 60.2 x 36 / 32 = 67.7: 68 kg again.
        assertEquals(listOf(1L to 67_50, 3L to 68_63), listOf(bench(1, "5x60"), bench(2, "5x60.2"), bench(3, "5x61")).only().marks(Kind.ONE_REP_MAX))
        assertEquals(listOf(1L to 60_00, 2L to 60_20, 3L to 61_00), listOf(bench(1, "5x60"), bench(2, "5x60.2"), bench(3, "5x61")).only().marks(Kind.LOAD))
    }

    @Test
    fun `of two sets as good, the first has it`() {
        val sets = sets(1, "8x60 8x60 5x60")
        assertEquals(Best(60_00, sets[0]), StrengthRecords.best(sets, Kind.LOAD))
        assertEquals(Best(480_00, sets[0]), StrengthRecords.best(sets, Kind.SET_VOLUME))
        assertEquals(Best(1_260_00, null), StrengthRecords.best(sets, Kind.SESSION_VOLUME), "no single set has it")
    }

    @Test
    fun `the loads go down as the repetitions go up, and what was beaten both ways is left out`() {
        val lifts = listOf(bench(1, "10x60 8x60 5x70"), bench(2, "3x70 3x75 12x50 10x60")).only().lifts
        assertEquals(
            listOf(Lift(3, 75.0, 2 * day), Lift(5, 70.0, day), Lift(10, 60.0, day), Lift(12, 50.0, 2 * day)), lifts,
            "8 x 60 is less than 10 x 60, and 3 x 70 less than 5 x 70; the first to do it has it",
        )
    }

    @Test
    fun `a session is told which records it took, and until when they held`() {
        val sessions = listOf(bench(1, "8x60"), bench(2, "5x70 8x60"), bench(3, "8x65 8x60"))
        val bench = sessions.only()
        assertEquals(listOf(Kind.LOAD to null, Kind.ONE_REP_MAX to 3 * day, Kind.SESSION_VOLUME to 3 * day), bench.takenBy(2 * day).map { it.kind to it.next?.start }, "nothing has beaten 70 kg")
        assertEquals(listOf(Kind.ONE_REP_MAX, Kind.SET_VOLUME, Kind.SESSION_VOLUME), bench.takenBy(3 * day).map { it.kind })
        assertEquals(emptyList(), bench.takenBy(day).map { it.kind }, "the first beat nothing, and was beaten in all")
    }

    @Test
    fun `a set is told which records it took by itself`() {
        val bench = listOf(bench(1, "8x60"), bench(2, "8x60 5x70 9x60 5x70"), bench(3, "8x60 8x60 8x60 8x60")).only()
        assertEquals(mapOf(2 * day + 60 to listOf(Kind.LOAD, Kind.ONE_REP_MAX), 2 * day + 120 to listOf(Kind.SET_VOLUME)), bench.takenBySets(2 * day), "of two sets as good, the first")
        assertEquals(listOf(Kind.SESSION_VOLUME), bench.takenBy(3 * day).map { it.kind })
        assertEquals(emptyMap(), bench.takenBySets(3 * day), "it took all four")
        assertEquals(emptyMap(), listOf(bench(1, "8x60")).only().takenBySets(day), "the first of all had nothing to beat")
        assertEquals(emptyMap(), bench.takenBySets(9 * day))
        assertEquals(Entry(5, 70.0, 2 * day + 60), bench.holder(Kind.LOAD))
        assertNull(bench.holder(Kind.SESSION_VOLUME))
        assertNull(bench.holder(Kind.SET_REPS))
    }

    @Test
    fun `some of the sets of a session are told only of the records that they took`() {
        val bench = listOf(bench(1, "8x60"), bench(2, "5x70 8x65 8x60")).only()
        val sets = bench.days.last().sets
        assertEquals(listOf(Kind.LOAD, Kind.ONE_REP_MAX, Kind.SET_VOLUME, Kind.SESSION_VOLUME), bench.takenWith(2 * day, sets))
        assertEquals(listOf(Kind.ONE_REP_MAX, Kind.SET_VOLUME), bench.takenWith(2 * day, sets.drop(1)), "the 70 kg came before, and the volume is of all three")
        assertEquals(listOf(Kind.LOAD), bench.takenWith(2 * day, sets.take(1)))
        assertEquals(emptyList(), bench.takenWith(2 * day, sets.takeLast(1)))
        assertEquals(emptyList(), bench.takenWith(day, bench.days.first().sets), "the first of all beat nothing")
        assertEquals(emptyList(), bench.takenWith(9 * day, sets))
    }

    @Test
    fun `the exercises come from the one done last to the one done longest ago`() {
        val log = listOf(session(1, "Remada" to "8x50", "Supino" to "8x60"), session(5, "Agachamento" to "5x100"), session(3, "Supino" to "8x60", "Terra" to "5x120"))
        assertEquals(listOf("Agachamento", "Terra", "Supino", "Remada"), StrengthRecords.of(log).map { it.name }, "the one that came after in the same session is the newer")
        assertEquals(listOf(day, 3 * day), StrengthRecords.of(log).single { it.name == "Supino" }.days.map { it.session }, "each from its first session to its last")
        assertEquals(listOf("Supino"), StrengthRecords.of(log).filter { it.isCalled(" SUPINO") }.map { it.name })
    }

    @Test
    fun `an exercise written twice in a session counts once, and one with no sets counts for nothing`() {
        val twice = Session(
            "a", day,
            listOf(
                Exercise("Supino", sets(1, "8x60")), Exercise("supino ", sets(1, "6x65")), Exercise("Remada", emptyList()), Exercise(" ", sets(1, "5x5")),
                Exercise("Terra", listOf(Entry(0, null, day), Entry(8, 0.0, day))),
            ),
        )
        val bench = listOf(twice).only()
        assertEquals(2, bench.days.single().sets.size)
        assertEquals(listOf(1L to 870_00), bench.marks(Kind.SESSION_VOLUME))
    }

    @Test
    fun `a warm-up takes no record and is in none of what is told of an exercise`() {
        val bench = listOf(bench(1, "w20x80 8x60"), bench(2, "w12x40 w10x50 8x60 8x60"), bench(3, "w12x40")).only()
        assertEquals(listOf(1L to 60_00), bench.marks(Kind.LOAD))
        assertEquals(listOf(1L to 480_00, 2L to 960_00), bench.marks(Kind.SESSION_VOLUME))
        assertEquals(listOf(Lift(8, 60.0, day)), bench.lifts)
        assertEquals(listOf(1, 2), bench.days.map { it.sets.size }, "and a session of warm-ups alone is none of it")
        assertEquals(listOf(1L to 10), listOf(session(1, "Barra fixa" to "w15 10")).only().marks(Kind.SESSION_REPS))
        assertEquals(emptyList(), StrengthRecords.of(listOf(bench(1, "w12x40"))))
    }

    @Test
    fun `whatever is written down, each record is the best there is and beats the one before it`() {
        val random = Random(63)
        repeat(300) { run ->
            val sessions = List(random.nextInt(1, 8)) { on ->
                bench(on + 1, List(random.nextInt(1, 6)) { "${random.nextInt(1, 16)}" + if (random.nextInt(4) == 0) "" else "x${random.nextInt(1, 200) / 2.0}" }.joinToString(" "))
            }
            val bench = sessions.shuffled(random).only()
            for (r in bench.records) {
                assertTrue(r.marks.zipWithNext().all { (a, b) -> a.value < b.value && a.start < b.start }, "run $run: $r")
                assertEquals(bench.days.mapNotNull { StrengthRecords.best(it.sets, r.kind)?.value }.max().let(r.kind::told), r.kind.told(r.standing.value), "run $run: $r")
            }
            assertTrue(bench.lifts.zipWithNext().all { (a, b) -> a.reps < b.reps && a.kg > b.kg }, "run $run: ${bench.lifts}")
            assertEquals(sessions.flatMap { it.exercises }.flatMap { it.sets }.mapNotNull { it.kg }.maxOrNull(), bench.lifts.firstOrNull()?.kg, "run $run")
        }
    }
}
