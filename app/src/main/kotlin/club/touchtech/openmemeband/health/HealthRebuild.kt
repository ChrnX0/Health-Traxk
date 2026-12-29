package club.touchtech.openmemeband.health

import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase

/**
 * Rebuilds the derived tables from the raw files without losing what no raw file can bring back:
 * the Mi Fitness import, and days whose raw file is gone. The steps are [setAside], re-ingest, [restore],
 * all inside the caller's transaction, so an interruption leaves the tables as they were.
 */
internal object HealthRebuild {
    /**
     * The tables [setAside] empties, with the rows it takes. A phone-recorded route (source 1) has no raw file.
     * `band_alerts` stays as it is: reading a file again only adds to it. So does `band_usage`, which no raw file has.
     */
    private val REBUILT = mapOf(
        "minutes" to null,
        "summaries" to null,
        "band_summaries" to null,
        "manual" to null,
        "sleep" to null,
        "sleep_stages" to null,
        "workout_samples" to null,
        "hrv" to null,
        "breathing" to null,
        "sleep_motion" to null,
        "route" to "source = 0",
    )

    /** Daily summary columns where the rebuilt value wins and the old one only fills a gap. */
    private val DAY_FILL = listOf(
        "resting_hr", "avg_hr", "avg_stress", "avg_spo2", "vitality_total", "vitality_today", "load_day", "load_week",
        "recovery_hours", "updated_at", "load_level", "vitality_low", "vitality_medium", "vitality_high", "vitality_suggest_type",
        "vitality_suggest_min", "fitness_status", "fitness_level", "fatigue_level", "training_stress",
    )

    fun setAside(db: SQLiteDatabase) {
        REBUILT.forEach { (table, rows) ->
            db.execSQL("DROP TABLE IF EXISTS temp.old_$table")
            db.execSQL("CREATE TEMP TABLE old_$table AS SELECT * FROM $table${rows?.let { " WHERE $it" } ?: ""}")
            db.delete(table, rows, null)
        }
        db.execSQL("UPDATE raw_files SET parsed = 0, note = NULL")
    }

    /** On a full phone SQLite undoes the whole transaction by itself, and what was set aside goes with it. */
    fun isGoingOn(db: SQLiteDatabase) = DatabaseUtils.longForQuery(db, "SELECT COUNT(*) FROM sqlite_temp_master WHERE name = 'old_minutes'", null) > 0

    fun restore(db: SQLiteDatabase) {
        restoreMinutes(db)
        restoreSummaries(db, "summaries", sameRow = "n.ts = o.ts")
        restoreSummaries(db, "band_summaries", sameRow = "n.ts = o.ts AND n.band = o.band")
        joinDays(db)
        restoreSleep(db)
        // Readings and samples the raw files didn't bring back.
        listOf("manual", "workout_samples", "route").forEach {
            db.execSQL("INSERT OR IGNORE INTO $it SELECT * FROM temp.old_$it")
        }
        REBUILT.keys.forEach { db.execSQL("DROP TABLE temp.old_$it") }
    }

    private fun larger(column: String) = "COALESCE(MAX(n.$column, o.$column), n.$column, o.$column)"

    private fun restoreMinutes(db: SQLiteDatabase) {
        // A reading the band sent is only taken from its raw file: if a corrected parser now rejects it, it stays out.
        fun fills(reading: String) = "n.$reading IS NULL AND o.$reading IS NOT NULL AND o.${reading}_origin != ${HealthStore.ORIGIN_BAND}"
        fun value(reading: String) = "CASE WHEN ${fills(reading)} THEN o.$reading ELSE n.$reading END"
        fun origin(reading: String) = "CASE WHEN ${fills(reading)} THEN o.${reading}_origin ELSE n.${reading}_origin END"
        val together = lightAndMovement(new = { "n.$it" }, old = { "o.$it" })
        db.execSQL(
            "INSERT OR REPLACE INTO minutes (ts, tz, steps, distance, active_kcal, total_kcal, hr, spo2, stress, energy, intensity, " +
                "abnormal, hr_origin, spo2_origin, stress_origin, ${EXTRA_COLUMNS.joinToString()}) " +
                "SELECT n.ts, n.tz, ${larger("steps")}, ${larger("distance")}, ${larger("active_kcal")}, n.total_kcal, " +
                "${value("hr")}, ${value("spo2")}, ${value("stress")}, n.energy, n.intensity, n.abnormal, " +
                "${origin("hr")}, ${origin("spo2")}, ${origin("stress")}, ${EXTRA_COLUMNS.joinToString { together[it] ?: "n.$it" }} " +
                "FROM temp.old_minutes o JOIN minutes n ON n.ts = o.ts",
        )
        db.execSQL("INSERT OR IGNORE INTO minutes SELECT * FROM temp.old_minutes")
    }

