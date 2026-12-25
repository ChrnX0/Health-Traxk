package club.touchtech.openmemeband.health

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.workouts.WorkoutsViewModel
import java.time.Duration
import kotlin.math.PI
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthConnectExtrasTest {
    private val start = 1_795_161_600L
    private val strength = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING

    private fun set(at: Long, name: String = "Supino", index: Int = 0) = HealthConnectExtras.NotedSet(name, index, StrengthLog.Entry(10, 60.0, start + at))

    @Test
    fun `segments never overlap, never leave the workout and last three minutes at most`() {
        val segments = HealthConnectExtras.segments(start, start + 1_000, strength, listOf(set(700), set(60), set(120), set(120), set(1_060)))
        assertEquals(listOf(0L to 60L, 60L to 120L, 520L to 700L, 820L to 1_000L), segments.map { it.startTime.epochSecond - start to it.endTime.epochSecond - start })
    }

    @Test
    fun `the sets of a workout are the ones noted during it or just after, in the order they are written down in`() {
        fun entry(at: Long, estimated: Boolean = false) = StrengthLog.Entry(10, 60.0, start + at, estimated)
        fun session(id: String, vararg exercises: Pair<String, List<StrengthLog.Entry>>) = StrengthLog.Session(id, start, exercises.map { (name, sets) -> StrengthLog.Exercise(name, sets) })
        val sessions = listOf(
            session("later", "Remada" to listOf(entry(900))),
            session("own", "Supino" to listOf(entry(0), entry(1), entry(500), entry(1_120)), "Agachamento" to listOf(entry(300), entry(500), entry(1_121))),
            session("guessed", "Rosca" to listOf(entry(400), entry(600, estimated = true))),
        )
        val sets = HealthConnectExtras.NotedSets(sessions)
        // What Health Connect got is told from this order: another one would send every workout with sets again.
        assertEquals(
            listOf("Remada" to 0, "Supino" to 1, "Supino" to 2, "Supino" to 3, "Agachamento" to 0, "Agachamento" to 1),
            sets.during(run(1_000, metres = 0)).map { it.exercise to it.index },
        )
        assertEquals(emptyList<HealthConnectExtras.NotedSet>(), sets.during(run(1_000, metres = 0).copy(start = start + 5_000, end = start + 6_000)))
        assertEquals(emptyList<HealthConnectExtras.NotedSet>(), HealthConnectExtras.NotedSets(emptyList()).during(run(1_000, metres = 0)))
    }

    @Test
    fun `exercises are named in both languages, the specific before the general`() {
        mapOf(
            "Supino inclinado" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS,
            "Elevação lateral" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LATERAL_RAISE,
            "Leg press 45" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_PRESS,
            "Barbell squat" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT,
            "Mesa flexora" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_CURL,
            "Outra coisa" to ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING,
        ).forEach { (name, type) -> assertEquals(name, type, HealthConnectExtras.segmentType(name)) }
    }

    @Test
    fun `each full kilometre of a route is a lap`() {
        // 0.001 degree of latitude is about 111 m; a point every 30 s.
        val route = List(31) { HealthStore.Point(start + it * 30L, -23.0 + it * 0.001, -46.0, null, null) }
        val laps = HealthConnectExtras.laps(run(900, metres = 3_336), start + 900, route)
        assertTrue(laps.size in 3..4)
        assertEquals(1_000.0, laps.first().length!!.inMeters, 1e-6)
        assertEquals(270.0, (laps.first().endTime.epochSecond - start).toDouble(), 3.0)
        laps.zipWithNext { a, b -> assertTrue(a.endTime <= b.startTime) }
    }

    @Test
    fun `the laps are the kilometres of the workout's page, and as long as its distance`() {
        // The route measures 3.2 km and the band told 3.06 km, which is what the page says.
        val route = List(41) { HealthStore.Point(start + it * 25L, it * 80 / METRES_A_DEGREE, 0.0, null, 4.0) }
        val run = run(1_000, metres = 3_060)
        val laps = HealthConnectExtras.laps(run, start + 1_000, route)
        assertEquals(listOf(1_000, 1_000, 1_000, 60), laps.map { it.length!!.inMeters.roundToInt() })
        val seconds = laps.map { (Duration.between(it.startTime, it.endTime).toMillis() / 1000.0).roundToInt() }
        assertEquals(listOf(327, 327, 327, 20), seconds)
        assertEquals(WorkoutsViewModel.splits(run.way(route), route, emptyList(), emptyList(), heartHoldS = 30).map { it.seconds }, seconds)
    }

    private fun run(seconds: Int, metres: Int) = HealthStore.Workout(
        start = start, end = start + seconds, tz = 0, sport = 1, fileSubtype = Sports.subtype(1, route = true), durationS = seconds, distanceM = metres, kcal = null,
        avgHr = null, maxHr = null, minHr = null, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null,
    )

    private companion object {
        const val METRES_A_DEGREE = 6_371_000 * PI / 180
    }
}
