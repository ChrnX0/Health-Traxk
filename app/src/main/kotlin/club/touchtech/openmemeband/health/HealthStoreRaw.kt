package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteTransactionListener
import club.touchtech.openmemeband.health.HealthStore.Companion.HRV_TOLD
import club.touchtech.openmemeband.health.HealthStore.Hrv
import club.touchtech.openmemeband.health.HealthStore.PendingHealthExport
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.ActivityKind
import club.touchtech.openmemeband.protocol.activity.DailyDetailsParser
import club.touchtech.openmemeband.protocol.activity.DailySummaryParser
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.SleepSession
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

private fun HealthStore.queueHealthExport(id: ActivityFileId, band: Int) = queueHealthExport(id.key(band), id.timestamp)

private fun HealthStore.queueHealthExport(key: String, time: Long) =
    writableDatabase.execSQL("INSERT OR REPLACE INTO health_export_pending (file_key, file_time) VALUES (?, ?)", arrayOf<Any>(key, time))

/**
 * No file of the band tells of a workout the user confirmed or that ran on the phone, so that one waits for the export under its
 * own start: when it comes, however long ago it was, and when it is taken back.
 */
internal fun HealthStore.queueWorkoutExport(start: Long) = queueHealthExport("workout-$start", start)

/**
 * What was recorded at [time] changed here, or couldn't be taken back there, so the export comes back to the days around it: they can be of any time,
 * and the export may be off, refused or cut just then.
 */
internal fun HealthStore.queueDayExport(time: Long) = queueHealthExport("day-$time", time)

/** As [queueWorkoutExport], every workout stored as one of [files], or only those that share time with [from]..[to]. */
internal fun HealthStore.queueWorkoutsExport(vararg files: String, from: Long = Long.MIN_VALUE, to: Long = Long.MAX_VALUE) = writableDatabase.execSQL(
    "INSERT OR REPLACE INTO health_export_pending (file_key, file_time) SELECT 'workout-' || start, start FROM workouts " +
        "WHERE file IN (${files.joinToString { "?" }}) AND start < ? AND end_ts > ?",
    arrayOf<Any>(*files, to, from),
)

/** Of the workouts that wait up to [sequence], those that are no longer here: what was sent of them must go too. */
internal fun HealthStore.workoutsTakenBack(sequence: Long): List<Long> = readableDatabase.rawQuery(
    "SELECT file_time FROM health_export_pending WHERE seq <= ? AND file_key = 'workout-' || file_time AND file_time NOT IN (SELECT start FROM workouts)",
    arrayOf(sequence.toString()),
).use { c -> c.map { it.getLong(0) } }

