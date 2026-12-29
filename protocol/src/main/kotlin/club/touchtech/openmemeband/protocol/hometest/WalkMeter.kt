package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import club.touchtech.openmemeband.protocol.activity.PhoneFix
import club.touchtech.openmemeband.protocol.activity.RouteMeter
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** A place the phone told, with its moment in milliseconds. [PhoneFix.time] has whole seconds, and in one of those somebody walks a metre and a half. */
public data class WalkFix(public val ms: Long, public val place: PhoneFix)

/** What was walked in a stretch of time. */
public data class Walked(
    public val metres: Double,
    /** The metres of each minute, the last one maybe not whole. */
    public val minutes: List<Double>,
    /** How often somebody stood still for five seconds or more, and for how many seconds in all. Null when the phone doesn't tell its speed. */
    public val stops: Int?,
    public val stoppedS: Int?,
    /** Whether the way went up or down by more than twenty metres. Null when the phone isn't sure enough of its height. */
    public val hilly: Boolean?,
    public val quality: MetricQuality,
)

/**
 * How far somebody walks in a given time, by the satellites. What is added up is the speed they tell, which a phone reads from the pitch of their signals:
 * it is off by a tenth of a metre a second, and to either side in turn (Townshend and others, 2008, https://doi.org/10.1249/mss.0b013e3181590bc2). The places
 * themselves are metres off, which makes every way longer that is measured from one to the next. Those are kept as the check of the first: where the two
 * disagree, the measure is worth less.
 *
 * Tried on made-up walks before it was written, against three ways that go by the places: [RouteMeter], a place every five seconds (Salvi and others, 2020,
 * https://doi.org/10.2196/13756) and a smoothed route.
 */
public class WalkMeter {
    private val fixes = mutableListOf<WalkFix>()

    /** One that comes twice, or late, is left out. */
    public fun add(fix: WalkFix) {
        if (fixes.isEmpty() || fix.ms > fixes.last().ms) fixes += fix
    }

    /** From one moment to another, cut to the millisecond. Null while nothing is known of it. The number may only be shown when its quality is usable. */
    public fun walked(fromMs: Long, toMs: Long): Walked? {
        if (toMs <= fromMs) return null
        val sure = sure()
        val inside = sure.filter { it.ms in fromMs..toMs }
        if (inside.size < 2) return null
        val span = Span(fromMs, toMs)
        val places = byPlaces(sure, span)
        val speeds = bySpeeds(sure, span)
        // Some phones never tell a speed, or always say that they stand still.
        val byPlaces = speeds == null || speeds.seen < places.seen - LOST_SPEEDS || places.gone > ASTRAY_M && places.gone > 2 * speeds.gone
        val way = if (byPlaces) places else speeds
        val rests = if (byPlaces) null else way.rests()
        val accuracy = inside.map { it.place.accuracyM?.toDouble() ?: Double.MAX_VALUE }.median()
        val grade = maxOf(
            if (way.seen >= 98) Grade.GOOD else if (way.seen >= 90) Grade.FAIR else if (way.seen >= 80) Grade.WEAK else Grade.NOT_ENOUGH,
            if (byPlaces) {
                if (accuracy <= 6) Grade.FAIR else Grade.WEAK
            } else {
                maxOf(
                    if (accuracy <= 10) Grade.GOOD else if (accuracy <= 15) Grade.FAIR else Grade.WEAK,
                    // In the made-up walks 95 in 100 were within 5% of the truth when the two were at most 6% apart, and within 7.5% when it was 10.
                    if (abs(places.gone - way.gone) <= 0.06 * way.gone) Grade.GOOD else if (abs(places.gone - way.gone) <= 0.1 * way.gone) Grade.FAIR else Grade.WEAK,
                )
            },
        )
        return Walked(
            metres = way.gone,
            minutes = List(ceil(span.ms / 60_000.0).toInt()) { i -> way.at(minOf(toMs, fromMs + (i + 1) * 60_000L)) - way.at(fromMs + i * 60_000L) },
            stops = rests?.size,
            stoppedS = rests?.sumOf { it.last - it.first }?.let { (it / 1000.0).roundToInt() },
            hilly = hilly(inside, fromMs),
            quality = MetricQuality(grade, inside.size, way.seen),
        )
    }

    /** Since when somebody has been standing who still is at [nowMs], or null while they walk. Of the time after [fromMs] only. */
    public fun restingSince(fromMs: Long, nowMs: Long): Long? {
        if (nowMs <= fromMs) return null
        return bySpeeds(sure(), Span(fromMs, nowMs))?.rests()?.lastOrNull()?.takeIf { it.last == nowMs }?.first
    }

    private fun sure() = fixes.filter { (it.place.accuracyM ?: 0f) <= WORST_M }

