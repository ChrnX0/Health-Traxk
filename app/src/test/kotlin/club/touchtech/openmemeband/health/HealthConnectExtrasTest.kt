package club.touchtech.openmemeband.health

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import club.touchtech.openmemeband.protocol.activity.StrengthLog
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
        val laps = HealthConnectExtras.laps(start, start + 900, route)
        assertTrue(laps.size in 3..4)
        assertEquals(1_000.0, laps.first().length!!.inMeters, 1e-6)
        assertEquals(270.0, (laps.first().endTime.epochSecond - start).toDouble(), 3.0)
        laps.zipWithNext { a, b -> assertTrue(a.endTime <= b.startTime) }
    }
}
