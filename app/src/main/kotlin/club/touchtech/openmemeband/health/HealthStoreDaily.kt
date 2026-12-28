package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteStatement
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.HealthStore.Aggregate
import club.touchtech.openmemeband.health.HealthStore.Companion.ORIGIN_BAND
import club.touchtech.openmemeband.health.HealthStore.Companion.ORIGIN_IMPORT
import club.touchtech.openmemeband.health.HealthStore.Manual
import club.touchtech.openmemeband.health.HealthStore.Minute
import club.touchtech.openmemeband.health.HealthStore.ReadingOrigin
import club.touchtech.openmemeband.health.HealthStore.Summary
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.BAND_MODERATE
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.BAND_NONE
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.BAND_VIGOROUS
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.MODERATE_HEART_PERCENT
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.MODERATE_STEPS
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.HeartRates
import club.touchtech.openmemeband.protocol.activity.LightMovement
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.ManualSample
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.protocol.activity.WorkoutSuggestions
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.update

// Minutes, daily summaries and spot readings.
// One subject of [HealthStore], which holds the database itself.

/** The minute columns that schema 9 added, in the order [extras] gives their values. Of them the screens read [LIGHT] and [MOVEMENT]. */
internal val EXTRA_COLUMNS = listOf(LIGHT, MOVEMENT, "activity_type", "sport_type", "energy_state", "energy_change", "hr_before_abnormal")
internal const val LIGHT = "light"
internal const val MOVEMENT = "body_momentum"

private fun MinuteSample.extras(): List<Int?> = listOf(light, bodyMomentum, activityType, sportType, energyState, energyChange, hrBeforeAbnormal)

/** Sets them from the values bound at [first] on, for a minute with the steps and the heart rate bound at [steps] and [hr]. */
private fun setExtras(first: Int, steps: Int, hr: Int): String {
    val bound = EXTRA_COLUMNS.withIndex().associate { (i, column) -> column to "?${first + i}" } + mapOf("steps" to "?$steps", "hr" to "?$hr")
    val together = lightAndMovement(new = bound::getValue, old = { it })
    return EXTRA_COLUMNS.joinToString { "$it = ${together[it] ?: "COALESCE(${bound[it]}, $it)"}" }
}

/**
 * The light and the movement of a minute stay together, as one band told them. Of two bands it is the one that saw somebody, by steps or
 * by a pulse, and if both did, or neither, the one that moved more: one left by the window would light up the night of who sleeps with
 * the other. [new] and [old] say how to name a column of each side.
 */
internal fun lightAndMovement(new: (String) -> String, old: (String) -> String): Map<String, String> {
    // Any movement fits below this.
    fun weight(of: (String) -> String) = "(${of(MOVEMENT)} + 65536 * (COALESCE(${of("steps")}, 0) > 0 OR ${of("hr")} IS NOT NULL))"
    val none = "${old(MOVEMENT)} IS NULL"
    val better = "${weight(new)} > ${weight(old)}"
    return mapOf(
        LIGHT to "CASE WHEN $none THEN COALESCE(${new(LIGHT)}, ${old(LIGHT)}) WHEN $better THEN ${new(LIGHT)} " +
            "WHEN ${weight(new)} = ${weight(old)} THEN COALESCE(MAX(${new(LIGHT)}, ${old(LIGHT)}), ${new(LIGHT)}, ${old(LIGHT)}) ELSE ${old(LIGHT)} END",
        MOVEMENT to "CASE WHEN $none OR $better THEN ${new(MOVEMENT)} ELSE ${old(MOVEMENT)} END",
    )
}

private fun SQLiteStatement.bindOrNull(index: Int, value: Int?) = if (value == null) bindNull(index) else bindLong(index, value.toLong())

/** What a minute counts. Of two bands, or a band and an import, the one that saw more of the minute is the closer one. */
private val MINUTE_COUNTS = listOf("steps", "distance", "active_kcal", "total_kcal")

private fun setLarger(column: String, value: Int) = "$column = COALESCE(MAX(?$value, $column), ?$value, $column)"

/** Whether the values bound saw nobody in a minute that already has steps or the band's heart rate: what they call the effort there is no answer. */
private const val SAW_NOBODY = "?7 IS NULL AND COALESCE(?3, 0) = 0 AND (steps > 0 OR (hr IS NOT NULL AND hr_origin = $ORIGIN_BAND))"

/** ?1 time, ?2 zone, ?3.. the band's values. In an UPDATE the right-hand sides see the row as it was. */
private val MINUTE_UPDATE = "UPDATE minutes SET tz = ?2, ${MINUTE_COUNTS.withIndex().joinToString { (i, column) -> setLarger(column, 3 + i) }}, " +
    "hr = COALESCE(?7, hr), spo2 = COALESCE(?8, spo2), stress = COALESCE(?9, stress), " +
    "energy = COALESCE(?10, energy), intensity = CASE WHEN intensity IS NOT NULL AND $SAW_NOBODY THEN intensity ELSE COALESCE(?11, intensity) END, " +
    "abnormal = COALESCE(?12, abnormal), ${setExtras(13, steps = 3, hr = 7)}, " +
    "hr_origin = CASE WHEN ?7 IS NULL AND hr IS NOT NULL THEN hr_origin ELSE $ORIGIN_BAND END, " +
    "spo2_origin = CASE WHEN ?8 IS NULL AND spo2 IS NOT NULL THEN spo2_origin ELSE $ORIGIN_BAND END, " +
    "stress_origin = CASE WHEN ?9 IS NULL AND stress IS NOT NULL THEN stress_origin ELSE $ORIGIN_BAND END WHERE ts = ?1"

