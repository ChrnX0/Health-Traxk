package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.health.HealthStore.Span
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.SleepSession

// Deleting for good: the rows, the raw files that hold nothing else, and the memory of what was deleted.
// One subject of [HealthStore], which holds the database itself.

/** [ActivityFileId.type] of workout files. */
private const val TYPE_WORKOUT = 1
private const val DELETED_SLEEP = 1
internal const val DELETED_WORKOUT = 2

internal fun spans(db: SQLiteDatabase, sql: String, vararg args: String): List<Span> =
    db.rawQuery(sql, args).use { c -> c.map { Span(it.getLong(0), it.getLong(1)) } }

internal fun deletedSleeps(db: SQLiteDatabase): List<Span> =
    spans(db, "SELECT start, end_ts FROM deleted_records WHERE kind = $DELETED_SLEEP")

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
        val key = file.id.key()
        discarded = if (file.id.type == TYPE_WORKOUT) isWorkoutDeleted(file.id.timestamp) else onlyDeleted(db, key, sleeps, deletedSleeps(db))
        if (discarded) deleteRaw(db, key)
    }
    return discarded
}

/**
 * Deletes sleep sessions (and their stages, HRV, movement and breathing) starting within [fromSeconds, toSeconds], and the
 * raw files that hold nothing else. A file with nights outside the range is kept for those; the
 * deletion is remembered so reading it again doesn't bring the deleted ones back.
 */
fun HealthStore.deleteSleepRange(fromSeconds: Long, toSeconds: Long): Int {
    var deleted = 0
    tx { db ->
        val args = arrayOf(fromSeconds.toString(), toSeconds.toString())
        val rows = spans(db, "SELECT start, end_ts FROM sleep WHERE start >= ? AND start <= ?", *args)
        val kept = spans(db, "SELECT start, end_ts FROM sleep WHERE NOT (start >= ? AND start <= ?)", *args)
        val files = sleepFiles(db)
        // Sessions only a raw file still knows, such as ones deleted before deletions reached the raw files.
        val gone = rows.toMutableList()
        val known = deletedSleeps(db)
        for (s in files.values.flatten()) {
            if (s.start !in fromSeconds..toSeconds) continue
            if ((kept + gone + known).none { it.overlaps(s.start, s.end) }) gone += Span(s.start, s.end)
        }
        gone.forEach { markDeleted(db, DELETED_SLEEP, it) }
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
        files.forEach { (key, sessions) -> if (onlyDeleted(db, key, sessions, allDeleted)) deleteRaw(db, key) }
        deleted = gone.size
    }
    if (deleted > 0) notifyChanged()
    return deleted
}

/** The sessions in each stored sleep file, by file key; files that can't be read are left out. */
private fun sleepFiles(db: SQLiteDatabase): Map<String, List<SleepSession>> {
    val out = LinkedHashMap<String, List<SleepSession>>()
    db.rawQuery("SELECT key, bytes FROM raw_files WHERE type = 0 AND subtype IN (2, 3, 7, 8) ORDER BY ts", null).use { c ->
        while (c.moveToNext()) {
            val sessions = runCatching { SleepParsers.parse(ActivityFile.parse(c.getBlob(1)))?.value }.getOrNull() ?: continue
            out[c.getString(0)] = sessions
        }
    }
    return out
}

/**
 * Deletes workouts (and their fields, samples, routes and raw files) starting within [fromSeconds, toSeconds],
 * and remembers them so the band sending one again doesn't bring it back.
 */
fun HealthStore.deleteWorkoutsRange(fromSeconds: Long, toSeconds: Long): Int {
    var deleted = 0
    tx { db ->
        val args = arrayOf(fromSeconds.toString(), toSeconds.toString())
        val gone = LinkedHashMap<Long, Span>()
        // A workout's raw files all carry its start as their timestamp.
        spans(db, "SELECT DISTINCT ts, ts FROM raw_files WHERE type = $TYPE_WORKOUT AND ts >= ? AND ts <= ?", *args)
            .forEach { gone[it.start] = it }
        spans(db, "SELECT start, end_ts FROM workouts WHERE start >= ? AND start <= ?", *args).forEach { gone[it.start] = it }
        gone.values.forEach { markDeleted(db, DELETED_WORKOUT, it) }
        db.delete("workouts", "start >= ? AND start <= ?", args)
        db.delete("workout_fields", "workout >= ? AND workout <= ?", args)
        // Workout 0 is where the phone's own points wait for the band's summary, not a workout.
        db.delete("workout_samples", "workout > 0 AND workout >= ? AND workout <= ?", args)
        db.delete("route", "workout > 0 AND workout >= ? AND workout <= ?", args)
        db.execSQL(
            "DELETE FROM health_export_pending WHERE file_key IN " +
                "(SELECT key FROM raw_files WHERE type = $TYPE_WORKOUT AND ts >= ? AND ts <= ?)",
            args,
        )
        db.delete("raw_files", "type = $TYPE_WORKOUT AND ts >= ? AND ts <= ?", args)
        deleted = gone.size
    }
    if (deleted > 0) notifyChanged()
    return deleted
}
