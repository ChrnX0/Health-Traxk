package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.health.HealthStore.Companion.IMPORT_FILE
import club.touchtech.openmemeband.health.HealthStore.Companion.ORIGIN_IMPORT
import club.touchtech.openmemeband.health.HealthStore.Sleep
import club.touchtech.openmemeband.health.HealthStore.Span
import club.touchtech.openmemeband.health.HealthStore.Stage
import club.touchtech.openmemeband.health.HealthStore.Workout
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.SleepOverlap
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.DayField

// Writing imported history, and looking at what is stored before an import.
// One subject of [HealthStore], which holds the database itself.

/**
 * Writes imported history in one transaction. Band data always wins: imported values only fill
 * fields that are empty, except step-like counts, where the larger number is kept.
 */
fun HealthStore.importBatch(block: (HealthImportWriter) -> Unit) = tx { db -> block(HealthImportWriter(this, db)) }

class HealthImportWriter internal constructor(private val store: HealthStore, private val db: SQLiteDatabase) {
    private val minuteInsert = db.compileStatement("INSERT OR IGNORE INTO minutes (ts, tz) VALUES (?, ?)")
    private val minuteUpdate = db.compileStatement(
        "UPDATE minutes SET steps = COALESCE(MAX(steps, ?2), steps, ?2), distance = COALESCE(MAX(distance, ?3), distance, ?3), " +
            "active_kcal = COALESCE(MAX(active_kcal, ?4), active_kcal, ?4), hr = COALESCE(hr, ?5), spo2 = COALESCE(spo2, ?6), " +
            "stress = COALESCE(stress, ?7), " +
            "hr_origin = CASE WHEN hr IS NULL AND ?5 IS NOT NULL THEN $ORIGIN_IMPORT ELSE hr_origin END, " +
            "spo2_origin = CASE WHEN spo2 IS NULL AND ?6 IS NOT NULL THEN $ORIGIN_IMPORT ELSE spo2_origin END, " +
            "stress_origin = CASE WHEN stress IS NULL AND ?7 IS NOT NULL THEN $ORIGIN_IMPORT ELSE stress_origin END " +
            "WHERE ts = ?1 AND (${raises("steps", 2)} OR ${raises("distance", 3)} OR ${raises("active_kcal", 4)} OR " +
            "${fills("hr", 5)} OR ${fills("spo2", 6)} OR ${fills("stress", 7)})",
    )
    private val dayInsert = db.compileStatement("INSERT OR IGNORE INTO summaries (ts, tz) VALUES (?, ?)")
    private val dayUpdate = db.compileStatement(
        "UPDATE summaries SET steps = COALESCE(MAX(steps, ?2), steps, ?2), active_kcal = COALESCE(MAX(active_kcal, ?3), active_kcal, ?3), " +
            "resting_hr = COALESCE(resting_hr, ?4), avg_hr = COALESCE(avg_hr, ?5), min_hr = COALESCE(min_hr, ?6), max_hr = COALESCE(max_hr, ?7), " +
            "avg_stress = COALESCE(avg_stress, ?8), min_stress = COALESCE(min_stress, ?9), max_stress = COALESCE(max_stress, ?10), " +
            "avg_spo2 = COALESCE(avg_spo2, ?11), min_spo2 = COALESCE(min_spo2, ?12), max_spo2 = COALESCE(max_spo2, ?13), " +
            "standing_mask = COALESCE(standing_mask, ?14) WHERE ts = ?1 AND (${raises("steps", 2)} OR ${raises("active_kcal", 3)} OR " +
            listOf(
                "resting_hr", "avg_hr", "min_hr", "max_hr", "avg_stress", "min_stress", "max_stress", "avg_spo2", "min_spo2", "max_spo2",
                "standing_mask",
            ).withIndex().joinToString(" OR ") { (i, column) -> fills(column, i + 4) } + ")",
    )
    private val trainingUpdate = db.compileStatement(
        "UPDATE summaries SET load_day = COALESCE(load_day, ?2), load_week = COALESCE(load_week, ?3), load_level = COALESCE(load_level, ?4), " +
            "vitality_total = COALESCE(vitality_total, ?5), vitality_low = COALESCE(vitality_low, ?6), " +
            "vitality_medium = COALESCE(vitality_medium, ?7), vitality_high = COALESCE(vitality_high, ?8), " +
            "vitality_today = COALESCE(vitality_today, ?9), vitality_suggest_type = COALESCE(vitality_suggest_type, ?10), " +
            "vitality_suggest_min = COALESCE(vitality_suggest_min, ?11) WHERE ts = ?1 AND (" +
            listOf(
                "load_day", "load_week", "load_level", "vitality_total", "vitality_low", "vitality_medium", "vitality_high",
                "vitality_today", "vitality_suggest_type", "vitality_suggest_min",
            ).withIndex().joinToString(" OR ") { (i, column) -> fills(column, i + 2) } + ")",
    )
    private val manualInsert = db.compileStatement(
        "INSERT OR IGNORE INTO manual (ts, kind, value, value2, origin) VALUES (?, ?, ?, NULL, $ORIGIN_IMPORT)",
    )
    private val vo2Insert = db.compileStatement("INSERT OR IGNORE INTO vo2max (ts, value, level) VALUES (?, ?, ?)")

