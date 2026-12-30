package club.touchtech.openmemeband.omron

import club.touchtech.openmemeband.protocol.omron.OmronCall
import club.touchtech.openmemeband.protocol.omron.OmronModel
import kotlinx.coroutines.flow.Flow

/** A device that is heard near the phone. Not a data class: its [address] goes in no log. */
internal class OmronNear(
    val address: String,
    /** What it calls itself. Null when it doesn't say. */
    val name: String?,
    /** Null when it calls in a form that nobody has described. */
    val call: OmronCall?,
)

/** Why the phone goes to a device. What Android may ask of the person goes by it. */
internal enum class OmronErrand {
    /** Somebody is pairing it, even if the phone already knows it. */
    PAIR,

    /** Somebody waits for what it has. */
    READ,

    /** It called, and nobody is looking. */
    CALLED,
}

/** What the readers, and the watches over what they read, want of the phone's Bluetooth. */
internal interface OmronAir {
    /**
     * Devices of Omron's that are awake, each one again whenever it calls, for as long as somebody collects this. Throws an [OmronError] when
     * the phone can't listen.
     */
    fun calls(): Flow<OmronNear>

    /**
     * Throws an [OmronError] when it can't be reached. [asking] is told when Android begins to ask the person whether to pair, and when that is
     * over.
     */
    suspend fun connect(address: String, errand: OmronErrand, asking: (Boolean) -> Unit = {}): OmronLink

    /**
     * Has Android listen for the device with this [address], also while the app is closed and the phone sleeps, and tell the [OmronWatch] of
     * [model] each time that it calls. It takes the place of whatever that one waited for before. Throws an [OmronError] when the phone can't.
     */
    fun waitFor(model: OmronModel, address: String)

    fun stopWaiting(model: OmronModel)

    /** Whether Bluetooth is on: now, and whenever that changes. With it off Android forgets what it was to listen for. */
    val radio: Flow<Boolean>
}
