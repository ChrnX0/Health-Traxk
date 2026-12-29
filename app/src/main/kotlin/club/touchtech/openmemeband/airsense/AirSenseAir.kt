package club.touchtech.openmemeband.airsense

import kotlinx.coroutines.flow.Flow

/** A machine that is heard near the phone. Not a data class: neither goes in a log. [name] is null when it doesn't say it. */
internal class AirSenseNear(val address: String, val name: String?)

/** What the reader wants of the phone's Bluetooth. */
internal interface AirSenseAir {
    /**
     * Machines that call out, each one again whenever it does, for as long as somebody collects this. A machine calls only while no phone has it.
     * With the [name] of the one that is looked for they are heard with the screen off too. Throws an [AirSenseError] when the phone can't listen.
     */
    fun calls(name: String? = null): Flow<AirSenseNear>

    /** Whether another app of this phone has a machine now, which then doesn't call. */
    fun isHeld(): Boolean

    /** Only one that was heard. Throws an [AirSenseError] when it can't be reached. */
    suspend fun connect(address: String): AirSenseLink
}
