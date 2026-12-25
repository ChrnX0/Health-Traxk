package club.touchtech.openmemeband.ui.workouts

import android.content.Context
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SportZonesStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.WorkoutReadings
import club.touchtech.openmemeband.health.heartMarks
import club.touchtech.openmemeband.health.readings
import club.touchtech.openmemeband.health.workoutSummaryFile
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.protocol.activity.TrainingWeeks
import club.touchtech.openmemeband.protocol.activity.WorkoutParsers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the heart rate of a workout comes to: the time in each of its [zones], as its page shows them, and what it gives its week. */
internal class ZonedHeart(val zones: HeartZones?, val heart: TrainingWeeks.Heart?)

/** The heart rate in the [readings] of [w] by the zones that count for it: the user's [own], the band's, or those of a [maxHr]. */
internal fun HealthStore.zoned(w: HealthStore.Workout, readings: WorkoutReadings, maxHr: Int?, own: SportZones.Version?): ZonedHeart {
    val summary = workoutSummaryFile(w.start)?.let { runCatching { WorkoutParsers.summary(it)?.value }.getOrNull() }
    val gap = if (readings.byTheMinute) HeartZoneMath.MINUTE_GAP_S else HeartZoneMath.MAX_GAP_S
    val zones = HeartZoneMath.build(summary?.hrZones, summary?.hrZoneLowerLimits, summary?.hrZoneMethod, readings.pulse, maxHr, gap, own)
    return ZonedHeart(zones, zones?.let { TrainingWeeks.Heart(it.zones.map(HeartZone::seconds), maxOf(it.totalSeconds, HeartZoneMath.read(readings.pulse, gap))) })
}

/** What the heart rate of each workout gives its week, by when the workout began. While some are still [unread], those aren't here. */
internal data class Hearts(val of: Map<Long, TrainingWeeks.Heart>, val unread: Int = 0)

/**
 * Reads the heart rate of each workout once, since an hour of training is 3,600 readings. What it came to is kept while the app is open, and
 * found again when the readings, the zones that count for them or the maximum heart rate are others.
 */
internal class WorkoutHearts(private val context: Context, private val store: HealthStore) {
    private data class Mark(val readings: String, val zones: SportZones.Version?, val maxHr: Int?)

    private class Kept(val mark: Mark, val heart: TrainingWeeks.Heart?)

    private val lock = Mutex()
    private val kept = HashMap<Long, Kept>()

    /** Those of [workouts], and again as any of it changes. With many to read, it tells how many are left as it goes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun of(workouts: List<HealthStore.Workout>, maxHr: Flow<Int?>): Flow<Hearts> =
        combine(store.changes, SportZonesStore.changes, maxHr) { _, _, max -> marks(workouts, max) }.distinctUntilChanged().transformLatest { marks ->
            val left = lock.withLock { workouts.filter { kept[it.start]?.mark != marks[it.start] } }
            left.forEachIndexed { i, w ->
                if (left.size > FEW && i % FEW == 0) emit(Hearts(known(marks), left.size - i))
                lock.withLock {
                    val mark = marks.getValue(w.start)
                    // Another page may have read it meanwhile.
                    if (kept[w.start]?.mark != mark) kept[w.start] = Kept(mark, store.zoned(w, store.readings(w), mark.maxHr, mark.zones).heart)
                }
            }
            emit(Hearts(known(marks)))
        }.flowOn(Dispatchers.IO)

    /** What the heart rate of each workout depends on. One without readings of its own has those of the day's minutes, which any sync may bring. */
    private fun marks(workouts: List<HealthStore.Workout>, maxHr: Int?): Map<Long, Mark> {
        val from = workouts.minOfOrNull { it.start } ?: return emptyMap()
        val readings = store.kept("heart marks" to from) { store.heartMarks(from) }
        val zones = SportZonesStore.all(context)
        return workouts.associate { it.start to Mark(readings[it.start] ?: "minutes ${store.changes.value}", SportZones.inForce(zones, Sports.of(it).code, it.start), maxHr) }
    }

    private suspend fun known(marks: Map<Long, Mark>): Map<Long, TrainingWeeks.Heart> = lock.withLock {
        buildMap { marks.forEach { (start, mark) -> kept[start]?.takeIf { it.mark == mark }?.heart?.let { put(start, it) } } }
    }

    private companion object {
        /** So many workouts are read without a word. */
        const val FEW = 10
    }
}