    private fun android.database.sqlite.SQLiteStatement.bind(i: Int, v: Int?) = if (v == null) bindNull(i) else bindLong(i, v.toLong())

    /** Whether the value bound at [index] would change [column]. An empty one never does. */
    private fun fills(column: String, index: Int) = "($column IS NULL AND ?$index IS NOT NULL)"
    private fun raises(column: String, index: Int) = "(${fills(column, index)} OR ?$index > $column)"

    /** Returns whether the minute gained anything. */
    fun minute(ts: Long, tz: Int, steps: Int?, distance: Int?, kcal: Int?, hr: Int?, spo2: Int?, stress: Int?): Boolean {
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
        return minuteUpdate.executeUpdateDelete() > 0
    }

    /** Where that day is stored. The band may have dated it at another zone's midnight: a second row would hide the first. */
    private fun dayRow(ts: Long, tz: Int): Long = summaryRow(db, dayOf(ts, tz))?.ts ?: ts.also {
        dayInsert.bindLong(1, ts)
        dayInsert.bindLong(2, tz.toLong())
        dayInsert.executeInsert()
    }

    /** [ts] is local midnight, like the band's own daily summaries. Returns whether the day gained anything. */
    fun day(ts: Long, tz: Int, values: List<Int?>): Boolean {
        require(values.size == 13)
        if (values.all { it == null }) return false
        dayUpdate.bindLong(1, dayRow(ts, tz))
        values.forEachIndexed { i, v -> dayUpdate.bind(i + 2, v) }
        return dayUpdate.executeUpdateDelete() > 0
    }

    /**
     * A day's training load and Vitality, filling only what the band left empty. [values] is load day,
     * load week, load level, Vitality total, low, medium, high, suggested type and minutes.
     * Returns whether the day gained anything.
     */
    fun dayTraining(ts: Long, tz: Int, values: List<Int?>): Boolean {
        require(values.size == 9)
        if (values.all { it == null }) return false
        trainingUpdate.bindLong(1, dayRow(ts, tz))
        val today = values.subList(4, 7).filterNotNull().takeIf { it.isNotEmpty() }?.sum()
        (values.take(7) + today + values.drop(7)).forEachIndexed { i, v -> trainingUpdate.bind(i + 2, v) }
        return trainingUpdate.executeUpdateDelete() > 0
    }

    /** An imported VO₂ max estimate. Returns whether it was new. */
    fun vo2(ts: Long, value: Int, level: Int?): Boolean {
        vo2Insert.bindLong(1, ts)
        vo2Insert.bindLong(2, value.toLong())
        vo2Insert.bind(3, level)
        return vo2Insert.executeInsert() != -1L
    }

