package club.touchtech.openmemeband.protocol.omron

/*
 * How an Omron scale or blood pressure monitor of the first Bluetooth kind is spoken to: a key opens it, then its memory is read, piece
 * by piece. What the messages are comes from hass-omron and omron-viva (both MIT, see NOTICE). Omron publishes none of it.
 */

/** A stretch of the device's memory, small enough for one message. */
public data class OmronBlock(val address: Int, val size: Int) {
    init {
        require(address in 0..0xFFFF) { "No such address: $address" }
        require(size in 1..MOST) { "An answer brings 1 to $MOST bytes, not $size" }
    }

    public companion object {
        /** An answer is 64 bytes at most, and 8 of them are around what was read. */
        public const val MOST: Int = 56
    }
}

/**
 * What the app asks of a device: 8 bytes each, with a last one that makes all of them add up to zero.
 *
 * The device can also be written to, and the app never does it: the low part of a scale's memory holds the calibration that it left the
 * factory with, and nobody can put that back. So the message that writes isn't here.
 */
public object OmronAsk {
    /** Begins. Before it nothing else is answered. */
    public fun begin(): ByteArray = ask(0x00, 0x00, 0x00, 0x00, 0x10, 0x00)

    public fun read(block: OmronBlock): ByteArray = ask(0x01, 0x00, block.address shr 8, block.address and 0xFF, block.size, 0x00)

    /** Ends. A scale that was begun and never ended stays on "Err". */
    public fun end(): ByteArray = ask(0x0F, 0x00, 0x00, 0x00, 0x00, 0x00)

    /** Ends as well, and says that something went wrong. */
    public fun giveUp(): ByteArray = ask(0x0F, 0xFF, 0xFF, 0xFF, 0x00, 0x00)

    private fun ask(vararg what: Int): ByteArray {
        val all = intArrayOf(what.size + 2, *what)
        return ByteArray(all.size + 1) { if (it < all.size) all[it].toByte() else all.fold(0, Int::xor).toByte() }
    }
}

/** What a device answered, with nothing missing. */
public sealed interface OmronAnswer {
    /** It began, unless [code] isn't zero. */
    public data class Begun(val code: Int) : OmronAnswer

    /** What was in the memory from [address] on. */
    public class Memory(public val address: Int, public val bytes: ByteArray) : OmronAnswer

    /** It won't tell what is there. */
    public data class Refused(val address: Int, val code: Int) : OmronAnswer

    /** It ended. It answers the same to a message that it doesn't take. */
    public data class Ended(val code: Int) : OmronAnswer

    public companion object {
        /** Null for one that came cut or changed on the way, or that this app never asks for. */
        public fun of(message: ByteArray): OmronAnswer? {
            if (message.size < 8 || message.at(0) != message.size || message.fold(0) { sum, byte -> sum xor (byte.toInt() and 0xFF) } != 0) return null
            val address = message.at(3) shl 8 or message.at(4)
            return when (message.at(1) shl 8 or message.at(2)) {
                0x8000 -> Begun(message.at(message.size - 2))
                0x8100 -> memory(message, address)
                0x8F00 -> Ended(message.at(6))
                else -> null
            }
        }

        private fun memory(message: ByteArray, address: Int): OmronAnswer? {
            val size = message.at(5)
            return when {
                message.size >= size + 8 -> Memory(address, message.copyOfRange(6, 6 + size))
                // Nothing but a code where the bytes would be.
                message.size == 8 && message.at(6) != 0 -> Refused(address, message.at(6))
                else -> null
            }
        }
    }
}

/** Puts an answer together: it comes over up to four channels, 16 bytes on each, the first one first. */
public class OmronPieces {
    private val pieces = arrayOfNulls<ByteArray>(CHANNELS)

    /** Keeps the piece that came on a [channel]. Gives the whole answer when it was the last one. */
    public fun add(channel: Int, piece: ByteArray): ByteArray? {
        if (channel !in 0 until CHANNELS) return null
        // The first channel begins an answer, so whatever was half there won't be finished.
        if (channel == 0) clear()
        if (channel != 0 && pieces[0] == null) return null
        if (channel == 0 && (piece.isEmpty() || piece.at(0) !in 1..CHANNELS * PIECE)) return null
        pieces[channel] = piece
        if ((0 until needed).any { pieces[it] == null }) return null
        val size = size
        val whole = (0 until needed).fold(ByteArray(0)) { all, i -> all + pieces[i]!! }
        clear()
        // Shorter than it said that it is, one of the pieces was cut.
        return if (whole.size < size) null else whole.copyOf(size)
    }

    private fun clear() = pieces.fill(null)

    private val size get() = pieces[0]?.at(0) ?: 0

    private val needed get() = (size + PIECE - 1) / PIECE

    private companion object {
        const val CHANNELS = 4
        const val PIECE = 16
    }
}

/**
 * The key that opens a device. Each device keeps only the last one that it was given, from any app: giving it ours takes the place of the
 * one of OMRON connect.
 */
public object OmronLock {
    public const val KEY_SIZE: Int = 16

    /** Opens it with the [key] that it was given before. */
    public fun open(key: ByteArray): ByteArray = letter(1, key)

    /** Asks whether it is waiting for a new app, which it is while its "P" blinks. */
    public fun mayIGiveAKey(): ByteArray = letter(2, ByteArray(KEY_SIZE))

    /** Gives it a new [key]. */
    public fun newKey(key: ByteArray): ByteArray = letter(0, key)

    private fun letter(letter: Int, key: ByteArray): ByteArray {
        require(key.size == KEY_SIZE) { "A key has $KEY_SIZE bytes, not ${key.size}" }
        return byteArrayOf(letter.toByte()) + key
    }

    public enum class About(internal val first: Int) { NEW_KEY(0x80), OPEN(0x81), READY_FOR_A_KEY(0x82) }

    /** An answer of the lock. Zero is a yes, but some models are known to say yes with another [code]. */
    public data class Answer(val about: About, val code: Int) {
        /** The device has another key by now, or none. */
        public val unknownKey: Boolean get() = about == About.OPEN && code == UNKNOWN_KEY

        /** The link isn't encrypted yet, which it is once Android has paired with the device. */
        public val notPaired: Boolean get() = about != About.READY_FOR_A_KEY && code == NOT_PAIRED

        public val readyForAKey: Boolean get() = about == About.READY_FOR_A_KEY && code != NOT_WAITING
    }

    public fun answer(bytes: ByteArray): Answer? {
        val about = bytes.firstOrNull()?.let { first -> About.entries.firstOrNull { it.first == first.toInt() and 0xFF } } ?: return null
        return Answer(about, if (bytes.size > 1) bytes.at(1) else 0)
    }

    private const val UNKNOWN_KEY = 1
    private const val NOT_PAIRED = 4
    private const val NOT_WAITING = 15
}

internal fun ByteArray.at(index: Int): Int = this[index].toInt() and 0xFF
