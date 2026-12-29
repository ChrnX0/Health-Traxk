package club.touchtech.openmemeband.ui.workouts

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.CompetedLiftStore
import club.touchtech.openmemeband.health.DiscoveryHistory
import club.touchtech.openmemeband.health.FeltEffortStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RecordsStore
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.SportZonesStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.UsualChanges
import club.touchtech.openmemeband.health.WeeklyExerciseStore
import club.touchtech.openmemeband.health.WorkoutFalls
import club.touchtech.openmemeband.health.WorkoutSuggestionStore
import club.touchtech.openmemeband.health.WristRecord
import club.touchtech.openmemeband.health.addConfirmedWorkout
import club.touchtech.openmemeband.health.external
import club.touchtech.openmemeband.health.falls
import club.touchtech.openmemeband.health.latestVo2
import club.touchtech.openmemeband.health.readings
import club.touchtech.openmemeband.health.recorded
import club.touchtech.openmemeband.health.recordedSpans
import club.touchtech.openmemeband.health.records
import club.touchtech.openmemeband.health.removeConfirmedWorkout
import club.touchtech.openmemeband.health.route
import club.touchtech.openmemeband.health.seconds
import club.touchtech.openmemeband.health.setHearts
import club.touchtech.openmemeband.health.shownDistance
import club.touchtech.openmemeband.health.span
import club.touchtech.openmemeband.health.suggestionReadings
import club.touchtech.openmemeband.health.told
import club.touchtech.openmemeband.health.unusualDays
import club.touchtech.openmemeband.health.vo2s
import club.touchtech.openmemeband.health.way
import club.touchtech.openmemeband.health.weighings
import club.touchtech.openmemeband.health.whenRoom
import club.touchtech.openmemeband.health.workout
import club.touchtech.openmemeband.health.workoutDetailsFile
import club.touchtech.openmemeband.health.workoutFields
import club.touchtech.openmemeband.health.workouts
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.health.wristRecords
import club.touchtech.openmemeband.protocol.activity.BestTimes
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.FeltEffort
import club.touchtech.openmemeband.protocol.activity.HeartAtPace
import club.touchtech.openmemeband.protocol.activity.HeartByMonth
import club.touchtech.openmemeband.protocol.activity.HeartDrift
import club.touchtech.openmemeband.protocol.activity.HeartRates
import club.touchtech.openmemeband.protocol.activity.PulseDrop
import club.touchtech.openmemeband.protocol.activity.RouteMatch
import club.touchtech.openmemeband.protocol.activity.RouteWay
import club.touchtech.openmemeband.protocol.activity.SplitReadings
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.StrengthRecords
import club.touchtech.openmemeband.protocol.activity.TrainingWeeks
import club.touchtech.openmemeband.protocol.activity.UsualCalories
import club.touchtech.openmemeband.protocol.activity.WorkoutCalories
import club.touchtech.openmemeband.protocol.activity.WorkoutField
import club.touchtech.openmemeband.protocol.activity.WorkoutParsers
import club.touchtech.openmemeband.protocol.activity.WorkoutStory
import club.touchtech.openmemeband.protocol.activity.WorkoutSuggestions
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.ui.today.Period
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One kilometre (or the last, shorter stretch) of a route. */
data class Split(
    val km: Double,
    val seconds: Int,
    /** Averages of the readings between the split's own start and end; null when less than half of it has them. */
    val avgHr: Int? = null,
    val cadence: Int? = null,
    /** Metres climbed; null unless every point has a height. */
    val ascentM: Int? = null,
) {
    val paceS: Int get() = (seconds / km).toInt()
    val full: Boolean get() = km >= 0.999
}