    private class Span(val from: Long, val to: Long) {
        val ms = to - from
    }

    /** How many metres were gone by each moment that is known, from the start of the [span] or before to its end or after. */
    private class Way(private val span: Span, private val times: List<Long>, private val metres: List<Double>, private val still: List<Boolean>) {
        val gone = at(span.to) - at(span.from)

        /** The percentage of the time that is known: a phone that has its place tells it once a second. */
        val seen = run {
            val lost = (listOf(span.from) + times.filter { it in span.from..span.to } + span.to).zipWithNext { a, b -> b - a }.filter { it > HOLE_MS }.sum()
            (100.0 * (span.ms - lost) / span.ms).roundToInt()
        }

        fun at(ms: Long): Double {
            val next = times.indexOfFirst { it >= ms }
            if (next < 0) return metres.last()
            if (next == 0) return metres.first()
            val part = (ms - times[next - 1]).toDouble() / (times[next] - times[next - 1])
            return metres[next - 1] + part * (metres[next] - metres[next - 1])
        }

        /** A few seconds told as walked in the middle of one don't end it: nobody walks four steps between two rests. */
        fun rests(): List<LongRange> {
            val rests = mutableListOf<LongRange>()
            times.indices.filter { still[it] }.forEach { i ->
                val at = times[i].coerceIn(span.from, span.to)
                val last = rests.lastOrNull()
                if (last != null && (still[i - 1] || at - last.last <= STEP_MS)) rests[rests.lastIndex] = last.first..at else rests += at..at
            }
            return rests.filter { it.last - it.first >= REST_MS }
        }
    }

    /** Null without two speeds. */
    private fun bySpeeds(sure: List<WalkFix>, span: Span): Way? {
        val told = sure.mapNotNull { fix -> fix.place.speedMs?.toDouble()?.takeIf { it <= SixMinuteWalk.FASTEST }?.let { fix.ms to it } }
        if (told.size < 2) return null
        val still = told.indices.map { i ->
            // A single slow second is a stumble of the phone's, and a single quick one while standing too.
            (maxOf(0, i - 2)..minOf(told.lastIndex, i + 2)).filter { abs(told[it].first - told[i].first) <= NEAR_MS }.map { told[it].second }.median() < STILL
        }
        val moved = told.mapIndexed { i, (ms, speed) -> Triple(ms, if (still[i]) 0.0 else speed, still[i]) }.toMutableList()
        // What is missing at either end was walked at the speed next to it, as a hole is at the mean of those at its sides.
        if (moved.first().first > span.from) moved.add(0, moved.first().copy(first = span.from))
        if (moved.last().first < span.to) moved += moved.last().copy(first = span.to)
        val metres = moved.zipWithNext { a, b -> (a.second + b.second) / 2 * (b.first - a.first) / 1000 }.runningFold(0.0, Double::plus)
        return Way(span, moved.map { it.first }, metres, moved.map { it.third })
    }

    private fun byPlaces(sure: List<WalkFix>, span: Span): Way {
        // From the last place before the start, or else the way to there would be the first step.
        val from = sure.indexOfLast { it.ms <= span.from }.coerceAtLeast(0)
        val meter = RouteMeter(SixMinuteWalk.FASTEST)
        val used = sure.drop(from)
        val metres = used.map { meter.add(it.place).let { _ -> meter.metres } }
        return Way(span, used.map { it.ms }, metres, List(used.size) { false })
    }

    /** By the medians of half minutes, for a single height may be far off. */
    private fun hilly(inside: List<WalkFix>, fromMs: Long): Boolean? {
        val heights = inside.filter { (it.place.verticalAccuracyM ?: Float.MAX_VALUE) <= SURE_HEIGHT_M }
            .mapNotNull { fix -> fix.place.altitudeM?.let { fix.ms to it } }
            .groupBy({ (ms, _) -> (ms - fromMs) / 30_000 }, { it.second }).values
            .filter { it.size >= 10 }.map { it.median() }
        return if (heights.size < 6) null else heights.max() - heights.min() > HILL_M
    }

    private fun List<Double>.median() = sorted()[size / 2]

    private companion object {
        /** Metres: whoever is as unsure of the place as this knows neither place nor speed. */
        const val WORST_M = 30f

        /** Metres a second. */
        const val STILL = 0.4
        const val NEAR_MS = 2_500L
        const val HOLE_MS = 3_000L
        const val REST_MS = 5_000L
        const val STEP_MS = 5_000L

        /** So many points of the hundred less told by the speeds than by the places, and the places are the better measure. */
        const val LOST_SPEEDS = 5
        const val ASTRAY_M = 50.0
        const val SURE_HEIGHT_M = 10f
        const val HILL_M = 20.0
    }
}
