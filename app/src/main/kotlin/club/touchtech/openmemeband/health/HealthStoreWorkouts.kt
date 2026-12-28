package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.health.HealthStore.Companion.CONFIRMED_FILE
import club.touchtech.openmemeband.health.HealthStore.Companion.IMPORT_FILE
import club.touchtech.openmemeband.health.HealthStore.Companion.PHONE_FILE
import club.touchtech.openmemeband.health.HealthStore.Companion.TRACK_FILE
import club.touchtech.openmemeband.health.HealthStore.Point
import club.touchtech.openmemeband.health.HealthStore.Sample
import club.touchtech.openmemeband.health.HealthStore.Vo2
import club.touchtech.openmemeband.health.HealthStore.Workout
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.HeartRates
import club.touchtech.openmemeband.protocol.activity.WorkoutDetails
import club.touchtech.openmemeband.protocol.activity.WorkoutField
import club.touchtech.openmemeband.protocol.data.SessionOverlap
import club.touchtech.openmemeband.protocol.data.Span as RecordedSpan
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.update

// Workouts with their samples and routes, and the figures read from them.
// One subject of [HealthStore], which holds the database itself.

private const val WORKOUT_COLUMNS = "start, end_ts, tz, sport, file_subtype, duration_s, distance_m, kcal, avg_hr, max_hr, " +
    "min_hr, steps, avg_pace_s, avg_cadence, ascent_m, descent_m, load, effect, phone_gps, vo2_max, vo2_max_level, " +
    "recovery_hours, anaerobic_effect, aerobic_level, anaerobic_level, load_level, vitality_gain, file"

/** The band's summary file for a workout, for fields the workouts table doesn't keep (HR zones). */
fun HealthStore.workoutSummaryFile(start: Long): ActivityFile? = readableDatabase.rawQuery(
    "SELECT r.bytes, r.band FROM workouts w JOIN raw_files r ON r.key = w.file WHERE w.start = ?",
    arrayOf(start.toString()),
).use { c -> if (c.moveToFirst()) runCatching { c.activityFile() }.getOrNull() else null }

/** The band's file with every second of a workout, for what the samples table doesn't keep (calories). */
fun HealthStore.workoutDetailsFile(start: Long): ActivityFile? = readableDatabase.rawQuery(
    "SELECT r.bytes, r.band FROM workouts w JOIN raw_files r ON r.type = 1 AND r.ts = w.start AND r.subtype = w.file_subtype AND r.detail = 0 WHERE w.start = ?",
    arrayOf(start.toString()),
).use { c -> if (c.moveToFirst()) runCatching { c.activityFile() }.getOrNull() else null }

/** What is known of a workout moment by moment. [byTheMinute]: its pulse is that of the day's minutes, about one each. */
class WorkoutReadings(val samples: List<Sample>, val byTheMinute: Boolean) {
    /** When the heart beat and how fast. */
    val pulse: List<Pair<Long, Int>> = samples.mapNotNull { s -> s.hr?.takeIf { it > 0 }?.let { s.time to it } }
}

/**
 * The readings of [w]. One from a Mi Fitness export, or found by the app and confirmed, brings no pulse of its own: it has the one
 * the band took all day, in the minutes stored for the same time.
 */
fun HealthStore.readings(w: Workout): WorkoutReadings {
    val own = samples(w.start)
    if (own.any { (it.hr ?: 0) > 0 }) return WorkoutReadings(own, byTheMinute = false)
    val pulse = minuteHeartRates(w.start, w.end + 1)
    val at = own.associateBy { it.time }
    val filled = pulse.times.zip(pulse.bpm.asIterable()) { time, bpm -> (at[time] ?: Sample(time, null, null, null)).copy(hr = bpm) }
    val told = pulse.times.toSet()
    return WorkoutReadings((own.filter { it.time !in told } + filled).sortedBy { it.time }, byTheMinute = true)
}

/** The workout with the pulse its page gives it: what it came with, and where that is missing what [pulse] adds up to. */
internal fun Workout.withPulse(pulse: List<Pair<Long, Int>>): Workout = copy(
    avgHr = avgHr?.takeIf { it > 0 } ?: pulse.takeIf { it.isNotEmpty() }?.map { it.second }?.average()?.roundToInt(),
    maxHr = maxHr?.takeIf { it > 0 } ?: pulse.maxOfOrNull { it.second },
)

/**
 * [w] as every page tells of it: one that came without a pulse has that of its [readings]. For what is shown or handed over only:
 * what is stored stays as it came, so that a better copy of the workout can still fill it in.
 */
