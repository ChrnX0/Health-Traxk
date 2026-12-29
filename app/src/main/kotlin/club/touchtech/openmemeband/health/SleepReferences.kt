package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.health.SleepDiaryStore.isAtypicalContext
import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.MiddleOfTheNight
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepStageMinutes
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.NightStages
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.discovery.StageRanges
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** How long the user usually sleeps and from when, as every page, notice and the band tell it: by [usualSleep] and [bedtime]. */
internal data class SleepReferences(
    val night: SleepDays.Day<HealthStore.Sleep>,
    /** How long the nights before [night] were, for a day of each kind. Empty until there are enough of them. */
    private val lengths: Map<DayKind, PersonalRange>,
    /** When they began, for a day of each kind. */
    private val bedtimes: Map<DayKind, SleepTiming>,
    private val calendar: WorkCalendar,
) {
    val date: LocalDate get() = night.date
    val usual: PersonalRange? get() = usualBefore(date)
    val timing: SleepTiming? get() = bedtimeBefore(date)

    /** How long the sleep that ends on [day] usually is. */
    fun usualBefore(day: LocalDate): PersonalRange? = lengths[calendar.kind(day)]

    /** When it usually begins, for the most part on the evening before. */
    fun bedtimeBefore(day: LocalDate): SleepTiming? = bedtimes[calendar.kind(day)]

    /** What is known of the kinds of day that have enough nights of their own, or else of every night. */
    val learned: List<PersonalRange> get() = lengths.values.known { it.of }
    val learnedBedtimes: List<SleepTiming> get() = bedtimes.values.known { it.of }

    private fun <T> Collection<T>.known(of: (T) -> DayKind?): List<T> = filter { of(it) != null }.ifEmpty { take(1) }

    /** Slept in all the night's stretches; null when that isn't known. */
    val sleptMinutes: Int? get() = night.sleptMinutes

    companion object {
        /** Days before a night that say when the user usually goes to bed. */
        const val DAYS = 14L

        /** The references for the latest night, or null without one in the last two weeks. */
        fun latest(context: Context, store: HealthStore, now: Long = System.currentTimeMillis() / 1000L): SleepReferences? {
            // The latest night can be some days old, and its references are the ones before it, not before today.
            val nights = store.sleeps(now - (DAYS + PersonalRange.WINDOW_DAYS + 3) * 86_400L, now + 86_400L).byDay(ZoneId.systemDefault())
            val latest = nights.filter { !it.main.nap && it.main.end > now - (DAYS + 2) * 86_400L }.maxByOrNull { it.main.start } ?: return null
            val unusual = unusualDays(context)
            val calendar = DaysOffStore.calendar(context)
            val before = nights.usualBefore(latest.date, unusual)
            fun <T> each(usual: (DayKind) -> T?): Map<DayKind, T> = DayKind.entries.mapNotNull { kind -> usual(kind)?.let { kind to it } }.toMap()
            return SleepReferences(
                latest, each { nights.usualSleep(latest.date, unusual, calendar, it) }, each { before.bedtime(it, calendar) }, calendar,
            )
        }
    }
}

/**
 * How long the user usually slept as of the morning of [date], by the same account as every other number of the night: before a day of its [kind],
 * of work or off. These have to reach [PersonalRange.WINDOW_DAYS] back.
 */
internal fun List<SleepDays.Day<HealthStore.Sleep>>.usualSleep(
    date: LocalDate, unusual: Set<Long>, calendar: WorkCalendar, kind: DayKind = calendar.kind(date),
): PersonalRange? = PersonalRange.before(
    NightMetric.SLEEP_MINUTES,
    mapNotNull { day -> day.sleptMinutes?.let { Reading(day.date.toEpochDay(), it.toDouble()) } },
    date.toEpochDay(),
    unusual = unusual,
    calendar = calendar,
    kind = kind,
)

/** How long each stage lasted, by the day the night ended on. */
internal fun List<SleepDays.Day<HealthStore.Sleep>>.stages(): Map<Long, SleepStageMinutes> =
    mapNotNull { day -> day.stageMinutes?.let { day.date.toEpochDay() to it } }.toMap()

/** The stages of [night] beside what is usual in one as long, by the same account as [NightHistory.stagesOf]. These have to reach as far back as for [usualSleep]. */
internal fun List<SleepDays.Day<HealthStore.Sleep>>.stagesOf(night: SleepDays.Day<HealthStore.Sleep>, unusual: Set<Long>): NightStages? {
    val minutes = night.stageMinutes ?: return null
    val before = filter { it.date < night.date && it.date >= night.date.minusDays(PersonalRange.WINDOW_DAYS.toLong()) }
    return NightStages(minutes, StageRanges.before(before.stages(), night.date.toEpochDay(), minutes, unusual))
}

