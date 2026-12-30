package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.airsense.AirSenseSettings
import club.touchtech.openmemeband.protocol.airsense.MaskKind
import club.touchtech.openmemeband.protocol.airsense.TherapyMode
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapDetail
import club.touchtech.openmemeband.protocol.cpap.CpapMinute
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.CpapStretch
import club.touchtech.openmemeband.protocol.cpap.CpapSummary
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.protocol.cpap.Spread
import club.touchtech.openmemeband.protocol.cpap.between
import java.time.LocalDate
import java.time.ZoneId

// The nights of the CPAP, as its maker's site or the CPAP itself tells them: never mixed with what the band recorded, and kept with the hours of
// the CPAP's own clock. One subject of [HealthStore], which holds the database itself.

/** In `deleted_records`, an evening of the CPAP by its day (days since 1970), and not a stretch of time as the other kinds are. */
private const val DELETED_CPAP = 3

/** Both in the order in which [readNights] and [write] take them. */
private const val NUMBERS = "usage_min, ahi, apneas, hypopneas, leak, mask_times, apnea_s, score, usage_score, leak_score, ahi_score, mask_score"
private const val EVENTS = "evening, machine, kind, start, end_ts, seconds"

private const val DAY_S = 86_400L

/** The columns of `cpap_days` that hold a [CpapDetail], in the order of [numbers]. */
private val DETAIL = listOf("obstructive", "central", "unclassified", "arousals", "cheyne_stokes") +
    listOf("leak", "mask", "inspiratory", "expiratory", "breaths", "volume", "ventilation").flatMap { listOf("${it}_median", "${it}_95", "${it}_max") }

private const val MINUTES = "ts, pressure, expiratory, leak, breaths, ventilation"
private const val SETTINGS = "applied, mode, least, greatest, first, relief, relief_in_ramp, ramp, ramp_by_itself, mask, climate_by_itself, humidity, tube"

/** A night as the CPAP itself told it. */
internal class CpapRead(
    val night: CpapNight,
    val detail: CpapDetail,
    /** The last time the mask came off, Unix seconds by the CPAP's clock, when the logs of the night were read too. Null when only what the CPAP added up of it was. */
    val readTo: Long?,
    /** The night minute by minute. Null when nobody asked. */
    val minutes: List<CpapMinute>?,
    /** By how many seconds the CPAP's clock was ahead of the phone's. Null when nobody knows what it was that night. */
    val ahead: Int?,
)

/**
 * The evenings that began in the days [from] to [to] (days since 1970), oldest first, each whole. The hours are the phone's where somebody knows
 * how far the clock of the CPAP was from it, and otherwise the CPAP's own, as all of them are with [asKept].
 */
private fun readNights(db: SQLiteDatabase, from: Long, to: Long, asKept: Boolean = false): List<CpapNight> {
    val days = arrayOf(from.toString(), to.toString())
    val ahead = if (asKept) emptyMap() else db.rawQuery("SELECT evening, ahead FROM cpap_days WHERE ahead != 0 AND evening BETWEEN ? AND ?", days)
        .use { c -> c.map { it.getLong(0) to it.getLong(1) } }.toMap()
    val breathing = HashMap<Long, ArrayList<BreathingEvent>>()
    val machine = HashMap<Long, ArrayList<MachineEvent>>()
    db.rawQuery("SELECT $EVENTS FROM cpap_events WHERE evening BETWEEN ? AND ? ORDER BY evening, machine, place", days).use { c ->
        while (c.moveToNext()) {
            val off = ahead[c.getLong(0)] ?: 0
            if (c.getInt(1) == 1) machine.getOrPut(c.getLong(0), ::ArrayList) += MachineEvent(c.getString(2), c.getLong(3) - off)
            else breathing.getOrPut(c.getLong(0), ::ArrayList) += BreathingEvent(c.getString(2), c.long(3)?.minus(off), c.long(4)?.minus(off), c.int(5))
        }
    }
    return db.rawQuery("SELECT evening, $NUMBERS, breathing_told, machine_told FROM cpap_nights WHERE evening BETWEEN ? AND ? ORDER BY evening", days).use { c ->
        c.map {
            val day = it.getLong(0)
            CpapNight(
                LocalDate.ofEpochDay(day), it.int(1), it.dbl(2), it.dbl(3), it.dbl(4), it.dbl(5), it.int(6), it.int(7), it.int(8), it.int(9), it.int(10), it.int(11), it.int(12),
                breathing = if (it.getInt(13) == 1) breathing[day].orEmpty() else null,
                machine = if (it.getInt(14) == 1) machine[day].orEmpty() else null,
            )
        }
    }
}

