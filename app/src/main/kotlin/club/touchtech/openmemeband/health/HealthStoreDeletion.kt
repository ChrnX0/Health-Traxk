package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.health.HealthStore.Span
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.SleepSession
import java.io.File

// Deleting for good: the rows, the raw files that hold nothing else, and the memory of what was deleted.
// One subject of [HealthStore], which holds the database itself.

/** [ActivityFileId.type] of workout files. */
private const val TYPE_WORKOUT = 1
private const val DELETED_SLEEP = 1

/** How far the band's clock, which says when a workout ended, may be from the phone's. */
private const val CLOCKS_DIFFER_S = 60
internal const val DELETED_WORKOUT = 2

internal fun spans(db: SQLiteDatabase, sql: String, vararg args: String): List<Span> =
    db.rawQuery(sql, args).use { c -> c.map { Span(it.getLong(0), it.getLong(1)) } }

internal fun deletedSleeps(db: SQLiteDatabase): List<Span> =
    spans(db, "SELECT start, end_ts FROM deleted_records WHERE kind = $DELETED_SLEEP")

internal fun deletedWorkouts(db: SQLiteDatabase): List<Span> =
    spans(db, "SELECT start, end_ts FROM deleted_records WHERE kind = $DELETED_WORKOUT")

private fun markDeleted(db: SQLiteDatabase, kind: Int, span: Span) = db.execSQL(
    "INSERT OR REPLACE INTO deleted_records (kind, start, end_ts) VALUES (?, ?, ?)",
    arrayOf<Any>(kind, span.start, span.end),
)

/** Whether the user deleted the workout whose files carry timestamp [start]. */
fun HealthStore.isWorkoutDeleted(start: Long): Boolean = readableDatabase.rawQuery(
    "SELECT 1 FROM deleted_records WHERE kind = $DELETED_WORKOUT AND start = ?",
    arrayOf(start.toString()),
).use { it.moveToFirst() }

private fun deleteRaw(db: SQLiteDatabase, key: String) {
    db.delete("raw_files", "key = ?", arrayOf(key))
    db.delete("health_export_pending", "file_key = ?", arrayOf(key))
}

/** Whether nothing in this sleep file is worth keeping: every session in it was deleted. */
private fun onlyDeleted(db: SQLiteDatabase, key: String, sessions: List<SleepSession>, deleted: List<Span>): Boolean =
    sessions.isNotEmpty() && sessions.all { s -> deleted.any { it.overlaps(s.start, s.end) } } &&
        !db.rawQuery("SELECT 1 FROM sleep WHERE file = ?", arrayOf(key)).use { it.moveToFirst() }

/**
 * Drops the raw [file] if it holds nothing but records the user deleted, as when the band sends one
 * again. [sleeps] are its parsed sessions, for a sleep file. Returns whether it was dropped.
 */
fun HealthStore.discardIfDeleted(file: ActivityFile, sleeps: List<SleepSession>): Boolean {
    var discarded = false
    tx { db ->
        val key = file.key
        discarded = if (file.id.type == TYPE_WORKOUT) isWorkoutDeleted(file.id.timestamp) else onlyDeleted(db, key, sleeps, deletedSleeps(db))
        if (discarded) deleteRaw(db, key)
    }
    return discarded
}

/** What [deleteSleepRange] takes: the sessions, and what each raw sleep file of that time holds. */
private class SleepInRange(val sessions: List<Span>, val files: Map<String, List<SleepSession>>)

private fun HealthStore.sleepInRange(db: SQLiteDatabase, fromSeconds: Long, toSeconds: Long): SleepInRange {
    val args = arrayOf(fromSeconds.toString(), toSeconds.toString())
    val rows = spans(db, "SELECT start, end_ts FROM sleep WHERE start >= ? AND start <= ?", *args)
    val kept = spans(db, "SELECT start, end_ts FROM sleep WHERE NOT (start >= ? AND start <= ?)", *args)
    val files = sleepRawFiles(fromSeconds, toSeconds).mapNotNull { f -> runCatching { SleepParsers.parse(f)?.value }.getOrNull()?.let { f.key to it } }.toMap()
    // Sessions only a raw file still knows, such as ones deleted before deletions reached the raw files.
    val sessions = rows.toMutableList()
    val known = deletedSleeps(db)
    for (s in files.values.flatten()) {
        if (s.start !in fromSeconds..toSeconds) continue
        if ((kept + sessions + known).none { it.overlaps(s.start, s.end) }) sessions += Span(s.start, s.end)
    }
    return SleepInRange(sessions, files)
}

