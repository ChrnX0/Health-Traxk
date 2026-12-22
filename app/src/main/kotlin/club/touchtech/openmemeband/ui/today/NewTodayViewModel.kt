package club.touchtech.openmemeband.ui.today

import android.app.AlarmManager
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.DiscoveryHistory
import club.touchtech.openmemeband.health.TrainingPlanStore
import club.touchtech.openmemeband.health.minutes
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.stages
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.protocol.activity.DayAhead
import club.touchtech.openmemeband.protocol.activity.DayPace
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.protocol.activity.TodayStory
import club.touchtech.openmemeband.protocol.activity.TrainingPlan
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.ui.health.DayCache
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One of last night's numbers with what is usual for this person, null until there are enough nights. */
internal data class Vital(val metric: NightMetric, val value: Double, val range: PersonalRange?) {
    val position: PersonalRange.Position? get() = range?.position(value)
}

/** Everything the new Today shows of one day, but the steps, which may still be counting. */
internal data class TodayPage(
    val date: LocalDate,
    val facts: TodayStory.Facts,
    val vitals: List<Vital>,
    /** Nights with a length before this one, towards the [PersonalRange.MIN_NIGHTS] a normal needs. */
    val nights: Int,
    val ribbon: DayRibbon.Day,
    /** Sport code by start, of recorded workouts. */
    val sports: Map<Long, Int>,
    val ahead: List<DayAhead.Item>,
    val pace: DayPace,
    /** The band alarm among [ahead]; null when the next one is the phone's. */
    val bandAlarm: BandAlarm?,
    val calendar: Boolean,
) {
    /** The night's number furthest from its usual, if one is outside it. */
    val odd: Vital? get() = vitals
        .filter { it.metric != NightMetric.SLEEP_MINUTES && it.position != null && it.position != PersonalRange.Position.WITHIN }
        .maxByOrNull { abs(it.range!!.deviation(it.value)) }
}