private fun write(db: SQLiteDatabase, night: CpapNight) {
    val day = night.evening.toEpochDay()
    remove(db, day, NIGHT_TABLES)
    db.execSQL(
        "INSERT INTO cpap_nights (evening, $NUMBERS, breathing_told, machine_told) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        arrayOf<Any?>(
            day, night.usageMinutes, night.ahi, night.apneas, night.hypopneas, night.leak, night.maskTimes, night.apneaSeconds, night.score, night.usageScore,
            night.leakScore, night.ahiScore, night.maskScore, if (night.breathing != null) 1 else 0, if (night.machine != null) 1 else 0,
        ),
    )
    fun event(machine: Int, place: Int, kind: String, start: Long?, end: Long?, seconds: Int?) = db.insertOrThrow(
        "cpap_events", null,
        ContentValues().apply {
            put("evening", day); put("machine", machine); put("place", place); put("kind", kind)
            putOrNull("start", start); putOrNull("end_ts", end); putOrNull("seconds", seconds)
        },
    )
    night.breathing.orEmpty().forEachIndexed { i, it -> event(0, i, it.name, it.start, it.end, it.seconds) }
    night.machine.orEmpty().forEachIndexed { i, it -> event(1, i, it.name, it.time, null, null) }
}

/** Where a night is, whoever told it, and where what only the CPAP itself tells of it is. */
private val NIGHT_TABLES = listOf("cpap_events", "cpap_nights")
private val OWN_TABLES = listOf("cpap_days", "cpap_minutes")

private fun remove(db: SQLiteDatabase, day: Long, tables: List<String> = NIGHT_TABLES + OWN_TABLES) = tables.forEach { db.delete(it, "evening = ?", arrayOf(day.toString())) }

/** Whether this answer about a night saw more of it than the [other], by more than the minute that either may have rounded. */
private fun CpapNight.sawMoreThan(other: CpapNight): Boolean = (usageMinutes ?: 0) > (other.usageMinutes ?: 0) + 1

/** This night, which the CPAP itself told, with the score that [other] brings from myAir and with what only that one knows. */
private fun CpapNight.scoredBy(other: CpapNight): CpapNight =
    copy(score = other.score, usageScore = other.usageScore, leakScore = other.leakScore, ahiScore = other.ahiScore, maskScore = other.maskScore).orElse(this).orElse(other)

/**
 * Keeps the [nights] with use that myAir told, but for those the person deleted. What a night already has stays where the new answer says nothing
 * of it, and what the CPAP itself told of it stays unless myAir saw more of that night. Returns how many came new or different; with none,
 * nobody is told that the store changed.
 */
internal fun HealthStore.putCpap(nights: List<CpapNight>): Int {
    var changed = 0
    tx { db ->
        val deleted = deleted(db)
        nights.filter { it.used && it.evening !in deleted }.forEach { night ->
            val day = night.evening.toEpochDay()
            val before = readNights(db, day, day, asKept = true).firstOrNull()
            val now = when {
                before == null -> night
                ownRow(db, day) == null -> night.orElse(before)
                before.sawMoreThan(night) -> before
                // The CPAP was read in the middle of the night. What it told then is of no use: the next visit reads all of it.
                night.sawMoreThan(before) -> night.also { remove(db, day, OWN_TABLES) }
                else -> before.scoredBy(night)
            }
            if (now != before) {
                write(db, now)
                changed++
            }
        }
    }
    if (changed > 0) notifyChanged()
    return changed
}

/** A row of `cpap_days`, without its evening. */
private data class OwnRow(val readTo: Long?, val ahead: Int?, val numbers: List<Double?>)

private fun ownRow(db: SQLiteDatabase, day: Long): OwnRow? =
    db.rawQuery("SELECT read_to, ahead, ${DETAIL.joinToString()} FROM cpap_days WHERE evening = ?", arrayOf(day.toString()))
        .use { c -> if (c.moveToFirst()) OwnRow(c.long(0), c.int(1), DETAIL.indices.map { c.dbl(it + 2) }) else null }

private fun CpapDetail.numbers(): List<Double?> = listOf(obstructive, central, unclassified, arousals, cheyneStokes) +
    listOf(leak, mask, inspiratory, expiratory, breaths, volume, ventilation).flatMap { listOf(it?.median, it?.most, it?.top) }

/**
 * Keeps the nights with use that the CPAP itself told, but for those the person deleted. Two answers about the whole of a night complete each
 * other, with the CPAP's own first. One that saw less of it than what is here already changes nothing, and one that saw more takes its place:
 * the events of half a night would look like all of them. Returns how many came new or different.
 */
