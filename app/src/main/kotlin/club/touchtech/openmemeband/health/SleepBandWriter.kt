package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.features.SleepToBand
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Sends last night's sleep, as the app worked it out, to the band. Off until the user turns it on.
 * Runs after a sync that brought data; the same night isn't sent twice on one connection.
 */
class SleepBandWriter(private val connection: BandConnection, private val store: HealthStore) {
    private var lastSent: SleepToBand? = null

    suspend fun send() {
        if (!connection.isReady) return
        val night = withContext(Dispatchers.IO) { runCatching { latest(System.currentTimeMillis() / 1000) }.getOrNull() } ?: return
        if (night == lastSent) return
        val bytes = runCatching { night.encode() }.onFailure { LogBook.w("Sleep not sent to the band: ${it.message}") }.getOrNull() ?: return
        if (connection.send(bytes, "last night's sleep")) lastSent = night
    }

    fun onDisconnected() {
        lastSent = null
    }

    /** The longest night that ended today; naps and imported nights don't count. */
    private fun latest(now: Long): SleepToBand? {
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        val sleep = store.sleeps(now - 36 * 3600, now)
            .filter { !it.nap && !it.imported && it.end <= now && Instant.ofEpochSecond(it.end).atZone(zone).toLocalDate() == today }
            .maxByOrNull { it.end - it.start } ?: return null
        val stages = store.stages(sleep.start)
        return nightOf(sleep, stages, SleepScores.of(store, sleep, stages)?.value)
    }

    internal companion object {
        /** Null when the time asleep isn't known. */
        fun nightOf(sleep: HealthStore.Sleep, stages: List<HealthStore.Stage>, score: Int?): SleepToBand? {
            fun minutes(known: Int?, stage: SleepStage) =
                known ?: (stages.filter { it.stage == stage }.sumOf { it.end - it.start } / 60).toInt()
            val asleep = minutes(sleep.deepMin, SleepStage.DEEP) + minutes(sleep.lightMin, SleepStage.LIGHT) + minutes(sleep.remMin, SleepStage.REM)
            if (asleep <= 0) return null
            return SleepToBand(sleep.start, sleep.end, sleep.tz, asleep, sleep.avgHr, sleep.avgSpo2, score)
        }
    }
}
