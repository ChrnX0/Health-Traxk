package club.touchtech.openmemeband.data

import android.os.SystemClock
import club.touchtech.openmemeband.protocol.session.BandEvent
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What a feature needs from the band: whether it's there, and a way to send it a command.
 * [BandConnection] is the real one; tests put a fake here, so a feature can be tried without Bluetooth.
 * What the band says reaches each feature through its own `onBand`.
 */
interface BandLink {
    val state: StateFlow<LinkState>

    /** Logged in: commands sent now go out. */
    val isReady: Boolean

    /** The address of the band that is logged in now, or null. */
    val readyAddress: String?

    /**
     * When the band last said anything, on [SystemClock.elapsedRealtime]; null before it ever did. The link ends up to a minute
     * and a half after that, because it takes the phone so long to find out that a band carried away says nothing any more.
     */
    val heardAt: Long?

    /** Activity-file traffic from channel 5: whole files, chunk progress and dropped files. */
    val activity: SharedFlow<BandEvent>

    /** The same for the files of a study, like the recording of a night, from channel 9. */
    val studies: SharedFlow<BandEvent>

    /** Pieces of the files the band sends by itself or on request, one after the other: screenshots and the record of its use. */
    val bulk: SharedFlow<ByteArray>

    /**
     * Sends an encoded command built by a feature. [label] goes in the log, so it must never
     * contain message text. Returns false when not logged in. [quiet] skips the "Sent" log line,
     * for once-a-second traffic.
     *
     * True only means that it was handed over: the phone goes on writing for up to a minute and a half to a band that
     * was carried away. [onLost] runs, off the main thread, once the link is down and the band never acknowledged it.
     */
    fun send(bytes: ByteArray, label: String, quiet: Boolean = false, onLost: (() -> Unit)? = null): Boolean

    /** Asks for the battery level; the answer shows up in [state]. */
    fun refreshBattery()
}

/** Up to when what the band told holds, seen at [now]: it may be out of reach since, and nobody knows it yet. */
fun BandLink.lastHeard(now: Long = SystemClock.elapsedRealtime()): Long = heardAt?.coerceAtMost(now) ?: now
