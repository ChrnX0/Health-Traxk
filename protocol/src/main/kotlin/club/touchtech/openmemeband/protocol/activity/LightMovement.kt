package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.data.SessionOverlap.shared
import club.touchtech.openmemeband.protocol.data.Span
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * The light and the movement of each minute on the wrist, which the band writes only while it is asked to
 * (docs/protocol/spec-light-movement.md). Where each limit comes from is in docs/metricas-novas.md.
 */
public object LightMovement {
    /**
     * From here on the light is bright. Studies commonly take it for the light outdoors, but in one with six people more than half
     * of the periods spent there had on average less than this (Abbasi et al. 2025), so it isn't told as time outdoors.
     */
    public const val BRIGHT_LUX: Int = 1_000

    /** Until where [Day.levels] goes, but for the last one, which has no end. */
    public val LEVEL_ENDS: List<Int> = listOf(10, 249, BRIGHT_LUX - 1)

    /** The most recommended for the hours before bed, and asleep (Brown et al. 2022). */
    public const val EVENING_LUX: Int = 10
    public const val ASLEEP_LUX: Int = 1
    public const val EVENING_SECONDS: Long = 3 * 3_600L

    /** The most that the band writes for a minute: the light may have been stronger. */
    public const val MOST_LUX: Int = 65_530

    /** An hour with less of it measured says little of the hour. This app's choice. */
    public const val MIN_HOUR_MINUTES: Int = 30

    /** How long someone may go without a count of movement with the band on: Choi et al. 2011, 2012. */
    private const val STILL_SECONDS = 90 * 60L

    /** The same asleep, when the sleep recorded says that the band was on. This app's choice. */
    private const val ASLEEP_SECONDS = 180 * 60L

    /** The longest between two pulses the band can be set to. */
    private const val WRIST_SECONDS = 30 * 60L

    private const val MINUTE = 60L

    /**
     * One minute of the band's file. [light] in lux and [movement] in counts are 0 also while the band doesn't measure
     * them. [pulse] and [steps] say whether the minute had any.
     */
    public data class Minute(val time: Long, val light: Int, val movement: Int, val pulse: Boolean, val steps: Boolean)

    /**
     * The light of a day. [levels] has the minutes awake up to each of [LEVEL_ENDS], and in the last place those beyond.
     * [movement] is the average a minute of the time awake, null when none of it was measured. [quality] is that of the time
     * awake too, so a band worn only in bed doesn't tell of a day without light.
     */
    public data class Day(
        val brightMinutes: Int, val firstBright: Long?, val brightest: Minute, val levels: List<Int>, val movement: Int?, val quality: MetricQuality,
    ) {
        /** Whether it can be held against another day: ten hours awake were measured, or all of them in a day with fewer. */
        public val whole: Boolean get() = quality.coveragePercent == 100
    }

    /** The light of some hours: [minutes] measured, the [median] of them in lux, and how many were [above] the most recommended. */
    public data class Stretch(val minutes: Int, val median: Int, val above: Int, val brightest: Minute, val quality: MetricQuality)

    /** Null for the part of which too little was measured. The [quality] is that of the weaker of the two. */
    public data class Night(val evening: Stretch?, val asleep: Stretch?, val quality: MetricQuality)

    /**
     * Those of [minutes] in which the band was measuring on somebody's wrist, oldest first. Its file says nothing of either,
     * so both are read from the numbers.
     *
     * It was measuring in each minute with light or movement. The zeros between two of them were darkness and stillness if
     * they didn't last too long and nobody walked in them; if not, the option was off. It was on the wrist while [asleep],
     * and while moving or a pulse came at least each half an hour: light alone is a band on the table.
     */
    public fun measured(minutes: List<Minute>, asleep: List<Span>): List<Minute> {
        val all = minutes.sortedBy { it.time }
        val sleeps = asleep.apart()
        val measuring = joined(all, { it.light > 0 || it.movement > 0 }) { from, to ->
            val gap = Span(all[from].time, all[to].time)
            gap.seconds <= ASLEEP_SECONDS && gap.seconds - sleeps.sumOf { shared(it, gap) } <= STILL_SECONDS && (from + 1 until to).none { all[it].steps }
        }
        val worn = joined(all, { it.movement > 0 || it.pulse }) { from, to -> all[to].time - all[from].time <= WRIST_SECONDS }
        return all.filterIndexed { i, minute -> measuring[i] && (worn[i] || sleeps.any { minute.time in it.start until it.end }) }
    }

