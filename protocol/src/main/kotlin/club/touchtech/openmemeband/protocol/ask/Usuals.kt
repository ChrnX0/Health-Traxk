package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.DayPace
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.SleepStageMinutes
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.activity.usualOf
import club.touchtech.openmemeband.protocol.discovery.DayNumbers
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Position
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.discovery.position
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

/** What is usual for the user, by the account that the page of each number has: two pages that disagreed about it would both be worth nothing. */
internal class Usuals(private val history: History) {
    private val data get() = history.data
    private val calendar: WorkCalendar get() = data.calendar ?: WorkCalendar(emptySet())

    /** Where a [day] of [track] lies against what was usual on it. Null with too few days before it. */
    fun place(track: Track, day: Day): Position? = of(track, day.day, day)?.place

    /** What was usual on the morning of [day], and where the number [there] lies. Null with too few days before it, and for what has no usual. */
    fun of(track: Track, day: Long, there: Day? = null): Normal? {
        val key = track.key ?: return null
        val metric = METRICS[key]
        val stage = STAGES[key]
        return when {
            metric != null -> nights(track, metric, day)?.usual(metric, day)?.let {
                val wide = tooWide(metric, it, NIGHT_WIDEST)
                Normal(Amount(it.low), Amount(it.high), of = it.of, place = there?.takeUnless { wide }?.let { d -> it.position(d.value) }, wide = wide)
            }
            stage != null -> stages(track.app(there), day - PersonalRange.WINDOW_DAYS, day).stagesOf(day)?.let { night ->
                night.usual[stage]?.let { Normal(Amount(it.first.toDouble()), Amount(it.last.toDouble()), place = night.position(stage).takeIf { there != null }) }
            }
            key == "steps" -> steps(track, day, there)
            key == "standing" -> usualOf(before(track, day).associate { it.date to it.value.roundToInt() }, calendar.kind(LocalDate.ofEpochDay(day)), calendar)?.let { Normal(null, null, it.value.toDouble(), it.of) }
            track.kind.clock -> timing(track, day, there)
            key in OF_THE_HOURS -> ofTheHours(key, day)
            track.none -> null
            else -> range(track, day, there)
        }
    }

    private val hours = HashMap<Pair<String, Long>, Map<Long, Normal>>()

    /** Whoever has these reads all minutes of the weeks before for it, so that they are asked for many days at once, and only once. */
    private fun ofTheHours(key: String, day: Long): Normal? {
        val first = Math.floorDiv(day, AT_ONCE) * AT_ONCE
        return hours.getOrPut(key to first) { data.normals(key, first, minOf(first + AT_ONCE - 1, history.today)).orEmpty() }[day]
    }

    /** What is usual for the average of the [days], the first of which is [first], as its page has it: only the numbers of the night have such an account. */
    fun ofAverage(track: Track, days: List<Day>, first: Long): Normal? {
        val last = days.lastOrNull()?.day ?: return null
        val average = track.average(days)?.value ?: return null
        METRICS[track.key]?.let { metric ->
            val usual = nights(track, metric, first, last)?.usualAverage(metric, first, last) ?: return null
            val wide = tooWide(metric, usual, AVERAGE_WIDEST)
            return Normal(Amount(usual.low), Amount(usual.high), place = usual.position(average).takeUnless { wide }, average = true, wide = wide)
        }
        val stage = STAGES[track.key] ?: return null
        val of = stages(track.app(days.last()), first - PersonalRange.WINDOW_DAYS, last).averageStages(first, last) ?: return null
        return of.usual[stage]?.let { Normal(Amount(it.first.toDouble()), Amount(it.last.toDouble()), place = it.position(average.roundToInt()), average = true) }
    }

    /**
     * Whether the time asleep has a range so wide that almost any night would lie in it, and "within your usual" would say nothing. It comes of nights
     * that differ a lot, or of few of them.
     */
    private fun tooWide(metric: NightMetric, usual: PersonalRange, widest: Int): Boolean = metric == NightMetric.SLEEP_MINUTES && usual.high - usual.low > widest

    /** The days before [day] that say what is usual on it. */
    private fun before(track: Track, day: Long): List<Day> {
        val days = track.days(day - PersonalRange.WINDOW_DAYS, day - 1)
        val ordinary = PersonalRange.ordinaryDays(days.mapTo(HashSet()) { it.day }, data.unusual)
        return days.filter { it.day in ordinary }
    }

    private fun Track.app(day: Day?): String? = if (day != null) day.app else newest(history.today)?.app

    private fun nights(track: Track, metric: NightMetric, first: Long, last: Long = first): NightHistory? {
        val days = track.days(first - PersonalRange.WINDOW_DAYS, last).map { Reading(it.day, it.value, it.source) }
        return if (days.isEmpty()) null else NightHistory(mapOf(metric to days), emptyList(), emptyMap(), emptyList(), data.unusual, data.calendar)
    }

    private fun stages(app: String?, first: Long, last: Long): NightHistory {
        fun of(key: String) = history.number(key).days(first, last).filter { it.app == app }.associate { it.day to it.value.roundToInt() }
        val all = STAGES.entries.associate { (key, stage) -> stage to of(key) }
        val days = all.values.flatMapTo(sortedSetOf()) { it.keys }
        fun minutes(stage: SleepStage, day: Long) = all.getValue(stage)[day]
        val stages = days.associateWith { SleepStageMinutes(minutes(SleepStage.DEEP, it), minutes(SleepStage.LIGHT, it), minutes(SleepStage.REM, it), minutes(SleepStage.AWAKE, it)) }
        return NightHistory(emptyMap(), emptyList(), emptyMap(), emptyList(), data.unusual, data.calendar, stages)
    }

