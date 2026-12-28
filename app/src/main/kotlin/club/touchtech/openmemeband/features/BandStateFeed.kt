package club.touchtech.openmemeband.features

import android.os.SystemClock
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.delayWithSleep
import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.protocol.features.DeviceState
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.PhoneUse.Ask
import club.touchtech.openmemeband.protocol.features.SleepWatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Whether the band is on the body and whether it thinks the wearer is asleep. Read-only: asked
 * after login and when the Band tab opens, and updated when the band reports a change. A Band 10 gives
 * no word on either (docs/protocol/spec-band-settings-extra.md §8), so there the sleep is known from what
 * it asks about the phone, see [SleepWatch]. What isn't known is null in [state], and isn't shown.
 */
class BandStateFeed(
    private val connection: BandLink,
    private val scope: CoroutineScope,
    /** Called with every reading of whether the band is worn, and with null when the connection ends. */
    private val onWorn: (Boolean?) -> Unit = {},
    /** The same for whether the wearer is asleep, and since when in Unix seconds. */
    private val onAsleep: (Boolean?, Long) -> Unit = { _, _ -> },
) {
    private val _state = MutableStateFlow<DeviceState?>(null)
    val state: StateFlow<DeviceState?> = _state.asStateFlow()

    private var changes = 0

    private var asking: Job? = null

    /** The band gives its own word on whether the wearer is asleep, so nothing has to be made of its questions. */
    private var tells = false
    private val sleep = SleepWatch { if (!tells) sleeps(it.asleep, it.at) }
    private var looking: Job? = null

    /**
     * After login, with a gap: the band drops the second of two System requests sent together. An answer that got lost is
     * asked for again; a band that never gives one is left alone after that.
     */
    @Synchronized
    fun onReady() {
        asking?.cancel()
        asking = scope.launch {
            delay(READ_DELAY_MS)
            repeat(TRIES) {
                if (answered) return@launch
                read()
                delay(ASK_AGAIN_MS)
            }
        }
        // The settings are read first, which takes some seconds, and it may be gone again.
        if (connection.isReady) sleep.linked(clock())
        lookLater()
    }

    private val answered get() = _state.value?.worn != null

    /**
     * Asks again, but only a band that has answered on this connection: the screen can call this
     * right at login, and one more request in that burst could make the band drop another one.
     */
    fun refresh() {
        if (answered) read()
    }

    private fun read() {
        if (connection.isReady) connection.send(DeviceState.request(), "read band state")
    }

    @Synchronized
    fun onBand(event: Incoming.BandState) {
        val before = _state.value
        val now = before?.with(event.state) ?: event.state
        _state.value = now
        event.state.worn?.let(onWorn)
        event.state.asleep?.let {
            tells = true
            sleeps(it, clock())
        }
        if (before != null && before != now) changes++
        // The battery reading owns the charging icon; ask for a new one when it no longer says what the band does. A band put on
        // the charger as it connects says so before it was asked how it is.
        val shown = (connection.state.value as? LinkState.Connected)?.battery?.charging ?: before?.charging
        if (shown != null && now.charging != null && shown != now.charging) connection.refreshBattery()
    }

    /** The app starts, and [log] says what it knew of its wearer's sleep until it was closed. */
    @Synchronized
    fun resume(log: List<WearLog.Entry>) {
        val since = SleepWatch.asleepSince(log) ?: return
        sleep.resume(clock() - (System.currentTimeMillis() / 1000 - since))
    }

    /** What the band wants to know about the phone, which says how it takes its wearer. */
    @Synchronized
    fun onBand(ask: Ask) {
        sleep.asked(ask, clock())
        lookLater()
    }

    /** For someone who is about to go by [state]: while the phone slept, nothing here went on. */
    @Synchronized
    fun look() {
        sleep.look(clock())
        lookLater()
    }

    private fun lookLater() {
        looking?.cancel()
        val at = sleep.lookAt ?: return
        looking = scope.launch {
            delayWithSleep((at - clock()) * 1000)
            look()
        }
    }

    private fun sleeps(asleep: Boolean?, at: Long) {
        _state.value = (_state.value ?: DeviceState(null, null, null)).copy(asleep = asleep)
        onAsleep(asleep, System.currentTimeMillis() / 1000 - (clock() - at))
    }

    /** Goes on while the phone sleeps, and nobody sets it. In seconds. */
    private fun clock() = SystemClock.elapsedRealtime() / 1000

    @Synchronized
    fun onDisconnected() {
        asking?.cancel()
        sleep.unlinked(clock())
        lookLater()
        if (tells) sleeps(null, clock())
        tells = false
        if (answered) onWorn(null)
        _state.value = null
    }

    fun report(): List<String> = listOf("Band state answered: $answered; changes seen: $changes")

    private companion object {
        const val READ_DELAY_MS = 1_000L
        const val ASK_AGAIN_MS = 60_000L
        const val TRIES = 3
    }
}