private fun readingOrigin(value: Int): ReadingOrigin = when (value) {
    ORIGIN_BAND -> ReadingOrigin.BAND
    ORIGIN_IMPORT -> ReadingOrigin.MI_FITNESS
    else -> ReadingOrigin.UNKNOWN
}

/**
 * Stores a band's minutes. A reading it sends replaces what was there, and of a count the larger one stays: a band that lay on
 * a desk has zeros for the minutes another one walked. A field it left empty keeps what an import filled in, together with that
 * reading's origin.
 */
fun HealthStore.putMinutes(tz: Int, samples: List<MinuteSample>) = tx { db ->
    db.compileStatement("INSERT OR IGNORE INTO minutes (ts, tz) VALUES (?, ?)").use { insert ->
        db.compileStatement(MINUTE_UPDATE).use { update ->
            samples.forEach { s ->
                insert.bindLong(1, s.time)
                insert.bindLong(2, tz.toLong())
                insert.executeInsert()
                update.bind(tz, s)
                update.executeUpdateDelete()
            }
        }
    }
}

private fun SQLiteStatement.bind(tz: Int, s: MinuteSample) {
    val values = listOf(
        s.steps, s.distanceM, s.activeKcal, s.totalKcal, s.heartRate, s.spo2, s.stress, s.bodyEnergy, s.intensity,
        s.abnormalHr?.let { if (it) 1 else 0 },
    ) + s.extras()
    bindLong(1, s.time)
    bindLong(2, tz.toLong())
    values.forEachIndexed { i, v -> bindOrNull(i + 3, v) }
}

/**
 * Stores [samples] again where they count more than what is there, and adds no minute. Before schema 13 the zeros of a second
 * band took the place of what the first had counted. Returns how many minutes that was.
 */
internal fun HealthStore.recoverMinutes(tz: Int, samples: List<MinuteSample>): Int {
    var recovered = 0
    val more = MINUTE_COUNTS.withIndex().joinToString(" OR ") { (i, column) -> "?${3 + i} > $column" }
    tx { db ->
        db.compileStatement("$MINUTE_UPDATE AND ($more)").use { update ->
            samples.forEach { s ->
                update.bind(tz, s)
                recovered += update.executeUpdateDelete()
            }
        }
    }
    return recovered
}

/**
 * Fills the schema-9 columns of minutes already stored. It adds no minute and leaves every other column alone,
 * so what an import filled in or the user deleted stays as it is. Returns how many minutes were filled.
 */
fun HealthStore.backfillMinuteExtras(samples: List<MinuteSample>): Int {
    var filled = 0
    tx { db ->
        db.compileStatement("UPDATE minutes SET ${setExtras(2, steps = 2 + EXTRA_COLUMNS.size, hr = 3 + EXTRA_COLUMNS.size)} WHERE ts = ?1").use { update ->
            samples.forEach { s ->
                val extras = s.extras()
                if (extras.all { it == null }) return@forEach
                update.bindLong(1, s.time)
                (extras + s.steps + s.heartRate).forEachIndexed { i, v -> update.bindOrNull(i + 2, v) }
                filled += update.executeUpdateDelete()
            }
        }
    }
    return filled
}

/** A row of `summaries` or `band_summaries` by column. Every one of them holds a whole number. */
private typealias DayRow = Map<String, Long?>

private fun DayRow.int(column: String): Int? = this[column]?.toInt()

private fun DayRow.counters() = DailyTotals.SummaryCounters(
    int("steps"), int("active_kcal"), int("steps_offset") ?: 0, int("steps_band"), int("kcal_offset") ?: 0, int("kcal_band"), int("band") ?: 1,
)

/** The rows dated [from], or in [from, to). */
private fun dayRows(db: SQLiteDatabase, table: String, from: Long, to: Long = from + 1): List<DayRow> =
    db.rawQuery("SELECT * FROM $table WHERE ts >= ? AND ts < ? ORDER BY ts, band", arrayOf(from.toString(), to.toString())).use { c ->
        c.map { row -> row.columnNames.withIndex().associate { (i, column) -> column to row.long(i) } }
    }

private fun putDay(db: SQLiteDatabase, table: String, row: DayRow) {
    db.insertWithOnConflict(table, null, ContentValues().apply { row.forEach { (column, value) -> putOrNull(column, value) } }, SQLiteDatabase.CONFLICT_REPLACE)
}

/** When the extreme [kept] happened: as the copy of the day it came from says, the new one first when both have it. */
private fun timeOf(kept: Int?, new: Int?, newTime: Long?, old: Int?, oldTime: Long?): Long? = when {
    kept == null -> null
    kept == new && newTime != null -> newTime
    kept == old -> oldTime
    else -> null
}

