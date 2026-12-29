package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.DayLevel
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.PulseQuarters
import java.time.LocalDate
import java.time.ZoneId

/** The pulse of a day against what is usual. */
internal data class PulseLevel(
    /**
     * Awake and not walking, against the same hours of the other days ([PulseQuarters.still]). Null with too few of such hours, and while no
     * more days would tell what is usual in them.
     */
    val still: DayLevel?,
    /** Where about nine in ten of the quarters of each hour fall, asleep and awake: what goes behind the line of the day. */
    val usual: Map<Int, ClosedRange<Double>>,
)

/** Call off the main thread. */
internal object PulseLevels {
    /** What a heart can do. */
    private val SCALE = 30.0..220.0

    /** Of each day from [first] to [last] with enough of it read. */
    fun of(context: Context, store: HealthStore, first: LocalDate, last: LocalDate, zone: ZoneId): Map<LocalDate, PulseLevel> {
        val today = LocalDate.now(zone)
        // A mode that is on reaches as far as today.
        return store.kept(listOf("pulse", first, last, zone, today, UsualChanges.now)) { read(context, store, first, last, today, zone) }
    }

    private fun read(context: Context, store: HealthStore, first: LocalDate, last: LocalDate, today: LocalDate, zone: ZoneId): Map<LocalDate, PulseLevel> {
        val begins = first.minusDays(PersonalRange.WINDOW_DAYS.toLong())
        val from = LocalDayWindow.bounds(begins, zone).first
        val to = LocalDayWindow.bounds(last, zone).second
        val rates = store.minuteHeartRates(from, to)
        val steps = store.minuteSteps(from - (1 + PulseQuarters.STILL_MIN) * 60, to).let { walked -> LongArray(walked.size) { walked[it].first } }
        val workouts = store.workoutsIn(from - PulseQuarters.RESTED_MIN * 60, to).map { Span(it.start, it.end) }
        val still = PulseQuarters.still(rates, steps, store.maybeAsleep(begins, last, today, zone), workouts, zone)
        val all = PulseQuarters.all(rates, workouts, zone)
        val unusual = unusualDays(context)
        val calendar = DaysOffStore.calendar(context)
        fun Map<LocalDate, Map<Int, List<Double>>>.level(day: LocalDate) = DayLevel.of(this, day, unusual, calendar, SCALE)
        return all.keys.filter { it >= first }.mapNotNull { day ->
            all.level(day)?.let { whole -> day to PulseLevel(still.level(day)?.takeIf { it.range != null || it.hours.isEmpty() }, whole.hours) }
        }.toMap()
    }
}

/** Until this hour a day whose night isn't here may still have been slept. */
private const val NOON = 12

/**
 * When the user slept on the days from [first] to [last], and may have slept: taken for time awake, a night that hasn't come, or of which only a part has,
 * would make the pulse of its morning look low.
 */
internal fun HealthStore.maybeAsleep(first: LocalDate, last: LocalDate, today: LocalDate, zone: ZoneId): List<Span> {
    val sleeps = sleeps(LocalDayWindow.bounds(first, zone).first, LocalDayWindow.bounds(last, zone).second)
    val nights = sleeps.byDay(zone).filter { !it.main.nap }.mapTo(HashSet()) { it.date }
    val unknown = generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }
        .filter { it !in nights || (it == today && !nightIsOver(it, zone)) }
        .map { Span(it.atStartOfDay(zone).toEpochSecond(), it.atTime(NOON, 0).atZone(zone).toEpochSecond()) }
    return sleeps.map { Span(it.start, it.end) } + unknown
}
