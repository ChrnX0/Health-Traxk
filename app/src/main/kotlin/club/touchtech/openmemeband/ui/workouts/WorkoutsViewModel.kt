package club.touchtech.openmemeband.ui.workouts

import android.app.Application
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.SportZonesStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.WorkoutSuggestionStore
import club.touchtech.openmemeband.health.addConfirmedWorkout
import club.touchtech.openmemeband.health.minutes
import club.touchtech.openmemeband.health.recordedSpans
import club.touchtech.openmemeband.health.removeConfirmedWorkout
import club.touchtech.openmemeband.health.restingHrs
import club.touchtech.openmemeband.health.route
import club.touchtech.openmemeband.health.samples
import club.touchtech.openmemeband.health.workout
import club.touchtech.openmemeband.health.workoutSummaryFile
import club.touchtech.openmemeband.health.workouts
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery
import club.touchtech.openmemeband.protocol.activity.RouteMatch
import club.touchtech.openmemeband.protocol.activity.SplitReadings
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.WorkoutParsers
import club.touchtech.openmemeband.protocol.activity.WorkoutStory
import club.touchtech.openmemeband.protocol.activity.WorkoutSuggestions
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
    val route: List<HealthStore.Point>,
    /** Time in heart-rate zones. Null without zone data or a profile. */
    val zones: HeartZones?,
    val splits: List<Split>,
    val savedToHealthConnect: Boolean,
    /** The workout's own readings, which are what a shared file holds. */
    val samples: List<HealthStore.Sample> = emptyList(),
    /** How the heart rate fell once the workout ended, from the readings around and after its end. */
    val recovery: HeartRateRecovery? = null,
)

/**
 * The Workouts tab's extra reading: per-workout detail (samples, route, zones, splits) and
 * whether a workout already went to Health Connect. Lists, live GPS and sharing come from
 * HealthViewModel.
 */
class WorkoutsViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val health = hub.health

    suspend fun workout(start: Long): HealthStore.Workout? = withContext(Dispatchers.IO) { health.store.workout(start) }

    suspend fun extras(w: HealthStore.Workout): WorkoutExtras = withContext(Dispatchers.IO) {
        val samples = health.store.samples(w.start)
        // Only GPS sports have a route: points recorded during a strength workout are not one.
        val route = if (Sports.hasRoute(w)) health.store.route(w.start) else emptyList()
        val own = samples.mapNotNull { s -> s.hr?.takeIf { it > 0 }?.let { s.time to it } }
        // Imported Mi Fitness workouts carry no samples of their own: use the all-day readings
        // stored for the same time instead (about one a minute).
        val fromMinutes = own.isEmpty()
        val hr = if (!fromMinutes) own else health.store.minutes(w.start, w.end + 1).mapNotNull { m -> m.hr?.takeIf { it > 0 }?.let { m.time to it } }
        val summary = health.store.workoutSummaryFile(w.start)?.let { runCatching { WorkoutParsers.summary(it)?.value }.getOrNull() }
        WorkoutExtras(
            heartRate = hr,
            route = route,
            zones = HeartZoneMath.build(
                bandSeconds = summary?.hrZones,
                bandLimits = summary?.hrZoneLowerLimits,
                methodCode = summary?.hrZoneMethod,
                hr = hr,
                maxHr = hub.state.value.profile?.maxHeartRate,
                maxGapS = if (fromMinutes) HeartZoneMath.MINUTE_GAP_S else HeartZoneMath.MAX_GAP_S,
                own = SportZones.inForce(SportZonesStore.all(getApplication()), Sports.of(w).code, w.start),
            ),
            splits = if (Sports.of(w).distance) splits(route, hr, samples, if (fromMinutes) MINUTE_HOLD_S else SAMPLE_HOLD_S) else emptyList(),
            savedToHealthConnect = inHealthConnect(w),
            samples = samples,
            recovery = HeartRateRecovery.compute(
                (hr + health.store.minutes(w.end, w.end + RECOVERY_S).mapNotNull { m -> m.hr?.let { m.time to it } })
                    .map { HeartRateRecovery.Sample(it.first, it.second) },
                w.end,
            ),
        )
    }

    /** How [w] compares with the user's own last ones like it, with its ribbon and the sets written down during it. */
    internal suspend fun story(w: HealthStore.Workout, extras: WorkoutExtras): WorkoutStoryPage = withContext(Dispatchers.IO) {
        fun effort(x: HealthStore.Workout, drop: Int?) = WorkoutStory.Effort(x.start, x.sport, x.seconds(), x.distanceM, x.avgPaceS, x.avgHr, drop)
        val mine = effort(w, extras.recovery?.drop1MinBpm)
        val alike = WorkoutStory.alike(mine, health.store.workouts().map { effort(it, null) }).map { it.start }.toSet()
        val others = alike.mapNotNull { health.store.workout(it) }.map { x -> effort(x, drop(x)) }
        val usual = others.mapNotNull { x -> x.avgHr?.takeIf { it > 0 } }.sorted().takeIf { it.size >= WorkoutStory.MIN_OTHERS }?.let { it[it.size / 2] }
        val moves = extras.samples.associate { it.time to it.cadence }
        val sessions = StrengthLogStore.sessions(getApplication())
        val lifts = sessions.filter { s -> !s.estimated && s.end >= w.start && s.start <= w.end }.flatMap { s ->
            s.exercises.mapNotNull { e ->
                e.sets.filter { it.at in w.start - SET_SLACK_S..w.end + SET_SLACK_S }.takeIf { it.isNotEmpty() }
                    ?.let { LiftedExercise(e.name, it, StrengthLog.previous(sessions, e.name, s.start)?.sets) }
            }
        }
        WorkoutStoryPage(
            story = WorkoutStory.of(mine, others),
            ribbon = extras.heartRate.takeIf { it.size > MIN_RIBBON }?.let { hr ->
                DayRibbon.workout(
                    Instant.ofEpochSecond(w.start).atZone(ZoneId.systemDefault()).toLocalDate(), w.start, w.end,
                    hr.map { (time, bpm) -> DayRibbon.Effort(time, bpm, moves[time]) }, usual,
                )
            },
            againstUsual = usual != null,
            lifts = lifts,
            recoveredAt = w.recoveryHours?.takeIf { it > 0 }?.let { w.end + it * 3600L }?.takeIf { it > System.currentTimeMillis() / 1000 },
        )
    }

    private fun drop(w: HealthStore.Workout): Int? {
        val own = health.store.samples(w.start).mapNotNull { s -> s.hr?.takeIf { it > 0 }?.let { HeartRateRecovery.Sample(s.time, it) } }
        val minutes = health.store.minutes(w.end - 60, w.end + RECOVERY_S).mapNotNull { m -> m.hr?.let { HeartRateRecovery.Sample(m.time, it) } }
        return HeartRateRecovery.compute(own + minutes, w.end)?.drop1MinBpm
    }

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
            .toList()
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
        val readings = health.store.minutes(from, now).map { WorkoutSuggestions.Reading(it.time, it.steps, it.hr, it.distance, it.activeKcal) }
        val dismissed = WorkoutSuggestionStore.dismissed(getApplication())
        WorkoutSuggestions.detect(readings, health.store.recordedSpans(from, now), maxHr)
            // One still going on would only be half a workout.
            .filter { it.end <= now - SETTLED_S }
            .filter { s -> dismissed.none { it.first < s.end && it.last > s.start } }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Adds [s] as a workout of [sportCode], from the readings the band already sent. */
    fun confirm(s: WorkoutSuggestions.Suggestion, sportCode: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val sport = SportCodes.byCode(sportCode)
            val distance = s.distanceM?.takeIf { it > 0 && sport?.distance == true }
            health.store.addConfirmedWorkout(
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

    fun dismiss(s: WorkoutSuggestions.Suggestion) {
        viewModelScope.launch(Dispatchers.IO) {
            val keepAfter = System.currentTimeMillis() / 1000 - 2 * SUGGEST_DAYS * 86_400
            WorkoutSuggestionStore.dismiss(getApplication(), s.start..s.end, keepAfter)
        }
    }

    fun removeConfirmed(start: Long) {
        viewModelScope.launch(Dispatchers.IO) { health.store.removeConfirmedWorkout(start) }
    }

    // --- zones per sport (idea 056) ---

    /** What the zone editor starts from: the profile's max heart rate and the usual resting one. */
    suspend fun heartBasis(): Pair<Int?, Int?> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis() / 1000
        val resting = health.store.restingHrs(now - 30 * 86_400L, now).map { it.second }.sorted()
        hub.state.value.profile?.maxHeartRate to resting.getOrNull(resting.size / 2)
    }

    private suspend fun inHealthConnect(w: HealthStore.Workout): Boolean {
        val hc = health.healthConnect
        if (w.fromFile || w.start in hc.leftOut) return false
        if (!hc.enabled || hc.availability() != HealthConnectExport.Availability.AVAILABLE) return false
        val status = hc.status.value
        val last = status.lastExportMillis ?: return false
        if (status.lastResult?.startsWith("Failed") == true) return false
        // Each export covers everything up to its own time, so a workout that ended before it is in.
        if (last / 1000 < w.end) return false
        return HealthPermission.getWritePermission(ExerciseSessionRecord::class) in hc.granted()
    }

    companion object {
        private const val SUGGEST_DAYS = 14L

        /** Two minutes and the slack around them. */
        private const val RECOVERY_S = 180L
        private const val SETTLED_S = 15 * 60L

        private const val MAX_ROUTES = 40

        /** Heart readings a ribbon needs to say anything. */
        private const val MIN_RIBBON = 5

        /** The last set is often noted just after the workout was ended on the band. */
        private const val SET_SLACK_S = 120L

        /** How long one reading stands for: the band's workout samples, or the all-day ones a minute apart. */
        private const val SAMPLE_HOLD_S = 30
        private const val MINUTE_HOLD_S = 90

        fun splits(
            route: List<HealthStore.Point>,
            heartRate: List<Pair<Long, Int>> = emptyList(),
            samples: List<HealthStore.Sample> = emptyList(),
            heartHoldS: Int = SAMPLE_HOLD_S,
        ): List<Split> {
            if (route.size < 2) return emptyList()
            val cadence = samples.mapNotNull { s -> s.cadence?.takeIf { it > 0 }?.let { s.time to it } }
            fun split(km: Double, from: Double, to: Double) = Split(
                km = km,
                seconds = (to - from).toInt(),
                avgHr = SplitReadings.average(heartRate, from, to, heartHoldS)?.value,
                cadence = SplitReadings.average(cadence, from, to, SAMPLE_HOLD_S)?.value,
                ascentM = SplitReadings.ascent(route.filter { it.time >= from && it.time <= to }.map { it.alt }),
            )
            val out = mutableListOf<Split>()
            var total = 0.0
            var splitStartT = route.first().time.toDouble()
            var nextMark = 1000.0
            for (i in 1 until route.size) {
                val a = route[i - 1]
                val b = route[i]
                val d = metres(a, b)
                if (d <= 0) continue
                while (total + d >= nextMark) {
                    val f = (nextMark - total) / d
                    val t = a.time + f * (b.time - a.time)
                    out += split(1.0, splitStartT, t)
                    splitStartT = t
                    nextMark += 1000.0
                }
                total += d
            }
            if (out.isEmpty()) return emptyList()
            val rest = total - (nextMark - 1000.0)
            val restT = route.last().time - splitStartT
            if (rest >= 50 && restT > 0) out += split(rest / 1000.0, splitStartT, route.last().time.toDouble())
            return out
        }

        private fun metres(a: HealthStore.Point, b: HealthStore.Point): Double {
            val r = 6_371_000.0
            val la1 = Math.toRadians(a.lat)
            val la2 = Math.toRadians(b.lat)
            val dLa = la2 - la1
            val dLo = Math.toRadians(b.lon - a.lon)
            val h = sin(dLa / 2) * sin(dLa / 2) + cos(la1) * cos(la2) * sin(dLo / 2) * sin(dLo / 2)
            return 2 * r * asin(sqrt(h.coerceIn(0.0, 1.0)))
        }
    }
}