/** How many of the band's files wait. */
internal fun HealthStore.pendingHealthFileCount(): Int = readableDatabase.rawQuery(
    "SELECT COUNT(*) FROM health_export_pending WHERE file_key NOT LIKE 'workout-%' AND file_key NOT LIKE 'day-%'", null,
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

/**
 * The stored files that [where] picks, in [order]. Each is read as it is asked for, so years of them don't have to fit in memory; one
 * that is damaged, or gone meanwhile, is left out.
 */
private fun HealthStore.stored(where: String, vararg args: Long, order: String = "ts, detail DESC, rowid"): Sequence<ActivityFile> =
    readableDatabase.rawQuery("SELECT key FROM raw_files WHERE $where ORDER BY $order", Array(args.size) { args[it].toString() })
        .use { c -> c.map { it.getString(0) } }.asSequence().mapNotNull(::rawFile)

/** As [stored], of the sleep files of [subtypes] near enough to [start] to [end] to hold a sleep of then. */
private fun HealthStore.sleepFiles(subtypes: String, start: Long, end: Long): Sequence<ActivityFile> = stored(
    "type = 0 AND subtype IN ($subtypes) AND ts >= ? AND ts <= ?",
    start - SleepParsers.NEAR_FILE_S, end + SleepParsers.NEAR_FILE_S, order = "ts, rowid",
)

/** Raw files, oldest first, one at a time. [onlyUnparsed] for retrying after an upgrade. */
fun HealthStore.rawFiles(onlyUnparsed: Boolean = false): Sequence<ActivityFile> = stored(if (onlyUnparsed) "parsed != 1" else "1")

/**
 * Files committed before an interruption, with parsing still pending, one at a time; also those that an earlier version gave up because the
 * phone had no room for what is in them. Said in the words of the index, or it doesn't serve.
 */
fun HealthStore.pendingRawFiles(): Sequence<ActivityFile> =
    stored("parsed != 1 AND (parsed = 0 OR note LIKE 'SQLite%' AND note NOT LIKE 'SQLiteConstraint%')")

/** The all-day sleep files (the ones with RR intervals), oldest first and one at a time: all, or those that can hold a sleep from [start] to [end]. */
fun HealthStore.allDaySleepRawFiles(start: Long = 0L, end: Long = Long.MAX_VALUE / 2): Sequence<ActivityFile> = sleepFiles("7, 8", start, end)

/** Every file that can hold a sleep from [start] to [end], oldest first and one at a time. */
internal fun HealthStore.sleepRawFiles(start: Long, end: Long): Sequence<ActivityFile> = sleepFiles("2, 3, 7, 8", start, end)

/**
 * Passes every stored sleep file to [ingest] again, oldest first, without emptying anything: nights an earlier version
 * let a shorter sleep take the place of come back, and what no file holds stays. Returns how many files were read.
 */
internal fun HealthStore.rereadSleepFiles(ingest: (ActivityFile) -> Unit): Int = stored("type = 0 AND subtype IN (2, 3, 7, 8)", order = "ts, rowid").onEach {
    ingest(it)
    queueHealthExport(it.id, it.band)
}.count()

/** Passes the stored files of what the bands noticed to [ingest]: before schema 14 they were kept unread. Returns how many there were. */
internal fun HealthStore.readAlertFiles(ingest: (ActivityFile) -> Unit): Int =
    stored("type = 0 AND subtype = 9 AND detail = 0", order = "ts, rowid").onEach(ingest).count()

/** Raw daily summaries, workout summaries and all-day sleep files, oldest first and one at a time, with when each arrived (Unix s). */
fun HealthStore.trainingRawFiles(): Sequence<Pair<ActivityFile, Long>> = stored(
    "(type = 0 AND subtype = 0 AND detail = 1) OR (type = 1 AND detail = 1) OR (type = 0 AND subtype = 8)", order = "ts, rowid",
).mapNotNull { file -> receivedAt(file.id, file.band)?.let { file to it } }

/**
 * Fills what earlier versions read from the band's files and dropped: the schema-9 columns of the stored minutes, and
 * the speed of workouts whose file only has the distance. Nothing else changes. One file at a time, so years of them
 * don't have to fit in memory. Returns how many minutes and how many workouts were filled.
 */
internal fun HealthStore.fillDropped(): Pair<Int, Int> {
    var minutes = 0
    var workouts = 0
    for (file in stored("(type = 0 AND subtype = 0 AND detail = 0) OR (type = 1 AND detail = 0)", order = "ts, rowid")) {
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
    val files = stored("(type = 0 AND subtype = 0 AND detail = 1) OR (type = 0 AND subtype IN (7, 8)) OR (type = 1 AND detail = 1)", order = "ts, rowid")
    var days = 0
    var nights = 0
    var workouts = 0
    for (file in files) {
        when (file.id.kind) {
            ActivityKind.DAILY_SUMMARY -> runCatching { DailySummaryParser.parse(file) }.getOrNull()?.let { if (fillExtremeTimes(it.value)) days++ }
            ActivityKind.WORKOUT_SUMMARY -> runCatching { WorkoutParsers.summary(file) }.getOrNull()?.let { if (fillWorkoutFields(file.key, it.value.fields)) workouts++ }
            else -> runCatching { SleepParsers.parse(file) }.getOrNull()?.let { if (fillInBed(file, it.value)) nights++ }
        }
    }
    return FilledFields(days, nights, workouts)
}

/** Fills what schema 12 added, how each past night moved; see [fillNights]. */
internal fun HealthStore.fillMotion(): Int = fillNights { file, sessions -> SleepIngest.motion(this, file, sessions, newer = false) }

/** Whether nights wait for [fillHrv]. */
internal fun HealthStore.hrvWaits(): Boolean =
    readableDatabase.rawQuery("SELECT 1 FROM hrv WHERE NOT ($HRV_TOLD) LIMIT 1", null).use { it.moveToFirst() }

/**
 * Has [measure] tell again the variability of the nights that another account than today's told, each from the file that it came from; a night whose
 * file is gone has none any more. The nights that say what is usual on the days of the last weeks come first and all at once, for a part of them would
 * say something else. What is erased meanwhile, or comes from the band, stays as it is. Who knew a number of before is told of it: [NewHrvScale].
 * Returns how many nights were told.
 */
internal fun HealthStore.fillHrv(measure: (ActivityFile) -> List<Hrv> = { SleepIngest.hrv(it) }): Int {
    var known = false
    val waiting = readableDatabase.rawQuery("SELECT file, MAX(end_ts), MAX(rmssd) FROM hrv WHERE NOT ($HRV_TOLD) GROUP BY file ORDER BY 2", null)
        .use { c -> c.map { known = known || !it.isNull(2); it.getString(0) to it.getLong(1) } }
    if (waiting.isEmpty()) return 0
    // Before any of them changes: closed right after that, the app would never say so.
    if (known) NewHrvScale.changes(context)
    val (recent, older) = waiting.partition { (_, end) -> end >= waiting.last().second - HRV_FIRST_S }
    var nights = 0
    for (part in listOf(recent, older)) {
        val told = part.map { (key, _) -> key to rawFile(key)?.let(measure).orEmpty() }
        tx { db ->
            for ((key, figures) in told) if (db.delete("hrv", "file = ? AND NOT ($HRV_TOLD)", arrayOf(key)) > 0) {
                figures.forEach { putHrv(it, key) }
                nights += figures.size
            }
        }
        if (part.isNotEmpty()) notifyChanged()
    }
    return nights
}

/** The month that a page shows, and before each of its days the weeks that say what is usual then. */
private const val HRV_FIRST_S = 90 * 86_400L

/** Works out the breathing of each past night from its beats: until schema 18 another figure was in its place. See [fillNights]. */
internal fun HealthStore.fillBreathing(): Int = fillNights { file, sessions -> SleepIngest.breathing(this, file, sessions, newer = false) }

/**
 * Has [measure] store a figure of every past night from the all-day sleep files. Nothing else changes: the latest file is read first, and an
 * older one of the same night, or one already measured, leaves what is there. The nights it finds go to Health Connect again. Returns how many.
 */
private fun HealthStore.fillNights(measure: (ActivityFile, List<SleepSession>) -> Int): Int {
    var nights = 0
    for (file in stored("type = 0 AND subtype IN (7, 8)", order = "ts DESC, rowid")) {
        val sessions = runCatching { SleepParsers.parse(file)?.value }.getOrNull() ?: continue
        val stored = measure(file, sessions.asReversed())
        if (stored > 0) queueHealthExport(file.id, file.band)
        nights += stored
    }
    return nights
}

/** Reads every stored minute file again for [recoverMinutes]. What it finds goes to Health Connect again. Returns how many minutes. */
internal fun HealthStore.recoverMinutes(): Int =
    stored("type = 0 AND subtype = 0 AND detail = 0", order = "ts, rowid").sumOf { file ->
        val samples = runCatching { DailyDetailsParser.parse(file) }.getOrNull()?.value ?: return@sumOf 0
        recoverMinutes(file.id.zoneOffsetSeconds, samples).also { if (it > 0) queueHealthExport(file.id, file.band) }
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
    var committed = false
    var files = 0
    // SQLiteDatabase rolls back without throwing when a nested transaction failed; the listener tells.
    val listener = object : SQLiteTransactionListener {
        override fun onBegin() = Unit
        override fun onCommit() { committed = true }
        override fun onRollback() = Unit
    }
    writableDatabase.inOne(listener) { db ->
        HealthRebuild.setAside(db)
        // In the order they came: of two records of the same night, or of the day, the later one counts, as when they were synced.
        val keys = db.rawQuery("SELECT key FROM raw_files ORDER BY received_at, ts, detail DESC", null).use { c -> c.map { it.getString(0) } }
        for (key in keys) {
            ingest(rawFile(key) ?: continue)
            // Of a file that found no room only the log tells. What the next ones write would stay.
            check(HealthRebuild.isGoingOn(db)) { "A file found no room, so nothing was changed" }
            files++
        }
        HealthRebuild.restore(db)
    }
    check(committed) { "A file could not be stored, so nothing was changed" }
    return files
}