internal fun HealthStore.putCpapRead(nights: List<CpapRead>): Int {
    var changed = 0
    tx { db ->
        val deleted = deleted(db)
        for (read in nights) {
            val night = read.night
            if (!night.used || night.evening in deleted) continue
            val day = night.evening.toEpochDay()
            val before = readNights(db, day, day, asKept = true).firstOrNull()
            if (before?.sawMoreThan(night) == true) continue
            val now = if (before == null || night.sawMoreThan(before)) night else night.orElse(before)
            val rowBefore = ownRow(db, day)
            val row = OwnRow(read.readTo ?: rowBefore?.readTo, read.ahead ?: rowBefore?.ahead, read.detail.numbers())
            val minutes = read.minutes?.takeIf { it != minutes(db, day) }
            if (now != before) write(db, now)
            if (row != rowBefore) db.execSQL(
                "INSERT OR REPLACE INTO cpap_days (evening, read_to, ahead, ${DETAIL.joinToString()}) VALUES (?, ?, ?, ${DETAIL.joinToString { "?" }})",
                arrayOf<Any?>(day, row.readTo, row.ahead, *row.numbers.toTypedArray()),
            )
            if (minutes != null) write(db, day, minutes)
            if (now != before || row != rowBefore || minutes != null) changed++
        }
    }
    if (changed > 0) notifyChanged()
    return changed
}

private fun minutes(db: SQLiteDatabase, day: Long): List<CpapMinute> = db.rawQuery("SELECT $MINUTES FROM cpap_minutes WHERE evening = ? ORDER BY ts", arrayOf(day.toString()))
    .use { c -> c.map { CpapMinute(it.getLong(0), it.dbl(1), it.dbl(2), it.dbl(3), it.dbl(4), it.dbl(5)) } }

private fun write(db: SQLiteDatabase, day: Long, minutes: List<CpapMinute>) {
    remove(db, day, listOf("cpap_minutes"))
    db.compileStatement("INSERT INTO cpap_minutes (evening, $MINUTES) VALUES (?, ?, ?, ?, ?, ?, ?)").use { insert ->
        for (minute in minutes) {
            insert.clearBindings()
            insert.bindLong(1, day)
            insert.bindLong(2, minute.time)
            listOf(minute.pressure, minute.expiratory, minute.leak, minute.breaths, minute.ventilation).forEachIndexed { i, it -> if (it != null) insert.bindDouble(i + 3, it) }
            insert.executeInsert()
        }
    }
}

/** What only the CPAP itself told of the night that began on [evening]. Null when it didn't. */
internal fun HealthStore.cpapDetail(evening: LocalDate): CpapDetail? {
    val numbers = ownRow(readableDatabase, evening.toEpochDay())?.numbers ?: return null
    fun spread(nth: Int) = numbers.subList(5 + nth * 3, 8 + nth * 3).let { (median, most, top) -> Spread(median, most, top) }.takeIf { it != Spread(null, null, null) }
    return CpapDetail(numbers[0], numbers[1], numbers[2], numbers[3], numbers[4], spread(0), spread(1), spread(2), spread(3), spread(4), spread(5), spread(6))
}

/** By how many seconds the CPAP's clock was ahead of the phone's that night. 0 when nobody knows, and the night is told by the CPAP's own. */
internal fun HealthStore.cpapAhead(evening: LocalDate): Int = ownRow(readableDatabase, evening.toEpochDay())?.ahead ?: 0

/** That night minute by minute, by the phone's clock where somebody knows how far the CPAP's was from it. Empty when nobody told. */
internal fun HealthStore.cpapMinutes(evening: LocalDate): List<CpapMinute> {
    val day = evening.toEpochDay()
    val ahead = cpapAhead(evening)
    return minutes(readableDatabase, day).map { it.copy(time = it.time - ahead) }
}

/** The evenings whose logs were read, each with the last time that the mask had come off by then, Unix seconds by the CPAP's clock. */
internal fun HealthStore.cpapReadTo(): Map<LocalDate, Long> = readableDatabase.rawQuery("SELECT evening, read_to FROM cpap_days WHERE read_to IS NOT NULL", null)
    .use { c -> c.map { LocalDate.ofEpochDay(it.getLong(0)) to it.getLong(1) } }.toMap()

/** Every change of how the CPAP was set, oldest first, by its own clock. */
internal fun HealthStore.cpapSettings(): List<AirSenseSettings> = settings(readableDatabase)

private fun settings(db: SQLiteDatabase): List<AirSenseSettings> = db.rawQuery("SELECT $SETTINGS FROM cpap_settings ORDER BY applied", null).use { c ->
    fun flag(column: Int) = c.int(column)?.let { it == 1 }
    c.map {
        AirSenseSettings(
            it.getLong(0), TherapyMode.entries.firstOrNull { mode -> mode.name == it.getString(1) }, it.dbl(2), it.dbl(3), it.dbl(4), it.dbl(5), flag(6), it.int(7), flag(8),
            MaskKind.entries.firstOrNull { mask -> mask.name == it.getString(9) }, flag(10), it.int(11), it.dbl(12),
        )
    }
}

