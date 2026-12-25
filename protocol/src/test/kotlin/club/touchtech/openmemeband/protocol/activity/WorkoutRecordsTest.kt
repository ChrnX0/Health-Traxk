package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.WorkoutRecords.Entry
import club.touchtech.openmemeband.protocol.activity.WorkoutRecords.Kind
import kotlin.math.ceil
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkoutRecordsTest {
    private val day = 86_400L

    private fun run(on: Int, km: Double?, minutes: Int, climbed: Int? = null) =
        Entry(on * day, sport = RUN, seconds = minutes * 60, metres = km?.let { (it * 1000).toInt() }, climbed = climbed, onFoot = true)

    private fun ride(on: Int, km: Double, minutes: Int) = Entry(on * day, sport = RIDE, seconds = minutes * 60, metres = (km * 1000).toInt(), climbed = null, onFoot = false)

    private fun List<WorkoutRecords.Sport>.marks(sport: Int, kind: Kind) = single { it.code == sport }.records.firstOrNull { it.kind == kind }?.marks

    @Test
    fun `each sport has the longest and the furthest, with the workout that holds it`() {
        val sports = WorkoutRecords.of(listOf(run(1, 5.0, 30), run(2, 8.0, 45), run(3, 6.0, 60), ride(4, 40.0, 100)))
        val running = sports.single { it.code == RUN }
        assertEquals(3, running.workouts)
        assertEquals(RecordMark(8_000, 2 * day), running.records.single { it.kind == Kind.DISTANCE }.standing)
        assertEquals(RecordMark(3_600, 3 * day), running.records.single { it.kind == Kind.DURATION }.standing)
        assertEquals(RecordMark(40_000, 4 * day), sports.single { it.code == RIDE }.records.single { it.kind == Kind.DISTANCE }.standing)
    }

    @Test
    fun `it is told how a record went up, and what the last one beat`() {
        val records = WorkoutRecords.of(listOf(run(1, 5.0, 30), run(2, 8.0, 48), run(3, 6.0, 40), run(4, 10.0, 62)))
        assertEquals(listOf(RecordMark(5_000, day), RecordMark(8_000, 2 * day), RecordMark(10_000, 4 * day)), records.marks(RUN, Kind.DISTANCE))
        assertEquals(RecordMark(8_000, 2 * day), records.single().records.first { it.kind == Kind.DISTANCE }.before)
    }

    @Test
    fun `the same distance once more takes no record from the one that had it first`() {
        assertEquals(listOf(RecordMark(5_000, day)), WorkoutRecords.of(listOf(run(1, 5.0, 30), run(2, 5.0, 31))).marks(RUN, Kind.DISTANCE))
    }

    @Test
    fun `what reads the same on every page is no new record`() {
        fun metres(on: Int, metres: Int, seconds: Int) = Entry(on * day, RUN, seconds, metres, null, onFoot = true)
        val records = WorkoutRecords.of(listOf(metres(1, 10_110, 3_605), metres(2, 10_149, 3_659), metres(3, 10_150, 3_660)))
        assertEquals(listOf(RecordMark(10_110, day), RecordMark(10_150, 3 * day)), records.marks(RUN, Kind.DISTANCE), "10.1 km, 10.1 km and 10.2 km")
        assertEquals(listOf(RecordMark(3_605, day), RecordMark(3_660, 3 * day)), records.marks(RUN, Kind.DURATION), "1h 0m, 1h 0m and 1h 1m")
    }

    @Test
    fun `a workout is told what it took, from whom, and who took it later`() {
        val running = WorkoutRecords.of(listOf(run(1, 5.0, 30), run(2, 8.0, 48), run(3, 6.0, 40), run(4, 10.0, 45))).single()
        assertEquals(emptyList(), running.takenBy(day), "the first beat nobody")
        assertEquals(
            listOf(RecordTaken(Kind.DISTANCE, 8_000, RecordMark(5_000, day), RecordMark(10_000, 4 * day), 4), RecordTaken(Kind.DURATION, 2_880, RecordMark(1_800, day), null, 4)),
            running.takenBy(2 * day),
        )
        assertEquals(emptyList(), running.takenBy(3 * day))
        assertEquals(listOf(RecordTaken(Kind.DISTANCE, 10_000, RecordMark(8_000, 2 * day), null, 4)), running.takenBy(4 * day))
    }

    @Test
    fun `the first of all holds the record for as long as nobody beats it`() {
        val alone = WorkoutRecords.of(listOf(run(1, 10.0, 60))).single()
        assertEquals(listOf(RecordTaken(Kind.DISTANCE, 10_000, null, null, 1), RecordTaken(Kind.DURATION, 3_600, null, null, 1)), alone.takenBy(day))
        assertEquals(
            listOf(RecordTaken(Kind.DISTANCE, 10_000, null, null, 2), RecordTaken(Kind.DURATION, 3_600, null, null, 3)),
            WorkoutRecords.of(listOf(run(1, 10.0, 60), run(2, 5.0, 30), run(3, null, 20))).single().takenBy(day),
        )
    }

    @Test
    fun `the last to beat a record is the news, whatever its sport`() {
        val sports = WorkoutRecords.of(listOf(run(1, 5.0, 30), run(2, 8.0, 48), ride(3, 20.0, 60), ride(4, 25.0, 55), run(5, 6.0, 40), ride(6, 10.0, 20)))
        assertEquals(4 * day, sports.flatMap { it.records }.latest())
        assertNull(WorkoutRecords.of(listOf(run(1, 5.0, 30), ride(3, 20.0, 60))).flatMap { it.records }.latest(), "nobody beat anything yet")
    }

    @Test
    fun `the order they are read in changes nothing`() {
        val random = Random(7)
        val all = List(60) { run(it, 1.0 + random.nextInt(200) / 10.0, 100 + random.nextInt(60)) }
        val told = WorkoutRecords.of(all)
        repeat(20) { assertEquals(told, WorkoutRecords.of(all.shuffled(random))) }
    }

    @Test
    fun `what nobody measured has no record`() {
        val records = WorkoutRecords.of(listOf(run(1, null, 30), run(2, 0.0, 45))).single().records
        assertEquals(listOf(Kind.DURATION), records.map { it.kind })
        assertEquals(emptyList(), WorkoutRecords.of(listOf(run(1, null, 0))).single().records)
        assertEquals(emptyList(), WorkoutRecords.of(emptyList()))
    }

    @Test
    fun `what reads as nothing is no record`() {
        // Half a minute reads "0 min", and 40 m read "0.0 km".
        val short = listOf(run(1, 0.04, 0), run(2, 0.06, 0)).map { it.copy(seconds = 30) }
        val running = WorkoutRecords.of(short).single()
        assertEquals(listOf(Kind.DISTANCE), running.records.map { it.kind })
        assertEquals(listOf(RecordMark(60, 2 * day)), running.records.single().marks)
        assertEquals(1, running.records.single().measured)
    }

    @Test
    fun `it is told how many workouts were held against each other`() {
        val records = WorkoutRecords.of(listOf(run(1, 5.0, 30), run(2, null, 45), run(3, null, 20))).single().records
        assertEquals(1, records.single { it.kind == Kind.DISTANCE }.measured)
        assertEquals(3, records.single { it.kind == Kind.DURATION }.measured)
        assertNull(records.single { it.kind == Kind.DISTANCE }.before)
    }

    @Test
    fun `a distance that nobody ever ran so fast is an error of the measure, and its time still counts`() {
        val records = WorkoutRecords.of(listOf(run(1, 5.0, 30), run(2, 20.0, 50)))
        assertEquals(listOf(RecordMark(5_000, day)), records.marks(RUN, Kind.DISTANCE))
        assertEquals(RecordMark(3_000, 2 * day), records.marks(RUN, Kind.DURATION)?.last())
        assertEquals(20_000, WorkoutRecords.of(listOf(ride(1, 20.0, 50))).marks(RIDE, Kind.DISTANCE)?.last()?.value, "by bike it is a common ride")
        assertNull(WorkoutRecords.of(listOf(ride(1, 80.0, 50))).marks(RIDE, Kind.DISTANCE), "and this is a car")
    }

    @Test
    fun `the fastest ever run is possible, and three hundredths faster isn't`() {
        val best = mapOf(400 to 43.03, 1_000 to 131.83, 1_500 to 206.0, 5_000 to 755.36, 10_000 to 1_571.0, 21_097 to 3_402.0, 42_195 to 7_170.0, 100_000 to 21_560.0)
        fun counts(metres: Int, seconds: Int) = WorkoutRecords.of(listOf(Entry(day, RUN, seconds, metres, null, onFoot = true))).marks(RUN, Kind.DISTANCE) != null
        best.forEach { (metres, seconds) ->
            assertTrue(counts(metres, ceil(seconds).toInt()), "$metres m in $seconds s")
            assertTrue(!counts(metres, (seconds * 0.97).toInt()), "$metres m in 3% less than $seconds s")
        }
        assertTrue(!counts(200_000, 40_000), "beyond the last of them too")
        assertTrue(counts(200_000, 80_000))
    }

    @Test
    fun `the most climbed is a record of its own, and nobody climbs faster than the best`() {
        val records = WorkoutRecords.of(listOf(run(1, 8.0, 60, climbed = 120), run(2, 8.0, 60, climbed = 310), run(3, 8.0, 60, climbed = 2_600)))
        assertEquals(listOf(RecordMark(120, day), RecordMark(310, 2 * day)), records.marks(RUN, Kind.CLIMB))
    }

    @Test
    fun `the sport done most comes first, then the one done last`() {
        val sports = WorkoutRecords.of(listOf(ride(1, 20.0, 60), run(2, 5.0, 30), run(3, 5.0, 30), Entry(4 * day, STRENGTH, 3_000, null, null, onFoot = false)))
        assertEquals(listOf(RUN, STRENGTH, RIDE), sports.map { it.code })
    }

    private companion object {
        const val RUN = 1
        const val RIDE = 6
        const val STRENGTH = 308
    }
}
