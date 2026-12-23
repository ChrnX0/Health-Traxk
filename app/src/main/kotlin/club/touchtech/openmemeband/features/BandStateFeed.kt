package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.protocol.features.DeviceState
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Whether the band is on the body and whether it thinks the wearer is asleep. Read-only: asked
 * after login and when the Band tab opens, and updated when the band reports a change. A band that
 * doesn't answer leaves [state] null, and nothing is shown.
 */
class BandStateFeed(
    private val connection: BandLink,
    private val scope: CoroutineScope,
    /** Called with every reading of whether the band is worn, and with null when the connection ends. */
    private val onWorn: (Boolean?) -> Unit = {},
    /** The same for whether the wearer is asleep. */
    private val onAsleep: (Boolean?) -> Unit = {},
) {
    private val _state = MutableStateFlow<DeviceState?>(null)
    val state: StateFlow<DeviceState?> = _state.asStateFlow()

    private var changes = 0

    private var asking: Job? = null

    /**
     * After login, with a gap: the band drops the second of two System requests sent together. An answer that got lost is
     * asked for again; a band that never gives one is left alone after that.
     */
    fun onReady() {
        asking?.cancel()
        asking = scope.launch {
            delay(READ_DELAY_MS)
            repeat(TRIES) {
                if (_state.value?.worn != null) return@launch
                read()
                delay(ASK_AGAIN_MS)
            }
        }
    }

    /**
     * Asks again, but only a band that has answered on this connection: the screen can call this
     * right at login, and one more request in that burst could make the band drop another one.
     */
    fun refresh() {
        if (_state.value != null) read()
    }

    private fun read() {
        if (connection.isReady) connection.send(DeviceState.request(), "read band state")
    }

    fun onBand(event: Incoming.BandState) {
        val before = _state.value
        val now = before?.with(event.state) ?: event.state
        _state.value = now
        now.worn?.let(onWorn)
        now.asleep?.let(onAsleep)
        if (before != null && before != now) changes++
        // The battery reading owns the charging icon; ask for a new one when it no longer says what the band does. A band put on
        // the charger as it connects says so before it was asked how it is.
        val shown = (connection.state.value as? LinkState.Connected)?.battery?.charging ?: before?.charging
        if (shown != null && now.charging != null && shown != now.charging) connection.refreshBattery()
    }

    fun onDisconnected() {
        asking?.cancel()
        if (_state.value != null) {
            onWorn(null)
            onAsleep(null)
        }
        _state.value = null
    }

    fun report(): List<String> = listOf("Band state answered: ${_state.value != null}; changes seen: $changes")

    private companion object {
        const val READ_DELAY_MS = 1_000L
        const val ASK_AGAIN_MS = 60_000L
        const val TRIES = 3
    }
}
