package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.MiscSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The band's general settings ([MiscSettings]): asked once after login, and updated when the band
 * reports a change. Screens offer only the values the band has sent on this connection.
 * Do-not-disturb sync is read for the diagnostics report but not offered: how the band and the
 * phone then exchange the do-not-disturb state isn't known (spec-notifications-calls-find.md §5.2).
 */
class MiscSettingsFeed(private val connection: BandConnection, private val scope: CoroutineScope) {
    private val _values = MutableStateFlow(MiscSettings())
    val values: StateFlow<MiscSettings> = _values.asStateFlow()

    private var reading: Job? = null
    private var lastWritten: Int? = null

    fun onReady() {
        reading?.cancel()
        reading = scope.launch {
            delay(READ_DELAY_MS)
            // One at a time: the band drops the second of two System requests sent together.
            GROUPS.forEach {
                read(it)
                delay(READ_SPACING_MS)
            }
        }
    }

    private fun read(group: Int) {
        if (connection.isReady) connection.send(MiscSettings.request(group), "read general setting $group")
    }

    /** Sends the screen options set in [change] and shows them right away. */
    fun writeNotifications(change: MiscSettings): Boolean =
        write(MiscSettings.NOTIFICATIONS, MiscSettings.writeNotifications(change), change)

    fun writeWearingMode(mode: Int): Boolean =
        write(MiscSettings.WEARING_MODE, MiscSettings.writeWearingMode(mode), MiscSettings(wearingMode = mode))

    /**
     * EM TESTE / INFERRED. Sets the wrist-raise gesture. It lives in the notifications group, so
     * the Ack path re-reads that group and the band's own value replaces the optimistic one — the
     * caller can see whether the (inferred) write actually took. The old value is already in
     * [values] from the read on [onReady], which is what an undo restores.
     */
    fun writeWristGesture(mode: Int): Boolean =
        write(MiscSettings.NOTIFICATIONS, MiscSettings.writeWristGesture(mode), MiscSettings(wristGesture = mode))

    private fun write(group: Int, command: ByteArray, change: MiscSettings): Boolean {
        val ok = connection.send(command, "write general setting $group")
        if (ok) {
            lastWritten = group
            _values.value = _values.value.with(change)
        }
        return ok
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.Misc -> _values.value = _values.value.with(event.settings)
            // Read back what the band actually kept.
            is Incoming.Ack -> if (event.type == TYPE_SYSTEM && event.subtype == SUB_SET) {
                if (event.status != 0) LogBook.w("Band refused general setting $lastWritten (status ${event.status})")
                lastWritten?.let(::read)
                lastWritten = null
            }
            else -> Unit
        }
    }

    fun onDisconnected() {
        reading?.cancel()
        lastWritten = null
        _values.value = MiscSettings()
    }

    fun report(): List<String> = listOf("General settings: ${_values.value}")

    private companion object {
        val GROUPS = listOf(MiscSettings.NOTIFICATIONS, MiscSettings.DND_SYNC, MiscSettings.WEARING_MODE)
        const val READ_DELAY_MS = 2_000L
        const val READ_SPACING_MS = 400L
        const val TYPE_SYSTEM = 2
        const val SUB_SET = 15
    }
}
