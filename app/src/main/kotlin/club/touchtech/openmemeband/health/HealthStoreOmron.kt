package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs

// What the person's own scale and blood pressure monitor measured, read from the devices themselves: never mixed with what the band recorded.
// One subject of [HealthStore], which holds the database itself.

/**
 * A measurement as this phone keeps it. [id] is the hour on the device's clock, on a scale with its own count beside it: this way the same one
 * read twice is one, wherever the phone is by then. [tz] is seconds from UTC.
 */
internal data class OwnReading<out T : OmronReading>(val id: Long, val at: Long, val tz: Int, val reading: T)

/** Whose a measurement is: the device that it came from, by a mark that says nothing of it, and which of its people, counted from zero. */
internal data class OmronOwner(val device: String, val person: Int)

/** The device counts its people from one. */
private val OmronOwner.shown: Int get() = person + 1

private val OmronModel.table: String get() = if (this == OmronModel.SCALE) "body_readings" else "pressure_readings"

/** In `deleted_records`, a measurement of each device by its id, and not a stretch of time as most kinds are. */
private val OmronModel.deleted: Int get() = if (this == OmronModel.SCALE) 4 else 5

private val OmronReading.model: OmronModel get() = if (this is BodyReading) OmronModel.SCALE else OmronModel.PRESSURE

private val OmronReading.id: Long get() = at.toEpochSecond(ZoneOffset.UTC).let { if (this is BodyReading) it shl 16 or number.toLong() else it }

private fun clock(seconds: Long): LocalDateTime = LocalDateTime.ofEpochSecond(seconds, 0, ZoneOffset.UTC)

private fun ContentValues.put(reading: OmronReading) = when (reading) {
    is BodyReading -> {
        put("number", reading.number)
        put("kg", reading.kg)
        put("fat", reading.fat)
        put("muscle", reading.muscle)
        put("visceral", reading.visceral)
        put("bmr", reading.bmr)
        put("bmi", reading.bmi)
    }
    is PressureReading -> {
        put("systolic", reading.systolic)
        put("diastolic", reading.diastolic)
        put("pulse", reading.pulse)
        put("moved", reading.moved)
        put("irregular", reading.irregular)
        put("cuff_well", reading.cuffWell)
        put("wrist_well", reading.wristWell)
    }
}

/**
 * Keeps those of the [records], all of one [owner], that aren't here yet, but for what the person deleted. The devices know no time zone, so
 * their hours are taken as those of [zone]. Returns how many came new; with none, nobody is told that the store changed.
 */
