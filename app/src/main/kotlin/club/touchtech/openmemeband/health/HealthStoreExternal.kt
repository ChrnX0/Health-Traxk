package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.activity.Weighing
import club.touchtech.openmemeband.protocol.activity.Weights
import club.touchtech.openmemeband.protocol.data.ExternalDays
import club.touchtech.openmemeband.protocol.data.RecordedOnce
import club.touchtech.openmemeband.protocol.data.Span
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// What is in Health Connect: other apps' records, kept apart from everything the band recorded, and which of
// the app's own records are there. One subject of [HealthStore], which holds the database itself.

/** How far [ExternalRow]s of one kind were read. */
internal data class ExternalRead(val token: String, val install: String, val history: Boolean, val at: Long)

/**
 * What [app] told of one [day] (as days since 1970), one number out of all its records. The [second] and the [third] are those that a record may have beside the
 * first, null where none of that day has it. The last of the records began [at], Unix seconds.
 */
internal data class ExternalDay(val app: String, val day: Long, val at: Long, val value: Double, val second: Double?, val third: Double?)

/** A record of ours in Health Connect that later has to be changed or taken back. */
internal data class SentRecord(val id: String, val start: Long, val hash: Int, val uid: String?, val install: String)

private const val EXTERNAL_COLUMNS = "uid, kind, start, end_ts, tz, value, value2, value3, detail, app"

private fun Cursor.external() = ExternalRow(
    getString(0), getString(1), getLong(2), getLong(3), if (isNull(4)) null else getInt(4), getDouble(5),
    if (isNull(6)) null else getDouble(6), if (isNull(7)) null else getDouble(7), getString(8), getString(9),
)

private fun put(db: SQLiteDatabase, rows: List<ExternalRow>, pass: Long) = rows.forEach { r ->
    db.insertWithOnConflict(
        "external_records", null,
        ContentValues().apply {
            put("kind", r.kind); put("uid", r.uid); put("start", r.start); put("end_ts", r.end); put("tz", r.tz)
            put("value", r.value); put("value2", r.value2); put("value3", r.value3); put("detail", r.detail); put("app", r.app); put("pass", pass)
        },
        SQLiteDatabase.CONFLICT_REPLACE,
    )
}

private fun put(db: SQLiteDatabase, kind: String, read: ExternalRead) {
    db.execSQL(
        "INSERT OR REPLACE INTO external_reads (kind, token, install, history, read_at) VALUES (?, ?, ?, ?, ?)",
        arrayOf<Any>(kind, read.token, read.install, if (read.history) 1 else 0, read.at),
    )
}

internal fun HealthStore.externalRead(kind: String): ExternalRead? = readableDatabase.rawQuery(
    "SELECT token, install, history, read_at FROM external_reads WHERE kind = ?", arrayOf(kind),
).use { c -> if (c.moveToFirst()) ExternalRead(c.getString(0), c.getString(1), c.getInt(2) == 1, c.getLong(3)) else null }

/** One page of a full read; [pass] tells its rows from the ones an earlier read left. */
internal fun HealthStore.putExternal(rows: List<ExternalRow>, pass: Long) = tx { put(it, rows, pass) }

/** Ends a full read: what it covered (from [from] on) and didn't find is gone from Health Connect. */
internal fun HealthStore.finishExternal(kind: String, from: Long, pass: Long, read: ExternalRead) = tx { db ->
    db.delete("external_records", "kind = ? AND start >= ? AND pass != ?", arrayOf(kind, from.toString(), pass.toString()))
    put(db, kind, read)
}

/** One page of changes, stored together with the place to go on from, so a page is never half taken. */
internal fun HealthStore.changeExternal(kind: String, rows: List<ExternalRow>, gone: List<String>, read: ExternalRead) = tx { db ->
    gone.forEach { db.delete("external_records", "kind = ? AND uid = ?", arrayOf(kind, it)) }
    put(db, rows, read.at)
    put(db, kind, read)
}

/** Drops everything of [kind]: the user no longer lets the app read it. */
internal fun HealthStore.forgetExternal(kind: String) = tx { db ->
    db.delete("external_records", "kind = ?", arrayOf(kind))
    db.delete("external_reads", "kind = ?", arrayOf(kind))
}

/** Drops the copy of everything other apps recorded, with how far it was read, and returns how many records it had. */
internal fun HealthStore.forgetExternals(): Int {
    var records = 0
    tx { db ->
        // With no condition at all, Android doesn't count them.
        records = db.delete("external_records", "1", null)
        db.delete("external_reads", null, null)
    }
    return records
}