    /** Returns whether the reading was new. */
    fun manual(ts: Long, kind: ManualKind, value: Int): Boolean {
        manualInsert.bindLong(1, ts)
        manualInsert.bindLong(2, kind.ordinal.toLong())
        manualInsert.bindLong(3, value.toLong())
        return manualInsert.executeInsert() != -1L
    }

    /** Adds a workout unless one already covers that time or the user deleted it. Returns whether it was added. */
    fun workout(w: Workout): Boolean {
        val taken = spans(db, WORKOUT_TIMES).any { it.overlaps(w.start, w.end) }
        if (!taken) store.putWorkout(w, IMPORT_FILE)
        return !taken
    }

    /** Whether one that is here covers the time of [w]; one that the user deleted doesn't count. */
    fun hasWorkout(w: Workout): Boolean = spans(db, "SELECT start, end_ts FROM workouts").any { it.overlaps(w.start, w.end) }

    /** Returns whether the session went in, and was not left out for one stored or deleted. */
    fun sleep(s: Sleep, stages: List<Stage>): Boolean = store.putSleep(s, stages, IMPORT_FILE)

    private val scoreUpdate = db.compileStatement("UPDATE sleep SET score = ?1 WHERE start = ?2 AND score IS NULL")

    /** Fills in a night's score if that session has none. Returns whether one was set. */
    fun sleepScore(start: Long, score: Int): Boolean {
        scoreUpdate.bindLong(1, score.toLong())
        scoreUpdate.bindLong(2, start)
        return scoreUpdate.executeUpdateDelete() > 0
    }
}

/** Times an imported workout can't take: those of the workouts here, and of the ones the user deleted. */
private const val WORKOUT_TIMES = "SELECT start, end_ts FROM workouts UNION SELECT start, end_ts FROM deleted_records WHERE kind = $DELETED_WORKOUT"

/** What a stored minute or day holds: its field mask and the counts an import can still raise. */
data class StoredFields(val mask: Int, val counts: MiFitnessImportAudit.Counts) {
    companion object {
        val NONE = StoredFields(0, MiFitnessImportAudit.Counts())
    }
}

class ImportAuditSnapshot internal constructor(
    val summaries: Map<Long, StoredFields>,
    val manualKeys: Set<Pair<Long, Int>>,
    val vo2Times: Set<Long>,
    val workoutIntervals: List<Pair<Long, Long>>,
    /** The sleeps, and whether each has a score. */
    val sleeps: Map<SleepOverlap.Session, Boolean>,
    private val deletedWorkouts: List<Span>,
    private val deletedSleeps: List<Span>,
) {
    /** [dayRow] is where the day that starts at a time is stored, when that is not the time itself. */
    fun toLookup(dayRow: (Long) -> Long? = { null }, minuteOf: (Long) -> StoredFields): MiFitnessImportAudit.ExistingLookup =
        object : MiFitnessImportAudit.ExistingLookup {
            override fun minuteFieldMask(time: Long): Int = minuteOf(time).mask
            override fun minuteCounts(time: Long): MiFitnessImportAudit.Counts = minuteOf(time).counts
            private fun day(start: Long) = summaries[start] ?: dayRow(start)?.let(summaries::get) ?: StoredFields.NONE
            override fun summaryFieldMask(dayStart: Long): Int = day(dayStart).mask
            override fun summaryCounts(dayStart: Long): MiFitnessImportAudit.Counts = day(dayStart).counts
            override fun hasManual(time: Long, kindOrdinal: Int): Boolean = (time to kindOrdinal) in manualKeys
            override fun hasVo2Max(time: Long): Boolean = time in vo2Times
            override fun hasOverlappingWorkout(start: Long, end: Long): Boolean =
                workoutIntervals.any { it.first < end && it.second > start }
            override fun sleeps(): Map<SleepOverlap.Session, Boolean> = sleeps
            override fun isDeletedWorkout(start: Long, end: Long): Boolean = deletedWorkouts.any { it.overlaps(start, end) }
            override fun isDeletedSleep(start: Long, end: Long): Boolean = deletedSleeps.any { it.overlaps(start, end) }
        }
}