    private fun restoreSummaries(db: SQLiteDatabase, table: String, sameRow: String) {
        // Same rules as HealthStore.putSummary: a day's row gathers what every copy of its summary said.
        fun lowest(c: String) = "COALESCE(MIN(NULLIF(n.$c, 0), NULLIF(o.$c, 0)), NULLIF(n.$c, 0), NULLIF(o.$c, 0), n.$c, o.$c)"
        // A total and the counters it was built from move together, or the next sync would misread them as a reset.
        fun counter(total: String, offset: String, band: String): Map<String, String> {
            val old = "(o.$total IS NOT NULL AND (n.$total IS NULL OR o.$total > n.$total))"
            return mapOf(
                total to "CASE WHEN $old THEN o.$total ELSE n.$total END",
                offset to "CASE WHEN $old THEN o.$offset ELSE n.$offset END",
                band to "CASE WHEN $old THEN COALESCE(o.$band, n.$band) ELSE n.$band END",
            )
        }
        // A row that only an import had filled in is no band's.
        val columns = linkedMapOf("ts" to "n.ts", "tz" to "n.tz", "band" to "CASE WHEN o.updated_at IS NULL THEN n.band ELSE o.band END")
        columns += counter("steps", "steps_offset", "steps_band")
        columns += counter("active_kcal", "kcal_offset", "kcal_band")
        listOf("total_kcal", "max_hr", "max_stress", "max_spo2").forEach { columns[it] = larger(it) }
        listOf("min_hr", "min_stress", "min_spo2").forEach { columns[it] = lowest(it) }
        // When an extreme happened goes with the copy it came from.
        listOf("max_hr", "min_hr", "max_spo2", "min_spo2").forEach {
            val kept = columns.getValue(it)
            columns["${it}_ts"] = "CASE WHEN $kept = n.$it AND n.${it}_ts IS NOT NULL THEN n.${it}_ts WHEN $kept = o.$it THEN o.${it}_ts END"
        }
        // Hours in a row from midnight are an import's count, not hours to add to the band's. SQLite can't count bits itself.
        fun hours(row: String) = (0..23).joinToString("+", "(", ")") { "($row.standing_mask >> $it & 1)" }
        columns["standing_mask"] = "CASE WHEN n.standing_mask IS NULL THEN o.standing_mask WHEN o.standing_mask IS NULL THEN n.standing_mask " +
            "WHEN o.standing_mask & (o.standing_mask + 1) != 0 THEN n.standing_mask | o.standing_mask " +
            "WHEN ${hours("n")} >= ${hours("o")} THEN n.standing_mask ELSE o.standing_mask END"
        DAY_FILL.forEach { columns[it] = "COALESCE(n.$it, o.$it)" }
        db.execSQL(
            "INSERT OR REPLACE INTO $table (${columns.keys.joinToString()}) SELECT ${columns.values.joinToString()} " +
                "FROM temp.old_$table o JOIN $table n ON $sameRow",
        )
        db.execSQL("INSERT OR IGNORE INTO $table SELECT * FROM temp.old_$table")
    }

    /** A day of several bands is put together from their copies, now that those are whole. */
    private fun joinDays(db: SQLiteDatabase) {
        db.rawQuery("SELECT ts, band FROM summaries s WHERE EXISTS (SELECT 1 FROM band_summaries b WHERE b.ts = s.ts)", null)
            .use { c -> c.map { it.getLong(0) to it.getInt(1) } }
            .forEach { (day, last) -> joinBands(db, day, last) }
    }

    private fun unaccounted(row: String) = "NOT EXISTS (SELECT 1 FROM raw_files r WHERE r.key = $row.file AND r.parsed = 1)"

    private fun restoreSleep(db: SQLiteDatabase) {
        // An import can score a night the band left unscored.
        db.execSQL(
            "UPDATE sleep SET score = (SELECT o.score FROM temp.old_sleep o WHERE o.start = sleep.start) WHERE score IS NULL",
        )
        // Sessions no raw file accounts for come back, unless a rebuilt one is a better record of that time.
        fun missing(table: String) = "SELECT o.* FROM temp.old_$table o WHERE ${unaccounted("o")} " +
            "AND NOT EXISTS (SELECT 1 FROM $table n WHERE n.start < o.end_ts AND n.end_ts > o.start)"
        val old = db.rawQuery("SELECT $SLEEP_FOR_OVERLAP FROM temp.old_sleep s WHERE ${unaccounted("s")} ORDER BY s.start", null)
            .use { c -> c.map { it.overlapSession() } }
        for (session in old) {
            if (!settleSleep(db, session, newer = false)) continue
            val start = arrayOf(session.start.toString())
            db.execSQL("INSERT INTO sleep SELECT * FROM temp.old_sleep WHERE start = ?", start)
            db.execSQL("INSERT OR IGNORE INTO sleep_stages SELECT * FROM temp.old_sleep_stages WHERE session = ?", start)
        }
        db.execSQL("INSERT INTO hrv ${missing("hrv")}")
        db.execSQL("INSERT INTO breathing ${missing("breathing")}")
        db.execSQL("INSERT INTO sleep_motion ${missing("sleep_motion")}")
    }
}
