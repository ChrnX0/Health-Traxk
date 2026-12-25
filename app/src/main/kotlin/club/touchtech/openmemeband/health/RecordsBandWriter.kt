package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.protocol.features.SportBests

/** Tells the band the records of the workouts in the app (docs/protocol/spec-band-settings-extra.md, section 13), those of all of them at once. */
class RecordsBandWriter(private val context: Context, private val connection: BandLink, private val store: HealthStore) {
    @Volatile private var lastSent: SportBests? = null

    /** False when there is nothing that this band wasn't told since it connected, or no band. */
    @Synchronized
    fun send(): Boolean {
        if (!connection.isReady) return false
        val bests = store.workouts().wristRecords(RecordsStore.leftOut(context), System.currentTimeMillis() / 1000).toSend()
        if (bests == null || bests == lastSent) return false
        // Noted before it goes: a connection that ends meanwhile takes the note with it.
        lastSent = bests
        return connection.send(bests.encode(), "the records of the workouts").also { if (!it) lastSent = null }
    }

    /** The next band may be another one, or have lost what it had. */
    fun onDisconnected() {
        lastSent = null
    }
}