fun HealthStore.told(w: Workout): Workout =
    if ((w.avgHr ?: 0) > 0 && (w.maxHr ?: 0) > 0) w else w.withPulse(readings(w).pulse)

/** Each workout's start and its own training load, for days whose summary has none. */
fun HealthStore.workoutLoads(): List<Pair<Long, Int>> = readableDatabase.rawQuery("SELECT start, load FROM workouts WHERE load IS NOT NULL", null)
    .use { c -> c.map { it.getLong(0) to it.getInt(1) } }

/**
 * Every VO₂ max at or before [before], the newest first: from the band's workouts, and from an import. The import tells some twice, in the workout and
 * by itself: one with the same number on the day of a workout is that workout's.
 */
fun HealthStore.vo2s(before: Long = Long.MAX_VALUE): List<Vo2> {
    val zone = ZoneId.systemDefault()
    fun dayOf(vo2: Vo2) = Instant.ofEpochSecond(vo2.time).atZone(zone).toLocalDate()
    val all = readableDatabase.rawQuery(
        "SELECT end_ts AS t, vo2_max, start FROM workouts WHERE vo2_max IS NOT NULL UNION ALL SELECT ts, value, NULL FROM vo2max ORDER BY t DESC", null,
    ).use { c -> c.map { Vo2(it.getLong(0), it.getInt(1), if (it.isNull(2)) null else it.getLong(2)) } }
    val told = all.filter { it.workout != null }.mapTo(HashSet()) { dayOf(it) to it.value }
    return all.filter { it.time <= before && (it.workout != null || (dayOf(it) to it.value) !in told) }
}

/** The latest VO₂ max at or before [before], the first of [vo2s]: every page has to tell the same one. */
fun HealthStore.latestVo2(before: Long = Long.MAX_VALUE): Vo2? = vo2s(before).firstOrNull()

/**
 * Adds a workout the user confirmed from a suggestion, unless something already covers that time.
 * Returns whether it was added. No raw file holds it, so [rebuild] leaves it alone.
 */
fun HealthStore.addConfirmedWorkout(w: Workout): Boolean {
    var added = false
    tx { db ->
        val taken = db.rawQuery("SELECT 1 FROM workouts WHERE start < ? AND end_ts > ? LIMIT 1", arrayOf(w.end.toString(), w.start.toString()))
            .use { it.moveToFirst() }
        if (!taken) {
            putWorkout(w, CONFIRMED_FILE)
            queueWorkoutExport(w.start)
        }
        added = !taken
    }
    if (added) notifyChanged()
    return added
}

/**
 * Adds a workout read from another app's file, with its readings and route, unless something already
 * covers that time. Returns whether it was added. No raw file holds it, so [rebuild] leaves it alone.
 */
fun HealthStore.addFileWorkout(w: Workout, samples: List<Sample>, route: List<Point>): Boolean {
    var added = false
    tx { db ->
        val taken = db.rawQuery("SELECT 1 FROM workouts WHERE start < ? AND end_ts > ? LIMIT 1", arrayOf(w.end.toString(), w.start.toString()))
            .use { it.moveToFirst() }
        if (!taken) {
            putWorkout(w, TRACK_FILE)
            putSamples(w.start, samples)
            putRoute(w.start, route, source = 0)
        }
        added = !taken
    }
    if (added) notifyChanged()
    return added
}

/**
 * Adds a workout started from the phone. Its readings and its route are here already, stored while it ran: the readings
 * maybe for a while after its end, before anyone knew of it. A suggestion confirmed for the same time gives way to it.
 * Should the band have kept a record too, that one takes it in ([takeOver]).
 */
fun HealthStore.putPhoneWorkout(w: Workout) {
    tx { db ->
        db.delete("workout_samples", "workout = ? AND ts > ?", arrayOf(w.start.toString(), w.end.toString()))
        queueWorkoutsExport(CONFIRMED_FILE, from = w.start, to = w.end)
        db.delete("workouts", "file = ? AND start < ? AND end_ts > ?", arrayOf(CONFIRMED_FILE, w.end.toString(), w.start.toString()))
        // The band's own record of that very second stays, as it does when it comes later.
        val band = workout(w.start)?.takeIf { it.fromBand }
        if (band == null) putWorkout(w, PHONE_FILE) else putWorkout(filledFrom(band, w), fileOf(db, w.start))
        queueWorkoutExport(w.start)
        if (route(w.start).isNotEmpty()) markPhoneGps(w.start)
        joinWorkoutTwins()
    }
    notifyChanged()
}

