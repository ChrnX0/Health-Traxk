package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.health.HealthStore.Breathing
import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.health.HealthStore.Companion.IMPORT_FILE
import club.touchtech.openmemeband.health.HealthStore.Hrv
import club.touchtech.openmemeband.health.HealthStore.Motion
import club.touchtech.openmemeband.health.HealthStore.Sleep
import club.touchtech.openmemeband.health.HealthStore.Stage
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.MotionStretch
import club.touchtech.openmemeband.protocol.activity.NightBreathing
import club.touchtech.openmemeband.protocol.activity.NightHeart
import club.touchtech.openmemeband.protocol.activity.NightMotion
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.protocol.activity.SleepOverlap
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.SleepReading
import club.touchtech.openmemeband.protocol.activity.SleepSession
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.between
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import kotlinx.coroutines.flow.update

// Sleep sessions, their stages and the nightly HRV.
// One subject of [HealthStore], which holds the database itself.

/** Repairs readings only on the sessions that still come from the same raw file revision. */
internal fun HealthStore.correctSleepReadings(
    file: ActivityFile,
    sessions: List<SleepSession>,
) = tx { db ->
    val key = file.key
    val current = db.rawQuery("SELECT bytes FROM raw_files WHERE key = ?", arrayOf(key)).use {
        it.moveToFirst() && it.getBlob(0).contentEquals(file.raw)
    }
    if (!current) return@tx
    for (session in sessions) {
        val values = ContentValues().apply {
            putOrNull("avg_hr", session.avgHr)
            putOrNull("avg_spo2", session.avgSpo2)
        }
        db.update("sleep", values, "file = ? AND start = ? AND end_ts = ?",
            arrayOf(key, session.start.toString(), session.end.toString()))
    }
}

/** Says when a stored night began in bed, if it still comes from [file]. Returns whether that was missing. */
internal fun HealthStore.fillInBed(file: ActivityFile, sessions: List<SleepSession>): Boolean = sessions.count { s ->
    s.inBed != null && writableDatabase.update(
        "sleep",
        ContentValues().apply { put("in_bed", s.inBed) },
        "file = ? AND start = ? AND end_ts = ? AND in_bed IS NULL",
        arrayOf(file.key, s.start.toString(), s.end.toString()),
    ) > 0
} > 0

/** The raw file a stored sleep came from, if the band sent it (not a Mi Fitness import). */
fun HealthStore.sleepRawFile(start: Long): ActivityFile? = readableDatabase.rawQuery(
    "SELECT r.bytes, r.band FROM sleep s JOIN raw_files r ON r.key = s.file WHERE s.start = ?",
    arrayOf(start.toString()),
).use { c -> if (c.moveToFirst()) runCatching { c.activityFile() }.getOrNull() else null }

/** The band that sent [file], or null for what none sent, as an import. */
private fun bandOf(db: SQLiteDatabase, file: String): Int? =
    db.rawQuery("SELECT band FROM raw_files WHERE key = ?", arrayOf(file)).use { c -> if (c.moveToFirst()) c.getInt(0) else null }

/** What [SleepOverlap] asks of a row s of the table of sleeps, in the order [overlapSession] reads it. */
internal const val SLEEP_FOR_OVERLAP = "s.start, s.end_ts, s.source, COALESCE(s.deep_min, 0) + COALESCE(s.light_min, 0) + COALESCE(s.rem_min, 0), " +
    "(SELECT r.band FROM raw_files r WHERE r.key = s.file), s.avg_hr IS NOT NULL"

internal fun Cursor.overlapSession() =
    SleepOverlap.Session(getLong(0), getLong(1), rank(getInt(2)), staged = getInt(3) > 0, band = int(4), pulse = getInt(5) == 1)

/**
 * Which of the [stored] sleeps [new] takes the place of ([SleepOverlap]), or null when one of them keeps it out. Unless it is
 * [newer], one that is only as good as what is there stays out.
 */