private fun largest(a: Int?, b: Int?): Int? = listOfNotNull(a?.takeIf { it > 0 }, b?.takeIf { it > 0 }).maxOrNull() ?: b ?: a

private fun smallest(a: Int?, b: Int?): Int? = listOfNotNull(a?.takeIf { it > 0 }, b?.takeIf { it > 0 }).minOrNull() ?: b ?: a

/** Hours on one's feet out of several copies of a day. An import only knows how many, kept as the first ones of the day: adding them to a band's would count twice. */
private fun hoursOnFeet(masks: List<Int>): Int? {
    val (counted, seen) = masks.partition(::onlyCounted)
    return (listOfNotNull(seen.reduceOrNull(Int::or)) + counted).maxByOrNull(Integer::bitCount)
}

/** What a day's row becomes with the copy [s] that [band] sent now. [old] is the row there was, by the same band or by an import. */
private fun merged(old: DayRow?, s: DailySummary, receivedAt: Long, band: Int): DayRow {
    fun was(column: String) = old?.int(column)
    val newSteps = s.steps?.toInt()
    val newKcal = s.activeKcal
    val counted = if (old?.get("updated_at") != null) {
        DailyTotals.mergeSummary(old.counters(), newSteps = newSteps, newKcal = newKcal)
            .also { if (it.reset) LogBook.i("Summary: band counters dropped, read as a mid-day reset") }
    } else {
        DailyTotals.MergedCounters(
            // Only an import filled this day so far. The band's copy of it can be partial, so the larger count stays.
            steps = listOfNotNull(newSteps, was("steps")).maxOrNull(),
            activeKcal = listOfNotNull(newKcal, was("active_kcal")).maxOrNull(),
            stepsOffset = 0,
            stepsBand = newSteps,
            kcalOffset = 0,
            kcalBand = newKcal,
            reset = false,
        )
    }
    val maxHr = largest(was("max_hr"), s.maxHr)
    val minHr = smallest(was("min_hr"), s.minHr)
    val maxSpo2 = largest(was("max_spo2"), s.maxSpo2)
    val minSpo2 = smallest(was("min_spo2"), s.minSpo2)
    return mapOf(
        "ts" to s.time,
        "tz" to s.zoneOffsetSeconds,
        "band" to band,
        "steps" to counted.steps,
        "active_kcal" to counted.activeKcal,
        "total_kcal" to if (counted.reset) listOfNotNull(was("total_kcal"), s.totalKcal).maxOrNull() else s.totalKcal ?: was("total_kcal"),
        "resting_hr" to (s.restingHr?.takeIf { it > 0 } ?: was("resting_hr")),
        "max_hr" to maxHr,
        "max_hr_ts" to timeOf(maxHr, s.maxHr, s.maxHrTime, was("max_hr"), old?.get("max_hr_ts")),
        "min_hr" to minHr,
        "min_hr_ts" to timeOf(minHr, s.minHr, s.minHrTime, was("min_hr"), old?.get("min_hr_ts")),
        "avg_hr" to (s.avgHr ?: was("avg_hr")),
        "avg_stress" to (s.avgStress ?: was("avg_stress")),
        "max_stress" to largest(was("max_stress"), s.maxStress),
        "min_stress" to smallest(was("min_stress"), s.minStress),
        "standing_mask" to hoursOnFeet(listOfNotNull(s.standingMask, was("standing_mask"))),
        "max_spo2" to maxSpo2,
        "max_spo2_ts" to timeOf(maxSpo2, s.maxSpo2, s.maxSpo2Time, was("max_spo2"), old?.get("max_spo2_ts")),
        "min_spo2" to minSpo2,
        "min_spo2_ts" to timeOf(minSpo2, s.minSpo2, s.minSpo2Time, was("min_spo2"), old?.get("min_spo2_ts")),
        "avg_spo2" to (s.avgSpo2 ?: was("avg_spo2")),
        "vitality_total" to (s.vitalityTotal ?: was("vitality_total")),
        "vitality_today" to (listOfNotNull(s.vitalityLow, s.vitalityMedium, s.vitalityHigh).takeIf { it.isNotEmpty() }?.sum() ?: was("vitality_today")),
        "load_day" to (s.trainingLoadDay ?: was("load_day")),
        "load_week" to (s.trainingLoadWeek ?: was("load_week")),
        "recovery_hours" to (s.recoveryHours ?: was("recovery_hours")),
        // A past day's copy is final at the end of that day.
        "updated_at" to minOf(receivedAt, s.time + 86_400),
        "load_level" to (s.trainingLoadLevel ?: was("load_level")),
        "vitality_low" to (s.vitalityLow ?: was("vitality_low")),
        "vitality_medium" to (s.vitalityMedium ?: was("vitality_medium")),
        "vitality_high" to (s.vitalityHigh ?: was("vitality_high")),
        "vitality_suggest_type" to (s.vitalitySuggestedType ?: was("vitality_suggest_type")),
        "vitality_suggest_min" to (s.vitalitySuggestedMin ?: was("vitality_suggest_min")),
        "fitness_status" to (s.fitnessStatus ?: was("fitness_status")),
        "fitness_level" to (s.fitnessLevel ?: was("fitness_level")),
        "fatigue_level" to (s.fatigueLevel ?: was("fatigue_level")),
        "training_stress" to (s.trainingStress ?: was("training_stress")),
        "steps_offset" to counted.stepsOffset,
        "steps_band" to counted.stepsBand,
        "kcal_offset" to counted.kcalOffset,
        "kcal_band" to counted.kcalBand,
    ).mapValues { (_, value) -> value?.toLong() }
}