/** Throws away what was stored of a workout started from the phone, for one too short to keep. */
fun HealthStore.dropPhoneWorkout(start: Long) = tx { db ->
    listOf("workout_samples", "route").forEach { db.delete(it, "workout = ?", arrayOf(start.toString())) }
}

/** Takes back a workout added by [addConfirmedWorkout]; never touches one the band or an import gave. */
fun HealthStore.removeConfirmedWorkout(start: Long): Boolean {
    var removed = false
    tx { db ->
        removed = db.delete("workouts", "start = ? AND file = ?", arrayOf(start.toString(), CONFIRMED_FILE)) > 0
        if (removed) queueWorkoutExport(start)
    }
    if (removed) notifyChanged()
    return removed
}

/**
 * Stores a workout the band recorded. The same one can already be here: confirmed by hand from a suggestion,
 * from a Mi Fitness export or from another app's file. The band's own record then takes its place, so it isn't
 * counted twice, and keeps what only the other one had ([takeOver]).
 */
fun HealthStore.putBandWorkout(w: Workout, file: String) = tx { db ->
    val twins = twinsOf(w)
    // Reading the file again must not lose what an earlier twin had filled in.
    putWorkout((twins + listOfNotNull(workout(w.start))).fold(w, ::filledFrom), file)
    twins.forEach { takeOver(db, it, w.start) }
}

internal val Workout.fromBand get() = !confirmed && !imported && !fromFile && !fromPhone

internal val Workout.span get() = RecordedSpan(start, end)

/** The stored records of the session [w] that didn't come from the band. */
private fun HealthStore.twinsOf(w: Workout): List<Workout> = workoutsIn(w.start, w.end)
    .filter { !it.fromBand && SessionOverlap.same(w.span, it.span) }

/** [band] with its empty fields taken from [other], a second record of the same session. */
private fun filledFrom(band: Workout, other: Workout) = band.copy(
    distanceM = band.distanceM ?: other.distanceM,
    kcal = band.kcal ?: other.kcal,
    avgHr = band.avgHr ?: other.avgHr,
    maxHr = band.maxHr ?: other.maxHr,
    minHr = band.minHr ?: other.minHr,
    steps = band.steps ?: other.steps,
    avgPaceS = band.avgPaceS ?: other.avgPaceS,
    avgCadence = band.avgCadence ?: other.avgCadence,
    ascentM = band.ascentM ?: other.ascentM,
    descentM = band.descentM ?: other.descentM,
    load = band.load ?: other.load,
    effect = band.effect ?: other.effect,
    vo2max = band.vo2max ?: other.vo2max,
    vo2maxLevel = band.vo2maxLevel ?: other.vo2maxLevel,
    recoveryHours = band.recoveryHours ?: other.recoveryHours,
    anaerobicEffect = band.anaerobicEffect ?: other.anaerobicEffect,
    loadLevel = band.loadLevel ?: other.loadLevel,
)

/**
 * Hands the route and the readings of [other] to the band's record of the same session at [start], then drops its
 * row. The route goes in as the phone's, which the band's own track outranks. Readings only go to a workout
 * without any; the band's replace them when they come.
 */
private fun HealthStore.takeOver(db: SQLiteDatabase, other: Workout, start: Long) {
    if (other.start != start) {
        val ids = arrayOf(start.toString(), other.start.toString())
        db.execSQL("UPDATE OR IGNORE route SET workout = ?1, source = 1 WHERE workout = ?2", ids)
        db.execSQL(
            "UPDATE workout_samples SET workout = ?1 WHERE workout = ?2 AND NOT EXISTS (SELECT 1 FROM workout_samples WHERE workout = ?1)",
            ids,
        )
        db.delete("workouts", "start = ? AND file IN (?, ?, ?, ?)", arrayOf(ids[1], CONFIRMED_FILE, IMPORT_FILE, TRACK_FILE, PHONE_FILE))
    } else {
        db.execSQL("UPDATE OR IGNORE route SET source = 1 WHERE workout = ?", arrayOf(start.toString()))
    }
    if ((other.fromFile || other.fromPhone) && route(start).isNotEmpty()) markPhoneGps(start)
}

private fun fileOf(db: SQLiteDatabase, workout: Long): String? =
    db.rawQuery("SELECT file FROM workouts WHERE start = ?", arrayOf(workout.toString())).use { c -> if (c.moveToFirst()) c.getString(0) else null }

