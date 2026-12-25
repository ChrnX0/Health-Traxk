package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.CpapStretch
import club.touchtech.openmemeband.protocol.cpap.CpapSummary
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.protocol.cpap.between
import java.time.LocalDate
import java.time.ZoneId

// The nights of the CPAP, as its maker's site tells them: never mixed with what the band recorded, and with the hours of the CPAP's own
// clock. One subject of [HealthStore], which holds the database itself.

/** In `deleted_records`, an evening of the CPAP by its day (days since 1970), and not a stretch of time as the other kinds are. */
private const val DELETED_CPAP = 3

/** Both in the order in which [readNights] and [write] take them. */
private const val NUMBERS = "usage_min, ahi, apneas, hypopneas, leak, mask_times, apnea_s, score, usage_score, leak_score, ahi_score, mask_score"
private const val EVENTS = "evening, machine, kind, start, end_ts, seconds"

private const val DAY_S = 86_400L

/** The evenings that began in the days [from] to [to] (days since 1970), oldest first, each whole. */
private fun readNights(db: SQLiteDatabase, from: Long, to: Long): List<CpapNight> {
    val days = arrayOf(from.toString(), to.toString())
    val breathing = HashMap<Long, ArrayList<BreathingEvent>>()
    val machine = HashMap<Long, ArrayList<MachineEvent>>()
    db.rawQuery("SELECT $EVENTS FROM cpap_events WHERE evening BETWEEN ? AND ? ORDER BY evening, machine, place", days).use { c ->
        while (c.moveToNext()) {
            if (c.getInt(1) == 1) machine.getOrPut(c.getLong(0), ::ArrayList) += MachineEvent(c.getString(2), c.getLong(3))
            else breathing.getOrPut(c.getLong(0), ::ArrayList) += BreathingEvent(c.getString(2), c.long(3), c.long(4), c.int(5))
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
    remove(db, day)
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

private fun remove(db: SQLiteDatabase, day: Long) = listOf("cpap_events", "cpap_nights").forEach { db.delete(it, "evening = ?", arrayOf(day.toString())) }

/**
 * Keeps the [nights] with use, but for those the person deleted. What a night already has stays where the new answer says nothing of it.
 * Returns how many came new or different; with none, nobody is told that the store changed.
 */
internal fun HealthStore.putCpap(nights: List<CpapNight>): Int {
    var changed = 0
    tx { db ->
        val deleted = deleted(db)
        nights.filter { it.used && it.evening !in deleted }.forEach { night ->
            val day = night.evening.toEpochDay()
            val before = readNights(db, day, day).firstOrNull()
            val now = before?.let(night::orElse) ?: night
            if (now != before) {
                write(db, now)
                changed++
            }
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

/** Leaves nothing of the CPAP here, not even which nights were deleted: a new sign-in brings all that myAir still has. */
internal fun HealthStore.forgetCpap(): Int {
    var gone = 0
    tx { db ->
        gone = db.delete("cpap_nights", "1", null)
        db.delete("cpap_events", null, null)
        db.delete("deleted_records", "kind = $DELETED_CPAP", null)
    }
    if (gone > 0) notifyChanged()
    return gone
}
