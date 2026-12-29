package club.touchtech.openmemeband.ui

import android.content.Context
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.putRoute
import club.touchtech.openmemeband.health.putSamples
import club.touchtech.openmemeband.health.putWorkout
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import kotlin.math.PI
import kotlin.math.roundToInt

/** A workout of [seconds] begun at [at], without its readings. */
internal fun HealthStore.putDone(at: Long, sport: Int, seconds: Int, metres: Int? = null, climbed: Int? = null, avgHr: Int = 130, vo2: Int? = null) = putWorkout(
    HealthStore.Workout(
        start = at, end = at + seconds, tz = -10_800, sport = sport, fileSubtype = Sports.subtype(sport, route = false), durationS = seconds,
        distanceM = metres, kcal = 300, avgHr = avgHr, maxHr = avgHr + 25, minHr = 90, steps = null, avgPaceS = metres?.let { seconds * 1000 / it }, avgCadence = null,
        ascentM = climbed, descentM = null, load = null, effect = null, vo2max = vo2,
    ),
    null,
)

internal fun HealthStore.putStrength(at: Long, seconds: Int) = putDone(at, sport = 308, seconds)

/**
 * A run begun at [at], or another [sport], with its route, which goes straight to the north: [legs] of so many seconds at so many metres a second,
 * with a place every five seconds, going down [down] metres for each one gone.
 */
internal fun HealthStore.putRoute(at: Long, vararg legs: Pair<Int, Double>, sport: Int = 1, down: Double = 0.0, avgHr: Int = 130) {
    var metres = 0.0
    fun place(time: Long) = HealthStore.Point(time, metres / METRES_A_DEGREE, 0.0, 900 - metres * down, 5.0)
    val places = mutableListOf(place(at))
    for ((seconds, speed) in legs) repeat(seconds / 5) {
        metres += 5 * speed
        places += place(places.last().time + 5)
    }
    putDone(at, sport, seconds = (places.last().time - at).toInt(), metres = metres.roundToInt(), avgHr = avgHr)
    putRoute(at, places, source = 1)
}

private const val METRES_A_DEGREE = 6_371_000 * PI / 180

/** A workout begun at [at] whose heart rate is read every ten seconds to the end: [legs] of so many minutes at so many beats a minute. */
internal fun HealthStore.putBeats(at: Long, vararg legs: Pair<Int, Int>, sport: Int = 1) {
    val bpm = legs.flatMap { (minutes, bpm) -> List(minutes * 6) { bpm } }
    putDone(at, sport, seconds = bpm.size * 10, avgHr = bpm.average().roundToInt())
    putSamples(at, (bpm + bpm.last()).mapIndexed { i, value -> HealthStore.Sample(at + i * 10, value, null, null) })
}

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

/**
 * A strength workout begun at [at] with a set noted every three minutes of it. The heart rate, read every second, is at its highest 15 seconds after each
 * note, at those of [tops], and back at 100 a minute later. Of the three minutes of a set with no top nothing was read. Returns when each was noted.
 */
internal fun HealthStore.putLifts(at: Long, vararg tops: Int?): List<Long> {
    val notes = tops.indices.map { at + 180 * (it + 1) }
    fun height(second: Int) = when (second) {
        in -45 until 12 -> (second + 45) / 57.0
        in 12..18 -> 1.0
        in 19..75 -> (75 - second) / 57.0
        else -> 0.0
    }
    putStrength(at, tops.size * 180 + 90)
    putSamples(
        at,
        tops.flatMapIndexed { i, top ->
            if (top == null) emptyList() else (-89..90).map { s -> HealthStore.Sample(notes[i] + s, (100 + (top - 100) * height(s)).roundToInt(), null, null) }
        },
    )
    return notes
}

/**
 * A strength session begun at [at], its sets a minute apart. "8x60 5x72.5 12" are repetitions times kilograms, or alone for the body's own weight, and
 * "w10x20" is a warm-up.
 */
internal fun Context.putSession(at: Long, vararg exercises: Pair<String, String>) =
    putSession(List(exercises.sumOf { (_, sets) -> sets.split(" ").size }) { at + it * 60 }, *exercises)

/** The same, with each set noted at its time of [at]. */
internal fun Context.putSession(at: List<Long>, vararg exercises: Pair<String, String>) {
    val times = at.iterator()
    val done = exercises.map { (name, sets) ->
        StrengthLog.Exercise(
            name,
            sets.split(" ").map { set ->
                val (reps, kg) = (set.removePrefix("w") + "x").split("x")
                StrengthLog.Entry(reps.toInt(), kg.toDoubleOrNull(), times.next(), warmUp = set.startsWith("w"))
            },
        )
    }
    StrengthLogStore.change(this, at.first()) { it.copy(exercises = done) }
}