/** What a workout shows besides its summary: heart rate, route, zones and splits. */
data class WorkoutExtras(
    /** (unix seconds, bpm) */
    val heartRate: List<Pair<Long, Int>>,
    /** For how many seconds one reading of the [heartRate] stands, at most. */
    val heartHoldS: Int,
    val route: List<HealthStore.Point>,
    /** Time in heart-rate zones; none in any of them when the heart rate stayed below the first. Null without zone data or a profile. */
    val zones: HeartZones?,
    val splits: List<Split>,
    /** In how long the usual distances were gone, wherever in the workout that was. */
    val times: List<BestTimes.Time>,
    /** The workout's own readings, which are what a shared file holds. */
    val samples: List<HealthStore.Sample> = emptyList(),
    /** How the heart rate came down in its rests and after its end. */
    val falls: WorkoutFalls = WorkoutFalls(null, null),
    /** Where in the workout its calories went; null when the band's seconds aren't there or don't add up. */
    val calories: WorkoutCalories? = null,
    /** What the band filled in about the workout, by the name of the field. */
    val fields: Map<WorkoutField, Double> = emptyMap(),
    /** What the heart rate gives its week; null without a heart rate or without zones to go by. */
    val heart: TrainingWeeks.Heart? = null,
)

/**
 * The Workouts tab's extra reading: per-workout detail (samples, route, zones, splits) and
 * whether Health Connect has a workout. Lists, live GPS and sharing come from HealthViewModel.
 */
class WorkoutsViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val health = hub.health

    suspend fun workout(start: Long): HealthStore.Workout? = withContext(Dispatchers.IO) { health.store.workout(start)?.let(health.store::told) }

    suspend fun extras(w: HealthStore.Workout): WorkoutExtras = withContext(Dispatchers.IO) {
        val readings = health.store.readings(w)
        // Only GPS sports have a route: points recorded during a strength workout are not one.
        val route = if (Sports.hasRoute(w)) health.store.route(w.start) else emptyList()
        val fromMinutes = readings.byTheMinute
        val holdS = if (fromMinutes) MINUTE_HOLD_S else SAMPLE_HOLD_S
        val hr = readings.pulse
        val fields = health.store.workoutFields(w.start)
        val sport = Sports.of(w)
        val way = if (sport.distance) w.way(route) else null
        val zoned = health.store.zoned(w, readings, hub.state.value.profile?.maxHeartRate, SportZones.inForce(SportZonesStore.all(getApplication()), sport.code, w.start))
        val seconds = health.store.workoutDetailsFile(w.start)?.let { runCatching { WorkoutParsers.details(it)?.value }.getOrNull() }
        WorkoutExtras(
            heartRate = hr,
            heartHoldS = holdS,
            route = route,
            zones = zoned.zones,
            splits = splits(way, route, hr, readings.samples, holdS),
            times = way?.takeIf { sport.timed }?.let { BestTimes.of(it, sport.pace) }.orEmpty(),
            samples = readings.samples,
            falls = health.store.falls(w, HeartRates.of(if (fromMinutes) emptyList() else hr)),
            calories = seconds?.let { WorkoutCalories.of(it, w.start, fields[WorkoutField.ACTIVE_KCAL]?.roundToInt()) },
            fields = fields,
            heart = zoned.heart,
        )
    }

    /** How [w] compares with the user's own last ones like it, with its ribbon and the sets written down during it. */
    internal suspend fun story(w: HealthStore.Workout, extras: WorkoutExtras): WorkoutStoryPage = withContext(Dispatchers.IO) {
        val date = Instant.ofEpochSecond(w.start).atZone(ZoneId.systemDefault()).toLocalDate()
        val resting = if (Sports.of(w).level) restingOn(date) else null
        val mine = effort(w, extras.falls.drop).copy(resting = resting)
        val alike = WorkoutStory.alike(mine, health.store.workouts().map { effort(it, null) }).map { it.start }.toSet()
        val others = alike.mapNotNull { health.store.workout(it) }.map { x -> effort(health.store.told(x), health.store.falls(x).drop) }
        val usual = others.mapNotNull { x -> x.avgHr?.takeIf { it > 0 } }.sorted().takeIf { it.size >= WorkoutStory.MIN_OTHERS }?.let { it[it.size / 2] }
        val moves = extras.samples.associate { it.time to it.cadence }
        val sessions = StrengthLogStore.sessions(getApplication())
        val recorded = w.recorded()
        val exercises by lazy { StrengthRecords.of(sessions) }
        val lifts = sessions.filter { s -> !s.estimated && s.end >= w.start && s.start <= recorded.until }.flatMap { s ->
            val hearts = health.store.setHearts(s)
            s.exercises.mapNotNull { e ->
                e.sets.filter { it.at in w.start - StrengthLog.AFTER_END_S..w.end + StrengthLog.AFTER_END_S }.takeIf { it.isNotEmpty() }
                    ?.let { sets ->
                        val took = exercises.firstOrNull { it.isCalled(e.name) }?.takenWith(s.start, sets).orEmpty()
                        val before = StrengthLog.previous(sessions, e.name, s.start)?.sets?.filter { !it.warmUp }?.ifEmpty { null }
                        LiftedExercise(e.name, sets, before, took, s.start, sets.mapNotNull { hearts[it.at] }.maxOrNull())
                    }
            }
        }
        // The other workouts of those days may be what the sets noted near this one are of.
        val unwritten = lifts.isEmpty() && recorded.sets &&
            recorded in StrengthLog.unwritten(sessions, health.store.workoutsIn(w.start - DAY_S, w.end + DAY_S).map { it.recorded() })
        WorkoutStoryPage(
            story = WorkoutStory.of(mine, others),
            ribbon = extras.heartRate.takeIf { it.size > MIN_RIBBON }?.let { hr ->
                DayRibbon.workout(
                    date, w.start, w.end,
                    hr.map { (time, bpm) -> DayRibbon.Effort(time, bpm, moves[time]) }, usual,
                )
            },
            againstUsual = usual != null,
            lifts = lifts,
            recoveredAt = w.recoveryHours?.takeIf { it > 0 }?.let { w.end + it * 3600L }?.takeIf { it > System.currentTimeMillis() / 1000 },
            usualCalories = UsualCalories.of(
                alike.map { health.store.workoutFields(it) }.mapNotNull { f -> f[WorkoutField.ACTIVE_KCAL]?.let { kcal -> f[WorkoutField.DURATION]?.let { kcal to it } } },
            ),
            drops = DropsAlike.of(mine, others),
            heart = HeartAtPace.of(mine, others),
            drift = resting?.let { w.way(extras.route) }?.let { HeartDrift.of(it, extras.heartRate, extras.heartHoldS, resting) },
            noteAt = if (unwritten) StrengthLog.emptyIn(sessions, recorded)?.start ?: w.start else null,
        )
    }

    private fun effort(x: HealthStore.Workout, drop: PulseDrop?) = WorkoutStory.Effort(x.start, x.sport, x.seconds(), x.shownDistance(), x.shownPace(), x.avgHr, drop)

    /** Other workouts of the same sport that went the same way, newest first (idea 058). */
    suspend fun sameRoute(w: HealthStore.Workout, route: List<HealthStore.Point>): List<HealthStore.Workout> = withContext(Dispatchers.IO) {
        val mine = route.map { RouteMatch.Point(it.lat, it.lon) }
        val distance = w.distanceM?.takeIf { it > 0 }
        if (mine.size < 2 || distance == null) return@withContext emptyList()
        health.store.workouts().asSequence()
            .filter { it.start != w.start && it.sport == w.sport && Sports.hasRoute(it) }
            .filter { other -> other.distanceM?.let { abs(it - distance) <= distance * 0.15 } == true }
            .take(MAX_ROUTES)
            .filter { other -> RouteMatch.same(mine, health.store.route(other.start).map { RouteMatch.Point(it.lat, it.lon) }) }
            .map(health.store::told)
            .toList()
    }

    // --- training weeks ---

    private val hearts = WorkoutHearts(application, health.store)

    /** As it is saved: until that is read nobody knows whether there is one. */
    private val maxHr: Flow<Int?> = hub.store.state.map { it.profile?.maxHeartRate }.distinctUntilChanged()

    /** The days that the user said weren't ordinary; null until they are read. */
    internal val unusual: StateFlow<Set<Long>?> =
        UsualChanges.flow.map { unusualDays(application) }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** What the heart rate of each of [workouts] gives its week. The page of a workout tells the same. */
    internal fun hearts(workouts: List<HealthStore.Workout>): Flow<Hearts> = hearts.of(workouts, maxHr)

    /** The weeks up to the one that begins on [first], and again as anything they are told by changes. */
    internal fun trainingWeeks(workouts: List<HealthStore.Workout>, first: LocalDate, zone: ZoneId): Flow<TrainingPage> = flow {
        val log = workouts.log(zone)
        fun weeks(hearts: Map<Long, TrainingWeeks.Heart>, ratings: Map<Long, Int>) = TrainingWeeks.of(log, hearts, first, first.dayOfWeek, WEEKS, ratings)
        val inside = weeks(emptyMap(), emptyMap()).flatMap { it.workouts }.mapTo(HashSet()) { it.id }
        val those = workouts.filter { it.start in inside }
        emitAll(
            combine(hearts(those), ratings(those), unusual.filterNotNull(), maxHr) { found, ratings, unusual, max ->
                TrainingPage(weeks(found.of, ratings), log.minOfOrNull { it.date }, unusual, found.unread, zonesKnown = max != null)
            },
        )
    }.flowOn(Dispatchers.IO)

    // --- training months ---

    /**
     * What the heart rate of [runs], all of one sport, says of the months up to the one that begins on [first], each run carried to the same pace; and
     * again as the usual resting heart rate changes. Null when it says nothing.
     */
    internal fun heartByMonth(runs: List<HealthStore.Workout>, first: LocalDate, zone: ZoneId): Flow<HeartMonths?> {
        val efforts = runs.map { effort(it, null) }
        fun of(resting: Int?) = HeartByMonth.of(efforts, resting, first, zone, MONTHS)
        val end = Period.MONTH.endOf(first)
        return combine(health.store.changes, UsualChanges.flow) { _, _ -> restingOn(LocalDate.now(zone).takeIf { it < end } ?: end) }.distinctUntilChanged()
            // Any resting heart rate tells whether there are runs that only wait for it.
            .map { resting -> if (resting != null) of(resting)?.let(::HeartMonths) else of(60)?.let { HeartMonths(null) } }
            .flowOn(Dispatchers.IO)
    }

    // --- VO₂ max ---

    /** What the page of the VO₂ max is told by, and again as any of it changes. */
    internal fun vo2(today: LocalDate, zone: ZoneId): Flow<Vo2Page> =
        combine(health.store.changes, hub.store.state.map { it.profile }.distinctUntilChanged(), WeeklyExerciseStore.changes, UsualChanges.flow) { _, profile, _, _ ->
            val others = health.store.external("vo2", 0, Long.MAX_VALUE, limit = 1).isNotEmpty()
            Vo2Page(health.store.vo2s(), profile, restingOn(today), WeeklyExerciseStore.answer(getApplication()), today, zone, others)
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** The latest value, alone in the list, or an empty list where there is none; null until it is known. */
    internal val latestVo2: StateFlow<List<HealthStore.Vo2>?> =
        health.store.changes.map { listOfNotNull(health.store.latestVo2()) }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // --- strength ---

    /** Where the load of [e] stands among the people who compete, and again as the body weight, the profile or what the user says of the exercise changes. */
    internal fun competed(e: StrengthRecords.Exercise, zone: ZoneId): Flow<Competed> {
        val person = hub.store.state.map { it.profile to it.weights }.distinctUntilChanged()
        val others = health.others.state.map { it.version }.distinctUntilChanged()
        return combine(person, others, health.store.changes, CompetedLiftStore.changes) { (profile, weights), _, _, _ ->
            val answer = CompetedLiftStore.said(getApplication())[StrengthLog.key(e.name)]
            Competed.of(e, answer, profile, weights, { health.store.weighings() }, zone)
        }.distinctUntilChanged().flowOn(Dispatchers.IO)
    }

    // --- records ---

    /** Over [workouts], without the ones that the user left out. The best times come once every route is read; until then it says how many are left. */
    internal fun records(workouts: List<HealthStore.Workout>): Flow<Records> = health.routeTimes.of(workouts).map { found ->
        val leftOut = RecordsStore.leftOut(getApplication())
        val times = if (found.unread == 0) found.of else emptyMap()
        Records(workouts.records(leftOut, times), leftOut, times, found.unread)
    }.flowOn(Dispatchers.IO)

    /** Those over [workouts] that the band is told of, and those that still wait at [now], in milliseconds. */
    internal suspend fun onWrist(workouts: List<HealthStore.Workout>, now: Long): List<WristRecord> =
        withContext(Dispatchers.IO) { workouts.wristRecords(RecordsStore.leftOut(getApplication()), now / 1000) }

    /** Whether the workout begun at [start] counts for the records. */
    fun setCounted(start: Long, counted: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { RecordsStore.setCounted(getApplication(), start, counted) }
    }

    // --- how hard it was to the user ---

    /** The numbers given to [workouts], by when each began, and again as any of them changes. */
    private fun ratings(workouts: List<HealthStore.Workout>): Flow<Map<Long, Int>> =
        FeltEffortStore.changes.map { FeltEffort.of(workouts.map { it.span }, FeltEffortStore.given(getApplication())) }

    /** The number given to [w] and those of the [workouts] of its sport, and again as any of them changes. */
    internal fun felt(w: HealthStore.Workout, workouts: List<HealthStore.Workout>): Flow<Felt> {
        val sport = Sports.of(w).name
        return ratings((workouts.filter { Sports.of(it).name == sport } + w).distinctBy { it.start }).map { ratings ->
            val given = ratings.map { (start, rating) -> FeltEffort.Rated(start, rating) }
            val mine = given.firstOrNull { it.start == w.start }
            Felt(mine?.rating, mine?.let { FeltEffort.against(it, given) }, asking = FeltEffort.canAsk(w.end, now = System.currentTimeMillis() / 1000))
        }.flowOn(Dispatchers.IO)
    }

    /** Which of the [workouts] to ask about where they are listed, and again as one gets an answer. */
    internal fun question(workouts: List<HealthStore.Workout>): Flow<FeltEffort.Question?> = FeltEffortStore.changes.map {
        FeltEffort.question(workouts.map { it.span }, FeltEffortStore.answers(getApplication()), now = System.currentTimeMillis() / 1000)
    }.flowOn(Dispatchers.IO)

    /** Gives a [workout] a number, or leaves it without one when [rating] is null. */
    internal fun rate(workout: Span, rating: Int?) {
        viewModelScope.launch(Dispatchers.IO) { FeltEffortStore.rate(getApplication(), workout, rating) }
    }

    // --- suggested workouts (idea 055) ---

    /** Stretches of the last [SUGGEST_DAYS] days that look like a workout nobody recorded. */
    val suggestions: StateFlow<List<WorkoutSuggestions.Suggestion>> = combine(
        health.store.changes,
        WorkoutSuggestionStore.changes,
        hub.state.map { it.profile?.maxHeartRate }.distinctUntilChanged(),
    ) { _, _, maxHr ->
        val now = System.currentTimeMillis() / 1000
        val from = now - SUGGEST_DAYS * 86_400
        val dismissed = WorkoutSuggestionStore.dismissed(getApplication())
        WorkoutSuggestions.detect(health.store.suggestionReadings(from, now), health.store.recordedSpans(from, now), maxHr)
            // One still going on would only be half a workout.
            .filter { it.end <= now - SETTLED_S }
            .filter { s -> dismissed.none { it.first < s.end && it.last > s.start } }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Adds [s] as a workout of [sportCode], from the readings the band already sent. */
    fun confirm(s: WorkoutSuggestions.Suggestion, sportCode: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val sport = SportCodes.byCode(sportCode)
            val distance = s.distanceM?.takeIf { it > 0 && sport?.distance == true }
            health.store.whenRoom {
                addConfirmedWorkout(
                    HealthStore.Workout(
                        start = s.start,
                        end = s.end,
                        tz = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(s.start)).totalSeconds,
                        sport = sportCode,
                        // Freestyle: the family without a route, whatever the sport.
                        fileSubtype = 8,
                        durationS = (s.end - s.start).toInt(),
                        distanceM = distance,
                        kcal = s.activeKcal,
                        avgHr = s.avgHeartRate,
                        maxHr = s.maxHeartRate,
                        minHr = s.minHeartRate,
                        steps = s.steps,
                        avgPaceS = distance?.takeIf { sport?.pace == true }?.let { ((s.end - s.start) * 1000 / it).toInt() },
                        avgCadence = s.cadence,
                        ascentM = null,
                        descentM = null,
                        load = null,
                        effect = null,
                    ),
                )
            }
        }
    }

    fun dismiss(s: WorkoutSuggestions.Suggestion) {
        viewModelScope.launch(Dispatchers.IO) {
            val keepAfter = System.currentTimeMillis() / 1000 - 2 * SUGGEST_DAYS * 86_400
            WorkoutSuggestionStore.dismiss(getApplication(), s.start..s.end, keepAfter)
        }
    }

    /** Takes away [w], which the user had confirmed, and what they said of it. */
    fun removeConfirmed(w: HealthStore.Workout) {
        viewModelScope.launch(Dispatchers.IO) {
            health.store.whenRoom { if (removeConfirmedWorkout(w.start)) FeltEffortStore.forget(getApplication(), w.span) }
        }
    }

    // --- zones per sport (idea 056) ---

    /** What the zone editor starts from: the profile's max heart rate and the usual resting one, or the last one measured until there is a usual. */
    suspend fun heartBasis(): Pair<Int?, Int?> = withContext(Dispatchers.IO) {
        hub.state.value.profile?.maxHeartRate to restingOn(LocalDate.now())
    }

    /** The resting heart rate that was usual on [date], or the last one measured until then while there was no usual. */
    private fun restingOn(date: LocalDate): Int? {
        val history = DiscoveryHistory.upTo(getApplication(), health.store, date, ZoneId.systemDefault())
        return (history.usual(NightMetric.RESTING_HR, date.toEpochDay())?.typical?.value ?: history.readings[NightMetric.RESTING_HR]?.lastOrNull()?.value)?.roundToInt()
    }

    suspend fun inHealthConnect(w: HealthStore.Workout): Boolean = withContext(Dispatchers.IO) { health.healthConnect.holds(w) }

    companion object {
        private const val SUGGEST_DAYS = 14L

        private const val SETTLED_S = 15 * 60L

        private const val MAX_ROUTES = 40

        /** Heart readings a ribbon needs to say anything. */
        private const val MIN_RIBBON = 5

        private const val DAY_S = 86_400L

        /** How long one reading stands for: the band's workout samples, or the all-day ones a minute apart. */
        private const val SAMPLE_HOLD_S = 30
        private const val MINUTE_HOLD_S = 90

        /** The kilometres of the [way] along its [route]. */
        fun splits(way: RouteWay?, route: List<HealthStore.Point>, heartRate: List<Pair<Long, Int>>, samples: List<HealthStore.Sample>, heartHoldS: Int): List<Split> {
            val cadence = samples.mapNotNull { s -> s.cadence?.takeIf { it > 0 }?.let { s.time to it } }
            return way?.kilometres().orEmpty().map { m ->
                Split(
                    km = m.metres / 1000.0,
                    seconds = m.seconds,
                    avgHr = SplitReadings.average(heartRate, m.from, m.to, heartHoldS)?.value,
                    cadence = SplitReadings.average(cadence, m.from, m.to, SAMPLE_HOLD_S)?.value,
                    ascentM = SplitReadings.ascent(route.filter { it.time >= m.from && it.time <= m.to }.map { it.alt }),
                )
            }
        }
    }
}
