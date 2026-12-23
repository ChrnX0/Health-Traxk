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
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.ManualSample
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.update

// Minutes, daily summaries and spot readings.
// One subject of [HealthStore], which holds the database itself.

/** The minute columns no screen reads yet, in the order [extras] gives their values. */
internal val EXTRA_COLUMNS = listOf("light", "body_momentum", "activity_type", "sport_type", "energy_state", "energy_change", "hr_before_abnormal")

private fun MinuteSample.extras(): List<Int?> = listOf(light, bodyMomentum, activityType, sportType, energyState, energyChange, hrBeforeAbnormal)

private fun setExtras(first: Int) = EXTRA_COLUMNS.withIndex().joinToString { (i, column) -> "$column = COALESCE(?${first + i}, $column)" }

private fun SQLiteStatement.bindOrNull(index: Int, value: Int?) = if (value == null) bindNull(index) else bindLong(index, value.toLong())

/** ?1 time, ?2 zone, ?3.. the band's values. In an UPDATE the right-hand sides see the row as it was. */
private val MINUTE_UPDATE = "UPDATE minutes SET tz = ?2, steps = COALESCE(?3, steps), distance = COALESCE(?4, distance), " +
    "active_kcal = COALESCE(?5, active_kcal), total_kcal = COALESCE(?6, total_kcal), " +
    "hr = COALESCE(?7, hr), spo2 = COALESCE(?8, spo2), stress = COALESCE(?9, stress), " +
    "energy = COALESCE(?10, energy), intensity = COALESCE(?11, intensity), abnormal = COALESCE(?12, abnormal), ${setExtras(13)}, " +
    "hr_origin = CASE WHEN ?7 IS NULL AND hr IS NOT NULL THEN hr_origin ELSE $ORIGIN_BAND END, " +
    "spo2_origin = CASE WHEN ?8 IS NULL AND spo2 IS NOT NULL THEN spo2_origin ELSE $ORIGIN_BAND END, " +
    "stress_origin = CASE WHEN ?9 IS NULL AND stress IS NOT NULL THEN stress_origin ELSE $ORIGIN_BAND END WHERE ts = ?1"

private fun readingOrigin(value: Int): ReadingOrigin = when (value) {
    ORIGIN_BAND -> ReadingOrigin.BAND
    ORIGIN_IMPORT -> ReadingOrigin.MI_FITNESS
    else -> ReadingOrigin.UNKNOWN
}

/**
 * Stores the band's minutes. A value the band sends replaces what was there; a field it left empty
 * keeps what an import filled in, together with that reading's origin.
 */
fun HealthStore.putMinutes(tz: Int, samples: List<MinuteSample>) = tx { db ->
    db.compileStatement("INSERT OR IGNORE INTO minutes (ts, tz) VALUES (?, ?)").use { insert ->
        db.compileStatement(MINUTE_UPDATE).use { update ->
            samples.forEach { s ->
                insert.bindLong(1, s.time)
                insert.bindLong(2, tz.toLong())
                insert.executeInsert()
                val values = listOf(
                    s.steps, s.distanceM, s.activeKcal, s.totalKcal, s.heartRate, s.spo2, s.stress, s.bodyEnergy, s.intensity,
                    s.abnormalHr?.let { if (it) 1 else 0 },
                ) + s.extras()
                update.bindLong(1, s.time)
                update.bindLong(2, tz.toLong())
                values.forEachIndexed { i, v -> update.bindOrNull(i + 3, v) }
                update.executeUpdateDelete()
            }
        }
    }
}

/**
 * Fills the schema-9 columns of minutes already stored. It adds no minute and leaves every other column alone,
 * so what an import filled in or the user deleted stays as it is. Returns how many minutes were filled.
 */
fun HealthStore.backfillMinuteExtras(samples: List<MinuteSample>): Int {
    var filled = 0
    tx { db ->
        db.compileStatement("UPDATE minutes SET ${setExtras(2)} WHERE ts = ?1").use { update ->
            samples.forEach { s ->
                val extras = s.extras()
                if (extras.all { it == null }) return@forEach
                update.bindLong(1, s.time)
                extras.forEachIndexed { i, v -> update.bindOrNull(i + 2, v) }
                filled += update.executeUpdateDelete()
            }
        }
    }
    return filled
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
    val maxHrTime: Long?,
    val minHrTime: Long?,
    val maxSpo2Time: Long?,
    val minSpo2Time: Long?,
)

