package club.touchtech.openmemeband.omron

import club.touchtech.openmemeband.protocol.omron.OmronCall
import kotlinx.coroutines.flow.Flow

/** A device that is heard near the phone. Not a data class: its [address] goes in no log. */
internal class OmronNear(
    val address: String,
    /** What it calls itself. Null when it doesn't say. */
    val name: String?,
    /** Null when it calls in a form that nobody has described. */
    val call: OmronCall?,
)

/** What the readers want of the phone's Bluetooth. */
internal interface OmronAir {
    /**
     * Devices of Omron's that are awake, each one again whenever it calls, for as long as somebody collects this. Throws an [OmronError] when
     * the phone can't listen.
     */
    fun calls(): Flow<OmronNear>

    /**
     * Throws an [OmronError] when it can't be reached. [pairs]: it is about to be paired, even if the phone already knows it. [asking] is told
     * when Android begins to ask the person whether to pair, and when that is over.
     */
    suspend fun connect(address: String, pairs: Boolean = false, asking: (Boolean) -> Unit = {}): OmronLink
}