/**
 * Stores the copy of a day that [band] sent. [receivedAt] is when it came (Unix s): the time its recovery hours are "as of".
 *
 * A band's counters only say what it saw itself, so a copy is merged with what the same band had said and never with another's:
 * a smaller number from a second band would look like the first one starting over.
 */
fun HealthStore.putSummary(s: DailySummary, receivedAt: Long, band: Int = 1) = tx { db ->
    // An import made in another zone dated this same day at another midnight: the band's row takes it over.
    summaryRow(db, dayOf(s.time, s.zoneOffsetSeconds))?.takeIf { it.imported && it.ts != s.time }?.let {
        db.execSQL("UPDATE OR IGNORE summaries SET ts = ?, tz = ? WHERE ts = ?", arrayOf<Any>(s.time, s.zoneOffsetSeconds, it.ts))
    }
    val day = dayRows(db, "summaries", s.time).firstOrNull()
    val copies = dayRows(db, "band_summaries", s.time)
    if (copies.isEmpty() && (day?.get("updated_at") == null || day.int("band") == band)) {
        putDay(db, "summaries", merged(day, s, receivedAt, band))
        return@tx
    }
    if (copies.isEmpty()) {
        // The day's second band: from here on what each of them says is kept apart. A row from before schema 4 has only the total.
        val counters = mapOf("steps_band" to (day!!["steps_band"] ?: day["steps"]), "kcal_band" to (day["kcal_band"] ?: day["active_kcal"]))
        putDay(db, "band_summaries", day + counters)
    }
    putDay(db, "band_summaries", merged(copies.find { it.int("band") == band }, s, receivedAt, band))
    joinBands(db, s.time, band)
}

private val VITALITY = listOf(
    "vitality_total", "vitality_today", "vitality_low", "vitality_medium", "vitality_high", "vitality_suggest_type", "vitality_suggest_min",
)
private val LOAD = listOf("load_week", "load_day", "load_level", "fitness_status", "fitness_level", "fatigue_level", "training_stress")

/**
 * Puts together again the row of a day that several bands saw: from the copy of each and, for what none of them says, from the row
 * there was, which can hold an import's. In whatever order the bands were read the day comes out the same, except that the
 * counters are those of [last]; what the others counted is read with them, see [DailyTotals.resolve].
 */
