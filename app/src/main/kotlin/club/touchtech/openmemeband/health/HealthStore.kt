package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteTransactionListener
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.ManualSample
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.SleepSession
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.data.SessionOverlap
import club.touchtech.openmemeband.protocol.data.Span as RecordedSpan
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Everything synced off the band, kept only on this phone. Raw files are kept so a better parser
 * can redo the tables later. Most of the tables are derived from them; imported history is not, see [rebuild].
 *
 * The app shares one instance, from [get]; the constructor is open to the tests only.
 */
class HealthStore internal constructor(internal val context: Context) : SQLiteOpenHelper(context, "health.db", null, VERSION) {
    private val _changes = MutableStateFlow(0L)

    /** Bumps whenever data changes, so screens can reload. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    fun notifyChanged() {
        // Counted, not timed: two changes in the same millisecond would look like one, and a screen would miss the second.
        _changes.update { it + 1 }
    }

    /**
     * Copies the database file (and its write-ahead log, if any) into [dir] as a consistent
     * snapshot for a backup: the log is folded in first, then the copy is made inside an exclusive
     * transaction, so no other write can land halfway through.
     */
    fun snapshotTo(dir: File) {
        val db = writableDatabase
        runCatching { db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() } }
        dir.mkdirs()
        db.beginTransaction()
        try {
            val main = File(db.path)
            main.copyTo(File(dir, "health.db"), overwrite = true)
            val wal = File(db.path + "-wal")
            if (wal.isFile && wal.length() > 0) wal.copyTo(File(dir, "health.db-wal"), overwrite = true)
        } finally {
            db.endTransaction()
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE raw_files (key TEXT PRIMARY KEY, ts INTEGER, tz INTEGER, version INTEGER, type INTEGER, " +
                "subtype INTEGER, detail INTEGER, bytes BLOB, received_at INTEGER, parsed INTEGER, note TEXT)",
        )
        db.execSQL(
            "CREATE TABLE minutes (ts INTEGER PRIMARY KEY, tz INTEGER, steps INTEGER, distance INTEGER, active_kcal INTEGER, " +
                "total_kcal INTEGER, hr INTEGER, spo2 INTEGER, stress INTEGER, energy INTEGER, intensity INTEGER, abnormal INTEGER, " +
                "hr_origin INTEGER NOT NULL DEFAULT 0, spo2_origin INTEGER NOT NULL DEFAULT 0, stress_origin INTEGER NOT NULL DEFAULT 0)",
        )
        db.execSQL(
            "CREATE TABLE summaries (ts INTEGER PRIMARY KEY, tz INTEGER, steps INTEGER, active_kcal INTEGER, total_kcal INTEGER, " +
                "resting_hr INTEGER, max_hr INTEGER, min_hr INTEGER, avg_hr INTEGER, avg_stress INTEGER, max_stress INTEGER, " +
                "min_stress INTEGER, standing_mask INTEGER, max_spo2 INTEGER, min_spo2 INTEGER, avg_spo2 INTEGER, " +
                "vitality_total INTEGER, vitality_today INTEGER, load_day INTEGER, load_week INTEGER, $SUMMARY_V2, $SUMMARY_V4)",
        )
        db.execSQL("CREATE TABLE manual (ts INTEGER, kind INTEGER, value INTEGER, value2 INTEGER, " +
            "origin INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (ts, kind))")
        db.execSQL(
            "CREATE TABLE sleep (start INTEGER PRIMARY KEY, end_ts INTEGER, tz INTEGER, deep_min INTEGER, light_min INTEGER, " +
                "rem_min INTEGER, awake_min INTEGER, score INTEGER, avg_hr INTEGER, avg_spo2 INTEGER, is_nap INTEGER, file TEXT, source INTEGER)",
        )
        db.execSQL("CREATE TABLE sleep_stages (session INTEGER, start INTEGER, end_ts INTEGER, stage INTEGER, PRIMARY KEY (session, start))")
        db.execSQL(
            "CREATE TABLE workouts (start INTEGER PRIMARY KEY, end_ts INTEGER, tz INTEGER, sport INTEGER, file_subtype INTEGER, " +
                "duration_s INTEGER, distance_m INTEGER, kcal INTEGER, avg_hr INTEGER, max_hr INTEGER, min_hr INTEGER, " +
                "steps INTEGER, avg_pace_s INTEGER, avg_cadence INTEGER, ascent_m INTEGER, descent_m INTEGER, " +
                "load INTEGER, effect REAL, file TEXT, phone_gps INTEGER DEFAULT 0, $WORKOUT_V2)",
        )
        db.execSQL("CREATE TABLE workout_samples (workout INTEGER, ts INTEGER, hr INTEGER, speed REAL, cadence INTEGER, PRIMARY KEY (workout, ts))")
        db.execSQL(
            "CREATE TABLE route (workout INTEGER, ts INTEGER, lat REAL, lon REAL, alt REAL, accuracy REAL, source INTEGER, " +
                "PRIMARY KEY (workout, ts, source))",
        )
        db.execSQL(VO2_TABLE)
        db.execSQL(HRV_TABLE)
        db.execSQL(HEALTH_EXPORT_TABLE)
        db.execSQL(DELETED_TABLE)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // Training metrics the parsers read but the tables dropped; ActivitySyncer backfills them from raw files.
            SUMMARY_V2.split(", ").forEach { db.execSQL("ALTER TABLE summaries ADD COLUMN $it") }
            WORKOUT_V2.split(", ").forEach { db.execSQL("ALTER TABLE workouts ADD COLUMN $it") }
            db.execSQL(VO2_TABLE)
        }
        if (oldVersion < 3) {
            // Nightly HRV computed from the sleep files' RR intervals; ActivitySyncer backfills it from raw files.
            db.execSQL(HRV_TABLE)
        }
        if (oldVersion < 4) {
            // Pre-reset daily totals and last raw band counters so mid-day band resets don't wipe the day.
            SUMMARY_V4.split(", ").forEach { db.execSQL("ALTER TABLE summaries ADD COLUMN $it") }
        }
        if (oldVersion < 5) {
            // Clear false reset offsets written by the overly sensitive v4 reset check when the band's
            // raw counters already account for the day's recorded per-minute activity.
            db.execSQL(
                "UPDATE summaries SET " +
                    "steps = COALESCE(steps_band, steps), " +
                    "active_kcal = COALESCE(kcal_band, active_kcal), " +
                    "steps_offset = 0, kcal_offset = 0 " +
                    "WHERE (steps_offset > 0 OR kcal_offset > 0) AND steps_band IS NOT NULL " +
                    "AND (SELECT COALESCE(SUM(steps), 0) FROM minutes WHERE ts >= summaries.ts AND ts < summaries.ts + 86400) <= steps_band + 50 " +
                    "AND (kcal_band IS NULL OR kcal_band * 3 >= " +
                    "(SELECT COALESCE(SUM(CASE WHEN active_kcal > 1 THEN active_kcal - 1 ELSE 0 END), 0) " +
                    "FROM minutes WHERE ts >= summaries.ts AND ts < summaries.ts + 86400) * 2)",
            )
        }
        if (oldVersion < 6) {
            db.execSQL(HEALTH_EXPORT_TABLE)
            for (column in listOf("hr_origin", "spo2_origin", "stress_origin")) {
                db.execSQL("ALTER TABLE minutes ADD COLUMN $column INTEGER NOT NULL DEFAULT 0")
            }
            db.execSQL("ALTER TABLE manual ADD COLUMN origin INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 7) {
            // Only adds the list of deletions; no stored data is touched.
            db.execSQL(DELETED_TABLE)
        }
    }

    // --- raw files ---

