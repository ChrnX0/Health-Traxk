package club.touchtech.openmemeband.omron

import kotlinx.coroutines.channels.ReceiveChannel

/** What stood in the way of a device being read, for the page to tell. [unpaired]: only pairing it here again gets past it. */
internal enum class OmronTrouble(val unpaired: Boolean = false) {
    BLUETOOTH_OFF,

    /** The person didn't let the app use Bluetooth. */
    NOT_ALLOWED,

    /** Until Android 11 a search for Bluetooth devices needs the phone's location to be on. */
    LOCATION_OFF,

    /** Android doesn't search now: too many searches in a short time, or its Bluetooth is in trouble. */
    NO_SEARCH,

    /** It didn't call: it sleeps, or it is too far. */
    NOT_FOUND,

    /** Its "P" isn't blinking, so it takes no new app. */
    NOT_WAITING,

    /** Android didn't pair with it: the person said no, or didn't answer in time. */
    NOT_PAIRED(unpaired = true),

    /** Android keeps a pairing that the device no longer knows. Only the person can take it away, in Android's own settings. */
    BOND_LOST(unpaired = true),

    /** It opens to another app by now, and no longer to this one. */
    ANOTHER_KEY(unpaired = true),

    /** It went away in the middle. */
    LOST,

    /** It is there, and doesn't answer or answers what can't be understood. */
    SILENT,
    OTHER_MODEL,

    /** The phone couldn't seal the key, or can't open it any more: for a moment, or for good. */
    NOT_KEPT(unpaired = true),
    NOT_STORED,

    /** Android would have to ask the person about it, and it was read with nobody looking. Read by hand it asks, and all is well again. */
    ASKS,
    ;

    /** Whether it stays in the way until the person does something about it. */
    val waitsForPerson: Boolean get() = unpaired || this == ASKS

    /** Whether it may be over the next time, with nobody doing anything. A phone that can't open the key now may do so in a minute. */
    val mendsItself: Boolean get() = !waitsForPerson || this == NOT_KEPT
}

/**
 * The [message] is for the log: nothing of the person, of what was measured, of the key or of the device's address. [name] is what the device
 * calls itself, when it is another model.
 */
internal class OmronError(val trouble: OmronTrouble, message: String, val name: String? = null) : Exception(message)

/** Where a device speaks: by the four channels of its memory, in the order of the pieces of an answer, and by its lock. */
internal enum class OmronEar { FIRST, SECOND, THIRD, FOURTH, LOCK }

internal class OmronHeard(val ear: OmronEar, val bytes: ByteArray)

/**
 * The link with a device that is near and awake. [GattOmronLink] is the real one; tests put a pretend device behind it. Whatever can't be done
 * throws an [OmronError], which is [OmronTrouble.LOST] when the device went away.
 */
internal interface OmronLink : AutoCloseable {
    /** What the device says where the app listens, in the order that it came. It ends when the link does. */
    val heard: ReceiveChannel<OmronHeard>

    val up: Boolean

    /** Asks the device to speak by [ear], or to stop. On the first of all visits this is what makes Android pair with it, so it can take long. */
    suspend fun listen(ear: OmronEar, on: Boolean = true)

    /** Gives a letter to the lock. A [confirmed] one waits for the device to say that it arrived. */
    suspend fun knock(letter: ByteArray, confirmed: Boolean = true)

    /** Asks something of its memory. */
    suspend fun ask(message: ByteArray)

    /** The model that it says it is. Null when it doesn't say. */
    suspend fun model(): String?

    /** How much of its battery is left, in percent. Null when it doesn't say. */
    suspend fun battery(): Int?
}
