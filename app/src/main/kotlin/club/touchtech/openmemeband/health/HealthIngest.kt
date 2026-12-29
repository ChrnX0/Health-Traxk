package club.touchtech.openmemeband.health

import android.database.SQLException
import android.database.sqlite.SQLiteConstraintException
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityKind
import club.touchtech.openmemeband.protocol.activity.BandAlertsParser
import club.touchtech.openmemeband.protocol.activity.DailyDetailsParser
import club.touchtech.openmemeband.protocol.activity.DailySummaryParser
import club.touchtech.openmemeband.protocol.activity.ManualSamplesParser
import club.touchtech.openmemeband.protocol.activity.Parsed
import club.touchtech.openmemeband.protocol.activity.SleepSession

/** Turns a stored raw file into table rows. Failures are recorded on the raw file, never thrown. */
class HealthIngest(
    private val store: HealthStore,
    /** Told the number of a band that measured light or movement in some minute: one that wasn't asked to never does. */
    private val onLight: (band: Int) -> Unit = {},
) {
    /**
     * Reads [file] into the tables. False when they can't take what is in it, for want of room on the phone, say. That is no fault of the
     * file, which goes on waiting to be read.
     */
    fun ingest(file: ActivityFile): Boolean = try {
        read(file)
        true
    } catch (e: SQLException) {
        LogBook.w("Activity: the store couldn't take ${file.id.kind.label} v${file.id.version}", e)
        false
    }

    private fun read(file: ActivityFile) {
        val id = file.id
        val result: Parsed<*>? = runCatching {
            when (id.kind) {
                ActivityKind.DAILY_DETAILS -> DailyDetailsParser.parse(file)?.also {
                    store.putMinutes(id.zoneOffsetSeconds, it.value)
                    if (it.value.any { minute -> (minute.light ?: 0) > 0 || (minute.bodyMomentum ?: 0) > 0 }) onLight(file.band)
                }
                ActivityKind.DAILY_SUMMARY -> DailySummaryParser.parse(file)?.also {
                    store.putSummary(it.value, store.receivedAt(id, file.band) ?: System.currentTimeMillis() / 1000, file.band)
                }
                ActivityKind.MANUAL_SAMPLES -> ManualSamplesParser.parse(file)?.also { store.putManual(it.value) }
                ActivityKind.SLEEP_DETAILS, ActivityKind.SLEEP_STAGES -> SleepIngest.ingest(store, file)
                ActivityKind.WORKOUT_SUMMARY, ActivityKind.WORKOUT_DETAILS, ActivityKind.WORKOUT_GPS -> WorkoutIngest.ingest(store, file)
                ActivityKind.ALERTS -> BandAlertsParser.parse(file)?.also { store.putAlerts(it.value, id.zoneOffsetSeconds, file.band) }
                ActivityKind.OTHER -> null
            }
        }.getOrElse {
            if (it is SQLException && it !is SQLiteConstraintException) throw it
            LogBook.w("Activity: parsing ${id.kind.label} v${id.version} failed", it)
            store.markParsed(id, ok = false, note = "${it.javaClass.simpleName}: ${it.message}", file.band)
            return
        }
        if (result == null) {
            LogBook.i("Activity: no parser for ${id.kind.label} v${id.version} (subtype ${id.subtype}); kept raw")
            store.markParsed(id, ok = false, note = "no parser", file.band)
            return
        }
        if (store.discardIfDeleted(file, (result.value as? List<*>)?.filterIsInstance<SleepSession>().orEmpty())) {
            LogBook.i("Activity: ${id.kind.label} v${id.version} only holds deleted records; not kept")
            return
        }
        result.notes.forEach { LogBook.w("Activity: $it") }
        result.census?.let { LogBook.i("Activity: $it") }
        val count = (result.value as? Collection<*>)?.size
        LogBook.i("Activity: parsed ${id.kind.label} v${id.version}${count?.let { ", $it records" } ?: ""}")
        store.markParsed(id, ok = true, note = result.notes.joinToString("; ").ifEmpty { null }, file.band)
    }
}
