package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.BestTimes.Distance
import club.touchtech.openmemeband.protocol.activity.BestTimes.Time
import club.touchtech.openmemeband.protocol.activity.WorkoutRecords.Kind
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What a workout counts for in the records of its sport, and those that the user took out of them. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RecordsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    private fun done(start: Long, sport: Int, seconds: Int, metres: Int? = null, climbed: Int? = null) = HealthStore.Workout(
        start = start, end = start + seconds, tz = 0, sport = sport, fileSubtype = 0, durationS = seconds, distanceM = metres, kcal = null, avgHr = null, maxHr = null,
        minHr = null, steps = null, avgPaceS = null, avgCadence = null, ascentM = climbed, descentM = null, load = null, effect = null,
    )

    /** "Outdoor run: DISTANCE 5000, DURATION 1800", sport by sport. */
    private fun List<SportRecords>.told() = map { s -> "${s.sport.name}: " + s.of.records.joinToString { "${it.kind} ${it.standing.value}" } }

    @Test
    fun `a sport with two codes has one set of records`() {
        val skiing = listOf(done(1_000, 21, 3_600, metres = 9_000), done(10_000, 709, 3_000, metres = 12_000)).records(emptySet(), emptyMap())
        assertEquals(listOf("Skiing: DISTANCE 12000, DURATION 3600"), skiing.told())
        assertEquals(2, skiing.single().of.workouts)
    }

    @Test
    fun `what a lift climbs is no record, and what a run climbs is`() {
        val all = listOf(done(1_000, 21, 3_600, metres = 9_000, climbed = 900), done(10_000, 1, 3_600, metres = 9_000, climbed = 90))
        assertEquals(listOf("Outdoor run: DISTANCE 9000, DURATION 3600, CLIMB 90", "Skiing: DISTANCE 9000, DURATION 3600"), all.records(emptySet(), emptyMap()).told())
    }

    @Test
    fun `strength has no distance, whatever was counted meanwhile`() {
        assertEquals(listOf("Strength training: DURATION 3600"), listOf(done(1_000, 308, 3_600, metres = 700, climbed = 20)).records(emptySet(), emptyMap()).told())
    }

    @Test
    fun `nobody runs as fast as a bicycle goes`() {
        val all = listOf(done(1_000, 1, 1_800, metres = 20_000), done(10_000, 6, 1_800, metres = 20_000))
        assertEquals(listOf("Outdoor cycling: DISTANCE 20000, DURATION 1800", "Outdoor run: DURATION 1800"), all.records(emptySet(), emptyMap()).told())
    }

    @Test
    fun `a workout that is left out counts for nothing until it is put back`() {
        val all = listOf(done(1_000, 1, 1_800, metres = 5_000), done(10_000, 1, 86_000, metres = 5_100))
        RecordsStore.setCounted(context, 10_000, counted = false)
        RecordsStore.setCounted(context, 10_000, counted = false)
        assertEquals(setOf(10_000L), RecordsStore.leftOut(context))
        assertEquals(listOf("Outdoor run: DISTANCE 5000, DURATION 1800"), all.records(RecordsStore.leftOut(context), emptyMap()).told())
        RecordsStore.setCounted(context, 10_000, counted = true)
        assertEquals(emptySet<Long>(), RecordsStore.leftOut(context))
        assertEquals(listOf("Outdoor run: DISTANCE 5100, DURATION 86000"), all.records(RecordsStore.leftOut(context), emptyMap()).told())
    }

    @Test
    fun `each sport has its own best times, and none of a workout that is left out`() {
        val all = listOf(done(1_000, 1, 1_800, metres = 5_000), done(10_000, 6, 1_800, metres = 12_000), done(20_000, 1, 1_500, metres = 5_000))
        val times = mapOf(1_000L to listOf(Time(Distance.RUN_5K, 1_790, 0, null)), 10_000L to listOf(Time(Distance.RIDE_5K, 700, 0, null)), 20_000L to listOf(Time(Distance.RUN_5K, 1_490, 0, null)))
        fun told(leftOut: Set<Long>) = all.records(leftOut, times).flatMap { s -> s.times.map { "${s.sport.name}: ${it.kind} ${it.marks.joinToString { m -> "${m.value}" }}" } }
        assertEquals(listOf("Outdoor run: RUN_5K 1790, 1490", "Outdoor cycling: RIDE_5K 700"), told(emptySet()))
        assertEquals(setOf("Outdoor run: RUN_5K 1790", "Outdoor cycling: RIDE_5K 700"), told(setOf(20_000L)).toSet())
        assertEquals("the news is the time", 20_000L, all.records(emptySet(), times).mapNotNull { it.latest() }.max())
    }

    @Test
    fun `a file that can't be read leaves nothing out`() {
        File(context.filesDir, "records.json").writeText("{\"leftOut\": [1000, \"x\", null, 2000]}")
        assertEquals(setOf(1_000L, 2_000L), RecordsStore.leftOut(context))
        File(context.filesDir, "records.json").writeText("not it")
        assertEquals(emptySet<Long>(), RecordsStore.leftOut(context))
    }

    @Test
    fun `the records say the kinds in the order of the page`() {
        val run = listOf(done(1_000, 1, 1_800, metres = 5_000, climbed = 30)).records(emptySet(), emptyMap()).single()
        assertEquals(listOf(Kind.DISTANCE, Kind.DURATION, Kind.CLIMB), run.of.records.map { it.kind })
    }
}
