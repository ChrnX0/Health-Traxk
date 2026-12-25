package club.touchtech.openmemeband.ui.today

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.Counted
import club.touchtech.openmemeband.health.DiscoveryHistory
import club.touchtech.openmemeband.health.PulseLevel
import club.touchtech.openmemeband.health.PulseLevels
import club.touchtech.openmemeband.health.StandingCalc
import club.touchtech.openmemeband.health.StressLevels
import club.touchtech.openmemeband.health.UsualChanges
import club.touchtech.openmemeband.health.aggregates
import club.touchtech.openmemeband.health.alerts
import club.touchtech.openmemeband.health.summariesByDay
import club.touchtech.openmemeband.protocol.activity.AlertEpisode
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.StandingDay
import club.touchtech.openmemeband.protocol.discovery.DayLevel
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * What a metric detail screen shows: one day, one calendar week or one calendar month. Each is a
 * pager: the last page is the period holding today, so you can't swipe past it.
 */
enum class Period(val pages: Int) {
    DAY(3_650),
    WEEK(522),
    MONTH(120),
    ;

    val last: Int get() = pages - 1

    /** The first day of the period holding [date]. */
    fun startOf(date: LocalDate, firstDay: DayOfWeek = firstDayOfWeek()): LocalDate = when (this) {
        DAY -> date
        WEEK -> date.with(TemporalAdjusters.previousOrSame(firstDay))
        MONTH -> date.withDayOfMonth(1)
    }

    /** The last day of the period that starts on [start]. */
    fun endOf(start: LocalDate): LocalDate = when (this) {
        DAY -> start
        WEEK -> start.plusDays(6)
        MONTH -> start.plusMonths(1).minusDays(1)
    }

    fun shift(start: LocalDate, by: Long): LocalDate = when (this) {
        DAY -> start.plusDays(by)
        WEEK -> start.plusWeeks(by)
        MONTH -> start.plusMonths(by)
    }

    /** The pager page of the period holding [date]; today's period is the last page. */
    fun pageOf(date: LocalDate, today: LocalDate, firstDay: DayOfWeek = firstDayOfWeek()): Int {
        val back = when (this) {
            DAY -> ChronoUnit.DAYS.between(date, today)
            WEEK -> ChronoUnit.WEEKS.between(startOf(date, firstDay), startOf(today, firstDay))
            MONTH -> ChronoUnit.MONTHS.between(startOf(date), startOf(today))
        }
        return (last - back).toInt().coerceIn(0, last)
    }

    /** The first day of the period on [page]. */
    fun startAt(page: Int, today: LocalDate, firstDay: DayOfWeek = firstDayOfWeek()): LocalDate =
        shift(startOf(today, firstDay), -(last - page).toLong())

    companion object {
        /** The week starts on the phone's locale's first day, as the "This week" card does. */
        fun firstDayOfWeek(): DayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek
    }
}

/** One day in a week or month view; every value is null where nothing was recorded. */
data class PeriodDay(
    val date: LocalDate,
    /** After today: nothing can be there yet. */
    val future: Boolean,
    val steps: Int?,
    val activeKcal: Int?,
    val distanceM: Int?,
    val restingHr: Int?,
    val avgHr: Int?,
    val minHr: Int?,
    val maxHr: Int?,
    val avgStress: Int?,
    val avgSpo2: Int?,
    val minSpo2: Int?,
    /** The most body energy the day got to, and the least it was left with. */
    val maxEnergy: Int?,
    val minEnergy: Int?,
    /** Resolved steps & active-calorie context used when overlaying live counters. */
    val activity: DailyTotals.DailyActivity = DailyTotals.DailyActivity(steps, activeKcal),
    /** Hours on one's feet, and which they were where that is known. */
    val standingHours: Int? = null,
    val standing: StandingDay? = null,
    /** What the band noticed by itself, on the day it began. */
    val alerts: List<AlertEpisode> = emptyList(),
) {
    /** The day with what the band counted since the last sync, and the pulses heard live in it. */
    fun withLive(live: RealtimeStats, counted: Counted?): PeriodDay {
        val now = activity.withLive(live)
        val stood = listOfNotNull(standingHours, live.standingHours).maxOrNull()
        return copy(
            steps = now.steps,
            activeKcal = now.activeKcal,
            activity = now,
            minHr = if (counted != null) counted.low(minHr) else minHr,
            maxHr = if (counted != null) counted.high(maxHr) else maxHr,
            standingHours = stood,
            standing = if ((stood ?: 0) > (standingHours ?: 0)) standing?.behind() else standing,
        )
    }
}

/** A week or a month of [PeriodDay]s, first day first. */
data class PeriodData(val period: Period, val start: LocalDate, val days: List<PeriodDay>) {
    val end: LocalDate get() = period.endOf(start)

    /** Days up to today. */
    val past: List<PeriodDay> get() = days.filter { !it.future }

    fun average(pick: (PeriodDay) -> Int?): Int? = days.mapNotNull(pick).takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() }

    fun total(pick: (PeriodDay) -> Int?): Int? = days.mapNotNull(pick).takeIf { it.isNotEmpty() }?.sum()
}

/** What the nights of a week or a month gave of one number, each with what was usual on its morning, and what was [usual] for their average. */
internal class Vitals(val days: Map<LocalDate, Vital>, val usual: PersonalRange?)

