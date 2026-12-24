package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteTransactionListener
import club.touchtech.openmemeband.health.HealthStore.PendingHealthExport
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.ActivityKind
import club.touchtech.openmemeband.protocol.activity.DailyDetailsParser
import club.touchtech.openmemeband.protocol.activity.DailySummaryParser
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.WorkoutParsers
import club.touchtech.openmemeband.protocol.activity.WorkoutSpeed
import kotlinx.coroutines.flow.update

// The files as the band sent them, the queue of those still to export, and rebuilding the tables from them.
// One subject of [HealthStore], which holds the database itself.

/**
 * The number this phone gave the band at [address]. The first band it met is 1, and so is whichever made what was stored
 * before the phone told them apart.
 */
fun HealthStore.bandNumber(address: String): Int {
    fun known(db: SQLiteDatabase) = db.rawQuery("SELECT number FROM bands WHERE address = ?", arrayOf(address))
        .use { c -> if (c.moveToFirst()) c.getInt(0) else null }
    var number = known(readableDatabase)
    // Written and read back in one go: something that empties the tables in between would leave a band without a number.
    if (number == null) tx { db ->
        db.execSQL("INSERT OR IGNORE INTO bands (number, address) SELECT COALESCE(MAX(number), 0) + 1, ? FROM bands", arrayOf(address))
        number = known(db)
    }
    return checkNotNull(number)
}

fun HealthStore.putRaw(file: ActivityFile) {
    val id = file.id
    val row = writableDatabase.insertWithOnConflict(
        "raw_files",
        null,
        ContentValues().apply {
            put("key", file.key)
            put("ts", id.timestamp)
            put("tz", id.zoneOffsetSeconds)
            put("version", id.version)
            put("type", id.type)
            put("subtype", id.subtype)
            put("detail", id.detailType)
            put("bytes", file.raw)
            put("received_at", System.currentTimeMillis())
            put("parsed", 0)
            put("band", file.band)
        },
        SQLiteDatabase.CONFLICT_REPLACE,
    )
    check(row != -1L) { "Could not save activity file ${file.key}" }
}

fun HealthStore.markParsed(id: ActivityFileId, ok: Boolean, note: String?, band: Int = 1) = tx { db ->
    db.update(
        "raw_files",
        ContentValues().apply {
            put("parsed", if (ok) 1 else -1)
            put("note", note)
        },
        "key = ?",
        arrayOf(id.key(band)),
    )
    if (ok) queueHealthExport(id, band)
}

private fun HealthStore.queueHealthExport(id: ActivityFileId, band: Int) = writableDatabase.execSQL(
    "INSERT OR REPLACE INTO health_export_pending (file_key, file_time) VALUES (?, ?)",
    arrayOf<Any>(id.key(band), id.timestamp),
)

internal fun HealthStore.pendingHealthFileCount(): Int = readableDatabase.rawQuery(
    "SELECT COUNT(*) FROM health_export_pending", null,
).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }

internal fun HealthStore.pendingHealthExport(): PendingHealthExport = readableDatabase.rawQuery(
    "SELECT seq, file_time FROM health_export_pending ORDER BY seq",
    null,
).use { cursor ->
    val times = mutableListOf<Long>()
    var sequence = 0L
    while (cursor.moveToNext()) {
        sequence = cursor.getLong(0)
        times += cursor.getLong(1)
    }
    PendingHealthExport(sequence, times)
}

internal fun HealthStore.acknowledgeHealthExport(sequence: Long) {
    if (sequence > 0L) writableDatabase.delete("health_export_pending", "seq <= ?", arrayOf(sequence.toString()))
}

/** Raw files, oldest first. [onlyUnparsed] for retrying after an upgrade. */
fun HealthStore.rawFiles(onlyUnparsed: Boolean = false): List<ActivityFile> =
    readableDatabase.rawQuery(
        "SELECT bytes, band FROM raw_files ${if (onlyUnparsed) "WHERE parsed != 1" else ""} ORDER BY ts, detail DESC",
        null,
    ).use { c -> c.map { it.activityFile() } }

/** Files committed before an interruption, with parsing still pending. */
fun HealthStore.pendingRawFiles(): List<ActivityFile> =
    readableDatabase.rawQuery("SELECT bytes, band FROM raw_files WHERE parsed = 0 ORDER BY ts, detail DESC", null)
        .use { c -> c.map { it.activityFile() } }

/** Raw all-day sleep files (the ones with RR intervals), oldest first. */
fun HealthStore.allDaySleepRawFiles(): List<ActivityFile> =
    readableDatabase.rawQuery("SELECT bytes, band FROM raw_files WHERE type = 0 AND subtype IN (7, 8) ORDER BY ts", null)
        .use { c -> c.map { it.activityFile() } }