private fun existingSummary(db: SQLiteDatabase, ts: Long): ExistingSummary? = db.rawQuery(
    "SELECT steps, active_kcal, total_kcal, resting_hr, max_hr, min_hr, avg_hr, avg_stress, max_stress, min_stress, " +
        "standing_mask, max_spo2, min_spo2, avg_spo2, vitality_total, vitality_today, load_day, load_week, " +
        "recovery_hours, updated_at, load_level, vitality_low, vitality_medium, vitality_high, vitality_suggest_type, " +
        "vitality_suggest_min, fitness_status, fitness_level, fatigue_level, training_stress, " +
        "steps_offset, steps_band, kcal_offset, kcal_band, max_hr_ts, min_hr_ts, max_spo2_ts, min_spo2_ts FROM summaries WHERE ts = ?",
    arrayOf(ts.toString()),
).use { c ->
    if (!c.moveToFirst()) return@use null
    ExistingSummary(
        steps = c.int(0), activeKcal = c.int(1), totalKcal = c.int(2), restingHr = c.int(3),
        maxHr = c.int(4), minHr = c.int(5), avgHr = c.int(6), avgStress = c.int(7),
        maxStress = c.int(8), minStress = c.int(9), standingMask = c.int(10), maxSpo2 = c.int(11),
        minSpo2 = c.int(12), avgSpo2 = c.int(13), vitalityTotal = c.int(14), vitalityToday = c.int(15),
        loadDay = c.int(16), loadWeek = c.int(17), recoveryHours = c.int(18),
        updatedAt = c.long(19), loadLevel = c.int(20),
        vitalityLow = c.int(21), vitalityMedium = c.int(22), vitalityHigh = c.int(23),
        vitalitySuggestType = c.int(24), vitalitySuggestMin = c.int(25), fitnessStatus = c.int(26),
        fitnessLevel = c.int(27), fatigueLevel = c.int(28), trainingStress = c.int(29),
        stepsOffset = c.int(30) ?: 0, stepsBand = c.int(31), kcalOffset = c.int(32) ?: 0, kcalBand = c.int(33),
        maxHrTime = c.long(34), minHrTime = c.long(35), maxSpo2Time = c.long(36), minSpo2Time = c.long(37),
    )
}

/** When the extreme [kept] happened: as the copy of the day it came from says, the new one first when both have it. */
private fun timeOf(kept: Int?, new: Int?, newTime: Long?, old: Int?, oldTime: Long?): Long? = when {
    kept == null -> null
    kept == new && newTime != null -> newTime
    kept == old -> oldTime
    else -> null
}

/** [receivedAt] is when this copy came off the band (Unix s): the time its recovery hours are "as of". */
fun HealthStore.putSummary(s: DailySummary, receivedAt: Long) = tx { db ->
    // An import made in another zone dated this same day at another midnight: the band's row takes it over.
    summaryRow(db, dayOf(s.time, s.zoneOffsetSeconds))?.takeIf { it.imported && it.ts != s.time }?.let {
        db.execSQL("UPDATE OR IGNORE summaries SET ts = ?, tz = ? WHERE ts = ?", arrayOf<Any>(s.time, s.zoneOffsetSeconds, it.ts))
    }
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
            // Only an import filled this day so far. The band's copy of it can be partial, so the larger count stays.
            steps = listOfNotNull(newSteps, old?.steps).maxOrNull(),
            activeKcal = listOfNotNull(newKcal, old?.activeKcal).maxOrNull(),
            stepsOffset = 0,
            stepsBand = newSteps,
            kcalOffset = 0,
            kcalBand = newKcal,
            reset = false,
        )
    }
    val newStandingMask = s.standingMask
    val standingMask = when {
        old?.standingMask != null && newStandingMask != null -> when {
            // An import only knows how many hours, kept as the first ones of the day: adding them to the band's would count twice.
            onlyCounted(old.standingMask) -> maxOf(newStandingMask, old.standingMask, compareBy(Integer::bitCount))
            else -> old.standingMask or newStandingMask
        }
        else -> newStandingMask ?: old?.standingMask
    }
    fun keepMax(a: Int?, b: Int?) = listOfNotNull(a?.takeIf { it > 0 }, b?.takeIf { it > 0 }).maxOrNull() ?: b ?: a
    fun keepMin(a: Int?, b: Int?) = listOfNotNull(a?.takeIf { it > 0 }, b?.takeIf { it > 0 }).minOrNull() ?: b ?: a
    val maxHr = keepMax(old?.maxHr, s.maxHr)
    val minHr = keepMin(old?.minHr, s.minHr)
    val maxSpo2 = keepMax(old?.maxSpo2, s.maxSpo2)
    val minSpo2 = keepMin(old?.minSpo2, s.minSpo2)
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
            putOrNull("max_hr", maxHr)
            putOrNull("max_hr_ts", timeOf(maxHr, s.maxHr, s.maxHrTime, old?.maxHr, old?.maxHrTime))
            putOrNull("min_hr", minHr)
            putOrNull("min_hr_ts", timeOf(minHr, s.minHr, s.minHrTime, old?.minHr, old?.minHrTime))
            putOrNull("avg_hr", s.avgHr ?: old?.avgHr)
            putOrNull("avg_stress", s.avgStress ?: old?.avgStress)
            putOrNull("max_stress", keepMax(old?.maxStress, s.maxStress))
            putOrNull("min_stress", keepMin(old?.minStress, s.minStress))
            putOrNull("standing_mask", standingMask)
            putOrNull("max_spo2", maxSpo2)
            putOrNull("max_spo2_ts", timeOf(maxSpo2, s.maxSpo2, s.maxSpo2Time, old?.maxSpo2, old?.maxSpo2Time))
            putOrNull("min_spo2", minSpo2)
            putOrNull("min_spo2_ts", timeOf(minSpo2, s.minSpo2, s.minSpo2Time, old?.minSpo2, old?.minSpo2Time))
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