/** The nights that say when the user usually goes to bed: the two weeks before [date], but for naps and the [unusual] days. */
internal fun List<SleepDays.Day<HealthStore.Sleep>>.usualBefore(date: LocalDate, unusual: Set<Long>): List<SleepDays.Day<HealthStore.Sleep>> {
    val from = date.minusDays(SleepReferences.DAYS)
    return filter { !it.main.nap && it.date >= from && it.date < date && it.date.toEpochDay() !in unusual }
}

/** These nights without those of the [unusual] days, by the rule of everything that says what is usual, see [PersonalRange.ordinaryDays]. */
internal fun List<SleepDays.Day<HealthStore.Sleep>>.ordinary(unusual: Set<Long>): List<SleepDays.Day<HealthStore.Sleep>> {
    val days = PersonalRange.ordinaryDays(mapTo(HashSet()) { it.date.toEpochDay() }, unusual)
    return filter { it.date.toEpochDay() in days }
}

/** When the user goes to bed before a day of this [kind], by these nights: the ones of [usualBefore]. */
internal fun List<SleepDays.Day<HealthStore.Sleep>>.bedtime(kind: DayKind, calendar: WorkCalendar): SleepTiming? =
    SleepTiming.before(kind, map { it.date to SleepTiming.localMinute(it.first.start, it.first.tz) }, calendar)

private fun List<SleepDays.Day<HealthStore.Sleep>>.wakingUp(kind: DayKind, calendar: WorkCalendar): SleepTiming? =
    SleepTiming.before(kind, map { it.date to SleepTiming.localMinute(it.last.end, it.last.tz) }, calendar)

/** Whether the user mostly goes back to sleep after a look at the phone [now], see [MiddleOfTheNight]. */
internal fun HealthStore.inTheMiddleOfTheNight(context: Context, now: ZonedDateTime = ZonedDateTime.now()): Boolean {
    val morning = morningAfter(now)
    val until = now.toEpochSecond()
    val nights = sleeps(until - (SleepReferences.DAYS + 2) * 86_400L, until).byDay(now.zone).usualBefore(morning, unusualDays(context))
    val calendar = DaysOffStore.calendar(context)
    val kind = calendar.kind(morning)
    val minute = now.hour * 60 + now.minute
    val bedtime = nights.bedtime(kind, calendar) ?: return MiddleOfTheNight.contains(minute)
    val wake = nights.wakingUp(kind, calendar) ?: return MiddleOfTheNight.contains(minute)
    return MiddleOfTheNight.contains(minute, bedtime.typicalMinute, wake.typicalMinute)
}

/**
 * When the user mostly gets up, in minutes of the day, by the nights of the last two weeks with the last one among them. Null while they are too
 * few to tell. Workdays and days off together, for what happens at the same hour on both.
 */
internal fun HealthStore.usualWakingUp(context: Context, now: ZonedDateTime = ZonedDateTime.now()): Int? {
    val until = now.toEpochSecond()
    val nights = sleeps(until - (SleepReferences.DAYS + 2) * 86_400L, until).byDay(now.zone).usualBefore(now.toLocalDate().plusDays(1), unusualDays(context))
    return SleepTiming.from(nights.map { SleepTiming.localMinute(it.last.end, it.last.tz) })?.typicalMinute
}

/** The day on which the night around [now] ends: from noon on that is tomorrow. */
internal fun morningAfter(now: ZonedDateTime): LocalDate = now.plusHours(12).toLocalDate()

/** The mornings, in epoch days, the user said weren't ordinary: in the sleep diary, or by a life mode such as a trip. */
internal fun unusualDays(context: Context): Set<Long> =
    SleepDiaryStore.all(context).filterValues { it.isAtypicalContext() }.keys + LifeModeStore.factors(context).keys

/** Why each of the [unusualDays] is one: the keys of [SleepDiaryStore.Factor] that say so. */
internal fun whyUnusual(context: Context): Map<Long, Set<String>> {
    val diary = SleepDiaryStore.all(context)
    val modes = LifeModeStore.factors(context)
    return unusualDays(context).associateWith { day -> diary[day]?.factors.orEmpty().intersect(SleepDiaryStore.ATYPICAL_KEYS) + modes[day].orEmpty() }
}

/** Counts all the user says that changes what is usual: of a day, in the diary or by a life mode, and on which days they work. */
internal object UsualChanges {
    private val said = listOf(SleepDiaryStore.changes, LifeModeStore.changes, WorkWeekStore.changes, DaysOffStore.changes)
    val flow: Flow<Long> = combine(said) { it.sum() }
    val now: Long get() = said.sumOf { it.value }
}
