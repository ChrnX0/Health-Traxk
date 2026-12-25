package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * The band's PIN as the phone puts it there or takes it off, with 2/21 (System.19, see [OffWristLock]). A Band 10 keeps whatever text it gets, of any
 * length, and doesn't ask for the PIN it had. But its own keys type exactly [LENGTH] digits: with anything else nobody could open it on the wrist.
 *
 * What was typed goes nowhere but into the message, not even into the text of an error.
 */
public object BandPin {
    public const val LENGTH: Int = 6

    /** Only the digits that the wrist has: `isDigit()` also takes those of other scripts. */
    public fun isValid(pin: CharSequence): Boolean = pin.length == LENGTH && pin.all { it in '0'..'9' }

    /** Gives the band [pin], in place of the one it may have. It locks from then on. */
    public fun set(pin: CharSequence): ByteArray {
        require(isValid(pin)) { "A PIN has $LENGTH digits" }
        return ProtoWriter().uint(1, OffWristLock.ON).string(2, pin.toString()).toByteArray()
    }

    /** Takes the PIN off the band. It opens, if it was locked, and doesn't lock any more. */
    public fun remove(): ByteArray = ProtoWriter().uint(1, OffWristLock.OFF).toByteArray()
}