internal fun HealthStore.trimExternal(kind: String, before: Long): Int =
    writableDatabase.delete("external_records", "kind = ? AND end_ts < ?", arrayOf(kind, before.toString()))

/** Other apps' records of [kind] that began in [from]..[to], newest first, and those of the same moment always in the same order. */
internal fun HealthStore.external(kind: String, from: Long, to: Long, limit: Int = Int.MAX_VALUE): List<ExternalRow> = readableDatabase.rawQuery(
    "SELECT $EXTERNAL_COLUMNS FROM external_records WHERE kind = ? AND start >= ? AND start < ? ORDER BY start DESC, app LIMIT ?",
    arrayOf(kind, from.toString(), to.toString(), limit.toString()),
).use { c -> c.map { it.external() } }

/**
 * The same with what the own devices measured, and without the [others] only that. A measurement that both have is there twice. Of two from the same
 * moment, the own one comes first. No more than [limit] of each.
 */
internal fun HealthStore.recorded(kind: String, from: Long, to: Long, limit: Int = Int.MAX_VALUE, others: Boolean = true): List<ExternalRow> {
    val own = ownRows(kind, from, to, limit)
    val theirs = if (others) external(kind, from, to, limit) else emptyList()
    return if (own.isEmpty()) theirs else (own + theirs).sortedByDescending { it.start }
}

/**
 * Up to when there can be a measurement at [now], Unix seconds. The clock of an own device may be ahead of the phone's by as much as a day, and whatever hour
 * it tells, what it tells has been measured: it counts at once. Other apps have nothing of a time to come.
 */
internal fun measuredUntil(now: Long = System.currentTimeMillis() / 1000): Long = now + 86_401

/** The last [limit] of them, each measurement once. */
internal fun HealthStore.measured(kind: String, from: Long, to: Long, limit: Int = Int.MAX_VALUE, others: Boolean = true): List<ExternalRow> {
    val all = recorded(kind, from, to, limit, others)
    val once = all.once(kind)
    // So many may have been left out that older ones are missing.
    return if (once.size < limit && all.size >= limit) measured(kind, from, to, limit * 2, others).take(limit) else once.take(limit)
}

/** The last [limit] weights that scales measured, newest first, without the ones nobody has: the own scale and, with [others], those of other apps. */
internal fun HealthStore.weighings(limit: Int = Int.MAX_VALUE, others: Boolean = true): List<Weighing> =
    measured("weight", 0, measuredUntil(), limit, others).map { Weighing(it.value.toFloat(), it.start, it.app) }.filter { it.kg in Weights.RANGE }

/**
 * These places of the rows with the larger amounts first: of two records of the same time the first is kept, and which one that is mustn't depend on the
 * order the database gave them in, or two pages tell different numbers of one day.
 */
private fun List<ExternalRow>.largestFirst(places: List<Int>): List<Int> =
    places.sortedWith(compareByDescending<Int> { this[it].value }.thenByDescending { this[it].value2 ?: 0.0 }.thenByDescending { this[it].value3 ?: 0.0 })

/**
 * These sleeps with no time told twice by the same app ([RecordedOnce]): of a record that repeats another, only what it adds is left, and of one that adds
 * nothing, nothing. The records themselves stay stored as Health Connect has them.
 */
internal fun List<ExternalRow>.sleptOnce(): List<ExternalRow> {
    val shares = DoubleArray(size)
    indices.groupBy { this[it].app }.values.forEach { read ->
        val of = largestFirst(read)
        val part = RecordedOnce.shares(of.map { Span(this[it].start, this[it].end) }, of.map { this[it].value2 != null || this[it].value3 != null })
        of.forEachIndexed { n, i -> shares[i] = part[n] }
    }
    return mapIndexedNotNull { i, row ->
        if (shares[i] >= 1.0) return@mapIndexedNotNull row
        // A record keeps how long was slept but not when: it adds all of that, up to the time that no other has told.
        val asleep = minOf(row.value, shares[i] * (row.end - row.start) / 60.0)
        if (asleep <= 0) return@mapIndexedNotNull null
        // Of deep and REM there is only the total: as much of them as of the sleep.
        val part = asleep / row.value
        row.copy(value = asleep, value2 = row.value2?.times(part), value3 = row.value3?.times(part))
    }
}

/**
 * Kinds of which one app can't have two amounts for the same time: what was walked or burned, and sessions. Water and food are left out: two glasses or two
 * dishes of one meal are often written with the same time, and both were taken.
 */