    /** The same time in stretches that share nothing, oldest first. */
    private fun List<Span>.apart(): List<Span> = sortedBy { it.start }.fold(emptyList()) { joined, next ->
        val last = joined.lastOrNull()
        if (last == null || next.start > last.end) joined + next else joined.dropLast(1) + Span(last.start, maxOf(last.end, next.end))
    }

    /** Which of [all] are a [sign], or lie between two signs that [join] says belong together. */
    private inline fun joined(all: List<Minute>, sign: (Minute) -> Boolean, join: (Int, Int) -> Boolean): BooleanArray {
        val inside = BooleanArray(all.size)
        var last = -1
        for (i in all.indices) if (sign(all[i])) {
            inside.fill(true, if (last >= 0 && join(last, i)) last else i, i + 1)
            last = i
        }
        return inside
    }

    /** The day from [from] until [to] as known at [now], of what was [measured]; null when nothing was. */
    public fun day(measured: List<Minute>, from: Long, to: Long, now: Long, asleep: List<Span>): Day? {
        val inside = measured.filter { it.time in from until to }
        val awake = inside.filter { minute -> asleep.none { minute.time in it.start until it.end } }
        val bright = inside.filter { it.light >= BRIGHT_LUX }
        val soFar = Span(from, minOf(now, to))
        val up = soFar.seconds - asleep.apart().sumOf { shared(it, soFar) }
        return Day(
            brightMinutes = bright.size,
            firstBright = bright.minOfOrNull { it.time },
            brightest = inside.maxByOrNull { it.light } ?: return null,
            levels = (0..LEVEL_ENDS.size).map { level -> awake.count { minute -> LEVEL_ENDS.count { minute.light > it } == level } },
            movement = if (awake.isEmpty()) null else awake.map { it.movement }.average().roundToInt(),
            // An evening on the charger takes nothing away from a day.
            quality = quality(awake, minOf(up, DayEffort.VALID_DAY_SECONDS.toLong())),
        )
    }

    private fun quality(inside: List<Minute>, seconds: Long) =
        MetricQuality.of(if (seconds <= 0) 0 else (inside.size * MINUTE * 100 / seconds).toInt(), inside.size)

    /** The light of a night and of the hours before it; null with too little of both. [slept] has each stretch of it, from falling asleep to waking up. */
    public fun night(measured: List<Minute>, slept: List<Span>): Night? {
        val asleepAt = slept.minOf { it.start }
        val evening = stretch(measured, listOf(Span(asleepAt - EVENING_SECONDS, asleepAt)), EVENING_LUX)
        val asleep = stretch(measured, slept, ASLEEP_LUX)
        return MetricQuality.weakest(listOfNotNull(evening?.quality, asleep?.quality))?.let { Night(evening, asleep, it) }
    }

    private fun stretch(measured: List<Minute>, spans: List<Span>, most: Int): Stretch? {
        val inside = measured.filter { minute -> spans.any { minute.time in it.start until it.end } }
        val quality = quality(inside, spans.sumOf { it.seconds })
        if (!quality.usable) return null
        val lux = inside.map { it.light }.sorted()
        return Stretch(inside.size, (lux[(lux.size - 1) / 2] + lux[lux.size / 2]) / 2, lux.count { it > most }, inside.maxBy { it.light }, quality)
    }

    /** The average movement a minute in each of the 24 hours of the clock in [zone], of what was [measured] in a day; null with too little of it. */
    public fun byHour(measured: List<Minute>, zone: ZoneId): List<Int?> {
        val byClock = measured.groupBy({ Instant.ofEpochSecond(it.time).atZone(zone).hour }) { it.movement }
        return List(24) { hour -> byClock[hour]?.takeIf { it.size >= MIN_HOUR_MINUTES }?.average()?.roundToInt() }
    }
}