/**
 * Loads weeks and months for the metric detail screens straight from the health store, which adds up
 * the days itself: a month is 40,000 minutes. Results are cached per period and reloaded only when
 * the store changes.
 */
class PeriodViewModel(application: Application) : AndroidViewModel(application) {
    private val store = application.features.health.store
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** [today] is part of it: past midnight, what was the future is not any more. */
    private data class Key(val period: Period, val start: LocalDate, val today: LocalDate = LocalDate.now())

    /** (store version it was loaded at, data); least recently used dropped past [CACHE]. */
    private val cache = object : LinkedHashMap<Key, Pair<Long, PeriodData>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Pair<Long, PeriodData>>?) = size > CACHE
    }

    /** What's cached for the period, possibly from before the last sync; null if never loaded. */
    fun cached(period: Period, start: LocalDate): PeriodData? = synchronized(cache) { cache[Key(period, start)]?.second }

    /** The period, reloaded whenever the store changes. */
    fun data(period: Period, start: LocalDate): Flow<PeriodData> {
        val key = Key(period, start)
        return store.changes.map { version ->
            synchronized(cache) { cache[key] }?.takeIf { it.first == version }?.second
                ?: load(period, start).also { synchronized(cache) { cache[key] = version to it } }
        }.flowOn(Dispatchers.IO)
    }

    /** What the nights of the period gave of [metric]; again when a night, a marked day or a day off changes. */
    internal fun vitals(metric: NightMetric, period: Period, start: LocalDate): Flow<Vitals> = combine(store.changes, UsualChanges.flow) { _, _ ->
        val last = minOf(period.endOf(start), LocalDate.now())
        val nights = DiscoveryHistory.upTo(getApplication(), store, last, zone, first = start)
        Vitals(
            generateSequence(start) { it.plusDays(1) }.takeWhile { it <= last }.mapNotNull { date ->
                nights.reading(metric, date.toEpochDay())?.let { date to Vital(metric, it.value, nights.usual(metric, it.day)) }
            }.toMap(),
            nights.usualAverage(metric, start.toEpochDay(), last.toEpochDay()),
        )
    }.flowOn(Dispatchers.IO)

    /** The stress of each day of the period against what is usual in the hours it was read in; again when a reading, a marked day or a day off changes. */
    internal fun stress(period: Period, start: LocalDate): Flow<Map<LocalDate, DayLevel>> = combine(store.changes, UsualChanges.flow) { _, _ ->
        StressLevels.of(getApplication(), store, start, minOf(period.endOf(start), LocalDate.now()), zone)
    }.flowOn(Dispatchers.IO)

    /** The pulse of each day of the period against what is usual; again when a reading, a night, a marked day or a day off changes. */
    internal fun pulse(period: Period, start: LocalDate): Flow<Map<LocalDate, PulseLevel>> = combine(store.changes, UsualChanges.flow) { _, _ ->
        PulseLevels.of(getApplication(), store, start, minOf(period.endOf(start), LocalDate.now()), zone)
    }.flowOn(Dispatchers.IO)

    private fun start(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()

    private fun dayOf(time: Long): LocalDate = Instant.ofEpochSecond(time).atZone(zone).toLocalDate()

    private fun load(period: Period, first: LocalDate): PeriodData {
        val today = LocalDate.now()
        val dates = generateSequence(first) { it.plusDays(1) }.takeWhile { it <= period.endOf(first) }.toList()
        val known = dates.filter { it <= today }
        val measured = store.aggregates(known, zone)
        val summaries = if (known.isEmpty()) emptyMap() else store.summariesByDay(known.first(), known.last())
        val alerts = if (known.isEmpty()) emptyMap() else store.alerts(start(known.first()), start(known.last().plusDays(1))).groupBy { dayOf(it.start) }
        val standing = StandingCalc.days(store, first, known.size, zone, Instant.now().epochSecond)
        val days = dates.mapIndexed { i, date ->
            if (date > today) return@mapIndexed PeriodDay(date, true, null, null, null, null, null, null, null, null, null, null, null, null)
            val m = measured[i]
            val s = summaries[date]
            val activity = DailyTotals.resolve(m.steps, m.activeKcal, m.activeKcalFloor, s?.toSummaryCounters())
            PeriodDay(
                date = date,
                future = false,
                steps = activity.steps,
                activeKcal = activity.activeKcal,
                distanceM = m.distance,
                restingHr = s?.restingHr,
                avgHr = s?.avgHr ?: m.avgHr,
                // The band's summary also counts the minutes that never arrived, and the readings can be newer than it.
                minHr = listOfNotNull(s?.minHr?.takeIf { it > 0 }, m.minHr).minOrNull(),
                maxHr = listOfNotNull(s?.maxHr?.takeIf { it > 0 }, m.maxHr).maxOrNull(),
                avgStress = s?.avgStress ?: m.avgStress,
                avgSpo2 = s?.avgSpo2 ?: m.avgSpo2,
                minSpo2 = listOfNotNull(s?.minSpo2?.takeIf { it > 0 }, m.minSpo2).minOrNull(),
                maxEnergy = m.maxEnergy,
                minEnergy = m.minEnergy,
                activity = activity,
                standingHours = standing[i].count,
                standing = standing[i].hours,
                alerts = alerts[date].orEmpty(),
            )
        }
        return PeriodData(period, first, days)
    }

    private companion object {
        const val CACHE = 24
    }
}