/** Joins the sessions stored twice before [putBandWorkout] looked at imports and files. Returns how many. */
fun HealthStore.joinWorkoutTwins(): Int {
    var joined = 0
    tx { db ->
        for (band in workouts().filter { it.fromBand }) {
            val twins = twinsOf(band)
            if (twins.isEmpty()) continue
            val filled = twins.fold(band, ::filledFrom)
            putWorkout(filled, fileOf(db, band.start))
            twins.forEach { takeOver(db, it, band.start) }
            joined += twins.size
        }
    }
    return joined
}

/** The workouts here that share time with [from]..[to]. */
fun HealthStore.workoutSpans(from: Long, to: Long): List<LongRange> = readableDatabase.rawQuery(
    "SELECT start, end_ts FROM workouts WHERE start < ? AND end_ts > ?",
    arrayOf(to.toString(), from.toString()),
).use { c -> c.map { it.getLong(0)..it.getLong(1) } }

/** Times that hold a workout, a sleep or a workout the user deleted, overlapping [from, to). */
fun HealthStore.recordedSpans(from: Long, to: Long): List<LongRange> = spans(
    readableDatabase,
    "SELECT start, end_ts FROM workouts WHERE start < ?1 AND end_ts > ?2 UNION SELECT start, end_ts FROM sleep WHERE start < ?1 AND end_ts > ?2 " +
        "UNION SELECT start, end_ts FROM deleted_records WHERE kind = $DELETED_WORKOUT AND start < ?1 AND end_ts > ?2",
    to.toString(),
    from.toString(),
).map { it.start..it.end }

fun HealthStore.putWorkout(w: Workout, file: String?) {
    val phoneGps = workout(w.start)?.phoneGps ?: w.phoneGps
    writableDatabase.insertWithOnConflict(
        "workouts",
        null,
        ContentValues().apply {
            put("start", w.start)
            put("end_ts", w.end)
            put("tz", w.tz)
            put("sport", w.sport)
            put("file_subtype", w.fileSubtype)
            putOrNull("duration_s", w.durationS)
            putOrNull("distance_m", w.distanceM)
            putOrNull("kcal", w.kcal)
            putOrNull("avg_hr", w.avgHr)
            putOrNull("max_hr", w.maxHr)
            putOrNull("min_hr", w.minHr)
            putOrNull("steps", w.steps)
            putOrNull("avg_pace_s", w.avgPaceS)
            putOrNull("avg_cadence", w.avgCadence)
            putOrNull("ascent_m", w.ascentM)
            putOrNull("descent_m", w.descentM)
            putOrNull("load", w.load)
            w.effect?.let { put("effect", it) } ?: putNull("effect")
            put("file", file)
            put("phone_gps", if (phoneGps) 1 else 0)
            putAll(trainingValues(w))
        },
        SQLiteDatabase.CONFLICT_REPLACE,
    )
}

private fun trainingValues(w: Workout) = ContentValues().apply {
    putOrNull("vo2_max", w.vo2max)
    putOrNull("vo2_max_level", w.vo2maxLevel)
    putOrNull("recovery_hours", w.recoveryHours)
    w.anaerobicEffect?.let { put("anaerobic_effect", it) } ?: putNull("anaerobic_effect")
    putOrNull("aerobic_level", w.aerobicLevel)
    putOrNull("anaerobic_level", w.anaerobicLevel)
    putOrNull("load_level", w.loadLevel)
    putOrNull("vitality_gain", w.vitalityGain)
}

/** Fills the schema-2 columns of a stored workout from its raw summary. */
fun HealthStore.backfillWorkout(w: Workout) {
    writableDatabase.update("workouts", trainingValues(w), "start = ?", arrayOf(w.start.toString()))
}

/** Everything the band filled in for [workout], by its own number for the field, in place of what an earlier file said. */
fun HealthStore.putWorkoutFields(workout: Long, fields: Map<Int, Number>) = tx { db ->
    db.delete("workout_fields", "workout = ?", arrayOf(workout.toString()))
    db.compileStatement("INSERT INTO workout_fields (workout, field, value) VALUES (?, ?, ?)").use { insert ->
        fields.forEach { (field, value) ->
            insert.bindLong(1, workout)
            insert.bindLong(2, field.toLong())
            // A Float goes through its text: 41.3 stored as the nearest Double, not as 41.29999923706055.
            if (value is Float || value is Double) insert.bindDouble(3, value.toString().toDouble()) else insert.bindLong(3, value.toLong())
            insert.executeInsert()
        }
    }
}

