package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Follows a running workout from the band's once-a-second stats and works out what the band doesn't say: pace,
 * cadence, kilometre splits, time in each zone and effort so far. All of it comes from heart rate, steps and
 * distance, the fields known to arrive. It also checks the unconfirmed fields ([LiveRaw]) against those numbers.
 *
 * Not thread safe. Times are in milliseconds of any steady clock.
 */
public class LiveSession(
    /** Where each heart-rate zone starts, or null when unknown: then there are no zones and no effort. */
    limits: List<Int>?,
    /** What an earlier session of the same workout had counted; this one goes on from there. */
    from: Saved? = null,
) {
    /** What [save] writes down. Pace and cadence are not in it: they are of the last half minute and fill up again by themselves. */
    public data class Saved(
        public val clock: Long,
        public val heartRateMillis: Long,
        public val heartRateSum: Double,
        public val maxHeartRate: Int?,
        public val zoneMillis: List<Long>,
        public val distance: Int?,
        public val splits: List<Split>,
    )

    /** [seconds] is null when the band was out of reach during that kilometre. */
    public data class Split(public val km: Int, public val seconds: Int?)

    public enum class Field { CADENCE, PACE, SPEED, STRIDE }

    /** What an unconfirmed field turned out to be: the [unit] whose size fits, in how many of the [compared]. */
    public data class Check(public val unit: String?, public val matched: Int, public val compared: Int)

    public data class Snapshot(
        public val averageHeartRate: Int?,
        public val maxHeartRate: Int?,
        /** 1 to 5, 0 below zone 1, null without zones or heart rate. */
        public val zone: Int?,
        public val zoneSeconds: List<Int>,
        /** Edwards points so far, as in [DayEffort]. */
        public val effort: Int?,
        /** Seconds a kilometre over the last half minute; null standing still or right after a gap. */
        public val paceSeconds: Int?,
        /** Steps a minute over the same time. */
        public val cadence: Int?,
        public val splits: List<Split>,
    )

    private class Point(val clock: Long, val distance: Int?, val steps: Int?)

    private val limits = limits?.takeIf(SportZones::valid)
    private val zoneMillis = LongArray(SportZones.COUNT) { from?.zoneMillis?.getOrNull(it) ?: 0L }
    private val window = ArrayDeque<Point>()
    private val splits = from?.splits.orEmpty().toMutableList()
    private val fits = Field.entries.associateWith { IntArray(UNITS.getValue(it).size) }
    private val compared = IntArray(Field.entries.size)

    /** Time spent in the workout, pauses left out. */
    private var clock = from?.clock ?: 0L
    private var last: Long? = null
    private var paused = false
    private var heartRate: Int? = null
    private var heartRateMillis = from?.heartRateMillis ?: 0L
    private var heartRateSum = from?.heartRateSum ?: 0.0
    private var maxHeartRate: Int? = from?.maxHeartRate
    private var distance: Int? = from?.distance

    /** When the current kilometre began, or null when that was missed, as it is after a restart. */
    private var splitFrom: Long? = null

    /** What it takes for another session to go on from here. */
    public fun save(): Saved = Saved(clock, heartRateMillis, heartRateSum, maxHeartRate, zoneMillis.toList(), distance, splits.toList())

    public fun pause() {
        paused = true
        last = null
        window.clear()
    }

    public fun resume() {
        paused = false
        last = null
        window.clear()
    }

    public fun add(at: Long, stats: WorkoutMessage.Stats) {
        if (paused) return
        val since = last?.let { at - it }
        if (since != null && since <= 0) return
        last = at
        if (since != null && since <= MAX_GAP_MS) {
            clock += since
            count(since)
        } else {
            window.clear()
            // The time that went by unheard belongs to the kilometre, but how much of it was a pause is unknown.
            if (since != null) splitFrom = null
        }
        heartRate = stats.heartRate
        stats.heartRate?.let { maxHeartRate = maxOf(maxHeartRate ?: 0, it) }
        distance(stats.distanceM)
        window.addLast(Point(clock, stats.distanceM ?: distance, stats.steps))
        while (window.size > 1 && clock - window.first().clock > WINDOW_MS) window.removeFirst()
        check(stats.raw)
    }

    public fun snapshot(): Snapshot {
        val zones = limits
        return Snapshot(
            averageHeartRate = if (heartRateMillis > 0) (heartRateSum / heartRateMillis).roundToInt() else null,
            maxHeartRate = maxHeartRate,
            zone = heartRate?.let { hr -> zones?.count { hr >= it } },
            zoneSeconds = if (zones == null) emptyList() else zoneMillis.map { (it / 1000).toInt() },
            effort = if (zones == null || heartRateMillis == 0L) null else zoneMillis.withIndex().sumOf { (i, ms) -> ms / 60_000.0 * (i + 1) }.roundToInt(),
            paceSeconds = metresPerSecond()?.let { (1000 / it).roundToInt() },
            cadence = stepsPerMinute()?.roundToInt(),
            splits = splits.toList(),
        )
    }

    /** The unit of [field] once it has fitted often enough, else a null unit. */
    public fun check(field: Field): Check {
        val counts = fits.getValue(field)
        val all = compared[field.ordinal]
        val best = counts.indices.maxBy { counts[it] }
        val sure = all >= MIN_COMPARED && counts[best] >= all * MIN_FITTING
        return Check(UNITS.getValue(field)[best].first.takeIf { sure }, counts[best], all)
    }

    /** The time since the last message goes to the heart rate it brought. */
    private fun count(millis: Long) {
        val hr = heartRate ?: return
        heartRateMillis += millis
        heartRateSum += hr.toDouble() * millis
        val zone = limits?.indexOfLast { hr >= it } ?: return
        if (zone >= 0) zoneMillis[zone] += millis
    }

    private fun distance(now: Int?) {
        if (now == null) return
        val before = distance
        distance = now
        if (before == null) {
            // Heard from the start, the first kilometre can be timed too.
            splitFrom = if (now < START_METRES) clock else null
            return
        }
        if (now < before) {
            window.clear()
            splitFrom = null
            return
        }
        val from = window.lastOrNull()?.clock
        for (km in before / 1000 + 1..now / 1000) {
            // Passed somewhere between two messages: in proportion to the metres.
            val passed = if (from == null) null else from + (clock - from) * (km * 1000L - before) / (now - before)
            val began = splitFrom
            splits += Split(km, if (passed != null && began != null) ((passed - began) / 1000.0).roundToInt() else null)
            splitFrom = passed
        }
    }

    private fun span(of: (Point) -> Int?): Double? {
        val first = window.firstOrNull() ?: return null
        val end = window.last()
        if (end.clock - first.clock < MIN_WINDOW_MS) return null
        return ((of(end) ?: return null) - (of(first) ?: return null)).takeIf { it >= 0 }?.toDouble()
    }

    private fun seconds() = (window.last().clock - window.first().clock) / 1000.0

    private fun metresPerSecond(): Double? = span { it.distance }?.takeIf { it > 0 }?.let { it / seconds() }?.takeIf { it >= STANDING }

    private fun stepsPerMinute(): Double? = span { it.steps }?.let { it / seconds() * 60 }

    private fun check(raw: LiveRaw) {
        val speed = metresPerSecond()
        val steps = stepsPerMinute()?.takeIf { it >= 40 }
        compare(Field.SPEED, raw.speed?.toDouble(), speed)
        compare(Field.PACE, raw.pace?.toDouble(), speed?.let { 1000 / it })
        compare(Field.CADENCE, raw.cadence?.toDouble(), steps)
        compare(Field.STRIDE, raw.stride?.toDouble(), if (speed != null && steps != null) speed * 60 / steps else null)
    }

    private fun compare(field: Field, sent: Double?, ours: Double?) {
        if (sent == null || sent <= 0 || ours == null) return
        compared[field.ordinal]++
        UNITS.getValue(field).forEachIndexed { i, (_, size) ->
            if (abs(sent / (ours * size) - 1) <= TOLERANCE) fits.getValue(field)[i]++
        }
    }

    private companion object {
        /** Longer without a message is a gap; the band sends one about every second. */
        const val MAX_GAP_MS = 10_000L
        const val WINDOW_MS = 30_000L
        const val MIN_WINDOW_MS = 15_000L
        const val START_METRES = 50

        /** Metres a second under which there is no pace to speak of: over 33 minutes a kilometre. */
        const val STANDING = 0.5
        const val TOLERANCE = 0.15
        const val MIN_COMPARED = 60
        const val MIN_FITTING = 0.7

        /** The units each field may be in, and how many of them make one of ours (m/s, s/km, steps/min, m). */
        val UNITS: Map<Field, List<Pair<String, Double>>> = mapOf(
            Field.SPEED to listOf("m/s" to 1.0, "km/h" to 3.6),
            Field.PACE to listOf("s/km" to 1.0),
            Field.CADENCE to listOf("steps/min" to 1.0, "strides/min" to 0.5),
            Field.STRIDE to listOf("cm" to 100.0, "m" to 1.0, "mm" to 1000.0, "cm, two steps" to 200.0),
        )
    }
}