private val ExternalKind.takesTime: Boolean get() = day == ExternalDays.Rule.TOTAL && (group == ExternalKind.Group.ACTIVITY || key == "exercise" || key == "mindfulness")

/**
 * The records of one [kind] as they are added up: for sleep [sleptOnce]; for the others that take time, each app's time counted once in the same way
 * ([RecordedOnce]) and of a record that repeats another only the part of its amount that falls outside it. The rest are returned as they are.
 */
internal fun List<ExternalRow>.countedOnce(kind: ExternalKind): List<ExternalRow> {
    if (kind.key == "sleep") return sleptOnce()
    if (!kind.takesTime) return this
    // Of intensity the second number is the vigorous minutes, which go before the moderate ones of the same time. Of a workout it is the sport, never cut.
    val vigorous = kind.key == "intensity"
    val shares = DoubleArray(size) { 1.0 }
    indices.filter { this[it].end > this[it].start }.groupBy { this[it].app }.values.forEach { read ->
        val of = largestFirst(read)
        val part = RecordedOnce.shares(of.map { Span(this[it].start, this[it].end) }, of.map { vigorous && (this[it].value2 ?: 0.0) > 0 })
        of.forEachIndexed { n, i -> shares[i] = part[n] }
    }
    return mapIndexedNotNull { i, row ->
        when {
            shares[i] >= 1.0 -> row
            shares[i] <= 0.0 -> null
            else -> row.copy(value = row.value * shares[i], value2 = if (vigorous) row.value2?.times(shares[i]) else row.value2)
        }
    }
}

/** The days of a kind that [takesTime], put together here and not by the database, which can't tell what repeats. Only what that needs is read. */
private fun HealthStore.timedDays(kind: ExternalKind, first: LocalDate, last: LocalDate, phone: ZoneId, from: Long, to: Long): List<ExternalDay> =
    readableDatabase.rawQuery(
        "SELECT app, start, end_ts, tz, value, value2, value3 FROM external_records WHERE kind = ? AND start >= ? AND start < ?",
        arrayOf(kind.key, from.toString(), to.toString()),
    ).use { c ->
        c.map {
            ExternalRow("", kind.key, it.getLong(1), it.getLong(2), it.int(3), it.getDouble(4), it.dbl(5), it.dbl(6), null, it.getString(0))
        }
    }
        .countedOnce(kind)
        .groupBy { it.app to Math.floorDiv(it.start + (it.tz ?: phone.rules.getOffset(Instant.ofEpochSecond(it.start)).totalSeconds), 86_400) }
        .filterKeys { (_, day) -> day in first.toEpochDay()..last.toEpochDay() }
        .map { (key, rows) ->
            fun sum(of: (ExternalRow) -> Double?) = rows.mapNotNull(of).takeIf { it.isNotEmpty() }?.sum()
            ExternalDay(key.first, key.second, rows.maxOf { it.start }, rows.sumOf { it.value }, sum { it.value2 }, sum { it.value3 })
        }
        .sortedWith(compareBy({ it.app }, { it.day }))

/** The days of sleep, each app's records counted once ([sleptOnce]) before they are added up. Nights are few enough to be read whole. */
private fun HealthStore.sleepDays(first: LocalDate, last: LocalDate, phone: ZoneId, from: Long, to: Long): List<ExternalDay> =
    external("sleep", from, to).sleptOnce()
        .groupBy { it.app to Math.floorDiv(it.end + (it.tz ?: phone.rules.getOffset(Instant.ofEpochSecond(it.end)).totalSeconds), 86_400) }
        .filterKeys { (_, day) -> day in first.toEpochDay()..last.toEpochDay() }
        .map { (key, rows) ->
            fun sum(of: (ExternalRow) -> Double?) = rows.mapNotNull(of).takeIf { it.isNotEmpty() }?.sum()
            ExternalDay(key.first, key.second, rows.maxOf { it.start }, rows.sumOf { it.value }, sum { it.value2 }, sum { it.value3 })
        }
        .sortedWith(compareBy({ it.app }, { it.day }))

/**
 * What each app told of [kind] on the days [first]..[last], one number a day by the rule that the chart of the kind goes by ([ExternalDays]). The database puts them
 * together: a pulse every minute makes eighty thousand records in eight weeks. A day is one of the clock where it was recorded or, where the app didn't say,
 * of the [phone]'s, and a sleep belongs to the one it ended on.
 */