internal class NewTodayViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val store = hub.health.store
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val version = MutableStateFlow(0L)
    private val pages = DayCache(version, ::load)

    init {
        viewModelScope.launch {
            merge(store.changes.drop(1), hub.alarms.book.drop(1), TrainingPlanStore.changes.drop(1)).collect { refresh() }
        }
    }

    /** Something outside the store changed, such as the calendar permission. */
    fun refresh() = version.update { it + 1 }

    fun page(date: LocalDate): Flow<TodayPage> = pages.flow(date)

    fun cached(date: LocalDate): TodayPage? = pages.cached(date)

    private class History(val anchor: LocalDate, val version: Long, val normal: DayRibbon.Normal, val pace: DayPace)

    private val histories = ArrayDeque<History>()

    /**
     * The weeks before the one [date] is in: moving a day over keeps the same normal, so days next to each
     * other are coloured by the same measure and only one in seven steps has to read it again.
     */
    private fun history(date: LocalDate): History {
        val anchor = date.minusDays(Math.floorMod(date.toEpochDay(), 7L))
        val now = version.value
        synchronized(histories) { histories.firstOrNull { it.anchor == anchor && it.version == now } }?.let { return it }
        val from = LocalDayWindow.bounds(anchor.minusDays(HISTORY_DAYS), zone).first
        val to = LocalDayWindow.bounds(anchor, zone).first
        val readings = readings(from, to)
        val normal = DayRibbon.normal(readings, nights(from, to), store.workoutsIn(from, to).map { DayRibbon.Span(it.start, it.end) }, zone)
        return History(anchor, now, normal, DayPace.of(readings, zone)).also {
            synchronized(histories) {
                histories.addFirst(it)
                while (histories.size > 3) histories.removeLast()
            }
        }
    }

    private fun readings(from: Long, to: Long) = store.minutes(from, to).map { DayRibbon.Reading(it.time, it.hr, it.steps, it.activeKcal) }

    private fun nights(from: Long, to: Long) = store.sleeps(from, to).map { s ->
        DayRibbon.Night(s.start, s.end, s.nap, store.stages(s.start).map { SleepSegment(it.start, it.end, it.stage) })
    }

    private fun load(date: LocalDate): TodayPage {
        val context = getApplication<Application>()
        val now = Instant.now().atZone(zone)
        val isToday = date == now.toLocalDate()
        val day = date.toEpochDay()
        val nightHistory = DiscoveryHistory.read(context, store, date.minusDays(PersonalRange.WINDOW_DAYS + 1L), date, zone)
        val vitals = NightMetric.entries.mapNotNull { metric ->
            val readings = nightHistory.readings[metric].orEmpty()
            readings.lastOrNull { it.day == day }?.let { Vital(metric, it.value, PersonalRange.before(metric, readings, day, it.source)) }
        }
        val slept = vitals.firstOrNull { it.metric == NightMetric.SLEEP_MINUTES }
        val lengths = nightHistory.readings[NightMetric.SLEEP_MINUTES].orEmpty()
        // At night the question is about the night to come, so the usual one may include last night.
        val usualSleep = slept?.range ?: PersonalRange.before(NightMetric.SLEEP_MINUTES, lengths, day + 1, lengths.lastOrNull()?.source)

        val (dayStart, dayEnd) = LocalDayWindow.bounds(date, zone)
        val from = dayStart - 86_400
        val history = history(date)
        val workouts = store.workoutsIn(from, dayEnd)
        val whole = DayRibbon.build(date, zone, readings(from, dayEnd), nights(from, dayEnd), workouts.map { DayRibbon.Span(it.start, it.end) }, history.normal)

        val alarms = hub.alarms.book.value?.alarms?.also { lastAlarms = it } ?: lastAlarms
        val band = if (isToday) DayAhead.next(alarms, now) else null
        val phone = if (isToday) context.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime?.div(1000) else null
        val alarmAt = listOfNotNull(band?.second, phone).minOrNull()
        val planned = if (!isToday) {
            emptyList()
        } else {
            TrainingPlanStore.sessions(context)
                .filter { it.day == day && it.status == TrainingPlan.Status.OPEN && it.workout == null && it.minuteOfDay != null }
                .map { s -> s to date.atStartOfDay(zone).plusMinutes(s.minuteOfDay!!.toLong()).toEpochSecond() }
                .filter { it.second > now.toEpochSecond() }.sortedBy { it.second }
        }
        val bedtime = SleepTiming.from(nightHistory.sleeps.filter { !it.nap }.takeLast(BEDTIME_NIGHTS).map { SleepTiming.localMinute(it.start, it.tzOffsetSeconds) })
            ?.typicalMinute
        val end = if (isToday) DayAhead.end(now, alarmAt) else dayEnd
        val ahead = if (!isToday) {
            emptyList()
        } else {
            buildList {
                hub.calendar.timed(now.toEpochSecond(), end).forEach { add(DayAhead.Item(DayAhead.Kind.MEETING, it.start, it.end, it.title)) }
                planned.forEach { (s, at) -> add(DayAhead.Item(DayAhead.Kind.WORKOUT, at, s.minutes?.let { at + it * 60L }, sport = s.sport)) }
                bedtime?.let { DayAhead.nextAt(it, now) }?.takeIf { it < end && (alarmAt == null || it < alarmAt) }?.let { add(DayAhead.Item(DayAhead.Kind.BEDTIME, it)) }
                alarmAt?.takeIf { it <= end }?.let { add(DayAhead.Item(DayAhead.Kind.ALARM, it)) }
            }.sortedBy { it.start }
        }
        return TodayPage(
            date = date,
            facts = TodayStory.Facts(
                sleptMinutes = slept?.value?.toInt(),
                sleepNormal = usualSleep?.let { TodayStory.Normal(it.low, it.typical.value, it.high) },
                workoutAt = planned.firstOrNull()?.second,
                alarmAt = alarmAt,
                bedtimeMinute = bedtime,
            ),
            vitals = vitals,
            nights = lengths.count { it.day < day },
            ribbon = whole,
            sports = workouts.associate { it.start to it.sport },
            ahead = ahead,
            pace = history.pace,
            bandAlarm = band?.takeIf { it.second == alarmAt }?.first,
            calendar = hub.calendar.canRead(),
        )
    }

    private companion object {
        const val HISTORY_DAYS = 42L
        const val BEDTIME_NIGHTS = 14

        /** The band's alarms as last read, kept while it is out of reach. */
        @Volatile var lastAlarms: List<BandAlarm> = emptyList()
    }
}
