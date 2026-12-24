package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.activity.AlertEpisode
import club.touchtech.openmemeband.protocol.activity.AlertEpisodes
import club.touchtech.openmemeband.protocol.activity.BandAlert
import club.touchtech.openmemeband.protocol.activity.BandAlertKind

// What a band noticed by itself: a pulse, oxygen or stress beyond the limit of its alert, or an irregular rhythm.
// One subject of [HealthStore], which holds the database itself.

/** How far around a stretch of time to look for the rest of an episode that began or goes on there. */
private const val REST_S = 86_400L

/** Stores what the [band] kept. Its file grows all day, and may have only the latest: nothing stored before is taken away. */
fun HealthStore.putAlerts(alerts: List<BandAlert>, tz: Int, band: Int) = tx { db ->
    for (alert in alerts) {
        val row = ContentValues().apply {
            put("band", band)
            put("kind", alert.kind.ordinal)
            put("start", alert.start)
            put("end_ts", alert.end)
            put("tz", tz)
            putOrNull("threshold", alert.limit)
            putOrNull("lowest", alert.lowest)
            putOrNull("highest", alert.highest)
            put("readings", alert.readings.size)
        }
        db.insertWithOnConflict("band_alerts", null, row, SQLiteDatabase.CONFLICT_REPLACE)
    }
}

/** Whether the [band] noticed something of this [kind] that began at [since] or later. */
fun HealthStore.noticed(kind: BandAlertKind, band: Int, since: Long): Boolean = readableDatabase.rawQuery(
    "SELECT 1 FROM band_alerts WHERE band = ? AND kind = ? AND start >= ? LIMIT 1",
    arrayOf(band.toString(), kind.ordinal.toString(), since.toString()),
).use { it.moveToFirst() }

/** The episodes that began in [from, to), first one first, each with all the pieces the band kept of it ([AlertEpisodes]). */
fun HealthStore.alerts(from: Long, to: Long): List<AlertEpisode> = readableDatabase.rawQuery(
    "SELECT kind, start, end_ts, threshold, lowest, highest FROM band_alerts WHERE start >= ? AND start < ?",
    arrayOf((from - REST_S).toString(), (to + REST_S).toString()),
).use { c -> c.map { AlertEpisode(BandAlertKind.entries[it.getInt(0)], it.getLong(1), it.getLong(2), it.int(3), it.int(4), it.int(5)) } }
    .let(AlertEpisodes::of)
    .filter { it.start in from until to }