/** Stores the [fields] of the summary file [key] when the workout read from it has none yet. Returns whether it did. */
internal fun HealthStore.fillWorkoutFields(key: String, fields: Map<Int, Number>): Boolean {
    val start = readableDatabase.rawQuery(
        "SELECT start FROM workouts WHERE file = ? AND NOT EXISTS (SELECT 1 FROM workout_fields WHERE workout = start)",
        arrayOf(key),
    ).use { if (it.moveToFirst()) it.getLong(0) else null }
    if (start == null || fields.isEmpty()) return false
    putWorkoutFields(start, fields)
    return true
}

/** What the band filled in for [workout], the fields nobody can name left out. */
fun HealthStore.workoutFields(workout: Long): Map<WorkoutField, Double> = readableDatabase.rawQuery(
    "SELECT field, value FROM workout_fields WHERE workout = ? ORDER BY field",
    arrayOf(workout.toString()),
).use { c -> c.map { row -> WorkoutField.of(row.getInt(0))?.let { it to row.getDouble(1) } } }.filterNotNull().toMap()

/** Newest first; all of them unless a [limit] is given. */
fun HealthStore.workouts(limit: Int = Int.MAX_VALUE): List<Workout> = readableDatabase.rawQuery(
    "SELECT $WORKOUT_COLUMNS FROM workouts ORDER BY start DESC LIMIT $limit",
    null,
).use { c -> c.map(::readWorkout) }

/** The workouts that share time with [from, to), newest first, however far back that is. */
fun HealthStore.workoutsIn(from: Long, to: Long): List<Workout> = readableDatabase.rawQuery(
    "SELECT $WORKOUT_COLUMNS FROM workouts WHERE start < ? AND end_ts > ? ORDER BY start DESC",
    arrayOf(to.toString(), from.toString()),
).use { c -> c.map(::readWorkout) }

fun HealthStore.workout(start: Long): Workout? = readableDatabase.rawQuery(
    "SELECT $WORKOUT_COLUMNS FROM workouts WHERE start = ?",
    arrayOf(start.toString()),
).use { c -> c.map(::readWorkout).firstOrNull() }

private fun readWorkout(c: Cursor) = Workout(
    c.getLong(0), c.getLong(1), c.getInt(2), c.getInt(3), c.getInt(4), c.int(5), c.int(6), c.int(7), c.int(8), c.int(9), c.int(10),
    c.int(11), c.int(12), c.int(13), c.int(14), c.int(15), c.int(16), c.dbl(17), c.getInt(18) == 1,
    c.int(19), c.int(20), c.int(21), c.dbl(22), c.int(23), c.int(24), c.int(25), c.int(26),
    confirmed = c.getString(27) == CONFIRMED_FILE,
    fromFile = c.getString(27) == TRACK_FILE,
    imported = c.getString(27) == IMPORT_FILE,
    fromPhone = c.getString(27) == PHONE_FILE,
)