/** Keeps the [changes] of how the CPAP was set. Returns how many came new or different. */
internal fun HealthStore.putCpapSettings(changes: List<AirSenseSettings>): Int {
    var changed = 0
    tx { db ->
        val before = settings(db).associateBy { it.applied }
        changes.filter { it != before[it.applied] }.forEach { change ->
            fun flag(value: Boolean?) = value?.let { if (it) 1 else 0 }
            db.execSQL(
                "INSERT OR REPLACE INTO cpap_settings ($SETTINGS) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any?>(
                    change.applied, change.mode?.name, change.least, change.greatest, change.first, change.relief, flag(change.reliefOnlyInRamp), change.ramp,
                    flag(change.rampByItself), change.mask?.name, flag(change.climateByItself), change.humidity, change.tube,
                ),
            )
            changed++
        }
    }
    if (changed > 0) notifyChanged()
    return changed
}

/** The evenings whose night the person deleted. */
internal fun HealthStore.deletedCpap(): Set<LocalDate> = deleted(readableDatabase)

private fun deleted(db: SQLiteDatabase): Set<LocalDate> =
    db.rawQuery("SELECT start FROM deleted_records WHERE kind = $DELETED_CPAP", null).use { c -> c.map { LocalDate.ofEpochDay(it.getLong(0)) } }.toSet()

/** The nights that began on the evenings [from] to [to], oldest first, each with its events. */
internal fun HealthStore.cpapNights(from: LocalDate, to: LocalDate): List<CpapNight> = readNights(readableDatabase, from.toEpochDay(), to.toEpochDay())

/** Every night, the newest first, with no more than a list says of it: after years there are thousands, and their events are many times that. */
internal fun HealthStore.cpapSummaries(): List<CpapSummary> =
    readableDatabase.rawQuery("SELECT evening, usage_min, ahi FROM cpap_nights ORDER BY evening DESC", null)
        .use { c -> c.map { CpapSummary(LocalDate.ofEpochDay(it.getLong(0)), it.int(1), it.dbl(2)) } }

/** The last evening there is a night of. */
internal fun HealthStore.newestCpap(): LocalDate? =
    readableDatabase.rawQuery("SELECT MAX(evening) FROM cpap_nights", null).use { c -> if (c.moveToFirst()) c.long(0)?.let(LocalDate::ofEpochDay) else null }

/** The nights that can touch [from] to [to], Unix seconds: the evening before, and a day more on each side for whatever time zone it was in. */
private fun nightsAround(db: SQLiteDatabase, from: Long, to: Long) = readNights(db, Math.floorDiv(from, DAY_S) - 2, Math.floorDiv(to, DAY_S) + 1)

/** Each event and each time the mask was on between two moments, Unix seconds by the CPAP's clock, whichever evening they belong to. */
internal fun HealthStore.cpapBetween(from: Long, to: Long): CpapStretch = nightsAround(readableDatabase, from, to).between(from, to)

/** The nights that began from [from] to [to], Unix seconds. One that never said when it began is taken as from 22:00 of its evening. */
private fun nightsBegun(db: SQLiteDatabase, from: Long, to: Long) =
    nightsAround(db, from, to).filter { (it.began ?: it.evening.atTime(22, 0).atZone(ZoneId.systemDefault()).toEpochSecond()) in from..to }

/** How many nights [deleteCpapRange] would delete. */
internal fun HealthStore.countCpapRange(from: Long, to: Long): Int = nightsBegun(readableDatabase, from, to).size

/** Deletes the nights that began from [from] to [to], Unix seconds, and remembers them, so that the next reading of myAir doesn't bring them back. */
internal fun HealthStore.deleteCpapRange(from: Long, to: Long): Int {
    var deleted = 0
    tx { db ->
        nightsBegun(db, from, to).forEach { night ->
            val day = night.evening.toEpochDay()
            remove(db, day)
            db.execSQL("INSERT OR REPLACE INTO deleted_records (kind, start, end_ts) VALUES ($DELETED_CPAP, ?, ?)", arrayOf<Any>(day, day))
            deleted++
        }
    }
    if (deleted > 0) notifyChanged()
    return deleted
}

/**
 * Leaves nothing of the CPAP here, not even which nights were deleted: a new sign-in brings all that myAir still has, and a new pairing all that
 * the CPAP does. Returns how many nights went.
 */
internal fun HealthStore.forgetCpap(): Int {
    var nights = 0
    var rest = 0
    tx { db ->
        nights = db.delete("cpap_nights", "1", null)
        rest = (OWN_TABLES + "cpap_settings").sumOf { db.delete(it, "1", null) }
        db.delete("cpap_events", null, null)
        db.delete("deleted_records", "kind = $DELETED_CPAP", null)
    }
    if (nights + rest > 0) notifyChanged()
    return nights
}