private fun column(field: DayField) = when (field) {
    DayField.STEPS -> "steps"
    DayField.KCAL -> "active_kcal"
    DayField.RESTING_HR -> "resting_hr"
    DayField.AVG_HR -> "avg_hr"
    DayField.MIN_HR -> "min_hr"
    DayField.MAX_HR -> "max_hr"
    DayField.AVG_STRESS -> "avg_stress"
    DayField.MIN_STRESS -> "min_stress"
    DayField.MAX_STRESS -> "max_stress"
    DayField.AVG_SPO2 -> "avg_spo2"
    DayField.MIN_SPO2 -> "min_spo2"
    DayField.MAX_SPO2 -> "max_spo2"
    DayField.STANDING -> "standing_mask"
    DayField.LOAD_DAY -> "load_day"
    DayField.LOAD_WEEK -> "load_week"
    DayField.LOAD_LEVEL -> "load_level"
    DayField.VITALITY_TOTAL -> "vitality_total"
    DayField.VITALITY_LOW -> "vitality_low"
    DayField.VITALITY_MEDIUM -> "vitality_medium"
    DayField.VITALITY_HIGH -> "vitality_high"
    DayField.VITALITY_TODAY -> "vitality_today"
    DayField.VITALITY_SUGGESTED_TYPE -> "vitality_suggest_type"
    DayField.VITALITY_SUGGESTED_MIN -> "vitality_suggest_min"
}

/** Reads existing keys and field bitmasks without mutating the database, for dry-run import audit (item 018). */
fun HealthStore.readImportAuditSnapshot(): ImportAuditSnapshot {
    val db = readableDatabase
    val summaries = HashMap<Long, StoredFields>()
    db.rawQuery("SELECT ts, ${DayField.entries.joinToString(transform = ::column)} FROM summaries", null).use { c ->
        while (c.moveToNext()) {
            val mask = DayField.entries.fold(0) { mask, field -> if (c.isNull(1 + field.ordinal)) mask else mask or field.bit }
            val counts = MiFitnessImportAudit.Counts(steps = c.int(1 + DayField.STEPS.ordinal), kcal = c.int(1 + DayField.KCAL.ordinal))
            summaries[c.getLong(0)] = StoredFields(mask, counts)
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
    val workoutIntervals = spans(db, "SELECT start, end_ts FROM workouts").map { it.start to it.end }
    val sleeps = db.rawQuery("SELECT $SLEEP_FOR_OVERLAP, s.score FROM sleep s", null).use { c -> c.map { it.overlapSession() to !it.isNull(6) } }.toMap()
    return ImportAuditSnapshot(summaries, manualKeys, vo2Times, workoutIntervals, sleeps, deletedWorkouts(db), deletedSleeps(db))
}

/** Looks up what existing minutes hold in chunks <= 500 to stay safely within SQLite parameter limits on API 29+. */
fun HealthStore.minuteFields(times: Collection<Long>): Map<Long, StoredFields> {
    if (times.isEmpty()) return emptyMap()
    val out = HashMap<Long, StoredFields>(times.size)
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
                if (!c.isNull(1)) mask = mask or MiFitnessImportAudit.MINUTE_STEPS
                if (!c.isNull(2)) mask = mask or MiFitnessImportAudit.MINUTE_DISTANCE
                if (!c.isNull(3)) mask = mask or MiFitnessImportAudit.MINUTE_KCAL
                if (!c.isNull(4)) mask = mask or MiFitnessImportAudit.MINUTE_HR
                if (!c.isNull(5)) mask = mask or MiFitnessImportAudit.MINUTE_SPO2
                if (!c.isNull(6)) mask = mask or MiFitnessImportAudit.MINUTE_STRESS
                out[c.getLong(0)] = StoredFields(mask, MiFitnessImportAudit.Counts(c.int(1), c.int(2), c.int(3)))
            }
        }
    }
    return out
}
