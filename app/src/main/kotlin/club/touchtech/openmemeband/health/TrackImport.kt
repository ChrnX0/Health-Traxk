package club.touchtech.openmemeband.health

import android.content.Context
import android.net.Uri
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.data.SessionOverlap
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.fit.TrackActivity
import club.touchtech.openmemeband.protocol.fit.TrackFileException
import club.touchtech.openmemeband.protocol.fit.TrackFiles
import java.time.Instant
import java.time.ZoneId

/**
 * Workouts from other apps' GPX, TCX and FIT files (item 071). [read] only looks; [save] writes what the
 * user kept. An activity that shares time with a recorded workout is never written over it.
 */
object TrackImport {
    data class Found(val activity: TrackActivity, val match: SessionOverlap.Match)

    data class Report(
        val found: List<Found>,
        /** How many files couldn't be used, by reason. */
        val refused: Map<TrackFileException.Reason, Int>,
        val empty: Int,
    )

    fun read(context: Context, store: HealthStore, uris: List<Uri>): Report {
        val activities = ArrayList<TrackActivity>()
        val refused = HashMap<TrackFileException.Reason, Int>()
        var empty = 0
        uris.forEach { uri ->
            val reason = try {
                val read = context.contentResolver.openInputStream(uri)?.use(TrackFiles::read)
                if (read != null) {
                    if (read.isEmpty()) empty++
                    activities += read
                    null
                } else {
                    TrackFileException.Reason.DAMAGED
                }
            } catch (e: TrackFileException) {
                e.reason
            } catch (e: java.io.IOException) {
                TrackFileException.Reason.DAMAGED
            } catch (e: SecurityException) {
                // The app that shared the file took the permission back; the others in the pick still count.
                TrackFileException.Reason.DAMAGED
            }
            if (reason != null) refused[reason] = (refused[reason] ?: 0) + 1
        }
        LogBook.i("Track import: ${uris.size} files, ${activities.size} activities, ${refused.values.sum()} refused")
        return Report(match(activities, recorded(store, activities)), refused, empty)
    }

    /** Each activity against the workouts already here and the ones earlier in the same pick. */
    internal fun match(activities: List<TrackActivity>, recorded: List<Span>): List<Found> {
        val taken = recorded.toMutableList()
        return activities.sortedBy { it.start }.map { a ->
            val span = Span(a.start, a.end)
            val match = SessionOverlap.match(span, taken)
            if (match == SessionOverlap.Match.NEW) taken += span
            Found(a, match)
        }.sortedByDescending { it.activity.start }
    }

    private fun recorded(store: HealthStore, activities: List<TrackActivity>): List<Span> {
        if (activities.isEmpty()) return emptyList()
        return store.workoutSpans(activities.minOf { it.start }, activities.maxOf { it.end }).map { Span(it.first, it.last) }
    }

    /** Writes [chosen]; returns how many went in. */
    fun save(store: HealthStore, chosen: List<TrackActivity>): Int = chosen.count { a ->
        store.addFileWorkout(
            workout(a),
            a.points.filter { it.heartRate != null || it.speedMs != null || it.cadence != null }
                .map { HealthStore.Sample(it.time, it.heartRate, it.speedMs, it.cadence) },
            a.points.mapNotNull { p ->
                val lat = p.lat
                val lon = p.lon
                if (lat == null || lon == null) null else HealthStore.Point(p.time, lat, lon, p.altitudeM, null)
            },
        )
    }

    internal fun workout(a: TrackActivity, zone: ZoneId = ZoneId.systemDefault()): HealthStore.Workout {
        val code = a.sport.bandCode
        val sport = SportCodes.byCode(code)
        val moving = a.movingSeconds ?: (a.end - a.start).toInt()
        // A route on a sport that never shows one still counts as an outdoor workout.
        val subtype = if (code <= LAST_SUBTYPE && Sports.hasRoute(code, code) || !a.hasRoute) code.takeIf { it <= LAST_SUBTYPE } ?: FREESTYLE else OUTDOOR
        return HealthStore.Workout(
            start = a.start,
            end = a.end,
            tz = a.zoneOffsetSeconds ?: zone.rules.getOffset(Instant.ofEpochSecond(a.start)).totalSeconds,
            sport = if (code == FREESTYLE && a.hasRoute) OUTDOOR else code,
            fileSubtype = subtype,
            durationS = moving,
            distanceM = a.distanceM,
            kcal = a.kcal,
            avgHr = a.avgHr,
            maxHr = a.maxHr,
            minHr = a.points.mapNotNull { it.heartRate }.minOrNull(),
            steps = null,
            avgPaceS = a.distanceM?.takeIf { it > 0 && sport?.pace == true }?.let { (moving * 1000L / it).toInt() },
            // On foot, some apps count strides and some count steps; below this it can't be told which.
            avgCadence = a.points.mapNotNull { it.cadence?.takeIf { c -> c > 0 } }.takeIf { it.isNotEmpty() }?.average()?.toInt()
                ?.takeIf { sport?.pace != true || it >= STEPS_FOR_SURE },
            ascentM = a.ascentM,
            descentM = a.descentM,
            load = null,
            effect = null,
        )
    }

    private const val LAST_SUBTYPE = 25
    private const val FREESTYLE = 8
    private const val STEPS_FOR_SURE = 120
    private const val OUTDOOR = 22
}
