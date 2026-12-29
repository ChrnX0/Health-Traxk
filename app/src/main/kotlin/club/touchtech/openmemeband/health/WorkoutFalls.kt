package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.health.HealthStore.Workout
import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery
import club.touchtech.openmemeband.protocol.activity.HeartRates
import club.touchtech.openmemeband.protocol.activity.PulseDrop
import club.touchtech.openmemeband.protocol.activity.PulseFalls

/** How the heart rate came down in a workout: in its [rests], and [after] its end. */
data class WorkoutFalls(val rests: PulseFalls?, val after: HeartRateRecovery?) {
    /** What this workout can be held against others by; null when nothing was read closely enough. */
    val drop: PulseDrop? = PulseDrop.of(rests, after)

    /** Whether there is any fall to tell of. */
    val any: Boolean get() = after != null || !rests?.rests.isNullOrEmpty()
}

/** How far past the end, or before it, a reading can still say how the heart settled. */
private const val AROUND_END_S = 240L

/** Moving again so soon after the end, the heart was not let settle. */
private const val SETTLES_S = 120L

/** The falls of [w]. [own] are the heart rates that came with it alone, without the day's minutes, for who has read them already. */
fun HealthStore.falls(w: Workout, own: HeartRates = ownHeartRates(w.start)): WorkoutFalls = WorkoutFalls(
    rests = PulseFalls.of(own, w.start, w.end),
    after = if (workoutSpans(w.end, w.end + SETTLES_S).isNotEmpty()) null
    else HeartRateRecovery.of(own + heartRatesAfter(w.end), minuteHeartRates(w.end - AROUND_END_S, w.end + AROUND_END_S), w.end),
)

private fun HealthStore.ownHeartRates(workout: Long): HeartRates = readableDatabase.rawQuery(
    "SELECT ts, hr FROM workout_samples WHERE workout = ? AND hr > 0 ORDER BY ts",
    arrayOf(workout.toString()),
).use { it.heartRates() }

/** What the phone went on hearing once a workout ended at [end], see [AfterWorkout]. The workout has no row yet by then, so it is kept under workout 0. */
internal fun HealthStore.heartRatesAfter(end: Long): HeartRates = readableDatabase.rawQuery(
    "SELECT ts, hr FROM workout_samples WHERE workout = 0 AND ts > ? AND ts <= ? AND hr > 0 ORDER BY ts",
    arrayOf(end.toString(), (end + AfterWorkout.FOLLOW_S).toString()),
).use { it.heartRates() }
