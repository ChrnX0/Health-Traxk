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
import club.touchtech.openmemeband.health.WorkoutSuggestionStore
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.protocol.activity.WorkoutParsers
import club.touchtech.openmemeband.protocol.activity.WorkoutSuggestions
import java.time.Instant
import java.time.ZoneId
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
data class Split(val km: Double, val seconds: Int) {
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
            splits = if (Sports.of(w).distance) splits(route) else emptyList(),
            savedToHealthConnect = inHealthConnect(w),
        )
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
        private const val SETTLED_S = 15 * 60L

        fun splits(route: List<HealthStore.Point>): List<Split> {
            if (route.size < 2) return emptyList()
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
                    out += Split(1.0, (t - splitStartT).toInt())
                    splitStartT = t
                    nextMark += 1000.0
                }
                total += d
            }
            if (out.isEmpty()) return emptyList()
            val rest = total - (nextMark - 1000.0)
            val restT = route.last().time - splitStartT
            if (rest >= 50 && restT > 0) out += Split(rest / 1000.0, restT.toInt())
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
