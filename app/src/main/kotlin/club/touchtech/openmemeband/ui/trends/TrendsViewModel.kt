package club.touchtech.openmemeband.ui.trends

import club.touchtech.openmemeband.health.Counted
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.sleptMinutes
import club.touchtech.openmemeband.health.stretches
import club.touchtech.openmemeband.health.usualAverages
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.ui.today.Period.Companion.firstDayOfWeek
import club.touchtech.openmemeband.protocol.activity.TrendWindow
import club.touchtech.openmemeband.health.DayCount
import club.touchtech.openmemeband.health.aggregates
import club.touchtech.openmemeband.health.dayCounts
import club.touchtech.openmemeband.health.latestVo2
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.workoutsIn
import java.time.DayOfWeek
import club.touchtech.openmemeband.protocol.activity.MonthlyPatterns
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.DiscoveryHistory
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.NightScore
import club.touchtech.openmemeband.health.ReadinessCalc
import club.touchtech.openmemeband.health.ReadinessDay
import club.touchtech.openmemeband.health.SleepScores
import club.touchtech.openmemeband.health.UsualChanges
import club.touchtech.openmemeband.health.first
import club.touchtech.openmemeband.health.last
import club.touchtech.openmemeband.health.whole
import club.touchtech.openmemeband.protocol.activity.DailyAverage
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.DaysSoFar
import club.touchtech.openmemeband.protocol.activity.FitnessFatigue
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.Training
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Calendar periods, the same ones the metric and sleep screens show. [QUARTER] is 13 whole weeks, this
 * one included, so its bars can each stand for one week (idea 075).
 */
enum class TrendRange {
    WEEK, MONTH, QUARTER;

    /** The period [back] pages before the one holding [today]. */
    fun window(today: LocalDate, back: Int, firstDay: DayOfWeek = firstDayOfWeek()): TrendWindow = when (this) {
        WEEK -> TrendWindow.weeks(today, back, firstDay)
        MONTH -> TrendWindow.month(today, back)
        QUARTER -> TrendWindow.weeks(today, back, firstDay, count = 13)
    }
}

/** One day in the trends view. Sleep is the night that ended that morning. */
data class TrendDay(
    val date: LocalDate,
    val steps: Int?,
    val activeKcal: Int?,
    val distanceM: Int?,
    val restingHr: Int?,
    val avgStress: Int?,
    val avgSpo2: Int?,
    val sleepMin: Int?,
    val deepMin: Int?,
    val remMin: Int?,
    /** A night was read, also when it came without stages and so without a sleep time. */
    val nightRead: Boolean = false,
    /** What [steps] and [activeKcal] come from, for topping today up with the band's own count. */
    val activity: DailyTotals.DailyActivity = DailyTotals.DailyActivity(steps, activeKcal),
) {
    /** Some of the day's steps have no distance, so [distanceM] is a minimum. */
    val distancePartial: Boolean get() = steps != null && (distanceM == null || activity.distanceIsPartial)

    /** The day with what the band counted since the last sync. */
    fun withLive(live: RealtimeStats): TrendDay = activity.withLive(live).let { copy(steps = it.steps, activeKcal = it.activeKcal, activity = it) }

    /** Anything at all was read that day. */
    val recorded: Boolean get() = nightRead || listOf(steps, activeKcal, distanceM, restingHr, avgStress, avgSpo2, sleepMin).any { it != null }
}

data class Trends(val range: TrendRange, val end: LocalDate, val days: List<TrendDay>, val today: LocalDate = LocalDate.now()) {
    /** The days that have come; the current period runs on to its end. */
    val past: List<TrendDay> get() = days.filter { !it.date.isAfter(today) }

    val start: LocalDate get() = days.firstOrNull()?.date ?: end

    /** Few enough bars for wide ones: seven days or thirteen weeks. */
    val roomy: Boolean get() = range != TrendRange.MONTH

    /** What a bar chart draws: one value per day, or for a quarter each week's daily average. */
    fun bars(values: List<Int?>): List<Int?> = if (range == TrendRange.QUARTER) MonthlyPatterns.weekly(values) else values

    /** [bars] for what adds up through the day: a week's average waits for today to end, as [dailyAverage] does. */
    fun dailyBars(values: List<Int?>): List<Int?> = if (range == TrendRange.QUARTER) MonthlyPatterns.weekly(values, days.indexOfFirst { it.date == today }) else values