/** How many sleep sessions [deleteSleepRange] would delete. */
fun HealthStore.countSleepRange(fromSeconds: Long, toSeconds: Long): Int = sleepInRange(readableDatabase, fromSeconds, toSeconds).sessions.size

/**
 * Deletes sleep sessions (and their stages, HRV, movement and breathing) starting within [fromSeconds, toSeconds], and the
 * raw files that hold nothing else. A file with nights outside the range is kept for those; the
 * deletion is remembered so reading it again doesn't bring the deleted ones back.
 */
fun HealthStore.deleteSleepRange(fromSeconds: Long, toSeconds: Long): Int {
    var deleted = 0
    tx { db ->
        val args = arrayOf(fromSeconds.toString(), toSeconds.toString())
        val range = sleepInRange(db, fromSeconds, toSeconds)
        range.sessions.forEach { markDeleted(db, DELETED_SLEEP, it) }
        db.execSQL("DELETE FROM sleep_stages WHERE session IN (SELECT start FROM sleep WHERE start >= ? AND start <= ?)", args)
        db.delete("sleep", "start >= ? AND start <= ?", args)
        // These are keyed by the session they were computed for, which can start a little off the one shown.
        for (table in listOf("hrv", "breathing", "sleep_motion")) db.execSQL(
            "DELETE FROM $table WHERE EXISTS (SELECT 1 FROM deleted_records d WHERE d.kind = $DELETED_SLEEP " +
                "AND d.start < $table.end_ts AND d.end_ts > $table.start) " +
                "OR (start >= ? AND start <= ? AND NOT EXISTS (SELECT 1 FROM sleep s WHERE s.start < $table.end_ts AND s.end_ts > $table.start))",
            args,
        )
        val allDeleted = deletedSleeps(db)
        range.files.forEach { (key, sessions) -> if (onlyDeleted(db, key, sessions, allDeleted)) deleteRaw(db, key) }
        deleted = range.sessions.size
    }
    if (deleted > 0) notifyChanged()
    return deleted
}

private fun workoutsInRange(db: SQLiteDatabase, fromSeconds: Long, toSeconds: Long): Collection<Span> {
    val args = arrayOf(fromSeconds.toString(), toSeconds.toString())
    val found = LinkedHashMap<Long, Span>()
    // A workout's raw files all carry its start as their timestamp.
    spans(db, "SELECT DISTINCT ts, ts FROM raw_files WHERE type = $TYPE_WORKOUT AND ts >= ? AND ts <= ?", *args)
        .forEach { found[it.start] = it }
    spans(db, "SELECT start, end_ts FROM workouts WHERE start >= ? AND start <= ?", *args).forEach { found[it.start] = it }
    return found.values
}

/** How many workouts [deleteWorkoutsRange] would delete. */
fun HealthStore.countWorkoutsRange(fromSeconds: Long, toSeconds: Long): Int = workoutsInRange(readableDatabase, fromSeconds, toSeconds).size

/**
 * Deletes workouts (and their fields, samples, routes and raw files) starting within [fromSeconds, toSeconds],
 * and remembers them so the band sending one again doesn't bring it back.
 */
fun HealthStore.deleteWorkoutsRange(fromSeconds: Long, toSeconds: Long): Int {
    var deleted = 0
    tx { db ->
        val args = arrayOf(fromSeconds.toString(), toSeconds.toString())
        val gone = workoutsInRange(db, fromSeconds, toSeconds)
        gone.forEach { markDeleted(db, DELETED_WORKOUT, it) }
        db.delete("workouts", "start >= ? AND start <= ?", args)
        db.delete("workout_fields", "workout >= ? AND workout <= ?", args)
        // Workout 0 is no workout: the phone's own points wait there for the band's summary, and what was heard after each one's end stays there.
        db.delete("workout_samples", "workout > 0 AND workout >= ? AND workout <= ?", args)
        gone.forEach {
            db.delete("workout_samples", "workout = 0 AND ts > ? AND ts <= ?", arrayOf(it.start.toString(), (it.end + AfterWorkout.FOLLOW_S + CLOCKS_DIFFER_S).toString()))
        }
        db.delete("route", "workout > 0 AND workout >= ? AND workout <= ?", args)
        db.execSQL(
            "DELETE FROM health_export_pending WHERE file_key IN " +
                "(SELECT key FROM raw_files WHERE type = $TYPE_WORKOUT AND ts >= ? AND ts <= ?)",
            args,
        )
        db.delete("raw_files", "type = $TYPE_WORKOUT AND ts >= ? AND ts <= ?", args)
        deleted = gone.size
    }
    // What their routes gave is there too. The others are read again.
    File(context.cacheDir, RouteTimes.FILE).delete()
    if (deleted > 0) notifyChanged()
    return deleted
}