/** The newest minute with a heart rate or steps: until when the band's readings are here. */
fun HealthStore.lastReading(): Long? = readableDatabase.rawQuery("SELECT ts FROM minutes WHERE hr > 0 OR steps > 0 ORDER BY ts DESC LIMIT 1", null)
    .use { c -> c.map { it.getLong(0) }.firstOrNull() }

/** The summary whose day starts in [from, to). */
fun HealthStore.summary(from: Long, to: Long): Summary? = readableDatabase.rawQuery(
    "SELECT ts, tz, steps, active_kcal, total_kcal, resting_hr, max_hr, min_hr, avg_hr, avg_stress, standing_mask, avg_spo2, " +
        "vitality_total, vitality_today, load_day, load_week, load_level, recovery_hours, updated_at, vitality_low, vitality_medium, " +
        "vitality_high, steps_offset, steps_band, kcal_offset, kcal_band, max_hr_ts, min_hr_ts, min_spo2, min_spo2_ts, max_stress, min_stress " +
        "FROM summaries WHERE ts >= ? AND ts < ? ORDER BY ts DESC LIMIT 1",
    arrayOf(from.toString(), to.toString()),
).use { c ->
    c.map {
        Summary(
            it.getLong(0), it.getInt(1), it.int(2), it.int(3), it.int(4), it.int(5), it.int(6), it.int(7), it.int(8), it.int(9),
            it.int(10)?.let(Integer::bitCount), it.int(11), it.int(12), it.int(13), it.int(14), it.int(15), it.int(16), it.int(17),
            if (it.isNull(18)) null else it.getLong(18), it.int(19), it.int(20), it.int(21),
            it.int(22) ?: 0, it.int(23), it.int(24) ?: 0, it.int(25),
            it.long(26), it.long(27), it.int(28), it.long(29), it.int(30), it.int(31), standingMask = it.int(10),
        )
    }.firstOrNull()
}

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
private fun reach(first: LocalDate, last: LocalDate) =
    (first.toEpochDay() * 86_400 - 17 * 3600L).toString() to (last.toEpochDay() * 86_400 + 16 * 3600L).toString()

/** Where a day's summary is stored; [imported] when no band file filled it in. */
internal class SummaryRow(val ts: Long, val imported: Boolean)

/**
 * The row of [day], whatever zone it was recorded in. A trip can leave two for one date: the band's comes first,
 * then the one it last wrote.
 */
internal fun summaryRow(db: SQLiteDatabase, day: LocalDate): SummaryRow? {
    val (from, to) = reach(day, day)
    return db.rawQuery("SELECT ts, tz, updated_at IS NULL FROM summaries WHERE ts >= ? AND ts < ? ORDER BY $BEST_FIRST", arrayOf(from, to)).use { c ->
        c.map { dayOf(it.getLong(0), it.getInt(1)) to SummaryRow(it.getLong(0), it.getInt(2) == 1) }
    }.firstOrNull { it.first == day }?.second
}

