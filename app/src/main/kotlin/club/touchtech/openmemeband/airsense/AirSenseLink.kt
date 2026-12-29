package club.touchtech.openmemeband.airsense

import kotlinx.coroutines.channels.ReceiveChannel

/** What stood in the way of a machine being read, for the page to tell. [unpaired]: only pairing it here again gets past it. */
internal enum class AirSenseTrouble(val unpaired: Boolean = false) {
    BLUETOOTH_OFF,

    /** The person didn't let the app use Bluetooth. */
    NOT_ALLOWED,

    /** Until Android 11 a search for Bluetooth devices needs the phone's location to be on. */
    LOCATION_OFF,

    /** Android doesn't search now: too many searches in a short time, or its Bluetooth is in trouble. */
    NO_SEARCH,

    /** It didn't call: it is unplugged, too far, or another phone is holding it. */
    NOT_FOUND,

    /** It didn't call, as another app of this phone has it now. It is one at a time. */
    HELD,

    /** It is treating somebody now, and is left alone. */
    TREATING,
    WRONG_CODE,

    /** The machine had stopped waiting for the code. */
    LATE_CODE,

    /** It knows another phone by now, and no longer this one. */
    FORGOTTEN(unpaired = true),

    /** It went away in the middle. */
    LOST,

    /** It is there, and doesn't answer or answers what can't be understood. */
    SILENT,

    /** Its clock is a day or more off. */
    CLOCK,
    OTHER_MODEL,

    /** The phone couldn't seal the key. */
    NOT_KEPT(unpaired = true),
    NOT_STORED,
}

/** The [message] is for the log: nothing of the person, of what was measured, of a code or a key, or of which machine it is. */
internal open class AirSenseError(val trouble: AirSenseTrouble, message: String) : Exception(message)

/**
 * The link with a machine that is near. [GattAirSenseLink] is the real one; tests put a pretend machine behind it. Whatever can't be done throws
 * an [AirSenseError], which is [AirSenseTrouble.LOST] when the machine went away.
 */
internal interface AirSenseLink : AutoCloseable {
    /** What the machine says, in the order that it came, cut wherever Bluetooth cut it. It ends when the link does. */
    val heard: ReceiveChannel<ByteArray>

    val up: Boolean

    /** Gives a whole message to the machine, in as many pieces as it takes. */
    suspend fun say(message: ByteArray)
}