/**
 * Passes every stored sleep file to [ingest] again, oldest first, without emptying anything: nights an earlier version
 * let a shorter sleep take the place of come back, and what no file holds stays. Returns how many files were read.
 */
internal fun HealthStore.rereadSleepFiles(ingest: (ActivityFile) -> Unit): Int {
    val keys = readableDatabase.rawQuery("SELECT key FROM raw_files WHERE type = 0 AND subtype IN (2, 3, 7, 8) ORDER BY ts", null)
        .use { c -> c.map { it.getString(0) } }
    var files = 0
    for (key in keys) {
        val file = rawFile(key) ?: continue
        ingest(file)
        queueHealthExport(file.id, file.band)
        files++
    }
    return files
}

/** Passes the stored files of what the bands noticed to [ingest]: before schema 14 they were kept unread. Returns how many there were. */
internal fun HealthStore.readAlertFiles(ingest: (ActivityFile) -> Unit): Int {
    val keys = readableDatabase.rawQuery("SELECT key FROM raw_files WHERE type = 0 AND subtype = 9 AND detail = 0 ORDER BY ts", null)
        .use { c -> c.map { it.getString(0) } }
    return keys.mapNotNull(::rawFile).onEach(ingest).size
}

/** Raw daily summaries, workout summaries and all-day sleep files, oldest first, with when each arrived (Unix s). */
fun HealthStore.trainingRawFiles(): List<Pair<ActivityFile, Long>> =
    readableDatabase.rawQuery(
        "SELECT bytes, band, received_at FROM raw_files WHERE (type = 0 AND subtype = 0 AND detail = 1) OR (type = 1 AND detail = 1) " +
            "OR (type = 0 AND subtype = 8) ORDER BY ts",
        null,
    ).use { c -> c.map { it.activityFile() to it.getLong(2) / 1000 } }

/**
 * Fills what earlier versions read from the band's files and dropped: the schema-9 columns of the stored minutes, and
 * the speed of workouts whose file only has the distance. Nothing else changes. One file at a time, so years of them
 * don't have to fit in memory. Returns how many minutes and how many workouts were filled.
 */
internal fun HealthStore.fillDropped(): Pair<Int, Int> {
    val keys = readableDatabase.rawQuery(
        "SELECT key FROM raw_files WHERE (type = 0 AND subtype = 0 AND detail = 0) OR (type = 1 AND detail = 0) ORDER BY ts", null,
    ).use { c -> c.map { it.getString(0) } }
    var minutes = 0
    var workouts = 0
    for (key in keys) {
        val file = rawFile(key) ?: continue
        when (file.id.kind) {
            ActivityKind.DAILY_DETAILS -> runCatching { DailyDetailsParser.parse(file) }.getOrNull()?.let { minutes += backfillMinuteExtras(it.value) }
            ActivityKind.WORKOUT_DETAILS -> runCatching { WorkoutParsers.details(file) }.getOrNull()?.let {
                if (backfillSpeed(file.id.timestamp, WorkoutSpeed.fill(it.value)) > 0) workouts++
            }
            else -> Unit
        }
    }
    return minutes to workouts
}

/** How many days, nights and workouts [fillSummaryFields] found something new for. */
internal data class FilledFields(val days: Int, val nights: Int, val workouts: Int)

/**
 * Fills what schema 11 added from the band's summary and sleep files: when each extreme of a day happened, when a night
 * began in bed, and every field of a workout's summary. Only what is empty and still comes from that file; nothing else changes.
 */
internal fun HealthStore.fillSummaryFields(): FilledFields {
    val keys = readableDatabase.rawQuery(
        "SELECT key FROM raw_files WHERE (type = 0 AND subtype = 0 AND detail = 1) OR (type = 0 AND subtype IN (7, 8)) OR (type = 1 AND detail = 1) ORDER BY ts",
        null,
    ).use { c -> c.map { it.getString(0) } }
    var days = 0
    var nights = 0
    var workouts = 0
    for (key in keys) {
        val file = rawFile(key) ?: continue
        when (file.id.kind) {
            ActivityKind.DAILY_SUMMARY -> runCatching { DailySummaryParser.parse(file) }.getOrNull()?.let { if (fillExtremeTimes(it.value)) days++ }
            ActivityKind.WORKOUT_SUMMARY -> runCatching { WorkoutParsers.summary(file) }.getOrNull()?.let { if (fillWorkoutFields(key, it.value.fields)) workouts++ }
            else -> runCatching { SleepParsers.parse(file) }.getOrNull()?.let { if (fillInBed(file, it.value)) nights++ }
        }
    }
    return FilledFields(days, nights, workouts)
}

/**
 * Fills what schema 12 added, how each past night moved and was breathed, from the all-day sleep files. Nothing else changes: the
 * latest file is read first, and an older one of the same night, or one already measured, leaves what is there. The nights it
 * finds go to Health Connect again. Returns how many.
 */