    fun putRaw(file: ActivityFile) {
        val id = file.id
        val row = writableDatabase.insertWithOnConflict(
            "raw_files",
            null,
            ContentValues().apply {
                put("key", id.key())
                put("ts", id.timestamp)
                put("tz", id.zoneOffsetSeconds)
                put("version", id.version)
                put("type", id.type)
                put("subtype", id.subtype)
                put("detail", id.detailType)
                put("bytes", file.raw)
                put("received_at", System.currentTimeMillis())
                put("parsed", 0)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        check(row != -1L) { "Could not save activity file ${id.key()}" }
    }

    fun markParsed(id: ActivityFileId, ok: Boolean, note: String?) = tx { db ->
        db.update(
            "raw_files",
            ContentValues().apply {
                put("parsed", if (ok) 1 else -1)
                put("note", note)
            },
            "key = ?",
            arrayOf(id.key()),
        )
        if (ok) {
            db.execSQL(
                "INSERT OR REPLACE INTO health_export_pending (file_key, file_time) VALUES (?, ?)",
                arrayOf<Any>(id.key(), id.timestamp),
            )
        }
    }

    internal data class PendingHealthExport(val sequence: Long, val fileTimes: List<Long>)

    internal fun pendingHealthFileCount(): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM health_export_pending", null,
    ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }

    internal fun pendingHealthExport(): PendingHealthExport = readableDatabase.rawQuery(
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

    internal fun acknowledgeHealthExport(sequence: Long) {
        if (sequence > 0L) writableDatabase.delete("health_export_pending", "seq <= ?", arrayOf(sequence.toString()))
    }

    /** Raw files, oldest first. [onlyUnparsed] for retrying after an upgrade. */
    fun rawFiles(onlyUnparsed: Boolean = false): List<ActivityFile> =
        readableDatabase.rawQuery(
            "SELECT bytes FROM raw_files ${if (onlyUnparsed) "WHERE parsed != 1" else ""} ORDER BY ts, detail DESC",
            null,
        ).use { c -> c.map { ActivityFile.parse(it.getBlob(0)) } }

    /** Files committed before an interruption, with parsing still pending. */
    fun pendingRawFiles(): List<ActivityFile> =
        readableDatabase.rawQuery("SELECT bytes FROM raw_files WHERE parsed = 0 ORDER BY ts, detail DESC", null)
            .use { c -> c.map { ActivityFile.parse(it.getBlob(0)) } }

    /** Raw all-day sleep files (the ones with RR intervals), oldest first. */
    fun allDaySleepRawFiles(): List<ActivityFile> =
        readableDatabase.rawQuery("SELECT bytes FROM raw_files WHERE type = 0 AND subtype IN (7, 8) ORDER BY ts", null)
            .use { c -> c.map { ActivityFile.parse(it.getBlob(0)) } }

    /** Repairs readings only on the sessions that still come from the same raw file revision. */
    internal fun correctSleepReadings(
        file: ActivityFile,
        sessions: List<SleepSession>,
    ) = tx { db ->
        val key = file.id.key()
        val current = db.rawQuery("SELECT bytes FROM raw_files WHERE key = ?", arrayOf(key)).use {
            it.moveToFirst() && it.getBlob(0).contentEquals(file.raw)
        }
        if (!current) return@tx
        for (session in sessions) {
            val values = ContentValues().apply {
                putOrNull("avg_hr", session.avgHr)
                putOrNull("avg_spo2", session.avgSpo2)
            }
            db.update("sleep", values, "file = ? AND start = ? AND end_ts = ?",
                arrayOf(key, session.start.toString(), session.end.toString()))
        }
    }

    /** Raw daily summaries, workout summaries and all-day sleep files, oldest first, with when each arrived (Unix s). */
    fun trainingRawFiles(): List<Pair<ActivityFile, Long>> =
        readableDatabase.rawQuery(
            "SELECT bytes, received_at FROM raw_files WHERE (type = 0 AND subtype = 0 AND detail = 1) OR (type = 1 AND detail = 1) " +
                "OR (type = 0 AND subtype = 8) ORDER BY ts",
            null,
        ).use { c -> c.map { ActivityFile.parse(it.getBlob(0)) to it.getLong(1) / 1000 } }

    /** When a raw file arrived (Unix s), or null if it isn't stored. */
    fun receivedAt(id: ActivityFileId): Long? =
        readableDatabase.rawQuery("SELECT received_at FROM raw_files WHERE key = ?", arrayOf(id.key())).use { c ->
            if (c.moveToFirst()) c.getLong(0) / 1000 else null
        }

    /** The raw file a stored sleep came from, if the band sent it (not a Mi Fitness import). */
    fun sleepRawFile(start: Long): ActivityFile? = readableDatabase.rawQuery(
        "SELECT r.bytes FROM sleep s JOIN raw_files r ON r.key = s.file WHERE s.start = ?",
        arrayOf(start.toString()),
    ).use { c -> if (c.moveToFirst()) runCatching { ActivityFile.parse(c.getBlob(0)) }.getOrNull() else null }

    /** The band's summary file for a workout, for fields the workouts table doesn't keep (HR zones). */
    fun workoutSummaryFile(start: Long): ActivityFile? = readableDatabase.rawQuery(
        "SELECT r.bytes FROM workouts w JOIN raw_files r ON r.key = w.file WHERE w.start = ?",
        arrayOf(start.toString()),
    ).use { c -> if (c.moveToFirst()) runCatching { ActivityFile.parse(c.getBlob(0)) }.getOrNull() else null }

    /**
     * Writes imported history in one transaction. Band data always wins: imported values only fill
     * fields that are empty, except step-like counts, where the larger number is kept.
     */
    fun importBatch(block: (ImportWriter) -> Unit) = tx { db -> block(ImportWriter(db)) }

    inner class ImportWriter internal constructor(private val db: SQLiteDatabase) {
        private val minuteInsert = db.compileStatement("INSERT OR IGNORE INTO minutes (ts, tz) VALUES (?, ?)")
        private val minuteUpdate = db.compileStatement(
            "UPDATE minutes SET steps = COALESCE(MAX(steps, ?2), steps, ?2), distance = COALESCE(MAX(distance, ?3), distance, ?3), " +
                "active_kcal = COALESCE(MAX(active_kcal, ?4), active_kcal, ?4), hr = COALESCE(hr, ?5), spo2 = COALESCE(spo2, ?6), " +
                "stress = COALESCE(stress, ?7), " +
                "hr_origin = CASE WHEN hr IS NULL AND ?5 IS NOT NULL THEN $ORIGIN_IMPORT ELSE hr_origin END, " +
                "spo2_origin = CASE WHEN spo2 IS NULL AND ?6 IS NOT NULL THEN $ORIGIN_IMPORT ELSE spo2_origin END, " +
                "stress_origin = CASE WHEN stress IS NULL AND ?7 IS NOT NULL THEN $ORIGIN_IMPORT ELSE stress_origin END WHERE ts = ?1",
        )
        private val dayInsert = db.compileStatement("INSERT OR IGNORE INTO summaries (ts, tz) VALUES (?, ?)")
        private val dayUpdate = db.compileStatement(
            "UPDATE summaries SET steps = COALESCE(MAX(steps, ?2), steps, ?2), active_kcal = COALESCE(MAX(active_kcal, ?3), active_kcal, ?3), " +
                "resting_hr = COALESCE(resting_hr, ?4), avg_hr = COALESCE(avg_hr, ?5), min_hr = COALESCE(min_hr, ?6), max_hr = COALESCE(max_hr, ?7), " +
                "avg_stress = COALESCE(avg_stress, ?8), min_stress = COALESCE(min_stress, ?9), max_stress = COALESCE(max_stress, ?10), " +
                "avg_spo2 = COALESCE(avg_spo2, ?11), min_spo2 = COALESCE(min_spo2, ?12), max_spo2 = COALESCE(max_spo2, ?13), " +
                "standing_mask = COALESCE(standing_mask, ?14) WHERE ts = ?1",
        )
        private val trainingUpdate = db.compileStatement(
            "UPDATE summaries SET load_day = COALESCE(load_day, ?2), load_week = COALESCE(load_week, ?3), load_level = COALESCE(load_level, ?4), " +
                "vitality_total = COALESCE(vitality_total, ?5), vitality_low = COALESCE(vitality_low, ?6), " +
                "vitality_medium = COALESCE(vitality_medium, ?7), vitality_high = COALESCE(vitality_high, ?8), " +
                "vitality_today = COALESCE(vitality_today, ?9), vitality_suggest_type = COALESCE(vitality_suggest_type, ?10), " +
                "vitality_suggest_min = COALESCE(vitality_suggest_min, ?11) WHERE ts = ?1",
        )
        private val manualInsert = db.compileStatement(
            "INSERT OR IGNORE INTO manual (ts, kind, value, value2, origin) VALUES (?, ?, ?, NULL, $ORIGIN_IMPORT)",
        )
        private val vo2Insert = db.compileStatement("INSERT OR IGNORE INTO vo2max (ts, value, level) VALUES (?, ?, ?)")

        private fun android.database.sqlite.SQLiteStatement.bind(i: Int, v: Int?) = if (v == null) bindNull(i) else bindLong(i, v.toLong())

        fun minute(ts: Long, tz: Int, steps: Int?, distance: Int?, kcal: Int?, hr: Int?, spo2: Int?, stress: Int?) {
            minuteInsert.bindLong(1, ts)
            minuteInsert.bindLong(2, tz.toLong())
            minuteInsert.executeInsert()
            minuteUpdate.bindLong(1, ts)
            minuteUpdate.bind(2, steps)
            minuteUpdate.bind(3, distance)
            minuteUpdate.bind(4, kcal)
            minuteUpdate.bind(5, hr)
            minuteUpdate.bind(6, spo2)
            minuteUpdate.bind(7, stress)
            minuteUpdate.executeUpdateDelete()
        }

        /** [ts] is local midnight, like the band's own daily summaries. */
        fun day(ts: Long, tz: Int, values: List<Int?>) {
            require(values.size == 13)
            dayInsert.bindLong(1, ts)
            dayInsert.bindLong(2, tz.toLong())
            dayInsert.executeInsert()
            dayUpdate.bindLong(1, ts)
            values.forEachIndexed { i, v -> dayUpdate.bind(i + 2, v) }
            dayUpdate.executeUpdateDelete()
        }

        /**
         * A day's training load and Vitality, filling only what the band left empty. [values] is load day,
         * load week, load level, Vitality total, low, medium, high, suggested type and minutes.
         */
        fun dayTraining(ts: Long, tz: Int, values: List<Int?>) {
            require(values.size == 9)
            if (values.all { it == null }) return
            dayInsert.bindLong(1, ts)
            dayInsert.bindLong(2, tz.toLong())
            dayInsert.executeInsert()
            trainingUpdate.bindLong(1, ts)
            val today = values.subList(4, 7).filterNotNull().takeIf { it.isNotEmpty() }?.sum()
            (values.take(7) + today + values.drop(7)).forEachIndexed { i, v -> trainingUpdate.bind(i + 2, v) }
            trainingUpdate.executeUpdateDelete()
        }

        /** An imported VO₂ max estimate. Returns whether it was new. */
        fun vo2(ts: Long, value: Int, level: Int?): Boolean {
            vo2Insert.bindLong(1, ts)
            vo2Insert.bindLong(2, value.toLong())
            vo2Insert.bind(3, level)
            return vo2Insert.executeInsert() != -1L
        }

        fun manual(ts: Long, kind: ManualKind, value: Int) {
            manualInsert.bindLong(1, ts)
            manualInsert.bindLong(2, kind.ordinal.toLong())
            manualInsert.bindLong(3, value.toLong())
            manualInsert.executeInsert()
        }

        /** Adds a workout unless one already covers that time. Returns whether it was added. */
        fun workout(w: Workout): Boolean {
            val taken = db.rawQuery("SELECT 1 FROM workouts WHERE start < ? AND end_ts > ? LIMIT 1", arrayOf(w.end.toString(), w.start.toString())).use { it.moveToFirst() }
            if (!taken) putWorkout(w, IMPORT_FILE)
            return !taken
        }

        fun sleep(s: Sleep, stages: List<Stage>) = putSleep(s, stages, IMPORT_FILE)

        private val scoreUpdate = db.compileStatement("UPDATE sleep SET score = ?1 WHERE start = ?2 AND score IS NULL")

        /** Fills in a night's score if that session has none. Returns whether one was set. */
        fun sleepScore(start: Long, score: Int): Boolean {
            scoreUpdate.bindLong(1, score.toLong())
            scoreUpdate.bindLong(2, start)
            return scoreUpdate.executeUpdateDelete() > 0
        }
    }

    data class ExistingSleep(val start: Long, val end: Long, val rank: Int, val hasScore: Boolean)

    class ImportAuditSnapshot(
        val summaryMasks: Map<Long, Int>,
        val manualKeys: Set<Pair<Long, Int>>,
        val vo2Times: Set<Long>,
        val workoutIntervals: List<Pair<Long, Long>>,
        val sleepSessions: List<ExistingSleep>,
    ) {
        fun toLookup(minuteMaskOf: (Long) -> Int): club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.ExistingLookup =
            object : club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.ExistingLookup {
                override fun minuteFieldMask(time: Long): Int = minuteMaskOf(time)
                override fun summaryFieldMask(dayStart: Long): Int = summaryMasks[dayStart] ?: 0
                override fun hasManual(time: Long, kindOrdinal: Int): Boolean = (time to kindOrdinal) in manualKeys
                override fun hasVo2Max(time: Long): Boolean = time in vo2Times
                override fun hasOverlappingWorkout(start: Long, end: Long): Boolean =
                    workoutIntervals.any { it.first < end && it.second > start }
                override fun hasCoveredSleep(start: Long, end: Long): Boolean =
                    sleepSessions.any { s ->
                        s.start < end && s.end > start && (s.rank > 0 || (s.start == start && s.end == end))
                    }
                override fun sleepScoreState(bedtime: Long): Boolean? =
                    sleepSessions.firstOrNull { it.start == bedtime }?.hasScore
            }
    }

    /** Reads existing keys and field bitmasks without mutating the database, for dry-run import audit (item 018). */
    fun readImportAuditSnapshot(): ImportAuditSnapshot {
        val db = readableDatabase
        val summaryMasks = HashMap<Long, Int>()
        db.rawQuery(
            "SELECT ts, steps, active_kcal, resting_hr, avg_hr, min_hr, max_hr, avg_stress, min_stress, max_stress, " +
                "avg_spo2, min_spo2, max_spo2, standing_mask, load_day, load_week, load_level, " +
                "vitality_total, vitality_low, vitality_medium, vitality_high, vitality_suggest_type, vitality_suggest_min FROM summaries",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                var mask = 0
                if (!c.isNull(1)) mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.SUMMARY_STEPS
                if (!c.isNull(2)) mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.SUMMARY_KCAL
                if (!c.isNull(3) || !c.isNull(4) || !c.isNull(5) || !c.isNull(6)) {
                    mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.SUMMARY_HR
                }
                if (!c.isNull(7) || !c.isNull(8) || !c.isNull(9)) {
                    mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.SUMMARY_STRESS
                }
                if (!c.isNull(10) || !c.isNull(11) || !c.isNull(12)) {
                    mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.SUMMARY_SPO2
                }
                if (!c.isNull(13)) mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.SUMMARY_STAND
                if (!c.isNull(14) || !c.isNull(15) || !c.isNull(16)) {
                    mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.SUMMARY_LOAD
                }
                if (!c.isNull(17) || !c.isNull(18) || !c.isNull(19) || !c.isNull(20) || !c.isNull(21) || !c.isNull(22)) {
                    mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.SUMMARY_VITALITY
                }
                summaryMasks[c.getLong(0)] = mask
            }
        }
        val manualKeys = HashSet<Pair<Long, Int>>()
        db.rawQuery("SELECT ts, kind FROM manual", null).use { c ->
            while (c.moveToNext()) manualKeys += c.getLong(0) to c.getInt(1)
        }
        val vo2Times = HashSet<Long>()
        db.rawQuery("SELECT ts FROM vo2max", null).use { c ->
            while (c.moveToNext()) vo2Times += c.getLong(0)
        }
        val workoutIntervals = db.rawQuery("SELECT start, end_ts FROM workouts", null).use { c ->
            c.map { it.getLong(0) to it.getLong(1) }
        }
        val sleepSessions = db.rawQuery("SELECT start, end_ts, source, score FROM sleep", null).use { c ->
            c.map { ExistingSleep(it.getLong(0), it.getLong(1), rank(it.getInt(2)), !c.isNull(3)) }
        }
        return ImportAuditSnapshot(summaryMasks, manualKeys, vo2Times, workoutIntervals, sleepSessions)
    }

    /** Looks up existing per-minute field masks in chunks <= 500 to stay safely within SQLite parameter limits on API 29+. */
    fun minuteFieldMasks(times: Collection<Long>): Map<Long, Int> {
        if (times.isEmpty()) return emptyMap()
        val out = HashMap<Long, Int>(times.size)
        val db = readableDatabase
        for (chunk in times.distinct().chunked(500)) {
            val placeholders = List(chunk.size) { "?" }.joinToString(",")
            val args = Array(chunk.size) { chunk[it].toString() }
            db.rawQuery(
                "SELECT ts, steps, distance, active_kcal, hr, spo2, stress FROM minutes WHERE ts IN ($placeholders)",
                args,
            ).use { c ->
                while (c.moveToNext()) {
                    var mask = 0
                    if (!c.isNull(1)) mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.MINUTE_STEPS
                    if (!c.isNull(2)) mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.MINUTE_DISTANCE
                    if (!c.isNull(3)) mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.MINUTE_KCAL
                    if (!c.isNull(4)) mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.MINUTE_HR
                    if (!c.isNull(5)) mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.MINUTE_SPO2
                    if (!c.isNull(6)) mask = mask or club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.MINUTE_STRESS
                    out[c.getLong(0)] = mask
                }
            }
        }
        return out
    }

    /** Streams every row of a derived table, oldest first, for the CSV export. [header] runs even when the table is empty. */
    fun dump(table: String, orderBy: String, header: (columns: Array<String>) -> Unit, row: (Cursor) -> Unit) {
        require(table in EXPORT_TABLES)
        readableDatabase.rawQuery("SELECT * FROM $table ORDER BY $orderBy", null).use { c ->
            header(c.columnNames)
            while (c.moveToNext()) row(c)
        }
    }

    /** The oldest time anything was recorded, or null when the store is empty. */
    fun earliest(): Long? = readableDatabase.rawQuery(
        "SELECT MIN(t) FROM (SELECT MIN(ts) AS t FROM minutes UNION ALL SELECT MIN(start) FROM sleep UNION ALL SELECT MIN(start) FROM workouts " +
            "UNION ALL SELECT MIN(ts) FROM manual UNION ALL SELECT MIN(ts) FROM summaries)",
        null,
    ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    /** What the band can measure, for the firmware map. */
    enum class Measured { STEPS, HEART_RATE, SPO2, STRESS, SLEEP, HRV, VO2, WORKOUT, VITALITY }

    /** When each thing was last recorded, leaving out readings that came from an import where that is known. */
    fun lastMeasured(): Map<Measured, Long> {
        fun newest(query: String) = readableDatabase.rawQuery(query, null).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
        return mapOf(
            Measured.STEPS to newest("SELECT MAX(ts) FROM minutes WHERE steps > 0"),
            Measured.HEART_RATE to newest("SELECT MAX(ts) FROM minutes WHERE hr > 0 AND hr_origin != $ORIGIN_IMPORT"),
            Measured.SPO2 to newest("SELECT MAX(ts) FROM minutes WHERE spo2 > 0 AND spo2_origin != $ORIGIN_IMPORT"),
            Measured.STRESS to newest("SELECT MAX(ts) FROM minutes WHERE stress > 0 AND stress_origin != $ORIGIN_IMPORT"),
            Measured.SLEEP to newest("SELECT MAX(end_ts) FROM sleep"),
            Measured.HRV to newest("SELECT MAX(end_ts) FROM hrv WHERE rmssd IS NOT NULL"),
            Measured.VO2 to newest("SELECT MAX(ts) FROM vo2max WHERE value > 0"),
            Measured.WORKOUT to newest("SELECT MAX(end_ts) FROM workouts"),
            Measured.VITALITY to newest("SELECT MAX(ts) FROM summaries WHERE vitality_total IS NOT NULL"),
        ).mapNotNull { (k, v) -> v?.let { k to it } }.toMap()
    }

    fun counts(): Map<String, Int> = listOf("raw_files", "minutes", "summaries", "manual", "sleep", "workouts", "route", "vo2max", "hrv").associateWith { t ->
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $t", null).use { it.moveToFirst(); it.getInt(0) }
    }

    // --- daily ---

    /**
     * Stores the band's minutes. A value the band sends replaces what was there; a field it left empty
     * keeps what an import filled in, together with that reading's origin.
     */
    fun putMinutes(tz: Int, samples: List<MinuteSample>) = tx { db ->
        db.compileStatement("INSERT OR IGNORE INTO minutes (ts, tz) VALUES (?, ?)").use { insert ->
            db.compileStatement(MINUTE_UPDATE).use { update ->
                samples.forEach { s ->
                    insert.bindLong(1, s.time)
                    insert.bindLong(2, tz.toLong())
                    insert.executeInsert()
                    val values = listOf(
                        s.steps, s.distanceM, s.activeKcal, s.totalKcal, s.heartRate, s.spo2, s.stress, s.bodyEnergy, s.intensity,
                        s.abnormalHr?.let { if (it) 1 else 0 },
                    )
                    update.bindLong(1, s.time)
                    update.bindLong(2, tz.toLong())
                    values.forEachIndexed { i, v -> if (v == null) update.bindNull(i + 3) else update.bindLong(i + 3, v.toLong()) }
                    update.executeUpdateDelete()
                }
            }
        }
    }

    private class ExistingSummary(
        val steps: Int?,
        val activeKcal: Int?,
        val totalKcal: Int?,
        val restingHr: Int?,
        val maxHr: Int?,
        val minHr: Int?,
        val avgHr: Int?,
        val avgStress: Int?,
        val maxStress: Int?,
        val minStress: Int?,
        val standingMask: Int?,
        val maxSpo2: Int?,
        val minSpo2: Int?,
        val avgSpo2: Int?,
        val vitalityTotal: Int?,
        val vitalityToday: Int?,
        val loadDay: Int?,
        val loadWeek: Int?,
        val recoveryHours: Int?,
        val updatedAt: Long?,
        val loadLevel: Int?,
        val vitalityLow: Int?,
        val vitalityMedium: Int?,
        val vitalityHigh: Int?,
        val vitalitySuggestType: Int?,
        val vitalitySuggestMin: Int?,
        val fitnessStatus: Int?,
        val fitnessLevel: Int?,
        val fatigueLevel: Int?,
        val trainingStress: Int?,
        val stepsOffset: Int,
        val stepsBand: Int?,
        val kcalOffset: Int,
        val kcalBand: Int?,
    )

    private fun existingSummary(db: SQLiteDatabase, ts: Long): ExistingSummary? = db.rawQuery(
        "SELECT steps, active_kcal, total_kcal, resting_hr, max_hr, min_hr, avg_hr, avg_stress, max_stress, min_stress, " +
            "standing_mask, max_spo2, min_spo2, avg_spo2, vitality_total, vitality_today, load_day, load_week, " +
            "recovery_hours, updated_at, load_level, vitality_low, vitality_medium, vitality_high, vitality_suggest_type, " +
            "vitality_suggest_min, fitness_status, fitness_level, fatigue_level, training_stress, " +
            "steps_offset, steps_band, kcal_offset, kcal_band FROM summaries WHERE ts = ?",
        arrayOf(ts.toString()),
    ).use { c ->
        if (!c.moveToFirst()) return@use null
        ExistingSummary(
            steps = c.int(0), activeKcal = c.int(1), totalKcal = c.int(2), restingHr = c.int(3),
            maxHr = c.int(4), minHr = c.int(5), avgHr = c.int(6), avgStress = c.int(7),
            maxStress = c.int(8), minStress = c.int(9), standingMask = c.int(10), maxSpo2 = c.int(11),
            minSpo2 = c.int(12), avgSpo2 = c.int(13), vitalityTotal = c.int(14), vitalityToday = c.int(15),
            loadDay = c.int(16), loadWeek = c.int(17), recoveryHours = c.int(18),
            updatedAt = if (c.isNull(19)) null else c.getLong(19), loadLevel = c.int(20),
            vitalityLow = c.int(21), vitalityMedium = c.int(22), vitalityHigh = c.int(23),
            vitalitySuggestType = c.int(24), vitalitySuggestMin = c.int(25), fitnessStatus = c.int(26),
            fitnessLevel = c.int(27), fatigueLevel = c.int(28), trainingStress = c.int(29),
            stepsOffset = c.int(30) ?: 0, stepsBand = c.int(31), kcalOffset = c.int(32) ?: 0, kcalBand = c.int(33),
        )
    }

    /** [receivedAt] is when this copy came off the band (Unix s): the time its recovery hours are "as of". */
    fun putSummary(s: DailySummary, receivedAt: Long) = tx { db ->
        val old = existingSummary(db, s.time)
        val newSteps = s.steps?.toInt()
        val newKcal = s.activeKcal
        val merged = if (old?.updatedAt != null) {
            DailyTotals.mergeSummary(
                DailyTotals.SummaryCounters(old.steps, old.activeKcal, old.stepsOffset, old.stepsBand, old.kcalOffset, old.kcalBand),
                newSteps = newSteps,
                newKcal = newKcal,
            ).also { if (it.reset) LogBook.i("Summary: band counters dropped, read as a mid-day reset") }
        } else {
            DailyTotals.MergedCounters(
                steps = newSteps ?: old?.steps,
                activeKcal = newKcal ?: old?.activeKcal,
                stepsOffset = 0,
                stepsBand = newSteps,
                kcalOffset = 0,
                kcalBand = newKcal,
                reset = false,
            )
        }
        val newStandingMask = s.standingMask
        val standingMask = when {
            old?.standingMask != null && newStandingMask != null -> old.standingMask or newStandingMask
            else -> newStandingMask ?: old?.standingMask
        }
        fun keepMax(a: Int?, b: Int?) = listOfNotNull(a?.takeIf { it > 0 }, b?.takeIf { it > 0 }).maxOrNull() ?: b ?: a
        fun keepMin(a: Int?, b: Int?) = listOfNotNull(a?.takeIf { it > 0 }, b?.takeIf { it > 0 }).minOrNull() ?: b ?: a
        val totalKcal = if (merged.reset) listOfNotNull(old?.totalKcal, s.totalKcal).maxOrNull() else s.totalKcal ?: old?.totalKcal
        val today = listOfNotNull(s.vitalityLow, s.vitalityMedium, s.vitalityHigh).takeIf { it.isNotEmpty() }?.sum()
        db.insertWithOnConflict(
            "summaries",
            null,
            ContentValues().apply {
                put("ts", s.time)
                put("tz", s.zoneOffsetSeconds)
                putOrNull("steps", merged.steps)
                putOrNull("active_kcal", merged.activeKcal)
                putOrNull("total_kcal", totalKcal)
                putOrNull("resting_hr", s.restingHr?.takeIf { it > 0 } ?: old?.restingHr)
                putOrNull("max_hr", keepMax(old?.maxHr, s.maxHr))
                putOrNull("min_hr", keepMin(old?.minHr, s.minHr))
                putOrNull("avg_hr", s.avgHr ?: old?.avgHr)
                putOrNull("avg_stress", s.avgStress ?: old?.avgStress)
                putOrNull("max_stress", keepMax(old?.maxStress, s.maxStress))
                putOrNull("min_stress", keepMin(old?.minStress, s.minStress))
                putOrNull("standing_mask", standingMask)
                putOrNull("max_spo2", keepMax(old?.maxSpo2, s.maxSpo2))
                putOrNull("min_spo2", keepMin(old?.minSpo2, s.minSpo2))
                putOrNull("avg_spo2", s.avgSpo2 ?: old?.avgSpo2)
                putOrNull("vitality_total", s.vitalityTotal ?: old?.vitalityTotal)
                putOrNull("vitality_today", today ?: old?.vitalityToday)
                putOrNull("load_day", s.trainingLoadDay ?: old?.loadDay)
                putOrNull("load_week", s.trainingLoadWeek ?: old?.loadWeek)
                putOrNull("recovery_hours", s.recoveryHours ?: old?.recoveryHours)
                // A past day's copy is final at the end of that day.
                put("updated_at", minOf(receivedAt, s.time + 86_400))
                putOrNull("load_level", s.trainingLoadLevel ?: old?.loadLevel)
                putOrNull("vitality_low", s.vitalityLow ?: old?.vitalityLow)
                putOrNull("vitality_medium", s.vitalityMedium ?: old?.vitalityMedium)
                putOrNull("vitality_high", s.vitalityHigh ?: old?.vitalityHigh)
                putOrNull("vitality_suggest_type", s.vitalitySuggestedType ?: old?.vitalitySuggestType)
                putOrNull("vitality_suggest_min", s.vitalitySuggestedMin ?: old?.vitalitySuggestMin)
                putOrNull("fitness_status", s.fitnessStatus ?: old?.fitnessStatus)
                putOrNull("fitness_level", s.fitnessLevel ?: old?.fitnessLevel)
                putOrNull("fatigue_level", s.fatigueLevel ?: old?.fatigueLevel)
                putOrNull("training_stress", s.trainingStress ?: old?.trainingStress)
                put("steps_offset", merged.stepsOffset)
                putOrNull("steps_band", merged.stepsBand)
                put("kcal_offset", merged.kcalOffset)
                putOrNull("kcal_band", merged.kcalBand)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    /** Only the columns added in schema 2, so a backfill keeps what an import filled in. */
    private fun trainingValues(s: DailySummary, receivedAt: Long) = ContentValues().apply {
        putOrNull("recovery_hours", s.recoveryHours)
        // A past day's copy is final at the end of that day.
        put("updated_at", minOf(receivedAt, s.time + 86_400))
        putOrNull("load_level", s.trainingLoadLevel)
        putOrNull("vitality_low", s.vitalityLow)
        putOrNull("vitality_medium", s.vitalityMedium)
        putOrNull("vitality_high", s.vitalityHigh)
        putOrNull("vitality_suggest_type", s.vitalitySuggestedType)
        putOrNull("vitality_suggest_min", s.vitalitySuggestedMin)
        putOrNull("fitness_status", s.fitnessStatus)
        putOrNull("fitness_level", s.fitnessLevel)
        putOrNull("fatigue_level", s.fatigueLevel)
        putOrNull("training_stress", s.trainingStress)
    }

    /** Fills the schema-2 columns of a stored day from its raw summary. */
    fun backfillSummary(s: DailySummary, receivedAt: Long) {
        writableDatabase.update("summaries", trainingValues(s, receivedAt), "ts = ?", arrayOf(s.time.toString()))
    }

    fun putManual(samples: List<ManualSample>) = tx { db ->
        samples.forEach { s ->
            db.insertWithOnConflict(
                "manual",
                null,
                ContentValues().apply {
                    put("ts", s.time)
                    put("kind", s.kind.ordinal)
                    put("value", s.value)
                    putOrNull("value2", s.value2)
                    put("origin", ORIGIN_BAND)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    enum class ReadingOrigin { UNKNOWN, BAND, MI_FITNESS }

    data class Minute(
        val time: Long,
        val tz: Int,
        val steps: Int?,
        val distance: Int?,
        val activeKcal: Int?,
        val totalKcal: Int?,
        val hr: Int?,
        val spo2: Int?,
        val stress: Int?,
        val energy: Int?,
        val hrOrigin: ReadingOrigin,
        val spo2Origin: ReadingOrigin,
        val stressOrigin: ReadingOrigin,
    )

    fun minutes(from: Long, to: Long): List<Minute> = readableDatabase.rawQuery(
        "SELECT ts, tz, steps, distance, active_kcal, total_kcal, hr, spo2, stress, energy, " +
            "hr_origin, spo2_origin, stress_origin FROM minutes WHERE ts >= ? AND ts < ? ORDER BY ts",
        arrayOf(from.toString(), to.toString()),
    ).use { c ->
        c.map {
            Minute(it.getLong(0), it.getInt(1), it.int(2), it.int(3), it.int(4), it.int(5), it.int(6), it.int(7), it.int(8), it.int(9),
                readingOrigin(it.getInt(10)), readingOrigin(it.getInt(11)), readingOrigin(it.getInt(12)))
        }
    }

    data class Summary(
        val time: Long,
        val tz: Int,
        val steps: Int?,
        val activeKcal: Int?,
        val totalKcal: Int?,
        val restingHr: Int?,
        val maxHr: Int?,
        val minHr: Int?,
        val avgHr: Int?,
        val avgStress: Int?,
        val standingHours: Int?,
        val avgSpo2: Int?,
        val vitalityTotal: Int?,
        val vitalityToday: Int?,
        val loadDay: Int? = null,
        val loadWeek: Int? = null,
        /** 1 low, 2 optimal, 3 high, 4 very high. */
        val loadLevel: Int? = null,
        val recoveryHours: Int? = null,
        /** When the band's copy with [recoveryHours] arrived (Unix s). */
        val updatedAt: Long? = null,
        val vitalityLow: Int? = null,
        val vitalityMedium: Int? = null,
        val vitalityHigh: Int? = null,
        val stepsOffset: Int = 0,
        val stepsBand: Int? = null,
        val kcalOffset: Int = 0,
        val kcalBand: Int? = null,
    ) {
        fun toSummaryCounters(): DailyTotals.SummaryCounters =
            DailyTotals.SummaryCounters(steps, activeKcal, stepsOffset, stepsBand, kcalOffset, kcalBand)
    }

    /** The summary whose day starts in [from, to). */
    fun summary(from: Long, to: Long): Summary? = readableDatabase.rawQuery(
        "SELECT ts, tz, steps, active_kcal, total_kcal, resting_hr, max_hr, min_hr, avg_hr, avg_stress, standing_mask, avg_spo2, " +
            "vitality_total, vitality_today, load_day, load_week, load_level, recovery_hours, updated_at, vitality_low, vitality_medium, " +
            "vitality_high, steps_offset, steps_band, kcal_offset, kcal_band FROM summaries WHERE ts >= ? AND ts < ? ORDER BY ts DESC LIMIT 1",
        arrayOf(from.toString(), to.toString()),
    ).use { c ->
        c.map {
            Summary(
                it.getLong(0), it.getInt(1), it.int(2), it.int(3), it.int(4), it.int(5), it.int(6), it.int(7), it.int(8), it.int(9),
                it.int(10)?.let(Integer::bitCount), it.int(11), it.int(12), it.int(13), it.int(14), it.int(15), it.int(16), it.int(17),
                if (it.isNull(18)) null else it.getLong(18), it.int(19), it.int(20), it.int(21),
                it.int(22) ?: 0, it.int(23), it.int(24) ?: 0, it.int(25),
            )
        }.firstOrNull()
    }

    /** Every daily summary's time and the day's training load (null when the band didn't give one), oldest first. */
    fun dayLoads(): List<Pair<Long, Int?>> = readableDatabase.rawQuery("SELECT ts, load_day FROM summaries ORDER BY ts", null)
        .use { c -> c.map { it.getLong(0) to it.int(1) } }

    /** Each daily summary's time and resting heart rate for days that have one, with ts in [from, to), oldest first. */
    fun restingHrs(from: Long, to: Long): List<Pair<Long, Int>> = readableDatabase.rawQuery(
        "SELECT ts, resting_hr FROM summaries WHERE ts >= ? AND ts < ? AND resting_hr > 0 ORDER BY ts",
        arrayOf(from.toString(), to.toString()),
    ).use { c -> c.map { it.getLong(0) to it.getInt(1) } }

    /** Each workout's start and its own training load, for days whose summary has none. */
    fun workoutLoads(): List<Pair<Long, Int>> = readableDatabase.rawQuery("SELECT start, load FROM workouts WHERE load IS NOT NULL", null)
        .use { c -> c.map { it.getLong(0) to it.getInt(1) } }

    data class Vo2(val time: Long, val value: Int)

    /** The latest VO₂ max at or before [before]: from a band workout or an imported estimate. */
    fun latestVo2(before: Long): Vo2? = readableDatabase.rawQuery(
        "SELECT t, v FROM (SELECT end_ts AS t, vo2_max AS v FROM workouts WHERE vo2_max IS NOT NULL " +
            "UNION ALL SELECT ts, value FROM vo2max) WHERE t <= ? ORDER BY t DESC LIMIT 1",
        arrayOf(before.toString()),
    ).use { c -> c.map { Vo2(it.getLong(0), it.getInt(1)) }.firstOrNull() }

    data class Manual(val time: Long, val kind: ManualKind, val value: Int, val value2: Int?, val origin: ReadingOrigin)

    fun manual(from: Long, to: Long): List<Manual> = readableDatabase.rawQuery(
        "SELECT ts, kind, value, value2, origin FROM manual WHERE ts >= ? AND ts < ? ORDER BY ts",
        arrayOf(from.toString(), to.toString()),
    ).use { c -> c.map { Manual(it.getLong(0), ManualKind.entries[it.getInt(1)], it.getInt(2), it.int(3), readingOrigin(it.getInt(4))) } }

    /** Totals and averages over the per-minute data in [from, to); null fields where nothing was recorded. */
    data class Aggregate(
        val steps: Int?,
        val activeKcal: Int?,
        val activeKcalFloor: Int?,
        val distance: Int?,
        val avgHr: Int?,
        val avgStress: Int?,
        val avgSpo2: Int?,
    )

    fun aggregate(from: Long, to: Long): Aggregate = readableDatabase.rawQuery(
        "SELECT SUM(steps), COUNT(steps), SUM(active_kcal), COUNT(active_kcal), " +
            "SUM(CASE WHEN active_kcal > 1 THEN active_kcal - 1 ELSE 0 END), " +
            "SUM(distance), COUNT(distance), AVG(hr), AVG(stress), AVG(spo2) " +
            "FROM minutes WHERE ts >= ? AND ts < ?",
        arrayOf(from.toString(), to.toString()),
    ).use { c ->
        c.moveToFirst()
        fun sum(i: Int) = if (c.getInt(i + 1) > 0) c.getInt(i) else null
        fun avg(i: Int) = if (c.isNull(i)) null else Math.round(c.getDouble(i)).toInt()
        val kcalFloor = if (c.getInt(3) > 0) c.getInt(4) else null
        Aggregate(sum(0), sum(2), kcalFloor, sum(5), avg(7), avg(8), avg(9))
    }

    /** Daily step totals for the last days, from per-minute data (falls back to summaries). */
    fun dailySteps(dayWindows: List<Pair<Long, Long>>): List<Int?> = dayWindows.map { (start, end) ->
        val fromMinutes = readableDatabase.rawQuery(
            "SELECT SUM(steps), COUNT(steps) FROM minutes WHERE ts >= ? AND ts < ?",
            arrayOf(start.toString(), end.toString()),
        ).use { c -> c.moveToFirst(); if (c.getInt(1) > 0) c.getInt(0) else null }
        val fromSummary = summary(start - 3 * 3600, start + 3 * 3600)?.steps
        listOfNotNull(fromMinutes, fromSummary).maxOrNull()
    }

    // --- sleep ---

    data class Sleep(
        val start: Long,
        val end: Long,
        val tz: Int,
        val deepMin: Int?,
        val lightMin: Int?,
        val remMin: Int?,
        val awakeMin: Int?,
        val score: Int?,
        val avgHr: Int?,
        val avgSpo2: Int?,
        val nap: Boolean,
        /** File subtype it came from: 3 night beats 2 nap beats 8 all-day. */
        val source: Int = 3,
        val imported: Boolean = false,
        /** What the user said this session is, when they corrected it. */
        val mark: SleepMarks.Kind? = null,
    )

    data class Stage(val start: Long, val end: Long, val stage: SleepStage)

    /**
     * Stores a sleep unless a better source already covers that time; replaces weaker overlapping ones.
     * One the user deleted stays deleted when the band's file is read again; only an import brings it back.
     */
    fun putSleep(s: Sleep, stages: List<Stage>, file: String) = tx { db ->
        if (file != IMPORT_FILE && deletedSleeps(db).any { it.overlaps(s.start, s.end) }) return@tx
        val overlapping = db.rawQuery(
            "SELECT start, source FROM sleep WHERE start < ? AND end_ts > ?",
            arrayOf(s.end.toString(), s.start.toString()),
        ).use { c -> c.map { it.getLong(0) to it.getInt(1) } }
        if (overlapping.any { rank(it.second) > rank(s.source) }) return@tx
        overlapping.forEach { (old, _) ->
            db.delete("sleep", "start = ?", arrayOf(old.toString()))
            db.delete("sleep_stages", "session = ?", arrayOf(old.toString()))
        }
        db.insert(
            "sleep",
            null,
            ContentValues().apply {
                put("start", s.start)
                put("end_ts", s.end)
                put("tz", s.tz)
                putOrNull("deep_min", s.deepMin)
                putOrNull("light_min", s.lightMin)
                putOrNull("rem_min", s.remMin)
                putOrNull("awake_min", s.awakeMin)
                putOrNull("score", s.score)
                putOrNull("avg_hr", s.avgHr)
                putOrNull("avg_spo2", s.avgSpo2)
                put("is_nap", if (s.nap) 1 else 0)
                put("file", file)
                put("source", s.source)
            },
        )
        stages.forEach { st ->
            db.insertWithOnConflict(
                "sleep_stages",
                null,
                ContentValues().apply {
                    put("session", s.start)
                    put("start", st.start)
                    put("end_ts", st.end)
                    put("stage", st.stage.ordinal)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    /** Sleep sessions touching [from]–[to], newest first, with the user's corrections ([SleepMarksStore]) applied. */
    fun sleeps(from: Long, to: Long): List<Sleep> {
        val marks = SleepMarksStore.all(context)
        val rows = recordedSleeps(from, to)
        if (marks.isEmpty()) return rows
        return rows.mapNotNull { s ->
            when (val kind = SleepMarks.find(marks, s.start, s.end)?.kind) {
                null -> s
                SleepMarks.Kind.HIDDEN -> null
                else -> s.copy(nap = kind == SleepMarks.Kind.NAP, mark = kind)
            }
        }
    }

    /** The sessions the user hid, as recorded, newest first. */
    fun hiddenSleeps(from: Long = 0L, to: Long = Long.MAX_VALUE): List<Sleep> {
        val marks = SleepMarksStore.all(context)
        if (marks.none { it.kind == SleepMarks.Kind.HIDDEN }) return emptyList()
        return recordedSleeps(from, to)
            .filter { SleepMarks.find(marks, it.start, it.end)?.kind == SleepMarks.Kind.HIDDEN }
            .map { it.copy(mark = SleepMarks.Kind.HIDDEN) }
    }

    /** The sessions exactly as the band or an import recorded them. */
    private fun recordedSleeps(from: Long, to: Long): List<Sleep> = readableDatabase.rawQuery(
        "SELECT start, end_ts, tz, deep_min, light_min, rem_min, awake_min, score, avg_hr, avg_spo2, is_nap, source, file FROM sleep " +
            "WHERE end_ts > ? AND start < ? ORDER BY start DESC",
        arrayOf(from.toString(), to.toString()),
    ).use { c ->
        c.map {
            Sleep(it.getLong(0), it.getLong(1), it.getInt(2), it.int(3), it.int(4), it.int(5), it.int(6), it.int(7),
                it.int(8), it.int(9), it.getInt(10) == 1, it.getInt(11), imported = it.getString(12) == IMPORT_FILE)
        }
    }

    fun stages(session: Long): List<Stage> = readableDatabase.rawQuery(
        "SELECT start, end_ts, stage FROM sleep_stages WHERE session = ? ORDER BY start",
        arrayOf(session.toString()),
    ).use { c -> c.map { Stage(it.getLong(0), it.getLong(1), SleepStage.entries[it.getInt(2)]) } }

    // --- nightly HRV ---

    /**
     * One night's RMSSD (ms) over the sleep [start]–[end] it was computed for. Kept apart from the
     * sleep row: a night file can replace the all-day file's session the RR intervals came from.
     */
    data class Hrv(val start: Long, val end: Long, val tz: Int, val rmssd: Double, val windows: Int, val used: Int)

    /** Stores a night's HRV, replacing any computed for an overlapping sleep (a re-synced, longer file). */
    fun putHrv(h: Hrv, file: String) = tx { db ->
        if (deletedSleeps(db).any { it.overlaps(h.start, h.end) }) return@tx
        val overlap = arrayOf(h.end.toString(), h.start.toString())
        // A broken-up night can come as several overlapping sessions: keep the one with the most
        // usable windows, whichever order they come in.
        val best = db.rawQuery("SELECT MAX(used) FROM hrv WHERE start < ? AND end_ts > ?", overlap).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else null
        }
        if (best != null && best > h.used) return@tx
        db.delete("hrv", "start < ? AND end_ts > ?", overlap)
        db.insert(
            "hrv",
            null,
            ContentValues().apply {
                put("start", h.start)
                put("end_ts", h.end)
                put("tz", h.tz)
                put("rmssd", h.rmssd)
                put("windows", h.windows)
                put("used", h.used)
                put("file", file)
            },
        )
    }

    /** Nights whose sleep ended in [from, to), oldest first. */
    fun hrv(from: Long, to: Long): List<Hrv> {
        val rows = recordedHrv(from, to)
        val hidden = if (rows.isEmpty()) emptyList() else hiddenSleeps(rows.minOf { it.start }, rows.maxOf { it.end })
        if (hidden.isEmpty()) return rows
        // A value belongs to the hidden sleep unless one that still counts covers it too.
        return rows.filter { h -> hidden.none { it.start < h.end && it.end > h.start } || sleeps(h.start, h.end).isNotEmpty() }
    }

    /** The HRV rows left out of [hrv] because the sleep they belong to is hidden. */
    fun hiddenHrv(from: Long, to: Long): List<Hrv> = recordedHrv(from, to) - hrv(from, to).toSet()

    private fun recordedHrv(from: Long, to: Long): List<Hrv> = readableDatabase.rawQuery(
        "SELECT start, end_ts, tz, rmssd, windows, used FROM hrv WHERE end_ts >= ? AND end_ts < ? ORDER BY end_ts",
        arrayOf(from.toString(), to.toString()),
    ).use { c -> c.map { Hrv(it.getLong(0), it.getLong(1), it.getInt(2), it.getDouble(3), it.getInt(4), it.getInt(5)) } }

    /** The HRV of the night overlapping [start, end) the most, if any. */
    fun hrvFor(start: Long, end: Long): Double? = readableDatabase.rawQuery(
        "SELECT start, end_ts, rmssd FROM hrv WHERE start < ? AND end_ts > ?",
        arrayOf(end.toString(), start.toString()),
    ).use { c -> c.map { Triple(it.getLong(0), it.getLong(1), it.getDouble(2)) } }
        .maxByOrNull { (s, e, _) -> minOf(e, end) - maxOf(s, start) }?.third

    /** The source of the same overlapping HRV record selected by [hrvFor]. */
    fun hrvRawFile(start: Long, end: Long): ActivityFile? = readableDatabase.rawQuery(
        "SELECT h.start, h.end_ts, r.bytes FROM hrv h JOIN raw_files r ON r.key = h.file WHERE h.start < ? AND h.end_ts > ?",
        arrayOf(end.toString(), start.toString()),
    ).use { c -> c.map { Triple(it.getLong(0), it.getLong(1), it.getBlob(2)) } }
        .maxByOrNull { (s, e, _) -> minOf(e, end) - maxOf(s, start) }
        ?.third?.let { ActivityFile.parse(it) }

    // --- workouts ---

    data class Workout(
        val start: Long,
        val end: Long,
        val tz: Int,
        val sport: Int,
        val fileSubtype: Int,
        val durationS: Int?,
        val distanceM: Int?,
        val kcal: Int?,
        val avgHr: Int?,
        val maxHr: Int?,
        val minHr: Int?,
        val steps: Int?,
        val avgPaceS: Int?,
        val avgCadence: Int?,
        val ascentM: Int?,
        val descentM: Int?,
        val load: Int?,
        val effect: Double?,
        val phoneGps: Boolean = false,
        val vo2max: Int? = null,
        val vo2maxLevel: Int? = null,
        val recoveryHours: Int? = null,
        val anaerobicEffect: Double? = null,
        val aerobicLevel: Int? = null,
        val anaerobicLevel: Int? = null,
        val loadLevel: Int? = null,
        val vitalityGain: Int? = null,
        /** The user confirmed it from the all-day readings; the band never recorded it as a workout. */
        val confirmed: Boolean = false,
        /** Read from another app's GPX, TCX or FIT file. */
        val fromFile: Boolean = false,
        /** Came with a Mi Fitness export. */
        val imported: Boolean = false,
    )

    /**
     * Adds a workout the user confirmed from a suggestion, unless something already covers that time.
     * Returns whether it was added. No raw file holds it, so [rebuild] leaves it alone.
     */
    fun addConfirmedWorkout(w: Workout): Boolean {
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
    fun addFileWorkout(w: Workout, samples: List<Sample>, route: List<Point>): Boolean {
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
    fun removeConfirmedWorkout(start: Long): Boolean {
        val removed = writableDatabase.delete("workouts", "start = ? AND file = ?", arrayOf(start.toString(), CONFIRMED_FILE)) > 0
        if (removed) notifyChanged()
        return removed
    }

    /**
     * Stores a workout the band recorded. It can arrive after the user confirmed the same stretch from a
     * suggestion; the band's own record then takes its place, so the workout isn't counted twice.
     */
    fun putBandWorkout(w: Workout, file: String) = tx { db ->
        val band = RecordedSpan(w.start, w.end)
        workoutsIn(w.start, w.end)
            .filter { it.confirmed && SessionOverlap.same(band, RecordedSpan(it.start, it.end)) }
            .forEach { db.delete("workouts", "start = ? AND file = ?", arrayOf(it.start.toString(), CONFIRMED_FILE)) }
        putWorkout(w, file)
    }

    /** The workouts here that share time with [from]..[to]. */
    fun workoutSpans(from: Long, to: Long): List<LongRange> = readableDatabase.rawQuery(
        "SELECT start, end_ts FROM workouts WHERE start < ? AND end_ts > ?",
        arrayOf(to.toString(), from.toString()),
    ).use { c -> c.map { it.getLong(0)..it.getLong(1) } }

    /** Times that hold a workout, a sleep or a workout the user deleted, overlapping [from, to). */
    fun recordedSpans(from: Long, to: Long): List<LongRange> = spans(
        readableDatabase,
        "SELECT start, end_ts FROM workouts WHERE start < ?1 AND end_ts > ?2 UNION SELECT start, end_ts FROM sleep WHERE start < ?1 AND end_ts > ?2 " +
            "UNION SELECT start, end_ts FROM deleted_records WHERE kind = $DELETED_WORKOUT AND start < ?1 AND end_ts > ?2",
        to.toString(),
        from.toString(),
    ).map { it.start..it.end }

    fun putWorkout(w: Workout, file: String?) {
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
    fun backfillWorkout(w: Workout) {
        writableDatabase.update("workouts", trainingValues(w), "start = ?", arrayOf(w.start.toString()))
    }

    /** Newest first; all of them unless a [limit] is given. */
    fun workouts(limit: Int = Int.MAX_VALUE): List<Workout> = readableDatabase.rawQuery(
        "SELECT $WORKOUT_COLUMNS FROM workouts ORDER BY start DESC LIMIT $limit",
        null,
    ).use { c -> c.map(::readWorkout) }

    /** The workouts that share time with [from, to), newest first, however far back that is. */
    fun workoutsIn(from: Long, to: Long): List<Workout> = readableDatabase.rawQuery(
        "SELECT $WORKOUT_COLUMNS FROM workouts WHERE start < ? AND end_ts > ? ORDER BY start DESC",
        arrayOf(to.toString(), from.toString()),
    ).use { c -> c.map(::readWorkout) }

    fun workout(start: Long): Workout? = readableDatabase.rawQuery(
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

    data class Sample(val time: Long, val hr: Int?, val speed: Double?, val cadence: Int?)

    fun putSamples(workout: Long, samples: List<Sample>) = tx { db ->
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

    fun samples(workout: Long): List<Sample> = readableDatabase.rawQuery(
        "SELECT ts, hr, speed, cadence FROM workout_samples WHERE workout = ? ORDER BY ts",
        arrayOf(workout.toString()),
    ).use { c -> c.map { Sample(it.getLong(0), it.int(1), if (it.isNull(2)) null else it.getDouble(2), it.int(3)) } }

    data class Point(val time: Long, val lat: Double, val lon: Double, val alt: Double?, val accuracy: Double?)

    /** [source] 0 = from the band's GPS file, 1 = recorded by this phone during the workout. */
    fun putRoute(workout: Long, points: List<Point>, source: Int) = tx { db ->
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
    fun route(workout: Long): List<Point> {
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
    fun attachPhoneRoute(workout: Long, end: Long) {
        writableDatabase.execSQL(
            "UPDATE OR REPLACE route SET workout = ? WHERE workout = 0 AND source = 1 AND ts >= ? AND ts <= ?",
            arrayOf(workout, workout - 60, end + 60),
        )
        if (route(workout).isNotEmpty()) markPhoneGps(workout)
    }

    fun markPhoneGps(start: Long) {
        writableDatabase.execSQL("UPDATE workouts SET phone_gps = 1 WHERE start = ?", arrayOf(start))
    }

    fun pendingHealthExportCount(): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM health_export_pending",
        null,
    ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun unparsedRawCount(): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM raw_files WHERE parsed != 1",
        null,
    ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    // --- deleting ---

    private data class Span(val start: Long, val end: Long) {
        fun overlaps(from: Long, to: Long) = start < to && end > from
    }

    private fun spans(db: SQLiteDatabase, sql: String, vararg args: String): List<Span> =
        db.rawQuery(sql, args).use { c -> c.map { Span(it.getLong(0), it.getLong(1)) } }

    private fun deletedSleeps(db: SQLiteDatabase): List<Span> =
        spans(db, "SELECT start, end_ts FROM deleted_records WHERE kind = $DELETED_SLEEP")

    private fun markDeleted(db: SQLiteDatabase, kind: Int, span: Span) = db.execSQL(
        "INSERT OR REPLACE INTO deleted_records (kind, start, end_ts) VALUES (?, ?, ?)",
        arrayOf<Any>(kind, span.start, span.end),
    )

    /** Whether the user deleted the workout whose files carry timestamp [start]. */
    fun isWorkoutDeleted(start: Long): Boolean = readableDatabase.rawQuery(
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
    fun discardIfDeleted(file: ActivityFile, sleeps: List<SleepSession>): Boolean {
        var discarded = false
        tx { db ->
            val key = file.id.key()
            discarded = if (file.id.type == TYPE_WORKOUT) isWorkoutDeleted(file.id.timestamp) else onlyDeleted(db, key, sleeps, deletedSleeps(db))
            if (discarded) deleteRaw(db, key)
        }
        return discarded
    }

    /**
     * Deletes sleep sessions (and their stages and HRV) starting within [fromSeconds, toSeconds], and the
     * raw files that hold nothing else. A file with nights outside the range is kept for those; the
     * deletion is remembered so reading it again doesn't bring the deleted ones back.
     */
    fun deleteSleepRange(fromSeconds: Long, toSeconds: Long): Int {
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
            // HRV is keyed by the session it was computed for, which can start a little off the one shown.
            db.execSQL(
                "DELETE FROM hrv WHERE EXISTS (SELECT 1 FROM deleted_records d WHERE d.kind = $DELETED_SLEEP " +
                    "AND d.start < hrv.end_ts AND d.end_ts > hrv.start) " +
                    "OR (start >= ? AND start <= ? AND NOT EXISTS (SELECT 1 FROM sleep s WHERE s.start < hrv.end_ts AND s.end_ts > hrv.start))",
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
     * Deletes workouts (and their samples, routes and raw files) starting within [fromSeconds, toSeconds],
     * and remembers them so the band sending one again doesn't bring it back.
     */
    fun deleteWorkoutsRange(fromSeconds: Long, toSeconds: Long): Int {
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

    /**
     * The band's minute files from before [beforeSeconds] whose readings are all in the tables and already
     * exported. Sleep, workout, spot-reading and summary files are never among them: heart-rate variability, zones and
     * training figures are still worked out from those.
     */
    private fun spentRawFiles(beforeSeconds: Long) =
        "type = 0 AND subtype = 0 AND detail = 0 AND parsed = 1 AND ts < $beforeSeconds " +
            "AND key NOT IN (SELECT file_key FROM health_export_pending)"

    fun countSpentRawFiles(beforeSeconds: Long): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM raw_files WHERE ${spentRawFiles(beforeSeconds)}", null)
            .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** Drops those files (083); the minutes read from them stay, also when the rest is read again. */
    fun deleteSpentRawFiles(beforeSeconds: Long): Int =
        writableDatabase.delete("raw_files", spentRawFiles(beforeSeconds), null)

    // --- rebuilding ---

    /**
     * Rebuilds the derived tables by passing every raw file to [ingest], keeping what no raw file can
     * bring back (see [HealthRebuild]). It is one transaction: if anything fails the tables stay as they
     * were and this throws. Returns how many files were read.
     */
    fun rebuild(ingest: (ActivityFile) -> Unit): Int {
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
            val keys = db.rawQuery("SELECT key FROM raw_files ORDER BY ts, detail DESC", null).use { c -> c.map { it.getString(0) } }
            for (key in keys) {
                val bytes = db.rawQuery("SELECT bytes FROM raw_files WHERE key = ?", arrayOf(key)).use { if (it.moveToFirst()) it.getBlob(0) else null }
                ingest(runCatching { ActivityFile.parse(bytes!!) }.getOrNull() ?: continue)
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

    private fun rank(source: Int) = when (source) {
        3 -> 3
        2 -> 2
        MiFitnessExport.SLEEP_SOURCE -> 0
        else -> 1
    }

    private inline fun tx(block: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            block(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        private const val VERSION = 7
        internal const val ORIGIN_BAND = 1
        private const val ORIGIN_IMPORT = 2

        /** [ActivityFileId.type] of workout files. */
        private const val TYPE_WORKOUT = 1
        private const val DELETED_SLEEP = 1
        private const val DELETED_WORKOUT = 2

        /**
         * Schema 7: what the user deleted, as times only. Needed because the band can list a file again, and
         * one sleep file can hold both a deleted night and a kept one.
         */
        private const val DELETED_TABLE = "CREATE TABLE IF NOT EXISTS deleted_records " +
            "(kind INTEGER NOT NULL, start INTEGER NOT NULL, end_ts INTEGER NOT NULL, PRIMARY KEY (kind, start))"

        /** ?1 time, ?2 zone, ?3.. the band's values. In an UPDATE the right-hand sides see the row as it was. */
        private const val MINUTE_UPDATE = "UPDATE minutes SET tz = ?2, steps = COALESCE(?3, steps), distance = COALESCE(?4, distance), " +
            "active_kcal = COALESCE(?5, active_kcal), total_kcal = COALESCE(?6, total_kcal), " +
            "hr = COALESCE(?7, hr), spo2 = COALESCE(?8, spo2), stress = COALESCE(?9, stress), " +
            "energy = COALESCE(?10, energy), intensity = COALESCE(?11, intensity), abnormal = COALESCE(?12, abnormal), " +
            "hr_origin = CASE WHEN ?7 IS NULL AND hr IS NOT NULL THEN hr_origin ELSE $ORIGIN_BAND END, " +
            "spo2_origin = CASE WHEN ?8 IS NULL AND spo2 IS NOT NULL THEN spo2_origin ELSE $ORIGIN_BAND END, " +
            "stress_origin = CASE WHEN ?9 IS NULL AND stress IS NOT NULL THEN stress_origin ELSE $ORIGIN_BAND END WHERE ts = ?1"

        private fun readingOrigin(value: Int): ReadingOrigin = when (value) {
            ORIGIN_BAND -> ReadingOrigin.BAND
            ORIGIN_IMPORT -> ReadingOrigin.MI_FITNESS
            else -> ReadingOrigin.UNKNOWN
        }
        private const val HEALTH_EXPORT_TABLE = "CREATE TABLE health_export_pending " +
            "(seq INTEGER PRIMARY KEY AUTOINCREMENT, file_key TEXT NOT NULL UNIQUE, file_time INTEGER NOT NULL)"

        /** The database schema this build reads; a backup from a newer one can't be restored. */
        const val SCHEMA_VERSION = VERSION
        private const val WORKOUT_COLUMNS = "start, end_ts, tz, sport, file_subtype, duration_s, distance_m, kcal, avg_hr, max_hr, " +
            "min_hr, steps, avg_pace_s, avg_cadence, ascent_m, descent_m, load, effect, phone_gps, vo2_max, vo2_max_level, " +
            "recovery_hours, anaerobic_effect, aerobic_level, anaerobic_level, load_level, vitality_gain, file"

        /** Columns added in schema 2 (spec-hrv-vo2-load.md §8.1). */
        private const val SUMMARY_V2 = "recovery_hours INTEGER, updated_at INTEGER, load_level INTEGER, vitality_low INTEGER, " +
            "vitality_medium INTEGER, vitality_high INTEGER, vitality_suggest_type INTEGER, vitality_suggest_min INTEGER, " +
            "fitness_status INTEGER, fitness_level INTEGER, fatigue_level INTEGER, training_stress INTEGER"
        private const val WORKOUT_V2 = "vo2_max INTEGER, vo2_max_level INTEGER, recovery_hours INTEGER, anaerobic_effect REAL, " +
            "aerobic_level INTEGER, anaerobic_level INTEGER, load_level INTEGER, vitality_gain INTEGER"

        /** VO₂ max estimates imported from Mi Fitness (band values live on their workouts). */
        private const val VO2_TABLE = "CREATE TABLE IF NOT EXISTS vo2max (ts INTEGER PRIMARY KEY, value INTEGER, level INTEGER)"

        /** Schema 3: nightly HRV, one row per sleep it was computed for (keyed by that sleep's start). */
        private const val HRV_TABLE = "CREATE TABLE IF NOT EXISTS hrv (start INTEGER PRIMARY KEY, end_ts INTEGER, tz INTEGER, " +
            "rmssd REAL, windows INTEGER, used INTEGER, file TEXT)"

        /** Columns added in schema 4: pre-reset offsets and last raw band counters on daily summaries. */
        private const val SUMMARY_V4 = "steps_offset INTEGER, steps_band INTEGER, kcal_offset INTEGER, kcal_band INTEGER"

        @Volatile private var instance: HealthStore? = null

        /** The `file` value on sleeps and workouts that came from a Mi Fitness export. */
        const val IMPORT_FILE = "mifitness-export"

        /** The `file` value on workouts the user confirmed from a suggestion. */
        const val CONFIRMED_FILE = "confirmed-suggestion"

        /** The `file` value on workouts read from another app's GPX, TCX or FIT file. */
        const val TRACK_FILE = "track-file"

        val EXPORT_TABLES = setOf("summaries", "minutes", "manual", "sleep", "sleep_stages", "workouts", "workout_samples", "route", "vo2max", "hrv")

        fun get(context: Context): HealthStore = instance ?: synchronized(this) {
            instance ?: HealthStore(context.applicationContext).also { instance = it }
        }
    }
}

private fun ContentValues.putOrNull(key: String, value: Int?) = if (value == null) putNull(key) else put(key, value)

private fun Cursor.int(i: Int): Int? = if (isNull(i)) null else getInt(i)

private fun Cursor.dbl(i: Int): Double? = if (isNull(i)) null else getDouble(i)

private inline fun <T> Cursor.map(read: (Cursor) -> T): List<T> {
    val out = ArrayList<T>(count.coerceAtLeast(0))
    while (moveToNext()) out += read(this)
    return out
}