internal fun HealthStore.externalDays(kind: ExternalKind, first: LocalDate, last: LocalDate, phone: ZoneId): List<ExternalDay> {
    // Another place's clock may be a day away from this one's, and a sleep began the day before it ended.
    val from = first.minusDays(2).atStartOfDay(phone).toInstant()
    val to = last.plusDays(3).atStartOfDay(phone).toInstant()
    if (kind.key == "sleep") return sleepDays(first, last, phone, from.epochSecond, to.epochSecond)
    if (kind.takesTime) return timedDays(kind, first, last, phone, from.epochSecond, to.epochSecond)
    val changes = generateSequence(phone.rules.nextTransition(from)) { phone.rules.nextTransition(it.instant) }.takeWhile { it.instant < to }
    val before = changes.joinToString(" ") { "WHEN start < ${it.instant.epochSecond} THEN ${it.offsetBefore.totalSeconds}" }
    val offset = phone.rules.getOffset(to).totalSeconds.let { if (before.isEmpty()) "$it" else "CASE $before ELSE $it END" }
    // Beside MAX, a column by itself is that of the last record of the day.
    val numbers = listOf("value", "value2", "value3").joinToString {
        when (kind.day) {
            ExternalDays.Rule.LATEST -> it
            ExternalDays.Rule.AVERAGE -> "AVG($it)"
            ExternalDays.Rule.TOTAL -> "SUM($it)"
        }
    }
    return readableDatabase.rawQuery(
        "SELECT app, (start + COALESCE(tz, $offset)) / 86400 AS day, MAX(start), $numbers FROM external_records WHERE kind = ? AND start >= ? AND start < ? " +
            "GROUP BY app, day HAVING day BETWEEN ${first.toEpochDay()} AND ${last.toEpochDay()} ORDER BY app, day",
        arrayOf(kind.key, from.epochSecond.toString(), to.epochSecond.toString()),
    ).use { c -> c.map { ExternalDay(it.getString(0), it.getLong(1), it.getLong(2), it.getDouble(3), it.dbl(4), it.dbl(5)) } }
}

/** The newest record of every kind that has one, up to [until]. */
internal fun HealthStore.newestExternal(until: Long): Map<String, ExternalRow> = readableDatabase.rawQuery(
    "SELECT kind, MAX(start) FROM external_records WHERE start <= ? GROUP BY kind", arrayOf(until.toString()),
).use { c -> c.map { it.getString(0) to it.getLong(1) } }.mapNotNull { (kind, start) -> external(kind, start, start + 1, 1).firstOrNull()?.let { kind to it } }.toMap()

/** Since when other apps have told of anything, Unix seconds. */
internal fun HealthStore.earliestExternal(): Long? = readableDatabase.rawQuery("SELECT MIN(start) FROM external_records", null)
    .use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

/** When [app] last measured something of one of the [kinds] that is here, Unix seconds. */
internal fun HealthStore.newestFrom(app: String, kinds: List<String>): Long? = readableDatabase.rawQuery(
    "SELECT MAX(start) FROM external_records WHERE kind IN (${kinds.joinToString { "?" }}) AND app = ?", (kinds + app).toTypedArray(),
).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

/** How many records of each kind are kept. */
internal fun HealthStore.externalCounts(): Map<String, Int> =
    readableDatabase.rawQuery("SELECT kind, COUNT(*) FROM external_records GROUP BY kind", null).use { c -> c.map { it.getString(0) to it.getInt(1) } }.toMap()

/** When any kind was last read on this [install], or null. */
internal fun HealthStore.lastExternalRead(install: String): Long? = readableDatabase.rawQuery(
    "SELECT MAX(read_at) FROM external_reads WHERE install = ?", arrayOf(install),
).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

internal fun HealthStore.sent(kind: String, from: Long, to: Long): List<SentRecord> = readableDatabase.rawQuery(
    "SELECT id, start, hash, uid, install FROM health_sent WHERE kind = ? AND start >= ? AND start < ? ORDER BY start",
    arrayOf(kind, from.toString(), to.toString()),
).use { c -> c.map { SentRecord(it.getString(0), it.getLong(1), it.getInt(2), it.getString(3), it.getString(4)) } }

internal fun HealthStore.putSent(kind: String, records: List<SentRecord>, gone: List<String> = emptyList()) = tx { db ->
    gone.forEach { db.delete("health_sent", "kind = ? AND id = ?", arrayOf(kind, it)) }
    records.forEach { r ->
        db.execSQL(
            "INSERT OR REPLACE INTO health_sent (kind, id, start, hash, uid, install) VALUES (?, ?, ?, ?, ?, ?)",
            arrayOf<Any?>(kind, r.id, r.start, r.hash, r.uid, r.install),
        )
    }
}
