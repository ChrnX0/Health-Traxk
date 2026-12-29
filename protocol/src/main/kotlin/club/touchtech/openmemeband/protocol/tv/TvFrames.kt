package club.touchtech.openmemeband.protocol.tv

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException

/** How a TV cuts its messages apart, on both of its ports: the length as a varint, then the message. */
internal object TvFrames {
    /** Far more than a TV has to say. A stranger on that port can't make the phone set aside more. */
    const val LIMIT = 256 * 1024

    /**
     * The next message, or null when the TV hung up between two of them. A [SocketTimeoutException] means that nothing
     * came, and it can be asked again; a message that stops halfway is an error like any other.
     */
    fun read(input: InputStream): ByteArray? {
        val first = input.read()
        if (first < 0) return null
        try {
            return rest(first, input)
        } catch (e: SocketTimeoutException) {
            throw IOException("stopped in a message", e)
        }
    }

    private fun rest(first: Int, input: InputStream): ByteArray {
        var b = first
        var length = 0L
        var shift = 0
        while (true) {
            length = length or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) break
            shift += 7
            if (shift > 28) throw IOException("not a length")
            b = input.read()
            if (b < 0) throw EOFException("cut off in a length")
        }
        if (length > LIMIT) throw IOException("too long")
        val message = ByteArray(length.toInt())
        var got = 0
        while (got < message.size) {
            val n = input.read(message, got, message.size - got)
            if (n < 0) throw EOFException("cut off in a message")
            got += n
        }
        return message
    }

    /** Written in one go, so the length never travels alone. */
    fun write(out: OutputStream, message: ByteArray) {
        var left = message.size
        val head = ArrayList<Byte>(3)
        while (left > 0x7F) {
            head += ((left and 0x7F) or 0x80).toByte()
            left = left ushr 7
        }
        head += left.toByte()
        out.write(head.toByteArray() + message)
        out.flush()
    }
}