    fun average(pick: (TrendDay) -> Int?): Int? = days.mapNotNull(pick).takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() }

    /** [average] for what adds up through the day: today, still under way, would pull it down. */
    fun dailyAverage(pick: (TrendDay) -> Int?): Int? = DailyAverage.of(days.map(pick), days.indexOfFirst { it.date == today })

    /** Whether [dailyAverage] leaves today out, so its label can say so. */
    fun leavesTodayOut(pick: (TrendDay) -> Int?): Boolean = days.any { it.date == today && pick(it) != null } && days.any { it.date != today && pick(it) != null }

    fun total(pick: (TrendDay) -> Int?): Int? = days.mapNotNull(pick).takeIf { it.isNotEmpty() }?.sum()

    /** On how many days [pick] reached [goal]. */
    fun reached(goal: Int, pick: (TrendDay) -> Int?): DaysSoFar.Tally = DaysSoFar.reached(days.map(pick), goal, days.indexOfFirst { it.date == today })
}

/**
 * Everything one Trends page shows: the days of its window ([trends]) and, index for index,
 * workouts, standing hours and the night's sleep score; plus what its averages are held against.
 */
data class TrendPage(
    val trends: Trends,
    val workouts: List<Int>,
    val standingHours: List<Int?>,
    /** Score of the longest night that ended on each day. */
    val sleepScores: List<NightScore?>,
    /** What was usual for the average of each number of its nights, from the nights before them. */
    val usual: Map<NightMetric, PersonalRange> = emptyMap(),
    val training: TrainingPage = TrainingPage(),
    /** Routine changes and coverage (idea 106); null for a week, which is too short. */
    val patterns: MonthlyPatterns.Result? = null,
    /** Days in the period before, which months don't share. */
    val previousDays: Int = 0,
) {
    /** Nothing was read in the whole period. */
    val isEmpty: Boolean get() = trends.days.none { it.recorded } && workouts.all { it == 0 }

    /** The page with today's count as the band last gave it, the same one Hoje has. */
    fun with(counted: Map<LocalDate, Counted>): TrendPage {
        val live = counted[trends.today]?.stats ?: return this
        val at = trends.days.indexOfFirst { it.date == trends.today }
        if (at < 0) return this
        return copy(
            trends = trends.copy(days = trends.days.mapIndexed { i, day -> if (i == at) day.withLive(live) else day }),
            standingHours = standingHours.mapIndexed { i, hours -> if (i == at) listOfNotNull(hours, live.standingHours).maxOrNull() else hours },
        )
    }
}

/**
 * The Training section of a Trends page. Each card's "latest" figures come from the newest day in
 * the window that has them; null means that card is hidden.
 */
data class TrainingPage(
    /** Per day, index for index with the window: the day's load and the 7-day Vitality score. */
    val loadDays: List<Int?> = emptyList(),
    val vitalityDays: List<Int?> = emptyList(),
    val load: LoadSnapshot? = null,
    val vitality: VitalitySnapshot? = null,
    val recovery: RecoverySnapshot? = null,
    val vo2: Vo2Snapshot? = null,
    val hrv: HrvSnapshot? = null,
    val fitness: FitnessSnapshot? = null,
    val readiness: ReadinessSnapshot? = null,
) {
    val isEmpty: Boolean get() =
        load == null && vitality == null && recovery == null && vo2 == null && hrv == null && fitness == null && readiness == null
}

/**
 * Readiness for the newest scored morning in the window ([latest]). [days] is index for index with
 * the window; [weekAvg] averages the scores of the 7 days up to [latest] (needs [READINESS_WEEK_MIN] of them).
 */
data class ReadinessSnapshot(val latest: ReadinessDay, val weekAvg: Int?, val days: List<Int?>)

/**
 * Fitness, fatigue and form at the end of [date] (the window's last day, or today), worked out
 * from all the load history. [historyDays] counts days since the first one with data; [zone] is
 * only given once there are [FitnessFatigue.SETTLED_DAYS] of them. [fitnessDays] and
 * [fatigueDays] are index for index with the window, null before the history starts.
 */