fun HealthStore.putSamples(workout: Long, samples: List<Sample>) = tx { db ->
    samples.forEach { s ->
        db.insertWithOnConflict(
            "workout_samples",
            null,
            ContentValues().apply {
                put("workout", workout)
                put("ts", s.time)
                putOrNull("hr", s.hr)
                s.speed?.let { put("speed", it) } ?: putNull("speed")
                putOrNull("cadence", s.cadence)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }
}

/** The band's readings of [workout]: they replace the ones another app's file gave for that stretch. */
fun HealthStore.putBandSamples(workout: Long, samples: List<Sample>) = tx { db ->
    if (samples.isNotEmpty()) {
        db.delete(
            "workout_samples",
            "workout = ? AND ts BETWEEN ? AND ?",
            arrayOf(workout.toString(), samples.minOf { it.time }.toString(), samples.maxOf { it.time }.toString()),
        )
    }
    putSamples(workout, samples)
}

/** Adds the speed to stored readings that have none; a deleted workout has no readings, so it stays gone. */
internal fun HealthStore.backfillSpeed(workout: Long, details: WorkoutDetails): Int {
    var filled = 0
    tx { db ->
        db.compileStatement("UPDATE workout_samples SET speed = ?3 WHERE workout = ?1 AND ts = ?2 AND speed IS NULL").use { update ->
            details.segments.forEach { segment ->
                segment.forEach { s ->
                    val speed = s.speed ?: return@forEach
                    update.bindLong(1, workout)
                    update.bindLong(2, s.time)
                    update.bindDouble(3, speed)
                    filled += update.executeUpdateDelete()
                }
            }
        }
    }
    return filled
}

fun HealthStore.samples(workout: Long): List<Sample> = readableDatabase.rawQuery(
    "SELECT ts, hr, speed, cadence FROM workout_samples WHERE workout = ? ORDER BY ts",
    arrayOf(workout.toString()),
).use { c -> c.map { Sample(it.getLong(0), it.int(1), if (it.isNull(2)) null else it.getDouble(2), it.int(3)) } }

/** [source] 0 = from the band's GPS file, 1 = recorded by this phone during the workout. */
fun HealthStore.putRoute(workout: Long, points: List<Point>, source: Int) = tx { db ->
    points.forEach { p ->
        db.insertWithOnConflict(
            "route",
            null,
            ContentValues().apply {
                put("workout", workout)
                put("ts", p.time)
                put("lat", p.lat)
                put("lon", p.lon)
                p.alt?.let { put("alt", it) } ?: putNull("alt")
                p.accuracy?.let { put("accuracy", it) } ?: putNull("accuracy")
                put("source", source)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }
}

/** The route for a workout: the band's own track if it has one, else what the phone recorded. */
fun HealthStore.route(workout: Long): List<Point> {
    fun bySource(source: Int) = readableDatabase.rawQuery(
        "SELECT ts, lat, lon, alt, accuracy FROM route WHERE workout = ? AND source = ? ORDER BY ts",
        arrayOf(workout.toString(), source.toString()),
    ).use { c -> c.map { Point(it.getLong(0), it.getDouble(1), it.getDouble(2), it.dbl(3), it.dbl(4)) } }
    return bySource(0).ifEmpty { bySource(1) }
}

/** What tells the route of each workout from another one: how many places it has, when it was at the last one, and how many of them are the phone's. */
internal fun HealthStore.routeMarks(): Map<Long, String> = readableDatabase.rawQuery(
    "SELECT workout, COUNT(*), MAX(ts), SUM(source) FROM route WHERE workout > 0 GROUP BY workout", null,
).use { c -> c.map { it.getLong(0) to "${it.getInt(1)}-${it.getLong(2)}-${it.getInt(3)}" } }.toMap()

/**
 * What tells the heart rate of each workout from another one: how many readings it has, when it was at the last one, and the band's summary with
 * its zones. Without the workouts that have no heart rate of their own. The readings themselves aren't looked at: years of training are a million.
 */
internal fun HealthStore.heartMarks(): Map<Long, String> = readableDatabase.rawQuery(
    "SELECT s.workout, COUNT(*), MAX(s.ts), (SELECT r.key FROM workouts w JOIN raw_files r ON r.key = w.file WHERE w.start = s.workout) FROM workout_samples s " +
        "WHERE s.workout > 0 GROUP BY s.workout HAVING EXISTS (SELECT 1 FROM workout_samples h WHERE h.workout = s.workout AND h.hr > 0)",
    null,
).use { c -> c.map { it.getLong(0) to "${it.getInt(1)}-${it.getLong(2)}-${it.getString(3)}" } }.toMap()

/**
 * Phone-recorded points are stored under workout 0 until the band's summary arrives; then the
 * ones inside the workout move to it.
 */
fun HealthStore.attachPhoneRoute(workout: Long, end: Long) {
    writableDatabase.execSQL(
        "UPDATE OR REPLACE route SET workout = ? WHERE workout = 0 AND source = 1 AND ts >= ? AND ts <= ?",
        arrayOf(workout, workout - 60, end + 60),
    )
    if (route(workout).isNotEmpty()) markPhoneGps(workout)
}

fun HealthStore.markPhoneGps(start: Long) {
    writableDatabase.execSQL("UPDATE workouts SET phone_gps = 1 WHERE start = ?", arrayOf(start))
}

/** The heart rates in [from, to) of every workout, denser than the all-day minutes. */
fun HealthStore.workoutHeartRates(from: Long, to: Long): HeartRates = readableDatabase.rawQuery(
    "SELECT ts, hr FROM workout_samples WHERE workout IN (SELECT start FROM workouts WHERE end_ts > ?1 AND start < ?2) " +
        "AND ts >= ?1 AND ts < ?2 AND hr > 0 ORDER BY ts",
    arrayOf(from.toString(), to.toString()),
).use { it.heartRates() }
