package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.activity.BandUse
import club.touchtech.openmemeband.protocol.activity.MissingReadings
import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.protocol.features.UsageRecord
import java.time.LocalDate
import java.time.ZoneId

// What a band notes about its own use: when its screen came on and why, when it was put on and taken off, its charges.
// One subject of [HealthStore], which holds the database itself.

/** Nothing the band times goes on for longer. */
private const val LONGEST_S = 2 * 86_400L

/** Somebody who only takes it off to charge it does so more often than this. */
private const val LOOK_BACK_S = 30 * 86_400L

/** How far from a night the band can have come off or gone back on and still have its hours told. Beyond that it was off all night. */
private const val AROUND_S = 2 * 86_400L

/** When it was put on and taken off, its charges, and when it was turned off. SQLite uses the index of these only for a query with the same words. */
internal const val USAGE_CHANGES = "type = 1 AND code IN ('17', '18') OR type = 3 AND code IN ('3', '15')"

/** Keeps the [lines] of the [band] and says how many of them are new: it sends the same ones again when the link falls halfway. */
fun HealthStore.putUsage(lines: List<UsageRecord.Line>, band: Int): Int {
    var new = 0
    tx { db ->
        for (line in lines) {
            val row = ContentValues().apply {
                put("band", band)
                put("at", line.at)
                put("type", line.type)
                put("code", line.code)
                put("seconds", line.seconds)
                put("rest", line.rest)
            }
            if (db.insertWithOnConflict("band_usage", null, row, SQLiteDatabase.CONFLICT_IGNORE) != -1L) new++
        }
    }
    return new
}

/**
 * What the [band] noted that began in [from, to) or was still going on at [from], oldest first. Lines that nobody can read yet stay out.
 * Android sends the values of a query as text, which SQLite only turns into a number to compare it with a plain column.
 */
fun HealthStore.usage(band: Int, from: Long, to: Long): List<UsageRecord.Line> = readableDatabase.rawQuery(
    "SELECT * FROM band_usage WHERE band = ? AND type != ${UsageRecord.UNREAD} AND at >= ? AND at < ? AND (at >= ? OR at + seconds > CAST(? AS INTEGER)) " +
        "ORDER BY at, type, code, seconds, rest",
    arrayOf("$band", "${from - LONGEST_S}", "$to", "$from", "$from"),
).use { c -> c.map { it.usageLine() } }

/** Of what the [band] noted in [from, to), when it was put on and taken off, its charges and when it was turned off, oldest first. */
fun HealthStore.usageChanges(band: Int, from: Long, to: Long): List<UsageRecord.Line> = readableDatabase.rawQuery(
    "SELECT * FROM band_usage WHERE band = ? AND ($USAGE_CHANGES) AND at >= ? AND at < ? ORDER BY at",
    arrayOf("$band", "$from", "$to"),
).use { c -> c.map { it.usageLine() } }

/**
 * When the band that recorded the sleep of [sleep] was off the wrist in [from] until [to], by its own notes; see [BandUse.offAtNight].
 * Another band may have been on a table all that time. Nothing for a sleep that no band sent.
 */
fun HealthStore.offWrist(sleep: Long, from: Long, to: Long, asleep: List<WearLog.Span>): List<WearLog.Span> {
    val band = readableDatabase.rawQuery("SELECT r.band FROM sleep s JOIN raw_files r ON r.key = s.file WHERE s.start = ?", arrayOf("$sleep"))
        .use { c -> if (c.moveToFirst()) c.getInt(0) else null } ?: return emptyList()
    return BandUse.offAtNight(BandUse.worn(usageChanges(band, from - LOOK_BACK_S, to)), from, to, asleep)
}

/** When nothing could be read in [from] until [to], and why, from what each band noted of itself: see [MissingReadings.stretches]. */
fun HealthStore.missing(from: Long, to: Long): List<MissingReadings.Stretch> {
    val bands = readableDatabase.rawQuery("SELECT number FROM bands", null).use { c -> c.map { it.getInt(0) } }
    return MissingReadings.stretches(bands.map { usageChanges(it, from - LOOK_BACK_S, to + LOOK_BACK_S) }, from, to) { start, until ->
        readableDatabase.rawQuery("SELECT ts FROM minutes WHERE ts >= ? AND ts < ? AND hr > 0 ORDER BY ts LIMIT 1", arrayOf("$start", "$until"))
            .use { c -> if (c.moveToFirst()) c.getLong(0) else null }
    }
}

/** Why there is no sleep in the nights that ended on [dates], of those for most of which a band noted that it wasn't worn. */
fun HealthStore.whyNoNight(dates: List<LocalDate>, zone: ZoneId): Map<LocalDate, MissingReadings.Stretch> {
    if (dates.isEmpty()) return emptyMap()
    fun midnight(date: LocalDate) = date.atStartOfDay(zone).toEpochSecond()
    val missing = missing(midnight(dates.min()) - AROUND_S, midnight(dates.max()) + AROUND_S)
    return dates.mapNotNull { date -> MissingReadings.ofNight(missing, midnight(date))?.let { date to it } }.toMap()
}

fun HealthStore.whyNoNight(date: LocalDate, zone: ZoneId): MissingReadings.Stretch? = whyNoNight(listOf(date), zone)[date]

/** The line of `band_usage` this is at. */
internal fun Cursor.usageLine(): UsageRecord.Line {
    fun column(name: String) = getColumnIndexOrThrow(name)
    return UsageRecord.Line(getInt(column("type")), getString(column("code")), getLong(column("at")), getLong(column("seconds")), getString(column("rest")))
}
