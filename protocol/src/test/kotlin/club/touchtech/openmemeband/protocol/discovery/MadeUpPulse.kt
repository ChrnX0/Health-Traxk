package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.HeartRates
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.data.Span
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.random.asJavaRandom

/**
 * The pulse of somebody who is up from 7:00 to 23:00, from a Monday on. It is highest at 15:00. With [chance] some days, some hours and every minute are odd: an hour
 * lies as far from the same hour of other days as in real people, 6.7 beats a minute (docs/motor-de-descobertas.md). Without it every day is the same.
 */
internal class MadeUpPulse(val days: Int, private val chance: Random? = null, val first: LocalDate = LocalDate.of(2026, 8, 3)) {
    val zone: ZoneId = ZoneId.of("America/Sao_Paulo")
    val calendar = WorkCalendar(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))
    val steps = ArrayList<Pair<Long, Int>>()
    val workouts = ArrayList<Span>()
    private val from = first.atStartOfDay(zone).toEpochSecond()
    private val bpm = DoubleArray(days * 1440) { Double.NaN }

    init {
        val luck = chance?.asJavaRandom()
        var day = 0.0
        var hours = 0.0
        val fades = exp(-1 / 150.0)
        for (i in bpm.indices) {
            val minute = i % 1440
            if (luck != null && minute == 0) day = 0.3 * day + sqrt(1 - 0.3 * 0.3) * 3.5 * luck.nextGaussian()
            if (luck != null) hours = fades * hours + sqrt(1 - fades * fades) * 6 * luck.nextGaussian()
            if (minute in 7 * 60 until 23 * 60) bpm[i] = common(minute) + day + hours + 4 * (luck?.nextGaussian() ?: 0.0)
        }
    }

    /** What every day has at a [minute]: 60 in the morning and at night, and 76 at 15:00. */
    private fun common(minute: Int) = 60 + 16 * (1 - kotlin.math.abs(minute - 15 * 60) / 480.0)

    fun date(day: Int): LocalDate = first.plusDays(day.toLong())
    fun at(day: Int, time: String): Long = date(day).atTime(LocalTime.parse(time)).atZone(zone).toEpochSecond()
    fun span(day: Int, start: String, end: String): Span = Span(at(day, start), at(if (end > start) day else day + 1, end))

    /** The minutes of these [moments] have so many beats [more]. */
    fun raise(moments: List<Span>, more: Double) = apply {
        for (span in moments) for (minute in minutes(span)) bpm[minute] += more
    }

    /** The band was off the wrist. */
    fun lose(span: Span) = apply { for (minute in minutes(span)) bpm[minute] = Double.NaN }

    /** Walks at [pace] steps a minute, which raise the pulse as those of most people do. */
    fun walk(moments: List<Span>, pace: Int) = apply {
        val walked = DoubleArray(bpm.size)
        for (span in moments) for (minute in minutes(span)) {
            walked[minute] = pace / 100.0
            steps += from + minute * 60L to pace
        }
        steps.sortBy { it.first }
        var quick = 0.0
        var slow = 0.0
        for (i in bpm.indices) {
            quick += (1 - exp(-1 / 2.0)) * (walked[i] - quick)
            slow += (1 - exp(-1 / 45.0)) * (walked[i] - slow)
            bpm[i] += 30 * quick + 31 * slow
        }
    }

    fun train(span: Span) = apply { workouts += span }

    private fun minutes(span: Span) = ((span.start - from) / 60).toInt() until ((span.end - from) / 60).toInt()

    /** The band reads it only [every] so many minutes, and [first] that many minutes into each day. */
    fun pulse(every: Int = 1, first: (day: Int) -> Int = { 0 }): PulseWithoutSteps = PulseWithoutSteps.of(
        HeartRates.of(bpm.withIndex().filter { (i, pulse) -> !pulse.isNaN() && i % every == first(i / 1440) % every }.map { (i, pulse) -> from + i * 60L to pulse.roundToInt() }),
        steps, emptyList(), workouts, zone,
    )

    fun of(things: Map<String, List<Span>>, unusual: Set<LocalDate> = emptySet(), every: Int = 1, group: (String) -> Any? = { null }): Map<String, HeartMovers.Found> =
        HeartMovers.of(pulse(every), things, unusual.mapTo(HashSet()) { it.toEpochDay() }, calendar, group)

    fun of(moments: List<Span>, unusual: Set<LocalDate> = emptySet(), every: Int = 1): HeartMovers.Found = of(mapOf("it" to moments), unusual, every).getValue("it")

    fun along(things: Map<String, List<Span>>, one: String, unusual: Set<LocalDate> = emptySet()): List<Pair<String, Double>> =
        HeartMovers.along(pulse(), things, one, unusual.mapTo(HashSet()) { it.toEpochDay() }, calendar)

    fun course(moments: List<Span>, every: Int = 1): HeartMovers.Course = HeartMovers.course(pulse(every), moments, emptySet(), calendar)
}
