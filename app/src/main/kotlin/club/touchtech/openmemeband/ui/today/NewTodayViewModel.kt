package club.touchtech.openmemeband.ui.today

import android.app.AlarmManager
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.inBedOnly
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.protocol.activity.DayEffort
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.health.EffortCalc
import club.touchtech.openmemeband.health.EffortDay
import club.touchtech.openmemeband.health.ReadinessCalc
import club.touchtech.openmemeband.health.SportZonesStore
import club.touchtech.openmemeband.health.nightQuality
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.DiscoveryHistory
import club.touchtech.openmemeband.health.TrainingPlanStore
import club.touchtech.openmemeband.health.first
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.protocol.activity.DayAhead
import club.touchtech.openmemeband.protocol.activity.DayPace
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.protocol.activity.TodayStory
import club.touchtech.openmemeband.protocol.activity.TrainingPlan
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.ui.health.DayCache
import club.touchtech.openmemeband.ui.ribbon.RibbonSource
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One of last night's numbers with what is usual for this person, null until there are enough nights. */
internal data class Vital(
    val metric: NightMetric, val value: Double, val range: PersonalRange?,
    /** How well the night was measured for it; null when the band only sends the result. */
    val quality: MetricQuality? = null,
) {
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
    private val effortVersion = MutableStateFlow(0L)
    private val efforts = DayCache(effortVersion, ::loadEffort)

    init {
        viewModelScope.launch {
            merge(store.changes.drop(1), hub.alarms.book.drop(1), hub.daysOff.held.drop(1), TrainingPlanStore.changes.drop(1)).collect { refresh() }
        }
        viewModelScope.launch {
            merge(store.changes.drop(1), SportZonesStore.changes.drop(1), hub.state.map { it.profile?.maxHeartRate }.distinctUntilChanged().drop(1))
                .collect { effortVersion.update { it + 1 } }
        }
    }

    /** Something outside the store changed, such as the calendar permission. */
    fun refresh() = version.update { it + 1 }

    fun page(date: LocalDate): Flow<TodayPage> = pages.flow(date)

    fun cached(date: LocalDate): TodayPage? = pages.cached(date)

    /** Read apart from [page]: it goes through a month of heart rates, and the page shouldn't wait for that. */
    fun effort(date: LocalDate): Flow<EffortDay> = efforts.flow(date)

    fun cachedEffort(date: LocalDate): EffortDay? = efforts.cached(date)

    /** What today's effort is held against; it only changes with the store, while today is read again every minute. */
    private class EffortPast(val date: LocalDate, val version: Long, val limits: List<Int>?, val days: List<DayEffort?>, val level: Readiness.Level?)

    @Volatile private var effortPast: EffortPast? = null

    private fun loadEffort(date: LocalDate): EffortDay {
        val now = System.currentTimeMillis() / 1000
        val version = effortVersion.value
        val past = effortPast?.takeIf { it.date == date && it.version == version } ?: run {
            val limits = EffortCalc.limits(getApplication(), hub.state.value.profile?.maxHeartRate, SportZones.ALL_SPORTS, now)
            EffortPast(
                date, version, limits, limits?.let { EffortCalc.before(store, date, zone, it) }.orEmpty(),
                ReadinessCalc.days(store, listOf(date), zone).firstOrNull()?.score?.level,
            ).also { effortPast = it }
        }
        // Without a birthday or zones of their own there is nothing to count by, and the card says so.
        val limits = past.limits ?: return EffortDay(date, null, emptyList(), null, 0)
        return EffortCalc.day(store, date, zone, limits, past.days, past.level, now)
    }

    private class History(val anchor: LocalDate, val version: Long, val of: RibbonSource.History)

    private val histories = ArrayDeque<History>()

    /** Kept by week, so only one in seven steps has to read it again. */
    private fun history(date: LocalDate): RibbonSource.History {
        val anchor = RibbonSource.anchor(date)
        val now = version.value
        synchronized(histories) { histories.firstOrNull { it.anchor == anchor && it.version == now } }?.let { return it.of }
        return RibbonSource.history(store, anchor, zone).also {
            synchronized(histories) {
                histories.addFirst(History(anchor, now, it))
                while (histories.size > 3) histories.removeLast()
            }
        }
    }

    private fun load(date: LocalDate): TodayPage {
        val context = getApplication<Application>()
        val now = Instant.now().atZone(zone)
        val isToday = date == now.toLocalDate()
        val day = date.toEpochDay()
        val nightHistory = DiscoveryHistory.read(context, store, date.minusDays(PersonalRange.WINDOW_DAYS + 1L), date, zone)
        val vitals = NightMetric.entries.mapNotNull { metric ->
            val readings = nightHistory.readings[metric].orEmpty()
            readings.lastOrNull { it.day == day }?.let { Vital(metric, it.value, PersonalRange.before(metric, readings, day, it.source), store.nightQuality(metric, date, zone)) }
        }
        val slept = vitals.firstOrNull { it.metric == NightMetric.SLEEP_MINUTES }
        val lengths = nightHistory.readings[NightMetric.SLEEP_MINUTES].orEmpty()
        // At night the question is about the night to come, so the usual one may include last night.
        val usualSleep = slept?.range ?: PersonalRange.before(NightMetric.SLEEP_MINUTES, lengths, day + 1, lengths.lastOrNull()?.source)

        val (dayStart, dayEnd) = LocalDayWindow.bounds(date, zone)
        val from = dayStart - 86_400
        val history = history(date)
        val workouts = store.workoutsIn(from, dayEnd)
        val whole = RibbonSource.day(store, date, zone, history.normal)

        val alarms = hub.alarms.book.value?.alarms?.also { lastAlarms = it } ?: lastAlarms
        val band = if (isToday) DayAhead.next(alarms, now, hub.daysOff.held.value) else null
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
        val nights = store.sleeps(dayStart - (PersonalRange.WINDOW_DAYS + 1L) * 86_400, dayEnd).byDay(zone)
        val bedtime = SleepTiming.from(nights.filter { !it.main.nap }.takeLast(BEDTIME_NIGHTS).map { SleepTiming.localMinute(it.first.start, it.first.tz) })
            ?.typicalMinute
        val end = if (isToday) DayAhead.end(now, alarmAt) else dayEnd
        val ahead = if (!isToday) {
            emptyList()
        } else {
            buildList {
                hub.calendar.timed(now.toEpochSecond(), end).forEach { add(DayAhead.Item(DayAhead.Kind.MEETING, it.start, it.end, it.title)) }
                planned.forEach { (s, at) -> add(DayAhead.Item(DayAhead.Kind.WORKOUT, at, s.minutes?.let { at + it * 60L }, sport = s.sport)) }
                bedtime?.let { DayAhead.nextAt(it, now) }?.takeIf { it < end && (alarmAt == null || it < alarmAt) }?.let { add(DayAhead.Item(DayAhead.Kind.BEDTIME, it)) }
                alarmAt?.takeIf { it <= end }?.let { add(DayAhead.Item(DayAhead.Kind.ALARM, it, onPhone = it != band?.second)) }
            }.sortedBy { it.start }
        }
        return TodayPage(
            date = date,
            facts = TodayStory.Facts(
                sleptMinutes = slept?.value?.toInt(),
                inBedMinutes = nights.firstOrNull { it.date == date }?.inBedOnly,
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
        const val BEDTIME_NIGHTS = 14

        /** The band's alarms as last read, kept while it is out of reach. */
        @Volatile var lastAlarms: List<BandAlarm> = emptyList()
    }
}
