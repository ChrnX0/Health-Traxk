package club.touchtech.openmemeband.protocol.airsense

import java.util.zip.CRC32

/*
 * How a message goes to an AirSense 11 and back over Bluetooth, which carries only small pieces. What it looks like comes from hms-cpap and
 * hass-resmed-airsense (both MIT, see NOTICE). ResMed publishes none of it.
 */

/** Which way a message goes, and whether only the two can read it. */
public enum class AirSenseLane(internal val type: Int) {
    ASKED(0x0393),
    SAID(0x0392),
    ASKED_SEALED(0x0397),
    SAID_SEALED(0x0396),
}

/** One message, whole. */
public class AirSenseFrame(public val lane: AirSenseLane, public val body: ByteArray) {
    init {
        require(body.size <= MOST) { "A message carries $MOST bytes at most, not ${body.size}" }
    }

    /** As it is sent: a head, with a sum that shows whether the [body] came as it left and another one for the head itself, and then the body. */
    public fun bytes(): ByteArray {
        val all = ByteArray(HEAD + body.size)
        BEGINNING.copyInto(all)
        all.put(4, 2, lane.type.toLong())
        all.put(6, 2, body.size.toLong())
        all.put(8, 4, sum(body, 0, body.size))
        all.put(12, 4, sum(all, 4, 8))
        body.copyInto(all, HEAD)
        return all
    }

    private fun ByteArray.put(at: Int, size: Int, number: Long) = repeat(size) { this[at + it] = (number shr 8 * it).toByte() }

    internal companion object {
        val BEGINNING = "bebafeca".hexToByteArray()
        const val HEAD = 16
        const val MOST = 0xFFFF

        /** The sum that zip files have. */
        fun sum(bytes: ByteArray, from: Int, size: Int): Long = CRC32().apply { update(bytes, from, size) }.value
    }
}

/** Puts together what the machine says, piece by piece. What doesn't add up is left out, and never takes the next message along. */
public class AirSenseStream {
    private val held = ByteArray(AirSenseFrame.HEAD + AirSenseFrame.MOST)
    private var size = 0

    /** Up to here nothing else began inside of the message that is still coming. */
    private var searched = 1

    /** Gives the messages that this [piece] made whole: none, one, or more. */
    public fun add(piece: ByteArray): List<AirSenseFrame> {
        if (piece.size > held.size) return emptyList()
        // So much without a message in it is noise. The end of it may be the beginning of one.
        if (size + piece.size > held.size) drop(size + piece.size - held.size)
        piece.copyInto(held, size)
        size += piece.size
        return buildList { while (true) add(next() ?: break) }
    }

    private fun next(): AirSenseFrame? {
        while (true) {
            val start = (0..size - AirSenseFrame.BEGINNING.size).firstOrNull(::begins)
            // One that was cut in its first four bytes may still go on.
            drop(start ?: maxOf(0, size - AirSenseFrame.BEGINNING.size + 1))
            if (start == null || size < AirSenseFrame.HEAD) return null
            val whole = AirSenseFrame.HEAD + number(6, 2).toInt()
            when {
                !isHead(0) -> drop(1)
                size < whole -> drop(another() ?: return null)
                // Its end is the beginning of another one, so only the head goes.
                AirSenseFrame.sum(held, AirSenseFrame.HEAD, whole - AirSenseFrame.HEAD) != number(8, 4) -> drop(1)
                else -> {
                    val lane = AirSenseLane.entries.firstOrNull { it.type.toLong() == number(4, 2) }
                    val body = held.copyOfRange(AirSenseFrame.HEAD, whole)
                    drop(whole)
                    if (lane != null) return AirSenseFrame(lane, body)
                }
            }
        }
    }

    /** Where another message begins inside of the one that is still coming, which then lost a piece and won't be whole. */
    private fun another(): Int? {
        val last = size - AirSenseFrame.HEAD
        return (searched..last).firstOrNull { begins(it) && isHead(it) }.also { if (it == null) searched = maxOf(searched, last + 1) }
    }

    private fun begins(at: Int) = AirSenseFrame.BEGINNING.indices.all { held[at + it] == AirSenseFrame.BEGINNING[it] }

    private fun isHead(at: Int) = AirSenseFrame.sum(held, at + 4, 8) == number(at + 12, 4)

    private fun number(at: Int, size: Int): Long = (0 until size).sumOf { (held[at + it].toLong() and 0xFF) shl 8 * it }

    private fun drop(bytes: Int) {
        if (bytes == 0) return
        held.copyInto(held, 0, bytes, size)
        size -= bytes
        searched = 1
    }
}