internal fun joinBands(db: SQLiteDatabase, ts: Long, last: Int) {
    val copies = dayRows(db, "band_summaries", ts)
    val before = dayRows(db, "summaries", ts).first()
    val all = copies + before
    val row = (copies.find { it.int("band") == last } ?: copies.last()).toMutableMap()
    fun join(columns: List<String>, value: (String) -> Long?) = columns.forEach { row[it] = value(it) }

    join(listOf("steps", "active_kcal", "total_kcal")) { column -> all.mapNotNull { it[column] }.maxOrNull() }
    join(listOf("resting_hr")) { column -> copies.mapNotNull { it[column]?.takeIf { bpm -> bpm > 0 } }.minOrNull() ?: before[column] }
    // An average is of the time its band was worn. With two of them only the minutes know the day's, or an import, whose number is neither's.
    join(listOf("avg_hr", "avg_stress", "avg_spo2")) { column ->
        val known = copies.mapNotNull { it[column] }
        known.singleOrNull() ?: before[column]?.takeIf { it !in known }
    }
    join(listOf("max_hr", "max_stress", "max_spo2")) { column -> all.map { it.int(column) }.reduce(::largest)?.toLong() }
    join(listOf("min_hr", "min_stress", "min_spo2")) { column -> all.map { it.int(column) }.reduce(::smallest)?.toLong() }
    for (column in listOf("max_hr", "min_hr", "max_spo2", "min_spo2")) {
        row["${column}_ts"] = all.filter { it[column] == row[column] }.firstNotNullOfOrNull { it["${column}_ts"] }
    }
    row["standing_mask"] = hoursOnFeet(all.mapNotNull { it.int("standing_mask") })?.toLong()
    // These go together: a band that wasn't worn all day knows less of them.
    for (group in listOf(VITALITY, LOAD)) {
        val fullest = copies.sortedByDescending { it[group.first()] ?: -1 } + before
        join(group) { column -> fullest.firstNotNullOfOrNull { it[column] } }
    }
    // Recovery is counted down from when its copy came, so it is the one that ends last.
    val rest = copies.filter { it["recovery_hours"] != null }.maxByOrNull { it["updated_at"]!! + it["recovery_hours"]!! * 3600 }
    row["recovery_hours"] = (rest ?: before)["recovery_hours"]
    row["updated_at"] = rest?.get("updated_at") ?: copies.maxOf { it["updated_at"]!! }
    putDay(db, "summaries", row)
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
fun HealthStore.backfillSummary(s: DailySummary, receivedAt: Long) {
    writableDatabase.update("summaries", trainingValues(s, receivedAt), "ts = ?", arrayOf(s.time.toString()))
}

/** Says when the extremes of a stored day happened, those that are the same as in this copy of it. Returns whether any was missing. */
internal fun HealthStore.fillExtremeTimes(s: DailySummary): Boolean = listOf(
    Triple("max_hr", s.maxHr, s.maxHrTime),
    Triple("min_hr", s.minHr, s.minHrTime),
    Triple("max_spo2", s.maxSpo2, s.maxSpo2Time),
    Triple("min_spo2", s.minSpo2, s.minSpo2Time),
).count { (column, value, time) ->
    value != null && time != null && writableDatabase.update(
        "summaries",
        ContentValues().apply { put("${column}_ts", time) },
        "ts = ? AND $column = ? AND ${column}_ts IS NULL",
        arrayOf(s.time.toString(), value.toString()),
    ) > 0
} > 0

fun HealthStore.putManual(samples: List<ManualSample>) = tx { db ->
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

fun HealthStore.minutes(from: Long, to: Long): List<Minute> = readableDatabase.rawQuery(
    "SELECT ts, tz, steps, distance, active_kcal, total_kcal, hr, spo2, stress, energy, " +
        "hr_origin, spo2_origin, stress_origin FROM minutes WHERE ts >= ? AND ts < ? ORDER BY ts",
    arrayOf(from.toString(), to.toString()),
).use { c ->
    c.map {
        Minute(it.getLong(0), it.getInt(1), it.int(2), it.int(3), it.int(4), it.int(5), it.int(6), it.int(7), it.int(8), it.int(9),
            readingOrigin(it.getInt(10)), readingOrigin(it.getInt(11)), readingOrigin(it.getInt(12)))
    }
}

/** What [WorkoutSuggestions] looks at of each minute in [from, to). Whole [minutes] of two weeks are more than Android hands over at a time. */
fun HealthStore.suggestionReadings(from: Long, to: Long): List<WorkoutSuggestions.Reading> = readableDatabase.rawQuery(
    "SELECT ts, steps, hr, distance, active_kcal FROM minutes WHERE ts >= ? AND ts < ? ORDER BY ts",
    arrayOf(from.toString(), to.toString()),
).use { c -> c.map { WorkoutSuggestions.Reading(it.getLong(0), it.int(1), it.int(2), it.int(3), it.int(4)) } }

/**
 * The minutes in [from, to) worth asking [ActivityIntensity.levels] about, each with its time zone: those the band calls
 * moderate or vigorous and, where it said neither yes nor no, those with the steps or the heart rate for it. Weeks at a
 * time, that is a small part of [minutes].
 */
fun HealthStore.maybeActive(from: Long, to: Long, maxHeartRate: Int?): List<Pair<ActivityIntensity.Minute, Int>> = readableDatabase.rawQuery(
    "SELECT ts, steps, hr, intensity, tz FROM minutes WHERE ts >= ? AND ts < ? AND (intensity IN ($BAND_MODERATE, $BAND_VIGOROUS) OR " +
        "(intensity IS NOT $BAND_NONE AND (steps >= $MODERATE_STEPS OR hr * 100 >= $MODERATE_HEART_PERCENT * CAST(? AS INTEGER)))) ORDER BY ts",
    arrayOf(from.toString(), to.toString(), (maxHeartRate?.takeIf { it > 0 } ?: Int.MAX_VALUE).toString()),
).use { c -> c.map { ActivityIntensity.Minute(it.getLong(0), it.int(1), it.int(2), it.int(3)) to it.getInt(4) } }

/** Every half hour in [from, to) with a heart rate or steps: when it starts, the average rate and the steps. */
fun HealthStore.halfHours(from: Long, to: Long): List<Triple<Long, Int?, Int?>> = readableDatabase.rawQuery(
    "SELECT ts / 1800 * 1800 AS slot, ROUND(AVG(CASE WHEN hr > 0 THEN hr END)), SUM(steps) FROM minutes " +
        "WHERE ts >= ? AND ts < ? AND (hr > 0 OR steps > 0) GROUP BY slot ORDER BY slot",
    arrayOf(from.toString(), to.toString()),
).use { c -> c.map { Triple(it.getLong(0), it.int(1), it.int(2)) } }

/**
 * When each half hour in [from, to) with a heart rate or steps starts: the ones of [halfHours], without what is in them. It goes from
 * one to the next by the first reading in each, where adding them up takes every minute there is.
 */
fun HealthStore.wornHalfHours(from: Long, to: Long): List<Long> {
    fun next(since: String) = "(SELECT ts FROM minutes WHERE ts >= $since AND ts < ?2 AND (hr > 0 OR steps > 0) ORDER BY ts LIMIT 1) / 1800 * 1800"
    return readableDatabase.rawQuery(
        "SELECT slot FROM (WITH RECURSIVE worn(slot) AS (SELECT ${next("?1")} UNION ALL SELECT ${next("slot + 1800")} FROM worn WHERE slot IS NOT NULL) " +
            "SELECT slot FROM worn) WHERE slot IS NOT NULL ORDER BY slot",
        arrayOf(from.toString(), to.toString()),
    ).use { c -> c.map { it.getLong(0) } }
}

/** The average stress of each quarter of an hour that has some, by the day and the hour of the clock, from [first] to [last]. */
fun HealthStore.quartersOfStress(first: LocalDate, last: LocalDate, zone: ZoneId): Map<LocalDate, Map<Int, List<Double>>> {
    val days = LinkedHashMap<LocalDate, LinkedHashMap<Int, MutableList<Double>>>()
    readableDatabase.rawQuery(
        "SELECT ts / 900 * 900 AS quarter, AVG(stress) FROM minutes WHERE ts >= ? AND ts < ? AND stress IS NOT NULL GROUP BY quarter ORDER BY quarter",
        arrayOf(LocalDayWindow.bounds(first, zone).first.toString(), LocalDayWindow.bounds(last, zone).second.toString()),
    ).use { c ->
        while (c.moveToNext()) {
            val at = Instant.ofEpochSecond(c.getLong(0)).atZone(zone)
            days.getOrPut(at.toLocalDate()) { LinkedHashMap() }.getOrPut(at.hour) { ArrayList(4) } += c.getDouble(1)
        }
    }
    return days
}

/** The newest minute with a heart rate or steps: until when the band's readings are here. */
fun HealthStore.lastReading(): Long? = readableDatabase.rawQuery("SELECT ts FROM minutes WHERE hr > 0 OR steps > 0 ORDER BY ts DESC LIMIT 1", null)
    .use { c -> c.map { it.getLong(0) }.firstOrNull() }

/** The rows of `summaries` that start in [from, to), in [order], each with what the day's other bands counted. */
private fun HealthStore.summaryRows(from: Long, to: Long, order: String): List<Summary> {
    var several = false
    val rows = readableDatabase.rawQuery(
        "SELECT ts, tz, steps, active_kcal, total_kcal, resting_hr, max_hr, min_hr, avg_hr, avg_stress, standing_mask, avg_spo2, " +
            "vitality_total, vitality_today, load_day, load_week, load_level, recovery_hours, updated_at, vitality_low, vitality_medium, " +
            "vitality_high, steps_offset, steps_band, kcal_offset, kcal_band, max_hr_ts, min_hr_ts, min_spo2, min_spo2_ts, max_stress, min_stress, " +
            "band, EXISTS (SELECT 1 FROM band_summaries b WHERE b.ts = summaries.ts) FROM summaries WHERE ts >= ? AND ts < ? ORDER BY $order",
        arrayOf(from.toString(), to.toString()),
    ).use { c ->
        c.map {
            if (it.getInt(33) != 0) several = true
            Summary(
                it.getLong(0), it.getInt(1), it.int(2), it.int(3), it.int(4), it.int(5), it.int(6), it.int(7), it.int(8), it.int(9),
                it.int(10)?.let(Integer::bitCount), it.int(11), it.int(12), it.int(13), it.int(14), it.int(15), it.int(16), it.int(17),
                if (it.isNull(18)) null else it.getLong(18), it.int(19), it.int(20), it.int(21),
                it.int(22) ?: 0, it.int(23), it.int(24) ?: 0, it.int(25),
                it.long(26), it.long(27), it.int(28), it.long(29), it.int(30), it.int(31), standingMask = it.int(10),
                band = it.getInt(32),
            )
        }
    }
    // Almost nobody has a day that two bands saw. Who does gets those of all these days at once.
    if (!several) return rows
    val copies = dayRows(readableDatabase, "band_summaries", from, to).groupBy({ it["ts"] }) { it.counters() }
    return rows.map { row -> copies[row.time]?.let { all -> row.copy(others = all.filter { it.band != row.band }) } ?: row }
}

/** The summary whose day starts in [from, to). */
fun HealthStore.summary(from: Long, to: Long): Summary? = summaryRows(from, to, "ts DESC LIMIT 1").firstOrNull()

/** Whether [mask] is the first hours of the day in a row, as an import writes a count of hours. */
private fun onlyCounted(mask: Int) = mask and (mask + 1) == 0

/** How far from midnight, where it was recorded, a summary may be dated and still be that day's. */
private const val DAY_SLACK_S = 3 * 3600L

/**
 * The date of a summary where it was recorded. A day is dated at midnight in the zone the phone had then, so looking it up
 * by this phone's midnight loses it after a trip.
 */
internal fun dayOf(ts: Long, tz: Int): LocalDate = LocalDate.ofEpochDay(Math.floorDiv(ts + tz + DAY_SLACK_S, 86_400L))

/** The summaries' ts that can belong to days from [first] to [last], in whatever zone: UTC-12 to UTC+14, and the slack. */
private fun reach(first: LocalDate, last: LocalDate) = first.toEpochDay() * 86_400 - 17 * 3600L to last.toEpochDay() * 86_400 + 16 * 3600L

/** Where a day's summary is stored; [imported] when no band file filled it in. */
internal class SummaryRow(val ts: Long, val imported: Boolean)

/**
 * The row of [day], whatever zone it was recorded in. A trip can leave two for one date: the band's comes first,
 * then the one it last wrote.
 */
internal fun summaryRow(db: SQLiteDatabase, day: LocalDate): SummaryRow? {
    val (from, to) = reach(day, day)
    return db.rawQuery("SELECT ts, tz, updated_at IS NULL FROM summaries WHERE ts >= ? AND ts < ? ORDER BY $BEST_FIRST", arrayOf(from.toString(), to.toString())).use { c ->
        c.map { dayOf(it.getLong(0), it.getInt(1)) to SummaryRow(it.getLong(0), it.getInt(2) == 1) }
    }.firstOrNull { it.first == day }?.second
}

private const val BEST_FIRST = "updated_at IS NULL, updated_at DESC, ts DESC"

/** The summary of each day from [first] to [last] that has one, whatever zone it was recorded in. */
fun HealthStore.summariesByDay(first: LocalDate, last: LocalDate): Map<LocalDate, Summary> {
    val (from, to) = reach(first, last)
    val found = HashMap<LocalDate, Summary>()
    summaryRows(from, to, BEST_FIRST).forEach { row -> dayOf(row.time, row.tz).let { if (it in first..last) found.putIfAbsent(it, row) } }
    return found
}

/** The summary of [day], whatever zone it was recorded in. */
fun HealthStore.summary(day: LocalDate): Summary? = summariesByDay(day, day)[day]

/** The summaries of the days that start in [from, to), one for each date, oldest first. */
fun HealthStore.summaries(from: Long, to: Long): List<Summary> {
    val days = readableDatabase.rawQuery("SELECT ts, tz FROM summaries WHERE ts >= ? AND ts < ? ORDER BY ts", arrayOf(from.toString(), to.toString()))
        .use { c -> c.map { dayOf(it.getLong(0), it.getInt(1)) } }.distinct()
    if (days.isEmpty()) return emptyList()
    return days.mapNotNull(summariesByDay(days.min(), days.max())::get)
}

/** Every daily summary's date and training load (null when the band didn't give one), oldest first. */
fun HealthStore.dayLoads(): List<Pair<LocalDate, Int?>> = readableDatabase.rawQuery("SELECT ts, tz, load_day FROM summaries ORDER BY $BEST_FIRST", null)
    .use { c -> c.map { dayOf(it.getLong(0), it.getInt(1)) to it.int(2) } }
    .distinctBy { it.first }.sortedBy { it.first }

/** A day's resting heart rate; [imported] when no band file filled that day in. */
data class RestingDay(val day: LocalDate, val bpm: Int, val imported: Boolean)

/** The resting heart rate of each day from [first] to [last] that has one, oldest first. */
fun HealthStore.restingHrs(first: LocalDate, last: LocalDate): List<RestingDay> {
    val (from, to) = reach(first, last)
    return readableDatabase.rawQuery(
        "SELECT ts, tz, resting_hr, updated_at IS NULL FROM summaries WHERE ts >= ? AND ts < ? AND resting_hr > 0 ORDER BY $BEST_FIRST",
        arrayOf(from.toString(), to.toString()),
    ).use { c -> c.map { RestingDay(dayOf(it.getLong(0), it.getInt(1)), it.getInt(2), it.getInt(3) == 1) } }
        .filter { it.day in first..last }
        .distinctBy { it.day }.sortedBy { it.day }
}

fun HealthStore.manual(from: Long, to: Long): List<Manual> = readableDatabase.rawQuery(
    "SELECT ts, kind, value, value2, origin FROM manual WHERE ts >= ? AND ts < ? ORDER BY ts",
    arrayOf(from.toString(), to.toString()),
).use { c -> c.map { Manual(it.getLong(0), ManualKind.entries[it.getInt(1)], it.getInt(2), it.int(3), readingOrigin(it.getInt(4))) } }

/**
 * What was measured in [from, to). The averages and the extremes also count what was measured by hand: it can be all the oxygen a day has.
 */
fun HealthStore.aggregate(from: Long, to: Long): Aggregate = aggregates(listOf(from to to)).single()

/** [aggregate] of each of [days], in their order, asked for all at once. */
fun HealthStore.aggregates(days: List<LocalDate>, zone: ZoneId): List<Aggregate> = aggregates(days.map { LocalDayWindow.bounds(it, zone) })

private fun HealthStore.aggregates(spans: List<Pair<Long, Long>>): List<Aggregate> {
    val found = arrayOfNulls<Aggregate>(spans.size)
    if (spans.isNotEmpty()) readableDatabase.rawQuery(
        "SELECT i, SUM(steps), SUM(active_kcal), SUM(CASE WHEN active_kcal > 1 THEN active_kcal - 1 WHEN active_kcal IS NOT NULL THEN 0 END), SUM(distance), " +
            "AVG(hr), AVG(stress), AVG(spo2), MIN(hr), MAX(hr), MIN(spo2), MIN(energy), MAX(energy) FROM (${numbered(spans)} " +
            "SELECT i, steps, active_kcal, distance, hr, stress, spo2, energy FROM spans CROSS JOIN minutes ON ts >= begins AND ts < ends UNION ALL " +
            "SELECT i, NULL, NULL, NULL, ${byHand(ManualKind.HEART_RATE)}, ${byHand(ManualKind.STRESS)}, ${byHand(ManualKind.SPO2)}, NULL " +
            "FROM spans CROSS JOIN manual ON ts >= begins AND ts < ends) GROUP BY i",
        null,
    ).use { c ->
        while (c.moveToNext()) {
            fun average(column: Int) = if (c.isNull(column)) null else Math.round(c.getDouble(column)).toInt()
            found[c.getInt(0)] = Aggregate(
                c.int(1), c.int(2), c.int(3), c.int(4), average(5), average(6), average(7), c.int(8), c.int(9), c.int(10), c.int(11), c.int(12),
            )
        }
    }
    return found.map { it ?: Aggregate(null, null, null, null, null, null, null) }
}

/** The start of a statement that names [spans] as rows of `spans`: their place `i`, and where each `begins` and `ends`. Written out, as only 999 values can be bound. */
private fun numbered(spans: List<Pair<Long, Long>>) =
    "WITH spans(i, begins, ends) AS (VALUES ${spans.withIndex().joinToString { (i, span) -> "($i, ${span.first}, ${span.second})" }})"

private fun byHand(kind: ManualKind) = "CASE kind WHEN ${kind.ordinal} THEN value END"

/** One day as its own page counts it: its [distance] minute by minute, the band's [summary] of it, and the [activity] its minutes and that settle on. */
class DayCount(val distance: Int?, val summary: Summary?, val activity: DailyTotals.DailyActivity)

/** The count of each of [days], in their order. Asked for all at once: four weeks one day after another is over a hundred questions. */
fun HealthStore.dayCounts(days: List<LocalDate>, zone: ZoneId): List<DayCount> {
    if (days.isEmpty()) return emptyList()
    val summaries = summariesByDay(days.min(), days.max())
    fun of(what: String, where: String = "") = "(SELECT SUM($what) FROM minutes WHERE ts >= begins AND ts < ends$where)"
    return readableDatabase.rawQuery(
        "SELECT i, ${of("steps")}, ${of("active_kcal")}, ${of("active_kcal - 1", " AND active_kcal > 1")}, ${of("distance")} " +
            "FROM (${numbered(days.map { LocalDayWindow.bounds(it, zone) })} SELECT * FROM spans) ORDER BY i",
        null,
    ).use { c ->
        c.map {
            val summary = summaries[days[it.getInt(0)]]
            val kcal = it.int(2)
            DayCount(it.int(4), summary, DailyTotals.resolve(it.int(1), kcal, kcal?.let { _ -> it.int(3) ?: 0 }, summary?.toSummaryCounters()))
        }
    }
}

/** Each day's steps, settled as on its own page; null for a day with none recorded. */
fun HealthStore.dailySteps(days: List<LocalDate>, zone: ZoneId): List<Int?> = dayCounts(days, zone).map { it.activity.steps }

/** Only when and how fast the heart beat in [from, to): far lighter than whole [minutes] for a month. */
fun HealthStore.minuteHeartRates(from: Long, to: Long): HeartRates = minutesWith("hr", from, to).use { it.heartRates() }

/** Only when and how much the user walked in [from, to), oldest first. */
fun HealthStore.minuteSteps(from: Long, to: Long): List<Pair<Long, Int>> = minutesWith("steps", from, to).use { c -> c.map { it.getLong(0) to it.getInt(1) } }

/** The light and the movement of every minute in [from, to), oldest first, also of one that has neither: [LightMovement.measured] tells which of them count. */
fun HealthStore.lightMinutes(from: Long, to: Long): List<LightMovement.Minute> = readableDatabase.rawQuery(
    "SELECT ts, $LIGHT, $MOVEMENT, hr > 0, steps > 0 FROM minutes WHERE ts >= ? AND ts < ? ORDER BY ts",
    arrayOf(from.toString(), to.toString()),
).use { c -> c.map { LightMovement.Minute(it.getLong(0), it.getInt(1), it.getInt(2), it.getInt(3) != 0, it.getInt(4) != 0) } }

/** Whether any minute in [from, to) has light or movement: with the option off the band writes zeros in both. */
fun HealthStore.hasLightOrMovement(from: Long, to: Long): Boolean = readableDatabase.rawQuery(
    "SELECT 1 FROM minutes WHERE ts >= ? AND ts < ? AND ($LIGHT > 0 OR $MOVEMENT > 0) LIMIT 1", arrayOf(from.toString(), to.toString()),
).use { it.moveToFirst() }

private fun HealthStore.minutesWith(column: String, from: Long, to: Long) = readableDatabase.rawQuery(
    "SELECT ts, $column FROM minutes WHERE ts >= ? AND ts < ? AND $column > 0 ORDER BY ts",
    arrayOf(from.toString(), to.toString()),
)
