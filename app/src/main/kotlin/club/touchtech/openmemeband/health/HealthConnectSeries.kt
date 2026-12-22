package club.touchtech.openmemeband.health

import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Velocity
import club.touchtech.openmemeband.protocol.activity.WorkoutSpeed
import java.time.Instant
import java.time.ZoneOffset

/** What a workout's second-by-second readings become in Health Connect. */
internal object HealthConnectSeries {
    /** One value for this many seconds: a record holds one size-limited list, and a five-hour ride has 18,000 seconds. */
    private const val STEP_S = 5L

    /** The file the band writes for outdoor sports without steps; its cadence is the pedals'. */
    private const val NO_STEPS_SUBTYPE = 23

    /** The averages of [value] over each [STEP_S], for the readings within the workout. */
    private fun steps(w: HealthStore.Workout, end: Long, samples: List<HealthStore.Sample>, value: (HealthStore.Sample) -> Double?) =
        samples.filter { it.time in w.start until end }
            .mapNotNull { s -> value(s)?.takeIf { it.isFinite() && it >= 0 }?.let { s.time to it } }
            .groupBy { (it.first - w.start) / STEP_S }
            .values.map { group -> Instant.ofEpochSecond(group.first().first) to group.map { it.second }.average() }

    private fun end(w: HealthStore.Workout) = w.end.coerceAtLeast(w.start + 1)

    fun speed(w: HealthStore.Workout, zone: ZoneOffset, samples: List<HealthStore.Sample>, meta: (String) -> Metadata): SpeedRecord? {
        if (!WorkoutSpeed.agrees(samples.mapNotNull { it.speed }, w.durationS, w.distanceM)) return null
        val points = steps(w, end(w), samples) { it.speed }.map { (at, v) -> SpeedRecord.Sample(at, Velocity.metersPerSecond(v)) }
        if (points.isEmpty()) return null
        return SpeedRecord(Instant.ofEpochSecond(w.start), zone, Instant.ofEpochSecond(end(w)), zone, points, meta("speed-${w.start}"))
    }

    /** Steps a minute, or pedal turns for a ride. Null for another sport without steps: what its number counts isn't known. */
    fun cadence(w: HealthStore.Workout, zone: ZoneOffset, samples: List<HealthStore.Sample>, meta: (String) -> Metadata): Record? {
        val points = steps(w, end(w), samples) { it.cadence?.toDouble() }
        if (points.isEmpty()) return null
        val start = Instant.ofEpochSecond(w.start)
        val end = Instant.ofEpochSecond(end(w))
        return when {
            w.fileSubtype != NO_STEPS_SUBTYPE ->
                StepsCadenceRecord(start, zone, end, zone, points.map { (at, v) -> StepsCadenceRecord.Sample(at, v) }, meta("cadence-${w.start}"))
            Sports.of(w).healthConnect == ExerciseSessionRecord.EXERCISE_TYPE_BIKING ->
                CyclingPedalingCadenceRecord(start, zone, end, zone, points.map { (at, v) -> CyclingPedalingCadenceRecord.Sample(at, v) }, meta("pedals-${w.start}"))
            else -> null
        }
    }

    fun climb(w: HealthStore.Workout, zone: ZoneOffset, meta: (String) -> Metadata): ElevationGainedRecord? {
        val metres = w.ascentM?.takeIf { it > 0 } ?: return null
        return ElevationGainedRecord(
            Instant.ofEpochSecond(w.start), zone, Instant.ofEpochSecond(end(w)), zone, Length.meters(metres.toDouble()), meta("climb-${w.start}"),
        )
    }
}