private fun replacedBy(new: SleepOverlap.Session, stored: List<SleepOverlap.Session>, newer: Boolean): List<SleepOverlap.Session>? {
    val clashing = stored.filter { it.start == new.start || SleepOverlap.clash(it, new) }
    return clashing.takeIf { all -> all.all { if (newer) SleepOverlap.replaces(new, it) else !SleepOverlap.replaces(it, new) } }
}

/** Makes room for the sleep [new] among the stored ones: takes out those it replaces, and returns whether it may go in; see [replacedBy]. */
internal fun settleSleep(db: SQLiteDatabase, new: SleepOverlap.Session, newer: Boolean = true): Boolean {
    val stored = db.rawQuery(
        "SELECT $SLEEP_FOR_OVERLAP FROM sleep s WHERE s.start < ? AND s.end_ts > ?",
        arrayOf(new.end.toString(), new.start.toString()),
    ).use { c -> c.map { it.overlapSession() } }
    val replaced = replacedBy(new, stored, newer) ?: return false
    replaced.forEach {
        db.delete("sleep", "start = ?", arrayOf(it.start.toString()))
        db.delete("sleep_stages", "session = ?", arrayOf(it.start.toString()))
    }
    return true
}

private fun Sleep.forOverlap(band: Int?) =
    SleepOverlap.Session(start, end, rank(source), staged = (deepMin ?: 0) + (lightMin ?: 0) + (remMin ?: 0) > 0, band, pulse = avgHr != null)

/**
 * Stores a sleep unless a better record already covers that time; replaces weaker ones of the same stretch.
 * One the user deleted stays deleted when the band's file is read again; only an import brings it back.
 */