internal fun HealthStore.fillMotion(): Int {
    val keys = readableDatabase.rawQuery("SELECT key FROM raw_files WHERE type = 0 AND subtype IN (7, 8) ORDER BY ts DESC", null)
        .use { c -> c.map { it.getString(0) } }
    var nights = 0
    for (key in keys) {
        val file = rawFile(key) ?: continue
        val sessions = runCatching { SleepParsers.parse(file)?.value }.getOrNull() ?: continue
        val stored = SleepIngest.motion(this, file, sessions.asReversed(), newer = false)
        if (stored > 0) queueHealthExport(file.id, file.band)
        nights += stored
    }
    return nights
}

/** Reads every stored minute file again for [recoverMinutes]. What it finds goes to Health Connect again. Returns how many minutes. */
internal fun HealthStore.recoverMinutes(): Int {
    val keys = readableDatabase.rawQuery("SELECT key FROM raw_files WHERE type = 0 AND subtype = 0 AND detail = 0 ORDER BY ts", null)
        .use { c -> c.map { it.getString(0) } }
    return keys.sumOf { key ->
        val file = rawFile(key) ?: return@sumOf 0
        val samples = runCatching { DailyDetailsParser.parse(file) }.getOrNull()?.value ?: return@sumOf 0
        recoverMinutes(file.id.zoneOffsetSeconds, samples).also { if (it > 0) queueHealthExport(file.id, file.band) }
    }
}

/** One stored file, read on its own so years of them don't have to fit in memory; null when it is gone or damaged. */
private fun HealthStore.rawFile(key: String): ActivityFile? =
    readableDatabase.rawQuery("SELECT bytes, band FROM raw_files WHERE key = ?", arrayOf(key))
        .use { c -> if (c.moveToFirst()) runCatching { c.activityFile() }.getOrNull() else null }

/** When a raw file arrived (Unix s), or null if it isn't stored. */
fun HealthStore.receivedAt(id: ActivityFileId, band: Int = 1): Long? =
    readableDatabase.rawQuery("SELECT received_at FROM raw_files WHERE key = ?", arrayOf(id.key(band))).use { c ->
        if (c.moveToFirst()) c.getLong(0) / 1000 else null
    }

fun HealthStore.pendingHealthExportCount(): Int = readableDatabase.rawQuery(
    "SELECT COUNT(*) FROM health_export_pending",
    null,
).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

fun HealthStore.unparsedRawCount(): Int = readableDatabase.rawQuery(
    "SELECT COUNT(*) FROM raw_files WHERE parsed != 1",
    null,
).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

/**
 * The band's minute files from before [beforeSeconds] whose readings are all in the tables and already
 * exported. Sleep, workout, spot-reading and summary files are never among them: heart-rate variability, zones and
 * training figures are still worked out from those.
 */
private fun spentRawFiles(beforeSeconds: Long) =
    "type = 0 AND subtype = 0 AND detail = 0 AND parsed = 1 AND ts < $beforeSeconds " +
        "AND key NOT IN (SELECT file_key FROM health_export_pending)"

fun HealthStore.countSpentRawFiles(beforeSeconds: Long): Int =
    readableDatabase.rawQuery("SELECT COUNT(*) FROM raw_files WHERE ${spentRawFiles(beforeSeconds)}", null)
        .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

/** Drops those files (083); the minutes read from them stay, also when the rest is read again. */
fun HealthStore.deleteSpentRawFiles(beforeSeconds: Long): Int =
    writableDatabase.delete("raw_files", spentRawFiles(beforeSeconds), null)

/**
 * Rebuilds the derived tables by passing every raw file to [ingest], keeping what no raw file can
 * bring back (see [HealthRebuild]). It is one transaction: if anything fails the tables stay as they
 * were and this throws. Returns how many files were read.
 */
fun HealthStore.rebuild(ingest: (ActivityFile) -> Unit): Int {
    val db = writableDatabase
    var committed = false
    var files = 0
    // SQLiteDatabase rolls back without throwing when a nested transaction failed; the listener tells.
    db.beginTransactionWithListener(object : SQLiteTransactionListener {
        override fun onBegin() = Unit
        override fun onCommit() { committed = true }
        override fun onRollback() = Unit
    })
    try {
        HealthRebuild.setAside(db)
        // Of two bands' summaries of a day, the one that came last is read last, as when they were synced.
        val keys = db.rawQuery("SELECT key FROM raw_files ORDER BY ts, detail DESC, received_at", null).use { c -> c.map { it.getString(0) } }
        for (key in keys) {
            ingest(rawFile(key) ?: continue)
            files++
        }
        HealthRebuild.restore(db)
        db.setTransactionSuccessful()
    } finally {
        db.endTransaction()
    }
    check(committed) { "A file could not be stored, so nothing was changed" }
    return files
}