data class FitnessSnapshot(
    val date: LocalDate,
    val fitness: Int,
    val fatigue: Int,
    val form: Int,
    val zone: FitnessFatigue.Zone?,
    val historyDays: Int,
    val fitnessDays: List<Float?>,
    val fatigueDays: List<Float?>,
)

data class LoadSnapshot(val date: LocalDate, val week: Int?, val day: Int?, val level: Int?)

data class VitalitySnapshot(val date: LocalDate, val total: Int?, val today: Int?, val low: Int?, val medium: Int?, val high: Int?)

/** [asOf] is when the band's copy arrived (Unix s), or null when unknown. */
data class RecoverySnapshot(val hours: Int, val asOf: Long?) {
    companion object {
        /** The band's [hours] less what has passed since [asOf]; null once they are over. */
        fun now(hours: Int, asOf: Long?, now: Long): RecoverySnapshot? {
            if (asOf == null) return RecoverySnapshot(hours, null)
            return Readiness.recoveryShown(Readiness.recoveryLeft(hours, asOf, now))?.let { RecoverySnapshot(it, asOf) }
        }
    }
}

/**
 * Overnight HRV (RMSSD, ms) for the newest night in the window, which ended on [date]. [weekAvg]
 * averages the nights of the 7 days up to it (needs [HRV_WEEK_MIN] of them), with [weekUsual] what was
 * usual for that average; [usual] is what the [nightsBefore] it make normal, the same range every other
 * page holds the night against, with [position] of this night in it. [days] is index for index with the
 * window: each day's night, rounded.
 */
data class HrvSnapshot(
    val date: LocalDate,
    val last: Int,
    val weekAvg: Int?,
    val weekUsual: PersonalRange?,
    val usual: PersonalRange?,
    val position: PersonalRange.Position?,
    val nightsBefore: Int,
    val days: List<Int?>,
)

private const val HRV_WEEK_MIN = 3
private const val READINESS_WEEK_MIN = 3

/** [rating] needs a profile with a birthday and sex. */
data class Vo2Snapshot(val value: Int, val time: Long, val rating: Training.Vo2Rating?)

/**
 * Loads Trends pages. Each swipeable page asks for its own window, so the pages either side of
 * the one on screen are ready while you drag. The current window may end in the future; its days to
 * come are empty.
 */
class TrendsViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val store = hub.health.store

    /** [today] is part of it: past midnight one more day of the current window counts. */
    private data class PageKey(val range: TrendRange, val back: Int, val today: LocalDate, val firstDay: DayOfWeek)

    /** Recent windows, so swiping back and forth doesn't reload; the oldest are dropped. */
    private val pages = object : LinkedHashMap<PageKey, StateFlow<TrendPage?>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PageKey, StateFlow<TrendPage?>>?) = size > 12
    }

    fun page(range: TrendRange, back: Int, today: LocalDate): StateFlow<TrendPage?> = synchronized(pages) {
        val key = PageKey(range, back, today, firstDayOfWeek())
        pages.getOrPut(key) {
            // A day marked as unusual changes what is usual, and the recovery of the days after it; one made a day off, the routine.
            val stored = combine(store.changes, UsualChanges.flow) { _, _ -> }.map { load(key) }
            combine(stored, hub.health.counters.state) { page, counted -> page.with(counted) }
                .flowOn(Dispatchers.IO)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
        }
    }

    private fun load(key: PageKey): TrendPage {
        val (range, back, today, firstDay) = key
        val zone = ZoneId.systemDefault()
        val window = range.window(today, back, firstDay)
        val first = window.start
        val end = window.end
        fun startOf(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()
        val from = startOf(first)
        val to = startOf(end.plusDays(1))
        val days = window.days
        // An average of the last seven mornings, of the recovery or of the HRV, may begin six days before the page.
        val lead = List(6) { first.minusDays(6L - it) }

        // Nights are filed under the day they end on; naps don't count. Two extra days for the
        // first night's predecessor (sleep score regularity).
        val sleeps = store.sleeps(startOf(lead.first()) - 2 * 86_400L, to)
        val nights = sleeps.byDay(zone).associateBy { it.date }
        val perDayWorkouts = store.workoutsIn(from, to)
            .filter { it.start in from until to }
            .groupingBy { Instant.ofEpochSecond(it.start).atZone(zone).toLocalDate() }
            .eachCount()
        val counts = store.dayCounts(days, zone)
        val summaries = days.zip(counts) { date, count -> date to count.summary }.toMap()
        // For a day the band gave no average of, that of what was measured in it.
        val unaveraged = days.filter { summaries[it]?.avgStress == null || summaries[it]?.avgSpo2 == null }
        val measured = unaveraged.zip(store.aggregates(unaveraged, zone)).toMap()
        val trendDays = days.zip(counts) { date, count ->
            val sm = count.summary
            val night = nights[date]
            val stretches = night?.stretches.orEmpty()
            TrendDay(
                date = date,
                steps = count.activity.steps,
                activeKcal = count.activity.activeKcal,
                distanceM = count.distance,
                restingHr = sm?.restingHr,
                avgStress = sm?.avgStress ?: measured[date]?.avgStress,
                avgSpo2 = sm?.avgSpo2 ?: measured[date]?.avgSpo2,
                sleepMin = night?.sleptMinutes,
                deepMin = stretches.mapNotNull { it.deepMin }.takeIf { it.isNotEmpty() }?.sum(),
                remMin = stretches.mapNotNull { it.remMin }.takeIf { it.isNotEmpty() }?.sum(),
                nightRead = night != null,
                activity = count.activity,
            )
        }
        val slept = store.whole((lead + days).mapNotNull(nights::get).filter { !it.main.nap })
        val scores = slept.mapValues { (_, night) -> SleepScores.of(night.session, night.stages, sleeps) }
        // The period before this one, newest first, for what changed in the routine. A week is too short to tell that.
        val before = if (range == TrendRange.WEEK) null else range.window(today, back + 1, firstDay).days.reversed().let { it.zip(store.dayCounts(it, zone)) }
        val loads = ReadinessCalc.dailyLoads(store, zone)
        // Read once, so the recovery and the HRV of a page tell of the same nights.
        val history = DiscoveryHistory.read(getApplication(), store, lead.first().minusDays(PersonalRange.WINDOW_DAYS + 1L), days.last(), zone)
        val readiness = ReadinessCalc.days(store, lead + days.filter { !it.isAfter(today) }, zone, loads, sleepScores = scores, history = history)
        val training = training(days, summaries, to, zone)
            .copy(hrv = hrv(days, history), fitness = fitness(days, loads), readiness = readinessSnapshot(days, readiness))
        return TrendPage(
            trends = Trends(range, end, trendDays, today),
            workouts = days.map { perDayWorkouts[it] ?: 0 },
            standingHours = days.map { summaries[it]?.standingHours },
            sleepScores = days.map(scores::get),
            usual = history.usualAverages(first, end),
            training = training,
            patterns = before?.let { patterns(trendDays, today, nights, it, history.unusual, zone) },
            previousDays = before?.size ?: 0,
        )
    }

    /** What changed from [before] to [days], over the same nights as the averages of the page. */
    private fun patterns(
        days: List<TrendDay>,
        today: LocalDate,
        nights: Map<LocalDate, SleepDays.Day<HealthStore.Sleep>>,
        before: List<Pair<LocalDate, DayCount>>,
        unusual: Set<Long>,
        zone: ZoneId,
    ): MonthlyPatterns.Result {
        val calendar = DaysOffStore.calendar(getApplication())
        fun day(date: LocalDate, night: SleepDays.Day<HealthStore.Sleep>?, steps: Int?, resting: Int?): MonthlyPatterns.Day {
            val slept = night?.takeIf { !it.main.nap }
            return MonthlyPatterns.Day(
                off = !calendar.works(date),
                open = date == today,
                steps = steps,
                sleepMinutes = night?.sleptMinutes,
                bedtime = slept?.first?.let { SleepTiming.localMinute(it.start, it.tz) },
                wake = slept?.last?.let { SleepTiming.localMinute(it.end, it.tz) },
                restingHr = resting,
                date = date.toEpochDay(),
            )
        }
        val earlier = store.sleeps(before.last().first.minusDays(1).atStartOfDay(zone).toEpochSecond(), days.first().date.atStartOfDay(zone).toEpochSecond())
            .byDay(zone).associateBy { it.date }
        val current = days.filter { !it.date.isAfter(today) }.map { day(it.date, nights[it.date], it.steps, it.restingHr) }
        val previous = before.map { (date, count) -> day(date, earlier[date], count.activity.steps, count.summary?.restingHr) }
        return MonthlyPatterns.of(current, previous, unusual)
    }

    private fun training(days: List<LocalDate>, summaries: Map<LocalDate, HealthStore.Summary?>, to: Long, zone: ZoneId): TrainingPage {
        val newestFirst = days.reversed().mapNotNull { d -> summaries[d]?.let { d to it } }
        val load = newestFirst.firstOrNull { (_, s) -> s.loadWeek != null || s.loadDay != null || s.loadLevel != null }
            ?.let { (d, s) -> LoadSnapshot(d, s.loadWeek, s.loadDay, s.loadLevel) }
        val vitality = newestFirst.firstOrNull { (_, s) -> s.vitalityTotal != null || s.vitalityToday != null }
            ?.let { (d, s) -> VitalitySnapshot(d, s.vitalityTotal, s.vitalityToday, s.vitalityLow, s.vitalityMedium, s.vitalityHigh) }
        val recovery = newestFirst.firstOrNull { it.second.recoveryHours != null }?.second?.let {
            // A past period shows what the band said then; the current one what is left of it.
            if (days.last() < LocalDate.now()) RecoverySnapshot(it.recoveryHours!!, it.updatedAt) else RecoverySnapshot.now(it.recoveryHours!!, it.updatedAt, Instant.now().epochSecond)
        }
        val vo2 = store.latestVo2(before = to)?.let { v ->
            val profile = hub.state.value.profile
            val age = profile?.let { Period.between(it.birthday, Instant.ofEpochSecond(v.time).atZone(zone).toLocalDate()).years }
            Vo2Snapshot(v.value, v.time, if (profile != null && age != null) Training.vo2Rating(v.value, age, profile.sex) else null)
        }
        return TrainingPage(
            loadDays = days.map { summaries[it]?.loadDay },
            vitalityDays = days.map { summaries[it]?.vitalityTotal },
            load = load,
            vitality = vitality,
            recovery = recovery,
            vo2 = vo2,
        )
    }

    /** [days] begin before the [window], for the average of the seven mornings up to the last one in it. */
    private fun readinessSnapshot(window: List<LocalDate>, days: List<ReadinessDay>): ReadinessSnapshot? {
        val latest = days.lastOrNull { it.score != null && it.date >= window.first() } ?: return null
        val week = days.filter { it.date in latest.date.minusDays(6)..latest.date }.mapNotNull { it.score?.value }
        return ReadinessSnapshot(
            latest = latest,
            weekAvg = week.takeIf { it.size >= READINESS_WEEK_MIN }?.average()?.let { Math.round(it).toInt() },
            days = days.associate { it.date to it.score?.value }.let { scores -> window.map(scores::get) },
        )
    }

    private fun fitness(days: List<LocalDate>, loads: Map<LocalDate, Int>): FitnessSnapshot? {
        // From the first day with a load; a day nothing was read on is unknown, not rest. Earlier days
        // (steps-only history, say) don't count: they'd pass as rest and drag fitness down.
        val start = loads.filterValues { it > 0 }.keys.minOrNull() ?: return null
        val last = minOf(days.last(), LocalDate.now())
        if (last < start || days.first() > last) return null
        val count = ChronoUnit.DAYS.between(start, last).toInt() + 1
        val series = FitnessFatigue.series(List(count) { loads[start.plusDays(it.toLong())] })
        fun at(d: LocalDate) = ChronoUnit.DAYS.between(start, d).toInt().takeIf { it in series.indices }?.let(series::get)
        val end = series.last()
        return FitnessSnapshot(
            date = last,
            fitness = Math.round(end.fitness).toInt(),
            fatigue = Math.round(end.fatigue).toInt(),
            form = Math.round(end.form).toInt(),
            zone = if (count >= FitnessFatigue.SETTLED_DAYS) FitnessFatigue.zone(end.fitness, end.form) else null,
            historyDays = count,
            fitnessDays = days.map { at(it)?.fitness?.toFloat() },
            fatigueDays = days.map { at(it)?.fatigue?.toFloat() },
        )
    }

    private fun hrv(days: List<LocalDate>, history: NightHistory): HrvSnapshot? {
        val byDay = history.readings[NightMetric.HRV].orEmpty().associate { LocalDate.ofEpochDay(it.day) to it.value }
        val date = days.lastOrNull { it in byDay } ?: return null
        val last = byDay.getValue(date)
        val week = byDay.filterKeys { it in date.minusDays(6)..date }.values.takeIf { it.size >= HRV_WEEK_MIN }
        val usual = history.usual(NightMetric.HRV, date.toEpochDay())
        return HrvSnapshot(
            date = date,
            last = Math.round(last).toInt(),
            weekAvg = week?.average()?.let { Math.round(it).toInt() },
            weekUsual = week?.let { history.usualAverage(NightMetric.HRV, date.minusDays(6).toEpochDay(), date.toEpochDay()) },
            usual = usual,
            position = usual?.position(last),
            nightsBefore = history.counted(NightMetric.HRV, date.toEpochDay()).size,
            days = days.map { d -> byDay[d]?.let { Math.round(it).toInt() } },
        )
    }
}

