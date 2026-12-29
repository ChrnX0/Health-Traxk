package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.SetHearts
import club.touchtech.openmemeband.protocol.activity.StrengthLog

/**
 * How high the heart rate went with each set of [session], see [SetHearts]: from the workouts recorded around it and from what the phone went on hearing as
 * each of them ended, both second by second. The rest of the day has one reading a minute, which says nothing of a set.
 */
internal fun HealthStore.setHearts(session: StrengthLog.Session): Map<Long, Int> {
    val times = session.exercises.flatMap { it.sets }.filter { !it.estimated }.map { it.at }
    if (times.isEmpty()) return emptyMap()
    val from = times.min() - SetHearts.BEFORE_S
    val to = times.max() + SetHearts.AFTER_S + 1
    val ends = workoutSpans(from - AfterWorkout.FOLLOW_S, to).map { it.last }
    return SetHearts.of(session, ends.fold(workoutHeartRates(from, to)) { rates, end -> rates + heartRatesAfter(end) })
}