    /** The middle half of the days, from the weeks before the one the day is in, as the ribbon has it. */
    private fun steps(track: Track, day: Long, there: Day?): Normal? {
        val anchor = day - Math.floorMod(day, 7L)
        val totals = track.days(anchor - PersonalRange.WINDOW_DAYS, anchor - 1).associate { it.date to it.value.roundToInt() }
        val usual = DayPace.of(emptyList(), ZoneOffset.UTC, totals, data.unusual, calendar).usual(WHOLE_DAY, LocalDate.ofEpochDay(day)) ?: return null
        // Today's aren't all there yet.
        val place = there?.takeIf { day != history.today }?.let { if (it.value < usual.low) Position.BELOW else if (it.value > usual.high) Position.ABOVE else Position.WITHIN }
        return Normal(Amount(usual.low), Amount(usual.high), usual.typical, usual.of, place)
    }

    /** A bedtime goes by two weeks alone, and lies outside from half an hour off. */
    private fun timing(track: Track, day: Long, there: Day?): Normal? {
        val nights = track.days(day - TIMING_DAYS, day - 1).filter { it.day !in data.unusual }.map { it.date to it.value.roundToInt() }
        val usual = SleepTiming.before(calendar.kind(LocalDate.ofEpochDay(day)), nights, calendar) ?: return null
        val margin = maxOf(CLOSE_MINUTES, usual.usualDeviationMinutes)
        val off = there?.let { usual.difference(it.value.roundToInt()) }
        val place = off?.let { if (abs(it) < margin) Position.WITHIN else if (it > 0) Position.ABOVE else Position.BELOW }
        fun minute(apart: Int) = Amount((usual.typicalMinute + apart).mod(WHOLE_DAY).toDouble())
        return Normal(minute(-margin), minute(margin), usual.typicalMinute.toDouble(), usual.of, place)
    }

    private fun range(track: Track, day: Long, there: Day?): Normal? {
        val known = before(track, day)
        val step = (DayNumbers.least(track.number.noticeable, known.map { it.value }) ?: 0.0) / 2
        fun of(value: (Day) -> Double) = PersonalRange.rangeOf(known.map(value), step)
        val range = of { it.value } ?: return null
        val lower = if (known.all { it.lower != null }) of { it.lower!! } else null
        // A day has a whole number of times.
        fun told(value: Double) = AskNumbers.written(track.key, value.coerceAtLeast(0.0)).let { if (track.kind.unit == Measure.TIMES) round(it) else it }
        val low = Amount(told(range.start), lower?.let { told(it.start) })
        val high = Amount(told(range.endInclusive), lower?.let { told(it.endInclusive) })
        val place = there?.takeIf { !track.wholeDay || day != history.today }?.let { d ->
            val value = told(d.value)
            if (value < low.value) Position.BELOW else if (value > high.value) Position.ABOVE else Position.WITHIN
        }
        return Normal(low, high, place = place)
    }

    /** What is usual on a day of each kind, seen from today, or only once where the two are alike or nobody told on which days they work. */
    fun now(track: Track): List<Normal> {
        // How much of a stage is usual goes by how long the night is: one as long as the last.
        if (track.key in STAGES) return listOfNotNull(track.newest(history.today)?.let { of(track, it.day, it) }?.copy(place = null))
        val kinds = data.calendar ?: return listOfNotNull(of(track, history.today)?.copy(place = null))
        val next = DayKind.entries.mapNotNull { kind -> (0L until 7).map { history.today + it }.firstOrNull { kinds.kind(LocalDate.ofEpochDay(it)) == kind } }
        val told = next.mapNotNull { day -> of(track, day)?.copy(place = null) }
        return if (told.any { it.of == null } || told.map { it.copy(of = null) }.distinct().size == 1) listOfNotNull(of(track, history.today)?.copy(place = null)) else told
    }

    /** The usual [normal] with the place of what somebody [asked] about, as it is written. */
    fun placed(track: Track, normal: Normal, asked: Amount): Normal {
        val (low, high) = (normal.low ?: return normal) to (normal.high ?: return normal)
        if (normal.wide) return normal
        fun place(value: Double, low: Double, high: Double) = if (value < low) Position.BELOW else if (value > high) Position.ABOVE else Position.WITHIN
        fun told(value: Double) = AskNumbers.written(track.key, value).let(track::place)
        val upper = place(told(asked.value), told(low.value), told(high.value))
        val lower = if (asked.lower != null && low.lower != null && high.lower != null) place(asked.lower, told(low.lower), told(high.lower)) else Position.WITHIN
        return normal.copy(place = if (upper != Position.WITHIN) upper else lower)
    }

    private companion object {
        val METRICS = mapOf(
            "sleep" to NightMetric.SLEEP_MINUTES, "resting_hr" to NightMetric.RESTING_HR, "hrv" to NightMetric.HRV,
            "spo2" to NightMetric.SPO2, "breathing" to NightMetric.BREATHING,
        )
        val STAGES = mapOf("deep" to SleepStage.DEEP, "light" to SleepStage.LIGHT, "rem" to SleepStage.REM, "awake" to SleepStage.AWAKE)

        /** Read all day long: they move with the hours they were read in, which only who has the data knows. */
        val OF_THE_HOURS = setOf("stress", "heart_rate")
        const val AT_ONCE = 64L
        const val WHOLE_DAY = 1440

        /** Minutes from end to end: one night of most people moves some hours, an average of several much less. */
        const val NIGHT_WIDEST = 6 * 60
        const val AVERAGE_WIDEST = 4 * 60
        const val TIMING_DAYS = 14L

        /** As the page of the sleep has it. */
        const val CLOSE_MINUTES = 30
    }
}