/** One goal across the period: [met] per day, or null when the app can't measure that kind. */
data class GoalDays(
    val goal: DailyGoal,
    val met: List<Boolean>?,
    val hasData: List<Boolean>,
    val paused: List<Boolean> = hasData.map { false },
    /** Days of the current period still to come. */
    val future: List<Boolean> = hasData.map { false },
    /** Today, by index, for a goal it can still meet. */
    val open: Int? = null,
) {
    fun counts(i: Int): Boolean = !paused[i] && !future[i]

    /**
     * Days met and days that count; a paused day is in neither (idea 104), nor is one still to come, nor today before
     * its goal is met. A day without data says nothing about the goal. A day without a workout is a real "no", if
     * anything at all was read that day.
     */
    val count: Int get() = met?.filterIndexed { i, m -> m && counts(i) }?.size ?: 0
    val days: Int get() = measured.size

    /** The days, by index, that enter the "met of days" figure. */
    val measured: List<Int> by lazy {
        val read = hasData.indices.filter { counts(it) && hasData[it] }
        DaysSoFar.which(read.map { met?.get(it) == true }, read.indexOf(open)).map(read::get)
    }
}

/** Met / not met per day for each goal, from what the store has. */
fun goalDays(goals: List<DailyGoal>, page: TrendPage, pauses: List<Wellbeing.Pause> = emptyList()): List<GoalDays> {
    val days = page.trends.days
    return goals.map { g ->
        val values: List<Int?> = when (g.kind) {
            GoalKind.CALORIES -> days.map { it.activeKcal }
            GoalKind.SLEEP -> days.map { it.sleepMin }
            GoalKind.STEPS -> days.map { it.steps }
            GoalKind.DISTANCE -> days.map { it.distanceM }
            GoalKind.WORKOUT -> page.workouts
            GoalKind.STANDING -> page.standingHours
        }
        val target = when (g.kind) {
            GoalKind.SLEEP -> g.target * 60
            GoalKind.DISTANCE -> g.target * 1000
            else -> g.target
        }
        GoalDays(
            goal = g,
            met = values.map { (it ?: -1) >= target },
            hasData = values.mapIndexed { i, v ->
                if (g.kind == GoalKind.WORKOUT) page.workouts[i] > 0 || page.standingHours[i] != null || days[i].recorded else v != null
            },
            paused = days.map { !it.date.isAfter(page.trends.today) && Wellbeing.isPaused(pauses, it.date.toEpochDay()) },
            future = days.map { it.date.isAfter(page.trends.today) },
            // Last night is over.
            open = if (g.kind == GoalKind.SLEEP) null else days.indexOfFirst { it.date == page.trends.today },
        )
    }
}

/** How a goal went over the period, for the summary sentence. */
enum class GoalVerdict { ON_TRACK, SHORT, MIXED, UNKNOWN }

/**
 * On track when met on at least 70 % of the days the band recorded, short when met on 30 % or
 * fewer. Fewer than [VERDICT_DAYS] days say nothing about the period.
 */
fun GoalDays.verdict(): GoalVerdict {
    if (met == null || days < VERDICT_DAYS) return GoalVerdict.UNKNOWN
    val ratio = count / days.toFloat()
    return when {
        ratio >= 0.7f -> GoalVerdict.ON_TRACK
        ratio <= 0.3f -> GoalVerdict.SHORT
        else -> GoalVerdict.MIXED
    }
}

private const val VERDICT_DAYS = 3
