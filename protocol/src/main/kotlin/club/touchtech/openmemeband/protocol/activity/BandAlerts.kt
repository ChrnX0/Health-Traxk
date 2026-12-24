package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/** What the band can notice, in the order its file numbers them from 1. [valid] is what the sensor can have read. */
public enum class BandAlertKind(internal val valid: IntRange) {
    HIGH_HEART_RATE(1..254),
    LOW_HEART_RATE(1..254),
    LOW_SPO2(1..100),
    HIGH_STRESS(1..100),

    /** Has no readings: the band only tells from when to when. */
    IRREGULAR_RHYTHM(IntRange.EMPTY),
}

/** One reading of an occurrence: bpm, percent or the stress score. */
public data class AlertReading(val time: Long, val value: Int)

/**
 * One occurrence the band kept: the time its [readings] spent beyond the [limit] of that alert, or an irregular rhythm.
 * Version 1 of the file doesn't tell the limit.
 */
public data class BandAlert(
    val kind: BandAlertKind,
    val start: Long,
    val end: Long,
    val limit: Int?,
    val readings: List<AlertReading>,
) {
    val lowest: Int? get() = readings.minOfOrNull { it.value }
    val highest: Int? get() = readings.maxOfOrNull { it.value }
}

/** The occurrences of one day, one record after the other. See docs/protocol/spec-activity-daily.md §9. */
public object BandAlertsParser {
    private const val READING_SIZE = 5

    /** A file is of one day: what is further from it than this was misread, or written with the clock wrong. */
    private const val FAR_S = 2 * 86_400L

    public fun supports(version: Int): Boolean = version in 1..2

    public fun parse(file: ActivityFile): Parsed<List<BandAlert>>? {
        val v = file.id.version
        if (!supports(v)) return null
        val r = Reader(file.payload)
        val alerts = ArrayList<BandAlert>()
        var records = 0
        while (r.remaining >= if (v == 1) 11 else 12) {
            records++
            val start = r.u32()
            val end = r.u32()
            val kind = BandAlertKind.entries.getOrNull(r.u8() - 1)
            val limit = if (v == 1) 0 else r.u8()
            val count = r.u16()
            val readings = List(minOf(count, r.remaining / READING_SIZE)) { AlertReading(r.u32(), r.u8()) }
            if (kind == null || abs(start - file.id.timestamp) > FAR_S) continue
            val valid = readings.filter { it.value in kind.valid }
            // The official app shows none without a reading either.
            if (valid.isEmpty() && kind != BandAlertKind.IRREGULAR_RHYTHM) continue
            alerts += BandAlert(kind, start, end.takeIf { it - start in 0..FAR_S } ?: start, limit.takeIf { it in kind.valid }, valid)
        }
        val notes = buildList {
            if (alerts.size < records) add("alerts v$v: ${records - alerts.size} of $records records left out")
            if (r.remaining > 0) add("alerts v$v: ${r.remaining} trailing bytes after $records records")
        }
        return Parsed(alerts, notes)
    }
}

/** A stretch beyond the limit of an alert, or of irregular rhythm, as the pages show it. [records] is in how many pieces the band kept it. */
public data class AlertEpisode(
    val kind: BandAlertKind,
    val start: Long,
    val end: Long,
    val limit: Int?,
    val lowest: Int?,
    val highest: Int?,
    val records: Int = 1,
)

/**
 * Joins what the band kept in pieces: of a pulse that stays high for an hour it keeps ten minutes at a time, with a pause after each,
 * and a movement ends any of them.
 */
public object AlertEpisodes {
    /** The band's pause of five minutes, and the ten that its next reading can take. */
    private const val GAP_S = 15 * 60L

    public fun of(records: List<AlertEpisode>): List<AlertEpisode> {
        val episodes = ArrayList<AlertEpisode>()
        for (record in records.sortedWith(compareBy({ it.start }, { it.kind }))) {
            val i = episodes.indexOfLast { it.kind == record.kind && it.limit == record.limit }
            val before = episodes.getOrNull(i)
            if (before == null || record.start - before.end > GAP_S) {
                episodes += record
            } else {
                episodes[i] = before.copy(
                    end = maxOf(before.end, record.end),
                    lowest = listOfNotNull(before.lowest, record.lowest).minOrNull(),
                    highest = listOfNotNull(before.highest, record.highest).maxOrNull(),
                    records = before.records + record.records,
                )
            }
        }
        return episodes
    }
}
