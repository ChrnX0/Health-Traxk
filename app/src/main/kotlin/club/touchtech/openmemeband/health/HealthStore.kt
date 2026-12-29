package club.touchtech.openmemeband.health

import android.content.Context
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteCantOpenDatabaseException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteReadOnlyDatabaseException
import android.database.sqlite.SQLiteTransactionListener
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.NightMotion
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.WorkoutField
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Everything synced off the band, kept only on this phone. Raw files are kept so a better parser
 * can redo the tables later. Most of the tables are derived from them; imported history is not, see [rebuild].
 *
 * This class holds the database, its schema and the record types. Reading and writing each subject are extension
 * functions in the HealthStore*.kt files next to it.
 *
 * The app shares one instance, from [get]; the constructor is open to the tests only.
 */
class HealthStore internal constructor(internal val context: Context, internal val damaged: DamagedHistory = DamagedHistory(context)) :
    SQLiteOpenHelper(context, "health.db", null, VERSION, damaged) {

    override fun getWritableDatabase(): SQLiteDatabase = mended { super.getWritableDatabase() }
    override fun getReadableDatabase(): SQLiteDatabase = mended { super.getReadableDatabase() }

    /** A damaged file may be found by whoever reads, or right here as it is opened. What can be read of it is brought over before anyone gets the new one. */
    private fun mended(open: () -> SQLiteDatabase): SQLiteDatabase = synchronized(this) {
        repeat(2) {
            if (damaged.waits) {
                close()
                damaged.mend { fresh ->
                    onCreate(fresh)
                    fresh.version = VERSION
                }
                notifyChanged()
            }
            try {
                val db = damaged.opened(open)
                if (!damaged.waits) return db
            } catch (e: RuntimeException) {
                if (!damaged.waits) throw e
            }
        }
        damaged.opened(open)
    }

    internal val owed = OwedToHistory(this)

    private val _changes = MutableStateFlow(0L)

    /** Bumps whenever data changes, so screens can reload. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    fun notifyChanged() {
        // Counted, not timed: two changes in the same millisecond would look like one, and a screen would miss the second.
        _changes.update { it + 1 }
    }

    private val _copied = MutableStateFlow(0L)

    /** Bumps when a copy of what other apps measured is done and brought something, or took it away. Not among the [changes]: it comes every few minutes, and most screens show none of it. */
    val copied: StateFlow<Long> = _copied.asStateFlow()

    fun notifyCopied() {
        _copied.update { it + 1 }
    }

    private val worked = object : LinkedHashMap<Any, Lazy<Any>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Any, Lazy<Any>>?) = size > 12
    }
    private var workedAt = 0L

    /**
     * What [work] makes of the data, kept under [key] until something new is stored, by the band or from another app. For the weeks that say what is
     * usual: more than one screen goes by them, and two that ask at the same time have them read once.
     */
    internal fun <T : Any> kept(key: Any, work: () -> T): T {
        val now = changes.value + copied.value
        val found = synchronized(worked) {
            if (now > workedAt) {
                worked.clear()
                workedAt = now
            }
            worked.getOrPut(key) { lazy(work) }
        }
        @Suppress("UNCHECKED_CAST")
        return found.value as T
    }

    /** Tests empty the database between runs, and tell nobody. */
    internal fun forgetCache() = synchronized(worked) { worked.clear() }

    /**
     * Copies the database file (and its write-ahead log, if any) into [dir] as a consistent
     * snapshot for a backup: the log is folded in first, then the copy is made inside an exclusive
     * transaction, so no other write can land halfway through.
     */
    fun snapshotTo(dir: File) {
        val db = writableDatabase
        runCatching { db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() } }
        Files.createDirectories(dir.toPath())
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

    /** The indexes are apart from the schema and its version: they hold no data of their own, and an earlier version of the app opens the file as well. */
    override fun onOpen(db: SQLiteDatabase) {
        if (db.isReadOnly) return
        // Without them everything still works, only slower: a phone with no room left opens the app all the same.
        runCatching { INDEXES.forEach(db::execSQL) }.onFailure { LogBook.w("Health store: no index", it) }
        damaged.note(db)
    }

    /**
     * Reads the whole file, for the damage that no reader has met yet or that SQLite takes for something else. All that can be read is saved
     * before the next one reads. It takes seconds, and everyone else waits: for when nobody is looking.
     */
    internal fun check(): Boolean {
        val db = writableDatabase
        // The pages that this connection has in memory may be better than the file. Nobody writes to that while another one looks at it.
        db.beginTransactionNonExclusive()
        val sound = try {
            DamagedHistory.sound(File(db.path))
        } finally {
            db.endTransaction()
        }
        if (!sound) if (damaged.fits()) damaged.onCorruption(db) else damaged.lacking = true
        return sound
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE raw_files (key TEXT PRIMARY KEY, ts INTEGER, tz INTEGER, version INTEGER, type INTEGER, " +
                "subtype INTEGER, detail INTEGER, bytes BLOB, received_at INTEGER, parsed INTEGER, note TEXT, $BAND)",
        )
        db.execSQL(
            "CREATE TABLE minutes (ts INTEGER PRIMARY KEY, tz INTEGER, steps INTEGER, distance INTEGER, active_kcal INTEGER, " +
                "total_kcal INTEGER, hr INTEGER, spo2 INTEGER, stress INTEGER, energy INTEGER, intensity INTEGER, abnormal INTEGER, " +
                "hr_origin INTEGER NOT NULL DEFAULT 0, spo2_origin INTEGER NOT NULL DEFAULT 0, stress_origin INTEGER NOT NULL DEFAULT 0, $MINUTE_V9)",
        )
        db.execSQL("CREATE TABLE summaries (ts INTEGER PRIMARY KEY, $SUMMARY_COLUMNS)")
        db.execSQL("CREATE TABLE manual (ts INTEGER, kind INTEGER, value INTEGER, value2 INTEGER, " +
            "origin INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (ts, kind))")
        db.execSQL(
            "CREATE TABLE sleep (start INTEGER PRIMARY KEY, end_ts INTEGER, tz INTEGER, deep_min INTEGER, light_min INTEGER, " +
                "rem_min INTEGER, awake_min INTEGER, score INTEGER, avg_hr INTEGER, avg_spo2 INTEGER, is_nap INTEGER, file TEXT, source INTEGER, $SLEEP_V11)",
        )
        db.execSQL("CREATE TABLE sleep_stages (session INTEGER, start INTEGER, end_ts INTEGER, stage INTEGER, PRIMARY KEY (session, start))")
        db.execSQL(
            "CREATE TABLE workouts (start INTEGER PRIMARY KEY, end_ts INTEGER, tz INTEGER, sport INTEGER, file_subtype INTEGER, " +
                "duration_s INTEGER, distance_m INTEGER, kcal INTEGER, avg_hr INTEGER, max_hr INTEGER, min_hr INTEGER, " +
                "steps INTEGER, avg_pace_s INTEGER, avg_cadence INTEGER, ascent_m INTEGER, descent_m INTEGER, " +
                "load INTEGER, effect REAL, file TEXT, phone_gps INTEGER DEFAULT 0, $WORKOUT_V2)",
        )
        db.execSQL(WORKOUT_FIELDS_TABLE)
        db.execSQL("CREATE TABLE workout_samples (workout INTEGER, ts INTEGER, hr INTEGER, speed REAL, cadence INTEGER, PRIMARY KEY (workout, ts))")
        db.execSQL(
            "CREATE TABLE route (workout INTEGER, ts INTEGER, lat REAL, lon REAL, alt REAL, accuracy REAL, source INTEGER, " +
                "PRIMARY KEY (workout, ts, source))",
        )
        db.execSQL(VO2_TABLE)
        db.execSQL(HRV_TABLE)
        db.execSQL(BREATHING_TABLE)
        db.execSQL(MOTION_TABLE)
        db.execSQL(HEALTH_EXPORT_TABLE)
        db.execSQL(DELETED_TABLE)
        EXTERNAL_TABLES.forEach(db::execSQL)
        BAND_TABLES.forEach(db::execSQL)
        db.execSQL(ALERTS_TABLE)
        USAGE_TABLES.forEach(db::execSQL)
        CPAP_TABLES.forEach(db::execSQL)
        OMRON_TABLES.forEach(db::execSQL)
        CPAP_OWN_TABLES.forEach(db::execSQL)
        SOUND_TABLES.forEach(db::execSQL)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // Training metrics the parsers read but the tables dropped; ActivitySyncer backfills them from raw files.
            SUMMARY_V2.split(", ").forEach { db.execSQL("ALTER TABLE summaries ADD COLUMN $it") }
            WORKOUT_V2.split(", ").forEach { db.execSQL("ALTER TABLE workouts ADD COLUMN $it") }
            db.execSQL(VO2_TABLE)
        }
        if (oldVersion < 3) {
            // Nightly HRV, from the beats in the sleep files. Each of those waits for [fillHrv], under a time that no night has.
            db.execSQL(HRV_TABLE)
            db.execSQL("INSERT INTO hrv (start, end_ts, file) SELECT -rowid, -rowid, key FROM raw_files WHERE type = 0 AND subtype = 8")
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
        if (oldVersion < 8) {
            // Breathing per night from the sleep files; ActivitySyncer backfills it from raw files.
            db.execSQL(BREATHING_TABLE)
        }
        if (oldVersion < 9) {
            // Minute fields the parser read but the table dropped; ActivitySyncer backfills them from raw files.
            MINUTE_V9.split(", ").forEach { db.execSQL("ALTER TABLE minutes ADD COLUMN $it") }
        }
        if (oldVersion < 10) {
            // Only adds tables; no stored data is touched.
            EXTERNAL_TABLES.forEach(db::execSQL)
        }
        if (oldVersion < 11) {
            // Only adds; ActivitySyncer fills it all in from raw files.
            SUMMARY_V11.split(", ").forEach { db.execSQL("ALTER TABLE summaries ADD COLUMN $it") }
            db.execSQL("ALTER TABLE sleep ADD COLUMN $SLEEP_V11")
            db.execSQL(WORKOUT_FIELDS_TABLE)
        }
        if (oldVersion < 12) {
            // Only adds a table; ActivitySyncer fills it in from raw files.
            db.execSQL(MOTION_TABLE)
        }
        if (oldVersion < 13) {
            // Only adds: what is stored already counts as the first band's.
            listOf("raw_files", "summaries").forEach { db.execSQL("ALTER TABLE $it ADD COLUMN $BAND") }
            BAND_TABLES.forEach(db::execSQL)
        }
        if (oldVersion < 14) {
            // Only adds a table; ActivitySyncer fills it in from raw files.
            db.execSQL(ALERTS_TABLE)
        }
        if (oldVersion < 15) {
            // Only adds a table, for what the band hasn't been asked for before.
            USAGE_TABLES.forEach(db::execSQL)
        }
        if (oldVersion < 16) {
            // Only adds tables, empty until somebody signs in to myAir.
            CPAP_TABLES.forEach(db::execSQL)
        }
        if (oldVersion < 17) {
            // Only adds tables, empty until a scale or a monitor is paired.
            OMRON_TABLES.forEach(db::execSQL)
        }
        if (oldVersion < 18) {
            // What was kept as breathing wasn't that: it goes, and ActivitySyncer works the breathing out of the raw files.
            db.execSQL("DROP TABLE breathing")
            db.execSQL(BREATHING_TABLE)
            // Android 10 to 13 can't take a column out of a table.
            db.execSQL("ALTER TABLE sleep_motion RENAME TO sleep_motion_17")
            db.execSQL(MOTION_TABLE)
            db.execSQL("INSERT INTO sleep_motion SELECT start, end_ts, tz, seconds, moving, moves, longest_still, file FROM sleep_motion_17")
            db.execSQL("DROP TABLE sleep_motion_17")
        }
        if (oldVersion in 3..18) {
            // Which account told each night. What is stored had the band's own error in it, so no row gets the number of today's: all wait for [fillHrv].
            db.execSQL("ALTER TABLE hrv ADD COLUMN account INTEGER")
        }
        if (oldVersion < 20) {
            // Only adds tables, empty until a CPAP is paired.
            CPAP_OWN_TABLES.forEach(db::execSQL)
        }
        if (oldVersion < 21) {
            // Only adds tables, empty until somebody asks the app to listen to a night.
            SOUND_TABLES.forEach(db::execSQL)
        }
    }

    // --- raw files ---

    internal data class PendingHealthExport(val sequence: Long, val fileTimes: List<Long>)

    /**
     * Every row of a derived table, one by one, for the exports. They come in the order of its key, or in [order], which names every column
     * of that key. [header] runs even when the table is empty.
     *
     * Android hands an answer over 2 MB at a time, and for each part it reads the table again from the first row. So that years of minutes
     * don't take minutes, the table is asked for in pieces that fit in one part, each from where the last one ended.
     */
    fun dump(table: String, order: List<String>? = null, header: (columns: Array<String>) -> Unit, row: (Cursor) -> Unit) {
        require(table in EXPORT_TABLES)
        val key = readableDatabase.rawQuery("SELECT name FROM pragma_table_info(?) WHERE pk > 0 ORDER BY pk", arrayOf(table))
            .use { c -> c.map { it.getString(0) } }
        // By fewer columns than the key's, two rows could tie where a piece ends, and one of them would be left out.
        require(order == null || order.toSet() == key.toSet())
        val by = order ?: key
        var after = ""
        do {
            val rows = readableDatabase.rawQuery("SELECT * FROM $table $after ORDER BY ${by.joinToString()} LIMIT $DUMP_ROWS", null).use { c ->
                if (after.isEmpty()) header(c.columnNames)
                while (c.moveToNext()) row(c)
                if (c.moveToLast()) after = "WHERE (${by.joinToString()}) > (${by.joinToString { c.literal(c.getColumnIndexOrThrow(it)) }})"
                c.count
            }
        } while (rows == DUMP_ROWS)
    }

    /** The value in [column], a whole number or a text, as a statement has it. */
    private fun Cursor.literal(column: Int) = getString(column).let { if (getType(column) == Cursor.FIELD_TYPE_STRING) DatabaseUtils.sqlEscapeString(it) else it }

    /** The oldest time anything was recorded, or null when the store is empty. */
    fun earliest(): Long? = readableDatabase.rawQuery(
        "SELECT MIN(t) FROM (SELECT MIN(ts) AS t FROM minutes UNION ALL SELECT MIN(start) FROM sleep UNION ALL SELECT MIN(start) FROM workouts " +
            "UNION ALL SELECT MIN(ts) FROM manual UNION ALL SELECT MIN(ts) FROM summaries)",
        null,
    ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    /** What the band can measure, for the firmware map. */
    enum class Measured { STEPS, HEART_RATE, SPO2, STRESS, SLEEP, HRV, VO2, WORKOUT, VITALITY }

    /** When each thing was last recorded, leaving out what came from an import or another app's file where that is known. */
    fun lastMeasured(): Map<Measured, Long> {
        fun newest(query: String) = readableDatabase.rawQuery(query, null).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
        val fromBand = workouts().filter { it.fromBand }
        return mapOf(
            Measured.STEPS to newest("SELECT MAX(ts) FROM minutes WHERE steps > 0"),
            Measured.HEART_RATE to newest("SELECT MAX(ts) FROM minutes WHERE hr > 0 AND hr_origin != $ORIGIN_IMPORT"),
            Measured.SPO2 to newest("SELECT MAX(ts) FROM minutes WHERE spo2 > 0 AND spo2_origin != $ORIGIN_IMPORT"),
            Measured.STRESS to newest("SELECT MAX(ts) FROM minutes WHERE stress > 0 AND stress_origin != $ORIGIN_IMPORT"),
            Measured.SLEEP to newest("SELECT MAX(end_ts) FROM sleep WHERE file IS NOT '$IMPORT_FILE'"),
            Measured.HRV to newest("SELECT MAX(end_ts) FROM hrv WHERE rmssd IS NOT NULL AND $HRV_TOLD"),
            Measured.VO2 to listOfNotNull(
                newest("SELECT MAX(ts) FROM vo2max WHERE value > 0"),
                fromBand.filter { (it.vo2max ?: 0) > 0 }.maxOfOrNull { it.end },
            ).maxOrNull(),
            Measured.WORKOUT to fromBand.maxOfOrNull { it.end },
            Measured.VITALITY to newest("SELECT MAX(ts) FROM summaries WHERE vitality_total IS NOT NULL"),
        ).mapNotNull { (k, v) -> v?.let { k to it } }.toMap()
    }

    /** How many rows each of [tables] has. The minutes take the longest: with years of them, the database reads them all to count them. */
    fun counts(vararg tables: String = COUNTED): Map<String, Int> = tables.associateWith { t ->
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $t", null).use { it.moveToFirst(); it.getInt(0) }
    }

    /**
     * How often the band filled in what only it sends and no screen explains, for the diagnostics. Counts only: the values
     * are health data. What an import brought is left out, and a workout field nobody has explained goes by its number.
     */
    fun filledIn(): List<String> {
        // A band that doesn't measure the light and the movement says 0 for both.
        fun filled(column: String) = if (column == LIGHT || column == MOVEMENT) "COUNT(NULLIF($column, 0))" else "COUNT($column)"
        fun line(what: String, table: String, fromBand: String, columns: List<String>) =
            readableDatabase.rawQuery("SELECT COUNT(*), ${columns.joinToString(transform = ::filled)} FROM $table WHERE $fromBand", null).use { c ->
                c.moveToFirst()
                "${c.getInt(0)} $what: " + columns.withIndex().joinToString { (i, column) -> "$column ${c.getInt(i + 1)}" }
            }
        val workouts = readableDatabase.rawQuery("SELECT COUNT(DISTINCT workout) FROM workout_fields", null).use { it.moveToFirst(); it.getInt(0) }
        val fields = readableDatabase.rawQuery("SELECT field, COUNT(*) FROM workout_fields WHERE value != 0 GROUP BY field ORDER BY field", null)
            .use { c -> c.map { (WorkoutField.of(it.getInt(0))?.key ?: "field ${it.getInt(0)}") + " ${it.getInt(1)}" } }
        return listOf(
            line("minutes", "minutes", "$ORIGIN_BAND IN (hr_origin, spo2_origin, stress_origin)", listOf("energy", "abnormal") + EXTRA_COLUMNS),
            line(
                "days", "summaries", "updated_at IS NOT NULL",
                (SUMMARY_V11.split(", ").map { it.substringBefore(' ') }) +
                    listOf("recovery_hours", "fitness_status", "fitness_level", "fatigue_level", "training_stress"),
            ),
            line("nights", "sleep", "file IS NOT '$IMPORT_FILE'", listOf("in_bed")),
            "$workouts workouts: ${fields.joinToString().ifEmpty { "none" }}",
        )
    }

    // --- daily ---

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
        /** When the band measured the extremes of the day (Unix s); null when it didn't say, and for an import. */
        val maxHrTime: Long? = null,
        val minHrTime: Long? = null,
        val minSpo2: Int? = null,
        val minSpo2Time: Long? = null,
        val maxStress: Int? = null,
        val minStress: Int? = null,
        /** A bit for each hour on one's feet, midnight's first. An import has only their count, kept as that many first hours. */
        val standingMask: Int? = null,
        /** The band whose counters are in [stepsBand] and the fields beside it: the one that sent this day last. */
        val band: Int = 1,
        /** What the day's other bands counted; almost always none. */
        val others: List<DailyTotals.SummaryCounters> = emptyList(),
    ) {
        fun toSummaryCounters(): DailyTotals.SummaryCounters =
            DailyTotals.SummaryCounters(steps, activeKcal, stepsOffset, stepsBand, kcalOffset, kcalBand, band, others)
    }

    /** One of [HealthStore.vo2s]: what the band made of the [workout] begun then, or what was imported without one. */
    data class Vo2(val time: Long, val value: Int, val workout: Long? = null)

    data class Manual(val time: Long, val kind: ManualKind, val value: Int, val value2: Int?, val origin: ReadingOrigin)

    /** Totals, averages and extremes over the per-minute data in [from, to); null fields where nothing was recorded. */
    data class Aggregate(
        val steps: Int?,
        val activeKcal: Int?,
        val activeKcalFloor: Int?,
        val distance: Int?,
        val avgHr: Int?,
        val avgStress: Int?,
        val avgSpo2: Int?,
        val minHr: Int? = null,
        val maxHr: Int? = null,
        val minSpo2: Int? = null,
        val minEnergy: Int? = null,
        val maxEnergy: Int? = null,
    )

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
        /** When the band noticed the person lying down, at or before [start]; null when it didn't say. */
        val inBed: Long? = null,
        /** The times it was recorded with, when the user corrected them; everything else here is already for the new ones. */
        val recorded: club.touchtech.openmemeband.protocol.data.Span? = null,
    ) {
        /** Tells the record apart: its stages, and a mark or a correction on it, are kept under these times. */
        val recordedStart: Long get() = recorded?.start ?: start
        val recordedEnd: Long get() = recorded?.end ?: end
    }

    data class Stage(val start: Long, val end: Long, val stage: SleepStage)

    // --- nightly HRV ---

    /**
     * One night's RMSSD (ms) over the sleep [start]–[end] it was computed for, null where the heart varied less than the band can tell.
     * Kept apart from the sleep row: a night file can replace the all-day file's session the RR intervals came from.
     */
    data class Hrv(val start: Long, val end: Long, val tz: Int, val rmssd: Double?, val windows: Int, val used: Int)

    /**
     * Breaths a minute over the sleep [start]–[end], and between which two of them most of it went, worked out from its beats
     * ([club.touchtech.openmemeband.protocol.activity.NightBreathing]) in [used] of its [windows]. See [Hrv] for why it is kept apart from the sleep.
     */
    data class Breathing(val start: Long, val end: Long, val tz: Int, val rate: Double, val low: Double, val high: Double, val windows: Int, val used: Int)

    /** How the wrist moved over the sleep [start]–[end]. */
    data class Motion(val start: Long, val end: Long, val tz: Int, val night: NightMotion)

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
        /** Started from the phone, which then keeps the only record of it. */
        val fromPhone: Boolean = false,
    )

    data class Sample(val time: Long, val hr: Int?, val speed: Double?, val cadence: Int?)

    data class Point(val time: Long, val lat: Double, val lon: Double, val alt: Double?, val accuracy: Double?)

    // --- deleting ---

    internal data class Span(val start: Long, val end: Long) {
        fun overlaps(from: Long, to: Long) = start < to && end > from
    }

    /** Runs [block] in one transaction: all of it is stored, or none. */
    internal inline fun tx(block: (SQLiteDatabase) -> Unit) = writableDatabase.inOne(work = block)

    companion object {
        private const val VERSION = 21
        internal const val ORIGIN_BAND = 1
        internal const val ORIGIN_IMPORT = 2

        /**
         * Schema 7: what the user deleted, as times only. Needed because the band can list a file again, and
         * one sleep file can hold both a deleted night and a kept one.
         */
        private const val DELETED_TABLE = "CREATE TABLE IF NOT EXISTS deleted_records " +
            "(kind INTEGER NOT NULL, start INTEGER NOT NULL, end_ts INTEGER NOT NULL, PRIMARY KEY (kind, start))"

        /**
         * Schema 10, all about Health Connect and none of it from the band. What other apps wrote there; how far
         * each kind was read, and on which installation; and which of our own records that can change or go are there.
         */
        private val EXTERNAL_TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS external_records (kind TEXT NOT NULL, uid TEXT NOT NULL, start INTEGER NOT NULL, end_ts INTEGER NOT NULL, " +
                "tz INTEGER, value REAL NOT NULL, value2 REAL, value3 REAL, detail TEXT, app TEXT NOT NULL, pass INTEGER NOT NULL, PRIMARY KEY (kind, uid))",
            "CREATE INDEX IF NOT EXISTS external_records_start ON external_records (kind, start)",
            "CREATE TABLE IF NOT EXISTS external_reads (kind TEXT PRIMARY KEY, token TEXT NOT NULL, install TEXT NOT NULL, " +
                "history INTEGER NOT NULL, read_at INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS health_sent (kind TEXT NOT NULL, id TEXT NOT NULL, start INTEGER NOT NULL, hash INTEGER NOT NULL, " +
                "uid TEXT, install TEXT NOT NULL, PRIMARY KEY (kind, id))",
        )

        /**
         * The files still to be read, and those of a kind by time. What a query asks of a file is stored after its bytes, so without
         * these the database reads every file whole to find a few. The first is only used by a query that says `parsed != 1` too.
         */
        private val INDEXES = listOf(
            "CREATE INDEX IF NOT EXISTS raw_files_waiting ON raw_files (parsed, ts) WHERE parsed != 1",
            "CREATE INDEX IF NOT EXISTS raw_files_kind ON raw_files (type, subtype, ts)",
        )

        private val COUNTED = arrayOf(
            "raw_files", "minutes", "summaries", "manual", "sleep", "workouts", "route", "vo2max", "hrv", "breathing", "sleep_motion", "bands", "band_summaries",
            "band_alerts", "band_usage", "cpap_nights", "cpap_events", "cpap_days", "cpap_minutes", "cpap_settings", "body_readings", "pressure_readings",
            "sound_nights", "sound_minutes",
        )

        private const val HEALTH_EXPORT_TABLE = "CREATE TABLE health_export_pending " +
            "(seq INTEGER PRIMARY KEY AUTOINCREMENT, file_key TEXT NOT NULL UNIQUE, file_time INTEGER NOT NULL)"

        /** The database schema this build reads; a backup from a newer one can't be restored. */
        const val SCHEMA_VERSION = VERSION

        /** Columns added in schema 2 (spec-hrv-vo2-load.md §8.1). */
        private const val SUMMARY_V2 = "recovery_hours INTEGER, updated_at INTEGER, load_level INTEGER, vitality_low INTEGER, " +
            "vitality_medium INTEGER, vitality_high INTEGER, vitality_suggest_type INTEGER, vitality_suggest_min INTEGER, " +
            "fitness_status INTEGER, fitness_level INTEGER, fatigue_level INTEGER, training_stress INTEGER"
        private const val WORKOUT_V2 = "vo2_max INTEGER, vo2_max_level INTEGER, recovery_hours INTEGER, anaerobic_effect REAL, " +
            "aerobic_level INTEGER, anaerobic_level INTEGER, load_level INTEGER, vitality_gain INTEGER"

        /** VO₂ max estimates imported from Mi Fitness (band values live on their workouts). */
        private const val VO2_TABLE = "CREATE TABLE IF NOT EXISTS vo2max (ts INTEGER PRIMARY KEY, value INTEGER, level INTEGER)"

        /**
         * Schema 3: nightly HRV, one row per sleep it was computed for (keyed by that sleep's start). `account`, of schema 19, is which [NightlyHrv.ACCOUNT]
         * told it. A row of another one, or of none, is told to nobody ([HRV_TOLD]): it only says that the beats in its file wait for [fillHrv].
         */
        private const val HRV_TABLE = "CREATE TABLE IF NOT EXISTS hrv (start INTEGER PRIMARY KEY, end_ts INTEGER, tz INTEGER, " +
            "rmssd REAL, windows INTEGER, used INTEGER, file TEXT, account INTEGER)"
        internal const val HRV_TOLD = "account IS ${NightlyHrv.ACCOUNT}"

        /** Schema 18: breaths a minute over a night, worked out from its beats, one row per sleep, keyed like [HRV_TABLE]. */
        private const val BREATHING_TABLE = "CREATE TABLE IF NOT EXISTS breathing (start INTEGER PRIMARY KEY, end_ts INTEGER, tz INTEGER, " +
            "rate REAL, low REAL, high REAL, windows INTEGER, used INTEGER, file TEXT)"

        /**
         * Schema 12: movement over a night, one row per sleep, keyed like [HRV_TABLE]. `seconds` is how much of the sleep the band kept a
         * record of.
         */
        private const val MOTION_TABLE = "CREATE TABLE IF NOT EXISTS sleep_motion (start INTEGER PRIMARY KEY, end_ts INTEGER, tz INTEGER, " +
            "seconds INTEGER, moving INTEGER, moves INTEGER, longest_still INTEGER, file TEXT)"

        /** Columns added in schema 4: pre-reset offsets and last raw band counters on daily summaries. */
        private const val SUMMARY_V4 = "steps_offset INTEGER, steps_band INTEGER, kcal_offset INTEGER, kcal_band INTEGER"

        /** Column added in schema 13: the number of the band a file, or a day's counters, came from. */
        private const val BAND = "band INTEGER NOT NULL DEFAULT 1"

        /** Columns added in schema 9, as the band sends them; what their scales mean is still open (spec-activity-daily.md §2). */
        private const val MINUTE_V9 = "light INTEGER, body_momentum INTEGER, activity_type INTEGER, sport_type INTEGER, " +
            "energy_state INTEGER, energy_change INTEGER, hr_before_abnormal INTEGER"

        /** Columns added in schema 11: when the day's extremes happened, each for the value stored beside it. */
        private const val SUMMARY_V11 = "max_hr_ts INTEGER, min_hr_ts INTEGER, max_spo2_ts INTEGER, min_spo2_ts INTEGER"
        private const val SLEEP_V11 = "in_bed INTEGER"

        private const val SUMMARY_COLUMNS = "tz INTEGER, steps INTEGER, active_kcal INTEGER, total_kcal INTEGER, " +
            "resting_hr INTEGER, max_hr INTEGER, min_hr INTEGER, avg_hr INTEGER, avg_stress INTEGER, max_stress INTEGER, " +
            "min_stress INTEGER, standing_mask INTEGER, max_spo2 INTEGER, min_spo2 INTEGER, avg_spo2 INTEGER, " +
            "vitality_total INTEGER, vitality_today INTEGER, load_day INTEGER, load_week INTEGER, $SUMMARY_V2, $SUMMARY_V4, $SUMMARY_V11, $BAND"

        /**
         * Schema 13. Nothing a band sends says which band it is, so the phone numbers those it meets, from 1. A day that only one
         * band saw is in `summaries` alone; with a second one, `band_summaries` keeps what each of them said, and `summaries` what
         * they add up to.
         */
        private val BAND_TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS bands (number INTEGER PRIMARY KEY, address TEXT NOT NULL UNIQUE)",
            "CREATE TABLE IF NOT EXISTS band_summaries (ts INTEGER NOT NULL, $SUMMARY_COLUMNS, PRIMARY KEY (ts, band))",
        )

        /**
         * Schema 14: what a band noticed by itself, one row for each record in its file, `kind` by its place in BandAlertKind. An irregular
         * rhythm has no figures. The readings themselves stay in the raw file.
         */
        private const val ALERTS_TABLE = "CREATE TABLE IF NOT EXISTS band_alerts (band INTEGER NOT NULL, kind INTEGER NOT NULL, " +
            "start INTEGER NOT NULL, end_ts INTEGER NOT NULL, tz INTEGER, threshold INTEGER, lowest INTEGER, highest INTEGER, readings INTEGER, " +
            "PRIMARY KEY (band, kind, start))"

        /**
         * Schema 15: the lines a band writes about its own use (UsageRecord), as they came, also those nobody can explain yet: the band
         * throws them away once the phone has them, and no raw file keeps them. All of a line tells it apart, so the same one twice is one.
         */
        private val USAGE_TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS band_usage (band INTEGER NOT NULL, at INTEGER NOT NULL, type INTEGER NOT NULL, " +
                "code TEXT NOT NULL, seconds INTEGER NOT NULL, rest TEXT NOT NULL, PRIMARY KEY (band, at, type, code, seconds, rest)) WITHOUT ROWID",
            // A few in thousands of lines, asked for over months.
            "CREATE INDEX IF NOT EXISTS band_usage_changes ON band_usage (band, at) WHERE $USAGE_CHANGES",
        )

        /**
         * Schema 16: the nights of the CPAP, out of the person's myAir account or of the CPAP itself, and none of it from the band. `evening` is the day each
         * began on, in days since 1970, as myAir only gives a date. The two `_told` say whether the list came at all: a night with no events
         * and one whose events nobody told look the same without them. `machine` is 1 for what happened to the CPAP (the mask on or off)
         * and 0 for the breathing; `kind` is myAir's own word, and the hours are by the CPAP's clock.
         */
        private val CPAP_TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS cpap_nights (evening INTEGER PRIMARY KEY, usage_min INTEGER, ahi REAL, apneas REAL, hypopneas REAL, leak REAL, " +
                "mask_times INTEGER, apnea_s INTEGER, score INTEGER, usage_score INTEGER, leak_score INTEGER, ahi_score INTEGER, mask_score INTEGER, " +
                "breathing_told INTEGER NOT NULL, machine_told INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS cpap_events (evening INTEGER NOT NULL, machine INTEGER NOT NULL, place INTEGER NOT NULL, kind TEXT NOT NULL, " +
                "start INTEGER, end_ts INTEGER, seconds INTEGER, PRIMARY KEY (evening, machine, place))",
        )

        /**
         * Schema 20: what only the CPAP itself tells, and myAir doesn't. `cpap_days` has a row for each night that the CPAP told, with what it
         * added up of it (CpapDetail). `read_to` is the last time the mask came off, by the CPAP's clock, once the logs of that night were read
         * too, and `ahead` by how many seconds that clock was ahead of the phone's, where somebody knows. `cpap_minutes` has the night minute by
         * minute, and `cpap_settings` each change of how the CPAP was set, by when it began to hold.
         */
        private val CPAP_OWN_TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS cpap_days (evening INTEGER PRIMARY KEY, read_to INTEGER, ahead INTEGER, obstructive REAL, central REAL, " +
                "unclassified REAL, arousals REAL, cheyne_stokes REAL, " +
                listOf("leak", "mask", "inspiratory", "expiratory", "breaths", "volume", "ventilation").joinToString { "${it}_median REAL, ${it}_95 REAL, ${it}_max REAL" } + ")",
            "CREATE TABLE IF NOT EXISTS cpap_minutes (evening INTEGER NOT NULL, ts INTEGER NOT NULL, pressure REAL, expiratory REAL, leak REAL, " +
                "breaths REAL, ventilation REAL, PRIMARY KEY (evening, ts)) WITHOUT ROWID",
            "CREATE TABLE IF NOT EXISTS cpap_settings (applied INTEGER PRIMARY KEY, mode TEXT, least REAL, greatest REAL, first REAL, relief REAL, " +
                "relief_in_ramp INTEGER, ramp INTEGER, ramp_by_itself INTEGER, mask TEXT, climate_by_itself INTEGER, humidity INTEGER, tube REAL)",
        )

        /**
         * Schema 17: what the person's own scale and blood pressure monitor measured, read from them and none of it from the band. `id` is the
         * hour on the device's own clock, in seconds since 1970 as if it were in UTC; a scale only tells the minute, so there it is times 65,536
         * and with the scale's own count added. `at` is the same hour where the phone was when it read it. `device` is a mark that tells one
         * scale or monitor from another, and `person` who the measurement is of, by the number on it. `raw` is the record as it came, in
         * hexadecimal, as nobody knows yet what all of it says.
         */
        private val OMRON_TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS body_readings (id INTEGER PRIMARY KEY, at INTEGER NOT NULL, tz INTEGER NOT NULL, number INTEGER NOT NULL, " +
                "kg REAL NOT NULL, fat REAL, muscle REAL, visceral INTEGER, bmr INTEGER, bmi REAL, device TEXT NOT NULL, person INTEGER NOT NULL, " +
                "raw TEXT NOT NULL)",
            "CREATE INDEX IF NOT EXISTS body_readings_at ON body_readings (at)",
            "CREATE TABLE IF NOT EXISTS pressure_readings (id INTEGER PRIMARY KEY, at INTEGER NOT NULL, tz INTEGER NOT NULL, systolic INTEGER NOT NULL, " +
                "diastolic INTEGER NOT NULL, pulse INTEGER NOT NULL, moved INTEGER NOT NULL, irregular INTEGER NOT NULL, cuff_well INTEGER NOT NULL, " +
                "wrist_well INTEGER NOT NULL, device TEXT NOT NULL, person INTEGER NOT NULL, raw TEXT NOT NULL)",
            "CREATE INDEX IF NOT EXISTS pressure_readings_at ON pressure_readings (at)",
        )

        /**
         * Schema 19: what the phone's microphone heard on the nights the person asked it to listen, and nothing of the sound itself. `network` is
         * the version of the app's network that told the sounds, and `ended` why it stopped, by the number in ListeningEnd. The other three are
         * made of the minutes: for how many seconds any sound came at all (`heard`), how many of them were snoring, and how many coughs there were.
         *
         * For each minute from `at` on of the night that began at `night`: `quiet` is how loud the room was with nothing happening, in dB below the
         * loudest that this microphone can tell, `heard` for how many of its 240 quarters of a second any sound came, and `sounds` what was heard,
         * eight hexadecimal digits for each sound: two for where in the minute it began and two for how long it lasted (0.32 s each), two for what
         * it was and two for how many dB over the quiet.
         */
        private val SOUND_TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS sound_nights (start INTEGER PRIMARY KEY, end_ts INTEGER NOT NULL, tz INTEGER NOT NULL, network INTEGER NOT NULL, " +
                "ended INTEGER NOT NULL, heard INTEGER NOT NULL, snored INTEGER NOT NULL, coughs INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS sound_minutes (night INTEGER NOT NULL, at INTEGER NOT NULL, quiet INTEGER, heard INTEGER NOT NULL, " +
                "sounds TEXT NOT NULL, PRIMARY KEY (night, at)) WITHOUT ROWID",
        )

        /**
         * Schema 11: every field the band filled in for a workout, by its own number for it, those with a column in
         * `workouts` included: there a total can stand in for the band's figure, or an import can. NUMERIC keeps a whole number whole.
         */
        private const val WORKOUT_FIELDS_TABLE = "CREATE TABLE IF NOT EXISTS workout_fields (workout INTEGER NOT NULL, field INTEGER NOT NULL, " +
            "value NUMERIC NOT NULL, PRIMARY KEY (workout, field))"

        @Volatile private var instance: HealthStore? = null

        /** The `file` value on sleeps and workouts that came from a Mi Fitness export. */
        const val IMPORT_FILE = "mifitness-export"

        /** The `file` value on workouts the user confirmed from a suggestion. */
        const val CONFIRMED_FILE = "confirmed-suggestion"

        /** The `file` value on workouts read from another app's GPX, TCX or FIT file. */
        const val TRACK_FILE = "track-file"

        /** The `file` value on workouts started from the phone. */
        const val PHONE_FILE = "phone-workout"

        /** What [dump] reads at a time: a minute has 22 columns of 16 bytes in Android's answer, so 5,890 of them fit in its 2 MB. */
        private const val DUMP_ROWS = 5_000

        val EXPORT_TABLES = setOf(
            "summaries", "minutes", "manual", "sleep", "sleep_stages", "workouts", "workout_fields", "workout_samples", "route", "vo2max", "hrv", "breathing",
            "sleep_motion", "band_alerts", "band_usage", "cpap_nights", "cpap_events", "cpap_days", "cpap_minutes", "cpap_settings", "body_readings", "pressure_readings",
            "sound_nights", "sound_minutes",
        )

        fun get(context: Context): HealthStore = instance ?: synchronized(this) {
            instance ?: HealthStore(context.applicationContext).also { instance = it }
        }
    }
}

/**
 * All that [work] writes is kept, or nothing. When the phone is full SQLite undoes it by itself, and then says that there is nothing to undo:
 * what counts is why.
 */
internal inline fun SQLiteDatabase.inOne(listener: SQLiteTransactionListener? = null, work: (SQLiteDatabase) -> Unit) {
    var why: Throwable? = null
    beginTransactionWithListener(listener)
    try {
        work(this)
        setTransactionSuccessful()
    } catch (e: Throwable) {
        why = e
        throw e
    } finally {
        try {
            endTransaction()
        } catch (e: SQLiteException) {
            if (why == null) throw e
        }
    }
}

/** Whether it is the phone that couldn't write, for want of room or because it lets nobody. Then nothing is wrong with what was to be written. */
internal val SQLiteException.isOfThePhone: Boolean
    get() = this is SQLiteFullException || this is SQLiteDiskIOException || this is SQLiteCantOpenDatabaseException || this is SQLiteReadOnlyDatabaseException
