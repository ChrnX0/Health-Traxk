package club.touchtech.openmemeband.ui.today

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LastSeen
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.DailyPatterns
import club.touchtech.openmemeband.health.DayCount
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.DiscoveryHistory
import club.touchtech.openmemeband.health.NewHrvScale
import club.touchtech.openmemeband.health.ReadinessCalc
import club.touchtech.openmemeband.health.ReadinessDay
import club.touchtech.openmemeband.health.StandingCalc
import club.touchtech.openmemeband.health.UsualChanges
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.dayCounts
import club.touchtech.openmemeband.health.inBedOnly
import club.touchtech.openmemeband.health.minutes
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.sleptMinutes
import club.touchtech.openmemeband.health.stages
import club.touchtech.openmemeband.health.unusualDays
import club.touchtech.openmemeband.health.weighings
import club.touchtech.openmemeband.health.whole
import club.touchtech.openmemeband.health.whyNoNight
import club.touchtech.openmemeband.health.workoutFields
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.MissingReadings
import club.touchtech.openmemeband.protocol.activity.StandingDay
import club.touchtech.openmemeband.protocol.activity.Usual
import club.touchtech.openmemeband.protocol.activity.WorkoutField
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.features.GoalAlertSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.health.DayCache
import club.touchtech.openmemeband.ui.health.SleepNight
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the Today screen and the metric details need beyond [club.touchtech.openmemeband.ui.health.DayData]. */
data class DayExtras(
    val date: LocalDate,
    val inputs: GoalInputs,
    /** Active kcal per hour of the day; null for an hour with no reading at all. */
    val hourlyKcal: List<Int?>,
    /** Workouts that started that day, oldest first. */
    val workouts: List<HealthStore.Workout>,
    /** What each of [workouts] took of the day's active kcal, by its start. Its own total counts the body at rest too. */
    val workoutKcal: Map<Long, Int>,
    /** The night that ended that morning (naps only when there was no night). */
    val night: SleepNight?,
    /** Set when the night came without stages, so only its time in bed is known. */
    val inBedMin: Int? = null,
    /** Why there is no [night], when the band says so. */
    val noNight: MissingReadings.Stretch? = null,
    /** [night]'s score: the band's, or the app's estimate. */
    val nightScore: club.touchtech.openmemeband.health.NightScore? = null,
    /** The calendar week holding [date], first day per the phone's locale. */
    val week: List<WeekDay>,
    /** That morning's readiness, or how far the HRV baseline has got. */
    val readiness: ReadinessDay? = null,
    internal val patterns: DailyPatterns? = null,
    /** The day's hours on one's feet, when it is known which they were, and how many are usual. */
    val standing: StandingDay? = null,
    val usualStanding: Usual? = null,
    /** The day's own signals of the night, and those of the weeks before it that say what is usual. */
    internal val nights: NightHistory? = null,
    /** Every sleep and workout with some of it in the day, to say what was going on at a time. */
    val sleeps: List<HealthStore.Sleep> = emptyList(),
    val during: List<HealthStore.Workout> = emptyList(),
)

/** One day of a detail screen's week chart; without values for days still to come. */
data class WeekDay(val date: LocalDate, val activity: DailyTotals.DailyActivity = DailyTotals.DailyActivity.EMPTY) {
    val steps: Int? get() = activity.steps
    val activeKcal: Int? get() = activity.activeKcal
}

/**
 * The Today tab's own data: goal progress for the week strip and the selected day, the extras the
 * detail screens chart, the band's battery and goal-alert setting, and saving the daily goals.
 */
class TodayViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val store = hub.health.store
    private val connection = application.bandManager.connection
    private val zone: ZoneId get() = ZoneId.systemDefault()

    val settings: StateFlow<FeatureState> = hub.state
    val bandSettings = hub.bandSettings.values
    val unsupportedSettings = hub.bandSettings.unsupported

    val link: StateFlow<LinkState> = application.bandManager.link
    private val lastSeen = application.lastSeen.value


    /** Live battery while connected, else the last level seen (the app-wide store keeps it across restarts). */
    val battery: StateFlow<Int?> = combine(link, lastSeen) { l, seen -> batteryOf(l, seen) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), batteryOf(link.value, lastSeen.value))

    private fun batteryOf(link: LinkState, seen: LastSeen): Int? = (link as? LinkState.Connected)?.battery?.levelPercent ?: seen.battery

    private val shownDay = MutableStateFlow(LocalDate.now())

    /** Mirrors the day the health view model shows, so both screens agree. */
    fun setDay(day: LocalDate) {
        shownDay.value = day
    }

    /** What the user weighed on [day], for what is worked out from it. */
    fun weightOn(day: LocalDate): Flow<Float?> {
        val until = day.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val others = hub.health.others.state.map { it.version }.distinctUntilChanged()
        return combine(settings.map { it.weights }.distinctUntilChanged(), others, store.changes) { weights, _, _ -> weights.by(until, store.weighings())?.kg }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)
    }

    /**
     * Seven days, oldest first, for the week strip: the last seven ending today, or, once the
     * selected day is older than that, the seven-day block holding it (blocks step back from today).
     */
    val strip: StateFlow<List<StripDay>?> = combine(store.changes, shownDay.map { stripEnd(it) }.distinctUntilChanged()) { _, end -> loadStrip(end) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The extras are held against what is usual, so they follow what the user says of their days as well as the store. */
    private val extrasByDay = DayCache(
        combine(store.changes, UsualChanges.flow) { stored, said -> stored + said }
            .stateIn(viewModelScope, SharingStarted.Eagerly, store.changes.value + UsualChanges.now),
        ::loadExtras,
    )

    /** What's already known about [date]'s extras, to show before [extras] has loaded them afresh. */
    fun cachedExtras(date: LocalDate): DayExtras? = extrasByDay.cached(date)

    /** One day's extras for a pager page, reloaded when the store changes. */
    fun extras(date: LocalDate): Flow<DayExtras> = extrasByDay.flow(date)

    /** Reads [date] for a page that is about to show it, unless it is known already. */
    suspend fun know(date: LocalDate) = extrasByDay.know(date)

    /** Reads the days next to [date] ahead of time, so stepping to one shows it without a wait. */
    fun warmAround(date: LocalDate) {
        val today = LocalDate.now()
        // Only the latest day's neighbours matter; stepping on quickly drops the read-ahead before it.
        warming?.cancel()
        warming = viewModelScope.launch {
            listOf(date.minusDays(1), date.plusDays(1), date.minusDays(2)).filter { !it.isAfter(today) }.forEach { extrasByDay.warm(it) }
        }
    }

    private var warming: Job? = null

    private val hrvScaleSeen = MutableStateFlow(false)

    /** Whether to say that the HRV of the nights is on another scale. Null until that is read: it stands above the day, and the first frame has it. */
    val newHrvScale: StateFlow<Boolean?> = combine(store.changes, hrvScaleSeen) { _, seen -> !seen && NewHrvScale.isUntold(getApplication()) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun closeNewHrvScale() {
        hrvScaleSeen.value = true
        viewModelScope.launch(Dispatchers.IO) { NewHrvScale.told(getApplication()) }
    }

    /** The target for [kind]: the daily goal if set, else the band profile's, else the default. */
    fun target(kind: GoalKind): Int {
        val s = settings.value
        s.dailyGoals.firstOrNull { it.kind == kind }?.let { return it.target }
        val p = s.profile
        return when (kind) {
            GoalKind.STEPS -> p?.goalSteps
            GoalKind.CALORIES -> p?.goalCalories
            GoalKind.STANDING -> p?.goalStandingHours
            else -> null
        } ?: DailyGoal.defaultTarget(kind)
    }

    val connected: Boolean get() = connection.isReady

    fun setTodayCards(hidden: Set<String>, order: List<String>) {
        hub.update { it.copy(hiddenTodayCards = hidden, todayCardOrder = order) }
    }

    /** The band's "vibrate when a goal is reached" switch; null while unknown. */
    fun goalAlert(values: Map<SettingKind, ByteArray>): Boolean? = values[SettingKind.GOAL_ALERT]?.let { GoalAlertSettings.read(it).enabled }

    /** What [saveGoals] did with the goals, for the snackbar. */
    enum class SaveResult { SAVED, SENT, SEND_LATER }

    /** The band's switch for a goal reached, as it is now: it doesn't tell when it is changed there. */
    fun readGoalAlertAgain() = hub.bandSettings.readAgain(listOf(SettingKind.GOAL_ALERT))

    /**
     * Saves the goals. With [sendToBand] and a saved profile, the band-side goals (steps, kcal,
     * standing) are copied into the profile, which the feature hub sends on change.
     * [buzz] is written to the band's goal alert when it differs from what the band has.
     */
    fun saveGoals(goals: List<DailyGoal>, sendToBand: Boolean, buzz: Boolean?): SaveResult {
        val profile = settings.value.profile
        val changesProfile = sendToBand && profile != null && profile.withGoals(goals) != profile
        hub.update { s ->
            val p = s.profile
            s.copy(dailyGoals = goals, sendGoalsToBand = sendToBand, profile = if (sendToBand && p != null) p.withGoals(goals) else p)
        }
        val raw = bandSettings.value[SettingKind.GOAL_ALERT]
        if (buzz != null && raw != null && GoalAlertSettings.read(raw).enabled != buzz) {
            hub.bandSettings.write(SettingKind.GOAL_ALERT, GoalAlertSettings(buzz).applyTo(raw))
        }
        return when {
            !changesProfile -> SaveResult.SAVED
            connection.isReady -> SaveResult.SENT
            else -> SaveResult.SEND_LATER
        }
    }

    private fun UserProfile.withGoals(goals: List<DailyGoal>): UserProfile {
        fun t(kind: GoalKind) = goals.firstOrNull { it.kind == kind }?.target
        return copy(
            goalSteps = t(GoalKind.STEPS) ?: goalSteps,
            goalCalories = t(GoalKind.CALORIES) ?: goalCalories,
            goalStandingHours = t(GoalKind.STANDING) ?: goalStandingHours,
        )
    }

    // ------------------------------------------------------------------ Loading

    private fun start(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()

    private fun stripEnd(day: LocalDate): LocalDate {
        val today = LocalDate.now()
        val back = ChronoUnit.DAYS.between(day, today).coerceAtLeast(0)
        return today.minusDays(back / 7 * 7)
    }

    private fun loadStrip(end: LocalDate): List<StripDay> {
        val days = List(7) { end.minusDays(6L - it) }
        val from = start(days.first())
        val to = start(end.plusDays(1))
        val workouts = store.workoutsIn(from, to).filter { it.start in from until to }
        val sleeps = store.sleeps(from - 86_400, to)
        return days.zip(store.dayCounts(days, zone)) { d, count -> StripDay(d, inputs(d, count, workouts, sleeps)) }
    }

    private fun inputs(date: LocalDate, count: DayCount, workouts: List<HealthStore.Workout>, sleeps: List<HealthStore.Sleep>): GoalInputs {
        val s = start(date)
        val e = start(date.plusDays(1))
        return GoalInputs(
            activeKcal = count.activity.activeKcal,
            sleepMin = night(date, sleeps)?.sleptMinutes,
            workouts = workouts.count { it.start in s until e },
            steps = count.activity.steps,
            standingHours = count.summary?.standingHours,
            distanceM = count.distance,
            activity = count.activity,
        )
    }

    private fun night(date: LocalDate, sleeps: List<HealthStore.Sleep>) = sleeps.byDay(zone).firstOrNull { it.date == date }

    private fun loadExtras(date: LocalDate): DayExtras {
        val s = start(date)
        val e = start(date.plusDays(1))
        val minutes = store.minutes(s, e)
        val allWorkouts = store.workoutsIn(s, e)
        val sleeps = store.sleeps(s - 86_400, e)
        val hourly = MutableList<Int?>(24) { null }
        minutes.forEach { m ->
            m.activeKcal?.let {
                val h = Instant.ofEpochSecond(m.time).atZone(zone).hour
                hourly[h] = (hourly[h] ?: 0) + it
            }
        }
        val slept = night(date, sleeps)
        val night = slept?.whole { store.stages(it) }
        val firstDay = WeekFields.of(Locale.getDefault()).firstDayOfWeek
        val weekStart = date.with(TemporalAdjusters.previousOrSame(firstDay))
        val today = LocalDate.now()
        val days = List(7) { weekStart.plusDays(it.toLong()) }
        val counts = (days.filterNot { it.isAfter(today) } + date).distinct().let { it.zip(store.dayCounts(it, zone)).toMap() }
        // Null, not 0, for a day with nothing synced, so the chart can say "nothing recorded".
        val week = days.map { d -> if (d.isAfter(today)) WeekDay(d) else WeekDay(d, counts.getValue(d).activity) }
        val workouts = allWorkouts.filter { it.start in s until e }.sortedBy { it.start }
        val nights = DiscoveryHistory.upTo(getApplication(), store, date, zone)
        return DayExtras(
            date = date,
            inputs = inputs(date, counts.getValue(date), allWorkouts, sleeps),
            hourlyKcal = hourly,
            workouts = workouts,
            workoutKcal = workouts.associate { it.start to (store.workoutFields(it.start)[WorkoutField.ACTIVE_KCAL]?.roundToInt() ?: it.kcal ?: 0) },
            night = night,
            inBedMin = slept?.inBedOnly,
            noNight = if (slept == null) store.whyNoNight(date, zone) else null,
            nightScore = night?.let { club.touchtech.openmemeband.health.SleepScores.of(store, it.session, it.stages) },
            week = week,
            readiness = ReadinessCalc.days(store, listOf(date), zone, history = nights).firstOrNull(),
            patterns = DailyPatterns.read(getApplication(), store, date, zone),
            standing = StandingCalc.days(store, date, 1, zone, Instant.now().epochSecond).single().hours,
            usualStanding = StandingCalc.usual(store, date, zone, unusualDays(getApplication()), DaysOffStore.calendar(getApplication())),
            nights = nights,
            sleeps = sleeps,
            during = allWorkouts,
        )
    }
}
