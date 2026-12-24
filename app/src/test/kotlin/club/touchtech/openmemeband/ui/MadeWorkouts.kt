package club.touchtech.openmemeband.ui

import android.content.Context
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.putSamples
import club.touchtech.openmemeband.health.putWorkout
import club.touchtech.openmemeband.protocol.activity.StrengthLog

/** A workout of [seconds] begun at [at], without its readings. */
internal fun HealthStore.putDone(at: Long, sport: Int, seconds: Int, metres: Int? = null, climbed: Int? = null) = putWorkout(
    HealthStore.Workout(
        start = at, end = at + seconds, tz = -10_800, sport = sport, fileSubtype = Sports.subtype(sport, route = false), durationS = seconds,
        distanceM = metres, kcal = 300, avgHr = 130, maxHr = 155, minHr = 90, steps = null, avgPaceS = metres?.let { seconds * 1000 / it }, avgCadence = null,
        ascentM = climbed, descentM = null, load = null, effect = null,
    ),
    null,
)

internal fun HealthStore.putStrength(at: Long, seconds: Int) = putDone(at, sport = 308, seconds)

/**
 * Sets that take the heart rate up to 150 and rests of a minute and a half, in the first minute of which it falls each of [drops], the first
 * beat a second or two in. It is read every second, up to [unread] seconds before the end. The phone goes on hearing the band for [on] seconds
 * after it, in which the heart rate falls a beat every three seconds, and every five once a minute is over. Returns when the workout ends.
 */
internal fun HealthStore.putSets(at: Long, vararg drops: Int, on: Int = 0, unread: Int = 0): Long {
    val bpm = mutableListOf(110)
    drops.forEach { drop ->
        val from = bpm.last()
        for (s in 1..60) bpm += from + (150 - from) * s / 60
        repeat(20) { bpm += 150 }
        for (s in 1..60) bpm += 150 - drop * s / 60
        repeat(30) { bpm += 150 - drop }
    }
    putStrength(at, bpm.lastIndex + unread)
    putSamples(at, bpm.mapIndexed { i, value -> HealthStore.Sample(at + i, value, null, null) })
    val end = at + bpm.lastIndex + unread
    putSamples(0, List(on) { i -> (i + 1).let { s -> HealthStore.Sample(end + s, bpm.last() - minOf(s, 60) / 3 - maxOf(s - 60, 0) / 5, null, null) } })
    return end
}

/** A strength session begun at [at], its sets a minute apart. "8x60 5x72.5 12" are repetitions times kilograms, or alone for the body's own weight. */
internal fun Context.putSession(at: Long, vararg exercises: Pair<String, String>) {
    var time = at
    val done = exercises.map { (name, sets) ->
        StrengthLog.Exercise(name, sets.split(" ").map { set -> StrengthLog.Entry(set.substringBefore("x").toInt(), set.substringAfter("x", "").toDoubleOrNull(), time).also { time += 60 } })
    }
    StrengthLogStore.change(this, at) { it.copy(exercises = done) }
}
