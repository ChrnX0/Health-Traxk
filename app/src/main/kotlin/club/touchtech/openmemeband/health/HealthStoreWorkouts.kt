package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.health.HealthStore.Companion.CONFIRMED_FILE
import club.touchtech.openmemeband.health.HealthStore.Companion.IMPORT_FILE
import club.touchtech.openmemeband.health.HealthStore.Companion.TRACK_FILE
import club.touchtech.openmemeband.health.HealthStore.Point
import club.touchtech.openmemeband.health.HealthStore.Sample
import club.touchtech.openmemeband.health.HealthStore.Vo2
import club.touchtech.openmemeband.health.HealthStore.Workout
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.WorkoutDetails
import club.touchtech.openmemeband.protocol.data.SessionOverlap
import club.touchtech.openmemeband.protocol.data.Span as RecordedSpan
import kotlinx.coroutines.flow.update

// Workouts with their samples and routes, and the figures read from them.
// One subject of [HealthStore], which holds the database itself.

private const val WORKOUT_COLUMNS = "start, end_ts, tz, sport, file_subtype, duration_s, distance_m, kcal, avg_hr, max_hr, " +
    "min_hr, steps, avg_pace_s, avg_cadence, ascent_m, descent_m, load, effect, phone_gps, vo2_max, vo2_max_level, " +
    "recovery_hours, anaerobic_effect, aerobic_level, anaerobic_level, load_level, vitality_gain, file"

/** The band's summary file for a workout, for fields the workouts table doesn't keep (HR zones). */
fun HealthStore.workoutSummaryFile(start: Long): ActivityFile? = readableDatabase.rawQuery(
    "SELECT r.bytes FROM workouts w JOIN raw_files r ON r.key = w.file WHERE w.start = ?",
    arrayOf(start.toString()),
).use { c -> if (c.moveToFirst()) runCatching { ActivityFile.parse(c.getBlob(0)) }.getOrNull() else null }

/** Each workout's start and its own training load, for days whose summary has none. */
fun HealthStore.workoutLoads(): List<Pair<Long, Int>> = readableDatabase.rawQuery("SELECT start, load FROM workouts WHERE load IS NOT NULL", null)
    .use { c -> c.map { it.getLong(0) to it.getInt(1) } }

/** The latest VO₂ max at or before [before]: from a band workout or an imported estimate. */
fun HealthStore.latestVo2(before: Long): Vo2? = readableDatabase.rawQuery(
    "SELECT t, v FROM (SELECT end_ts AS t, vo2_max AS v FROM workouts WHERE vo2_max IS NOT NULL " +
        "UNION ALL SELECT ts, value FROM vo2max) WHERE t <= ? ORDER BY t DESC LIMIT 1",
    arrayOf(before.toString()),
).use { c -> c.map { Vo2(it.getLong(0), it.getInt(1)) }.firstOrNull() }

/**
 * Adds a workout the user confirmed from a suggestion, unless something already covers that time.
 * Returns whether it was added. No raw file holds it, so [rebuild] leaves it alone.
 */
fun HealthStore.addConfirmedWorkout(w: Workout): Boolean {
    var added = false
    tx { db ->
        val taken = db.rawQuery("SELECT 1 FROM workouts WHERE start < ? AND end_ts > ? LIMIT 1", arrayOf(w.end.toString(), w.start.toString()))
            .use { it.moveToFirst() }
        if (!taken) putWorkout(w, CONFIRMED_FILE)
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

/** Takes back a workout added by [addConfirmedWorkout]; never touches one the band or an import gave. */
fun HealthStore.removeConfirmedWorkout(start: Long): Boolean {
    val removed = writableDatabase.delete("workouts", "start = ? AND file = ?", arrayOf(start.toString(), CONFIRMED_FILE)) > 0
    if (removed) notifyChanged()
    return removed
}

/**
 * Stores a workout the band recorded. It can arrive after the user confirmed the same stretch from a
 * suggestion; the band's own record then takes its place, so the workout isn't counted twice.
 */
fun HealthStore.putBandWorkout(w: Workout, file: String) = tx { db ->
    val band = RecordedSpan(w.start, w.end)
    workoutsIn(w.start, w.end)
        .filter { it.confirmed && SessionOverlap.same(band, RecordedSpan(it.start, it.end)) }
        .forEach { db.delete("workouts", "start = ? AND file = ?", arrayOf(it.start.toString(), CONFIRMED_FILE)) }
    putWorkout(w, file)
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
fun HealthStore.workoutHeartRates(from: Long, to: Long): List<Pair<Long, Int>> = readableDatabase.rawQuery(
    "SELECT ts, hr FROM workout_samples WHERE workout IN (SELECT start FROM workouts WHERE end_ts > ?1 AND start < ?2) " +
        "AND ts >= ?1 AND ts < ?2 AND hr > 0 ORDER BY ts",
    arrayOf(from.toString(), to.toString()),
).use { c -> c.map { it.getLong(0) to it.getInt(1) } }