fun HealthStore.putSleep(s: Sleep, stages: List<Stage>, file: String) = tx { db ->
    if (file != IMPORT_FILE && deletedSleeps(db).any { it.overlaps(s.start, s.end) }) return@tx
    // The band doesn't score every night; an import may have, and the band sending the night again keeps that.
    // Nor does every file of a night say when it began in bed.
    val (oldScore, oldInBed) = db.rawQuery("SELECT score, in_bed FROM sleep WHERE start = ?", arrayOf(s.start.toString()))
        .use { c -> if (c.moveToFirst()) c.int(0) to c.long(1) else null to null }
    if (!settleSleep(db, s.forOverlap(bandOf(db, file)))) return@tx
    db.insert(
        "sleep",
        null,
        ContentValues().apply {
            put("start", s.start)
            put("end_ts", s.end)
            put("tz", s.tz)
            putOrNull("deep_min", s.deepMin)
            putOrNull("light_min", s.lightMin)
            putOrNull("rem_min", s.remMin)
            putOrNull("awake_min", s.awakeMin)
            putOrNull("score", s.score ?: oldScore)
            putOrNull("avg_hr", s.avgHr)
            putOrNull("avg_spo2", s.avgSpo2)
            put("is_nap", if (s.nap) 1 else 0)
            put("file", file)
            put("source", s.source)
            putOrNull("in_bed", s.inBed ?: oldInBed)
        },
    )
    stages.forEach { st ->
        db.insertWithOnConflict(
            "sleep_stages",
            null,
            ContentValues().apply {
                put("session", s.start)
                put("start", st.start)
                put("end_ts", st.end)
                put("stage", st.stage.ordinal)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }
}

/** Takes out the figures of a night that [file] turned out to hold as a nap. */
internal fun HealthStore.dropNightFigures(start: Long, file: String) = tx { db ->
    for (table in listOf("hrv", "breathing", "sleep_motion")) db.delete(table, "start = ? AND file = ?", arrayOf(start.toString(), file))
}

/** Further than a correction can move a sleep. */
private const val MOVED_S = 86_400L

/**
 * Sleep sessions touching [from]–[to], newest first, with the user's corrections applied: what each one is
 * ([SleepMarksStore]) and when it was ([SleepAdjustmentsStore]).
 */
fun HealthStore.sleeps(from: Long, to: Long): List<Sleep> {
    val times = SleepAdjustmentsStore.all(context)
    if (times.isEmpty()) return marked(recordedSleeps(from, to))
    // The new times can take a sleep into these hours, or out of them.
    val rows = recordedSleeps(maxOf(from, MOVED_S) - MOVED_S, minOf(to, Long.MAX_VALUE - MOVED_S) + MOVED_S)
    val corrected = SleepAdjustmentsStore.timesOf(rows, times)
    return marked(rows).map { s -> corrected[s.start]?.let { s.corrected(it, stages(s)) } ?: s }
        .filter { it.end > from && it.start < to }.sortedByDescending { it.start }
}

private fun HealthStore.marked(rows: List<Sleep>): List<Sleep> {
    val marks = SleepMarksStore.all(context)
    if (marks.isEmpty()) return rows
    return rows.mapNotNull { s ->
        when (val kind = SleepMarks.find(marks, s.start, s.end)?.kind) {
            null -> s
            SleepMarks.Kind.HIDDEN -> null
            else -> s.copy(nap = kind == SleepMarks.Kind.NAP, mark = kind)
        }
    }
}

/** The sessions the user hid, as recorded, newest first. */
fun HealthStore.hiddenSleeps(from: Long = 0L, to: Long = Long.MAX_VALUE): List<Sleep> {
    val marks = SleepMarksStore.all(context)
    if (marks.none { it.kind == SleepMarks.Kind.HIDDEN }) return emptyList()
    return recordedSleeps(from, to)
        .filter { SleepMarks.find(marks, it.start, it.end)?.kind == SleepMarks.Kind.HIDDEN }
        .map { it.copy(mark = SleepMarks.Kind.HIDDEN) }
}

/** The sessions exactly as the band or an import recorded them. */
internal fun HealthStore.recordedSleeps(from: Long, to: Long): List<Sleep> = readableDatabase.rawQuery(
    "SELECT start, end_ts, tz, deep_min, light_min, rem_min, awake_min, score, avg_hr, avg_spo2, is_nap, source, file, in_bed FROM sleep " +
        "WHERE end_ts > ? AND start < ? ORDER BY start DESC",
    arrayOf(from.toString(), to.toString()),
).use { c ->
    c.map {
        Sleep(it.getLong(0), it.getLong(1), it.getInt(2), it.int(3), it.int(4), it.int(5), it.int(6), it.int(7),
            it.int(8), it.int(9), it.getInt(10) == 1, it.getInt(11), imported = it.getString(12) == IMPORT_FILE, inBed = it.long(13))
    }
}

/** The stages recorded for [sleep], without what is outside the times the user gave it. */
fun HealthStore.stages(sleep: Sleep): List<Stage> = stages(listOf(sleep)).getValue(sleep)

/** [stages] of each of [sleeps], read at once. */
fun HealthStore.stages(sleeps: Collection<Sleep>): Map<Sleep, List<Stage>> {
    // Written into the statement, as only 999 values can be bound to one.
    val sessions = sleeps.map { it.recordedStart }.distinct().joinToString()
    val recorded = readableDatabase.rawQuery("SELECT session, start, end_ts, stage FROM sleep_stages WHERE session IN ($sessions) ORDER BY session, start", null)
        .use { c -> c.map { it.getLong(0) to Stage(it.getLong(1), it.getLong(2), SleepStage.entries[it.getInt(3)]) } }.groupBy({ it.first }, { it.second })
    return sleeps.associateWith { s -> recorded[s.recordedStart].orEmpty().let { if (s.recorded == null) it else it.within(s.start, s.end) } }
}

/** The stretches awake or out of bed inside the sleeps overlapping [from, to), by the start of the session they belong to. */
fun HealthStore.awakeStages(from: Long, to: Long): Map<Long, List<Stage>> = readableDatabase.rawQuery(
    "SELECT session, start, end_ts, stage FROM sleep_stages WHERE stage IN (${SleepStage.AWAKE.ordinal}, ${SleepStage.OUT_OF_BED.ordinal}) " +
        "AND session IN (SELECT start FROM sleep WHERE end_ts > ? AND start < ?) ORDER BY session, start",
    arrayOf(from.toString(), to.toString()),
).use { c -> c.map { it.getLong(0) to Stage(it.getLong(1), it.getLong(2), SleepStage.entries[it.getInt(3)]) } }.groupBy({ it.first }, { it.second })

/** Stores a night's HRV, replacing any computed for an overlapping sleep (a re-synced, longer file). */
fun HealthStore.putHrv(h: Hrv, file: String) = tx { db ->
    if (deletedSleeps(db).any { it.overlaps(h.start, h.end) }) return@tx
    val overlap = arrayOf(h.end.toString(), h.start.toString())
    // A broken-up night can come as several overlapping sessions: keep the one with the most
    // usable windows, whichever order they come in.
    val best = db.rawQuery("SELECT MAX(used) FROM hrv WHERE start < ? AND end_ts > ?", overlap).use { c ->
        if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else null
    }
    if (best != null && best > h.used) return@tx
    db.delete("hrv", "start < ? AND end_ts > ?", overlap)
    db.insert(
        "hrv",
        null,
        ContentValues().apply {
            put("start", h.start)
            put("end_ts", h.end)
            put("tz", h.tz)
            put("rmssd", h.rmssd)
            put("windows", h.windows)
            put("used", h.used)
            put("file", file)
        },
    )
}

/** Nights whose sleep ended in [from, to), oldest first. */
fun HealthStore.hrv(from: Long, to: Long): List<Hrv> {
    val rows = recordedHrv(from, to)
    val hidden = if (rows.isEmpty()) emptyList() else hiddenSleeps(rows.minOf { it.start }, rows.maxOf { it.end })
    return rows.filterNot { onlyHidden(hidden, it.start, it.end) }
}

/** A night's value belongs to a [hidden] sleep unless one that still counts was recorded over it too. */
private fun HealthStore.onlyHidden(hidden: List<Sleep>, start: Long, end: Long) =
    hidden.count { it.start < end && it.end > start }.let { it > 0 && it == recordedSleeps(start, end).size }

/** The HRV rows left out of [hrv] because the sleep they belong to is hidden. */
fun HealthStore.hiddenHrv(from: Long, to: Long): List<Hrv> = recordedHrv(from, to) - hrv(from, to).toSet()

private fun HealthStore.recordedHrv(from: Long, to: Long): List<Hrv> = readableDatabase.rawQuery(
    "SELECT start, end_ts, tz, rmssd, windows, used FROM hrv WHERE end_ts >= ? AND end_ts < ? ORDER BY end_ts",
    arrayOf(from.toString(), to.toString()),
).use { c -> c.map { Hrv(it.getLong(0), it.getLong(1), it.getInt(2), it.getDouble(3), it.getInt(4), it.getInt(5)) } }

/** The HRV of the night overlapping [start, end) the most, if any. */
fun HealthStore.hrvFor(start: Long, end: Long): Double? = readableDatabase.rawQuery(
    "SELECT start, end_ts, rmssd FROM hrv WHERE start < ? AND end_ts > ?",
    arrayOf(end.toString(), start.toString()),
).use { c -> c.map { Triple(it.getLong(0), it.getLong(1), it.getDouble(2)) } }
    .maxByOrNull { (s, e, _) -> minOf(e, end) - maxOf(s, start) }?.third

/**
 * Stores a night's movement and the breathing counted in it. Of two records of one night the same stays as in the table of sleeps, or its
 * figures would be of another stretch than the night shown; [newer] is as for [replacedBy]. Returns whether it was stored.
 */
fun HealthStore.putMotion(m: Motion, file: String, newer: Boolean = true): Boolean {
    var stored = false
    tx { db ->
        if (deletedSleeps(db).any { it.overlaps(m.start, m.end) }) return@tx
        // Movement says nothing of a pulse; the night stored from the same file does.
        fun session(start: Long, end: Long, file: String) = SleepOverlap.Session(
            start, end, rank = 0, staged = true, bandOf(db, file),
            pulse = db.rawQuery("SELECT 1 FROM sleep WHERE file = ? AND avg_hr IS NOT NULL", arrayOf(file)).use { it.moveToFirst() },
        )
        val before = db.rawQuery("SELECT start, end_ts, file FROM sleep_motion WHERE start < ? AND end_ts > ?", arrayOf(m.end.toString(), m.start.toString()))
            .use { c -> c.map { session(it.getLong(0), it.getLong(1), it.getString(2)) } }
        val replaced = replacedBy(session(m.start, m.end, file), before, newer) ?: return@tx
        replaced.forEach { db.delete("sleep_motion", "start = ?", arrayOf(it.start.toString())) }
        db.insertOrThrow(
            "sleep_motion",
            null,
            ContentValues().apply {
                put("start", m.start)
                put("end_ts", m.end)
                put("tz", m.tz)
                put("seconds", m.night.seconds)
                put("moving", m.night.moving)
                put("moves", m.night.moves)
                put("longest_still", m.night.longestStill)
                put("breaths", m.breathing?.average)
                put("breaths_low", m.breathing?.low)
                put("breaths_high", m.breathing?.high)
                put("breaths_seconds", m.breathing?.seconds)
                put("file", file)
            },
        )
        stored = true
    }
    return stored
}

/** Nights whose sleep overlaps [from, to), oldest first, as recorded. */
fun HealthStore.motion(from: Long, to: Long): List<Motion> = readableDatabase.rawQuery(
    "SELECT start, end_ts, tz, seconds, moving, moves, longest_still, breaths, breaths_low, breaths_high, breaths_seconds FROM sleep_motion " +
        "WHERE start < ? AND end_ts > ? ORDER BY end_ts",
    arrayOf(to.toString(), from.toString()),
).use { c ->
    c.map {
        Motion(
            it.getLong(0), it.getLong(1), it.getInt(2), NightMotion(it.getInt(3), it.getInt(4), it.getInt(5), it.getInt(6)),
            if (it.isNull(7)) null else NightBreathing(it.getDouble(7), it.getInt(8), it.getInt(9), it.getInt(10)),
        )
    }
}

/** How the wrist moved between [start] and [end], oldest first, from the band's files of the nights measured there. Nothing where none tells. */
fun HealthStore.motionStretches(start: Long, end: Long): List<MotionStretch> = readableDatabase.rawQuery(
    "SELECT r.bytes, r.band FROM sleep_motion m JOIN raw_files r ON r.key = m.file WHERE m.start < ? AND m.end_ts > ? GROUP BY r.key ORDER BY MIN(m.start)",
    arrayOf(end.toString(), start.toString()),
).use { c -> c.map { runCatching { SleepParsers.motion(it.activityFile()) }.getOrNull()?.stretches } }
    .filterNotNull()
    // The same second is the same in every file that tells of it.
    .fold(emptyList()) { known, more -> known + more.between(known.lastOrNull()?.end ?: start, end) }

/**
 * Breathing of the nights whose sleep overlaps [from, to), oldest first, as recorded. A night with its movement on record has only what
 * was counted in that, be it nothing; what versions before schema 12 kept speaks for the others.
 */
fun HealthStore.breathing(from: Long, to: Long): List<Breathing> {
    val counted = motion(from, to).mapNotNull { m -> m.breathing?.let { Breathing(m.start, m.end, m.tz, it.average, it.low, it.high, it.seconds) } }
    val before = readableDatabase.rawQuery(
        "SELECT start, end_ts, tz, average, low, high FROM breathing b WHERE start < ? AND end_ts > ? " +
            "AND NOT EXISTS (SELECT 1 FROM sleep_motion m WHERE m.start < b.end_ts AND m.end_ts > b.start)",
        arrayOf(to.toString(), from.toString()),
    ).use { c -> c.map { Breathing(it.getLong(0), it.getLong(1), it.getInt(2), it.getDouble(3), it.getInt(4), it.getInt(5), seconds = null) } }
    return (counted + before).sortedBy { it.end }
}

/** Of [breathing], the rows whose sleep is hidden. */
fun HealthStore.hiddenBreathing(from: Long, to: Long): List<Breathing> {
    val rows = breathing(from, to)
    val hidden = if (rows.isEmpty()) emptyList() else hiddenSleeps(rows.minOf { it.start }, rows.maxOf { it.end })
    return rows.filter { onlyHidden(hidden, it.start, it.end) }
}

/**
 * Where the nights in [from, to) without breathing to show begin: one the user hid, one with too little stillness to count it in, and one
 * measured again under another start. Health Connect may still have what was sent of them.
 */
fun HealthStore.breathingGone(from: Long, to: Long): List<Long> {
    val known = readableDatabase.rawQuery(
        "SELECT start FROM sleep_motion WHERE start < ?1 AND end_ts > ?2 UNION SELECT start FROM breathing WHERE start < ?1 AND end_ts > ?2",
        arrayOf(to.toString(), from.toString()),
    ).use { c -> c.map { it.getLong(0) } }
    return known - (breathing(from, to) - hiddenBreathing(from, to).toSet()).map { it.start }.toSet()
}

/** The breathing of the night overlapping [start, end) the most, if any. */
fun HealthStore.breathingFor(start: Long, end: Long): Breathing? = breathing(start, end).over(start, end)

/** Of the breathing of many nights, what [breathingFor] finds. */
internal fun List<Breathing>.over(start: Long, end: Long): Breathing? =
    filter { it.start < end && it.end > start }.maxByOrNull { minOf(it.end, end) - maxOf(it.start, start) }

/** The sleep file the breathing chosen by [breathingFor] was read from, while it is kept. */
fun HealthStore.breathingRawFile(start: Long, end: Long): ActivityFile? = readableDatabase.rawQuery(
    "SELECT m.start, m.end_ts, r.bytes, r.band FROM sleep_motion m JOIN raw_files r ON r.key = m.file WHERE m.start < ? AND m.end_ts > ? AND m.breaths IS NOT NULL",
    arrayOf(end.toString(), start.toString()),
).use { c -> c.map { Triple(it.getLong(0), it.getLong(1), runCatching { it.activityFile(2) }.getOrNull()) } }
    .maxByOrNull { (s, e, _) -> minOf(e, end) - maxOf(s, start) }?.third

/** The source of the same overlapping HRV record selected by [hrvFor]. */
fun HealthStore.hrvRawFile(start: Long, end: Long): ActivityFile? = readableDatabase.rawQuery(
    "SELECT h.start, h.end_ts, r.bytes, r.band FROM hrv h JOIN raw_files r ON r.key = h.file WHERE h.start < ? AND h.end_ts > ?",
    arrayOf(end.toString(), start.toString()),
).use { c -> c.map { Triple(it.getLong(0), it.getLong(1), runCatching { it.activityFile(2) }.getOrNull()) } }
    .maxByOrNull { (s, e, _) -> minOf(e, end) - maxOf(s, start) }?.third

internal fun rank(source: Int) = when (source) {
    3 -> 3
    2 -> 2
    MiFitnessExport.SLEEP_SOURCE -> 0
    else -> 1
}

/** [NightHeart] for the sleep from [start], whose heart rates are [night], against the waking minutes before it without workouts and naps. */
internal fun HealthStore.nightHeart(start: Long, night: List<SleepReading>): NightHeart? {
    val dayStart = start - NightHeart.DAY_S
    val apart = workoutsIn(dayStart, start).map { it.start..it.end } + sleeps(dayStart, start).filter { it.start < start }.map { it.start..it.end }
    val rates = minuteHeartRates(dayStart, start)
    val day = List(rates.size) { SleepReading(rates.times[it], rates.bpm[it]) }.filter { r -> apart.none { r.time in it } }
    return NightHeart.compute(night, day)
}