internal fun HealthStore.putOmron(records: List<OmronRecord>, owner: OmronOwner, zone: ZoneId = ZoneId.systemDefault()): Int {
    var new = 0
    tx { db ->
        val deleted = OmronModel.entries.associateWith { model ->
            db.rawQuery("SELECT start FROM deleted_records WHERE kind = ${model.deleted}", null).use { c -> c.map { it.getLong(0) } }.toSet()
        }
        records.filter { it.reading.id !in deleted.getValue(it.reading.model) }.forEach { record ->
            val time = record.reading.at.atZone(zone)
            val values = ContentValues().apply {
                put("id", record.reading.id)
                put("at", time.toEpochSecond())
                put("tz", time.offset.totalSeconds)
                put(record.reading)
                put("device", owner.device)
                put("person", owner.shown)
                put("raw", record.bytes.toHexString())
            }
            if (db.insertWithOnConflict(record.reading.model.table, null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L) new++
        }
    }
    if (new > 0) notifyChanged()
    return new
}

private fun HealthStore.readings(model: OmronModel, columns: String, from: Long, to: Long, limit: Int, and: String = "") = readableDatabase.rawQuery(
    "SELECT id, at, tz, $columns FROM ${model.table} WHERE at >= ? AND at < ? $and ORDER BY at DESC, id DESC LIMIT ?",
    arrayOf(from.toString(), to.toString(), limit.toString()),
)

/** What the scale measured from [from] until [to], newest first. */
internal fun HealthStore.bodyReadings(from: Long, to: Long, limit: Int = Int.MAX_VALUE): List<OwnReading<BodyReading>> =
    readings(OmronModel.SCALE, "kg, fat, muscle, visceral, bmr, bmi, number", from, to, limit).use { c ->
        c.map {
            val id = it.getLong(0)
            OwnReading(id, it.getLong(1), it.getInt(2), BodyReading(clock(id shr 16), it.getDouble(3), it.dbl(4), it.dbl(5), it.int(6), it.int(7), it.dbl(8), it.getInt(9)))
        }
    }

/** What the monitor measured from [from] until [to], newest first. */
internal fun HealthStore.pressureReadings(from: Long, to: Long, limit: Int = Int.MAX_VALUE): List<OwnReading<PressureReading>> =
    readings(OmronModel.PRESSURE, "systolic, diastolic, pulse, moved, irregular, cuff_well, wrist_well", from, to, limit).use { c ->
        c.map {
            val id = it.getLong(0)
            fun yes(column: Int) = it.getInt(column) == 1
            OwnReading(id, it.getLong(1), it.getInt(2), PressureReading(clock(id), it.getInt(3), it.getInt(4), it.getInt(5), yes(6), yes(7), yes(8), yes(9)))
        }
    }

/**
 * What a device goes by where another app goes by its package: no package can have a colon. It is saved with the weight, in the settings and their
 * copies, so it stays as it is.
 */
internal val OmronModel.source: String get() = if (this == OmronModel.SCALE) "omron:scale" else "omron:monitor"

/** The own device that [source] stands for, or null when that is another app. */
internal fun omronSource(source: String?): OmronModel? = OmronModel.entries.firstOrNull { it.source == source }

/**
 * Where a measure that other apps tell too is kept: its column, of a pair that of the second number, the pulse that goes with it, and what the device warned
 * about, as [ExternalRow] tells them. Two numbers of the same moment are one when less than [near] apart: half of the smallest difference that the device
 * tells, but for the weight, which it keeps in twentieths of a kilo and shows in tenths.
 */
private class OwnKind(
    val model: OmronModel, val near: Double, value: String, second: String = "NULL", pulse: String = "NULL", badlyTaken: String = "0", irregular: String = "0",
) {
    val columns = "$value, $second, $pulse, $badlyTaken, $irregular"
    val there = "AND $value IS NOT NULL"
}

/** By the keys of [ExternalKinds]. */
private val OWN_KINDS = mapOf(
    "weight" to OwnKind(OmronModel.SCALE, 0.075, "kg"),
    "body_fat" to OwnKind(OmronModel.SCALE, 0.05, "fat"),
    "bmr" to OwnKind(OmronModel.SCALE, 0.5, "bmr"),
    "pressure" to OwnKind(OmronModel.PRESSURE, 0.5, "systolic", "diastolic", "pulse", "moved OR NOT cuff_well OR NOT wrist_well", "irregular"),
)

/** What it measures that other apps tell too, by the keys of [ExternalKinds]. The first is what it is bought for. */
internal val OmronModel.kinds: List<String> get() = OWN_KINDS.filterValues { it.model == this }.keys.toList()

/** What the own devices measured of [kind] from [from] until [to], newest first, in the form of other apps' records and without what they couldn't tell. */
internal fun HealthStore.ownRows(kind: String, from: Long, to: Long, limit: Int = Int.MAX_VALUE): List<ExternalRow> {
    val own = OWN_KINDS[kind] ?: return emptyList()
    return readings(own.model, own.columns, from, to, limit, own.there).use { c ->
        c.map {
            fun yes(column: Int) = it.getInt(column) == 1
            ExternalRow(it.getString(0), kind, it.getLong(1), it.getLong(1), it.getInt(2), it.getDouble(3), it.dbl(4), it.dbl(5), null, own.model.source, yes(6), yes(7))
        }
    }
}

/**
 * What was measured of one [kind], to know one of them again when somebody else tells it: another app may round the number and leave out the seconds. What the
 * same one tells twice was measured twice.
 */
internal class Measurements(kind: String, rows: List<ExternalRow> = emptyList()) {
    private val near = OWN_KINDS[kind]?.near ?: 0.0
    private val minutes = rows.groupByTo(HashMap()) { it.start / 60 }

    fun add(row: ExternalRow) {
        minutes.getOrPut(row.start / 60) { mutableListOf() } += row
    }

    operator fun contains(row: ExternalRow): Boolean = (row.start / 60).let { it - 1..it + 1 }.any { minute -> minutes[minute].orEmpty().any { same(it, row) } }

    private fun same(one: ExternalRow, other: ExternalRow) =
        one.app != other.app && abs(one.start - other.start) < 60 && abs(one.value - other.value) < near && abs((one.value2 ?: 0.0) - (other.value2 ?: 0.0)) < near
}

/** Each measurement once: what an own device told this phone itself, before what other apps have, and of two of those the one that comes first here. */
internal fun List<ExternalRow>.once(kind: String): List<ExternalRow> {
    val told = Measurements(kind)
    val again = sortedBy { omronSource(it.app) == null }.filterTo(HashSet()) { row -> (row in told).also { if (!it) told.add(row) } }
    return if (again.isEmpty()) this else filter { it !in again }
}

/** Deletes those that [where] finds and remembers them, so that the next reading of the device doesn't bring them back. */
private fun delete(db: SQLiteDatabase, model: OmronModel, where: String, vararg args: Long): Int {
    val values = args.map(Long::toString).toTypedArray()
    db.execSQL("INSERT OR REPLACE INTO deleted_records (kind, start, end_ts) SELECT ${model.deleted}, id, at FROM ${model.table} WHERE $where", values)
    return db.delete(model.table, where, values)
}

/** Deletes one, as when the scale took somebody else for the person. */
internal fun HealthStore.deleteOmron(model: OmronModel, id: Long) {
    var deleted = 0
    tx { deleted = delete(it, model, "id = ?", id) }
    if (deleted > 0) notifyChanged()
}

private const val IN_RANGE = "at >= ? AND at <= ?"

/** How many measurements of one of them are here. */
internal fun HealthStore.countOmron(model: OmronModel): Int =
    readableDatabase.rawQuery("SELECT COUNT(*) FROM ${model.table}", null).use { it.moveToFirst(); it.getInt(0) }

/** How many measurements of both devices [deleteOmronRange] would delete. */
internal fun HealthStore.countOmronRange(from: Long, to: Long): Int = OmronModel.entries.sumOf { model ->
    readableDatabase.rawQuery("SELECT COUNT(*) FROM ${model.table} WHERE $IN_RANGE", arrayOf(from.toString(), to.toString())).use { it.moveToFirst(); it.getInt(0) }
}

/** Deletes what both devices measured from [from] to [to], Unix seconds. */
internal fun HealthStore.deleteOmronRange(from: Long, to: Long): Int {
    var deleted = 0
    tx { db -> deleted = OmronModel.entries.sumOf { delete(db, it, IN_RANGE, from, to) } }
    if (deleted > 0) notifyChanged()
    return deleted
}

private const val OF_OTHERS = "device = ? AND person != ?"

/** How many measurements of other people on the [owner]'s device are here. Any at all, and somebody else was picked on it before. */
internal fun HealthStore.countOmronOfOthers(model: OmronModel, owner: OmronOwner): Int =
    readableDatabase.rawQuery("SELECT COUNT(*) FROM ${model.table} WHERE $OF_OTHERS", arrayOf(owner.device, owner.shown.toString())).use { it.moveToFirst(); it.getInt(0) }

/** Takes those out. They aren't remembered as deleted: if that was the mistake, the device still has them. */
internal fun HealthStore.forgetOmronOfOthers(model: OmronModel, owner: OmronOwner): Int {
    var gone = 0
    tx { gone = it.delete(model.table, OF_OTHERS, arrayOf(owner.device, owner.shown.toString())) }
    if (gone > 0) notifyChanged()
    return gone
}