private const val BEST_FIRST = "updated_at IS NULL, updated_at DESC, ts DESC"

/** The summary of [day], whatever zone it was recorded in. */
fun HealthStore.summary(day: LocalDate): Summary? = summaryRow(readableDatabase, day)?.let { summary(it.ts, it.ts + 1) }

/** The summaries of the days that start in [from, to), one for each date, oldest first. */
fun HealthStore.summaries(from: Long, to: Long): List<Summary> =
    readableDatabase.rawQuery("SELECT ts, tz FROM summaries WHERE ts >= ? AND ts < ? ORDER BY ts", arrayOf(from.toString(), to.toString()))
        .use { c -> c.map { dayOf(it.getLong(0), it.getInt(1)) } }
        .distinct().mapNotNull(::summary)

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
        arrayOf(from, to),
    ).use { c -> c.map { RestingDay(dayOf(it.getLong(0), it.getInt(1)), it.getInt(2), it.getInt(3) == 1) } }
        .filter { it.day in first..last }
        .distinctBy { it.day }.sortedBy { it.day }
}

fun HealthStore.manual(from: Long, to: Long): List<Manual> = readableDatabase.rawQuery(
    "SELECT ts, kind, value, value2, origin FROM manual WHERE ts >= ? AND ts < ? ORDER BY ts",
    arrayOf(from.toString(), to.toString()),
).use { c -> c.map { Manual(it.getLong(0), ManualKind.entries[it.getInt(1)], it.getInt(2), it.int(3), readingOrigin(it.getInt(4))) } }

/**
 * The averages also count what was measured by hand, as the day's and the week's pages do: it can be all the oxygen a day has.
 */
fun HealthStore.aggregate(from: Long, to: Long): Aggregate = readableDatabase.rawQuery(
    "SELECT SUM(steps), COUNT(steps), SUM(active_kcal), COUNT(active_kcal), " +
        "SUM(CASE WHEN active_kcal > 1 THEN active_kcal - 1 ELSE 0 END), " +
        "SUM(distance), COUNT(distance), AVG(hr), AVG(stress), AVG(spo2) " +
        "FROM (SELECT steps, active_kcal, distance, hr, stress, spo2 FROM minutes WHERE ts >= ?1 AND ts < ?2 UNION ALL " +
        "SELECT NULL, NULL, NULL, ${byHand(ManualKind.HEART_RATE)}, ${byHand(ManualKind.STRESS)}, ${byHand(ManualKind.SPO2)} " +
        "FROM manual WHERE ts >= ?1 AND ts < ?2)",
    arrayOf(from.toString(), to.toString()),
).use { c ->
    c.moveToFirst()
    fun sum(i: Int) = if (c.getInt(i + 1) > 0) c.getInt(i) else null
    fun avg(i: Int) = if (c.isNull(i)) null else Math.round(c.getDouble(i)).toInt()
    val kcalFloor = if (c.getInt(3) > 0) c.getInt(4) else null
    Aggregate(sum(0), sum(2), kcalFloor, sum(5), avg(7), avg(8), avg(9))
}

private fun byHand(kind: ManualKind) = "CASE kind WHEN ${kind.ordinal} THEN value END"

/** Each day's steps, settled as on its own page; null for a day with none recorded. */
fun HealthStore.dailySteps(days: List<LocalDate>, zone: ZoneId): List<Int?> = days.map { day ->
    val (start, end) = LocalDayWindow.bounds(day, zone)
    val m = aggregate(start, end)
    DailyTotals.resolve(m.steps, m.activeKcal, m.activeKcalFloor, summary(day)?.toSummaryCounters()).steps
}

/** Only when and how fast the heart beat in [from, to), oldest first: far lighter than whole [minutes] for a month. */
fun HealthStore.minuteHeartRates(from: Long, to: Long): List<Pair<Long, Int>> = readableDatabase.rawQuery(
    "SELECT ts, hr FROM minutes WHERE ts >= ? AND ts < ? AND hr > 0 ORDER BY ts",
    arrayOf(from.toString(), to.toString()),
).use { c -> c.map { it.getLong(0) to it.getInt(1) } }
