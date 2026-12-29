package club.touchtech.openmemeband.protocol.tv

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class TvFramesTest {
    @Test
    fun everySizeComesBackWhole() {
        val sizes = listOf(0, 1, 127, 128, 129, 16_383, 16_384, 70_000, TvFrames.LIMIT)
        val messages = sizes.map { Random(it).nextBytes(it) }
        val out = ByteArrayOutputStream()
        messages.forEach { TvFrames.write(out, it) }
        val input = InSmallPieces(out.toByteArray())
        messages.forEach { assertContentEquals(it, TvFrames.read(input)) }
        assertNull(TvFrames.read(input))
    }

    @Test
    fun lengthIsAVarint() {
        val out = ByteArrayOutputStream()
        TvFrames.write(out, ByteArray(300))
        assertEquals(listOf(0xAC, 0x02), out.toByteArray().take(2).map { it.toInt() and 0xFF })
    }

    @Test
    fun whatIsNotAMessageIsRefused() {
        assertFailsWith<EOFException> { TvFrames.read(ByteArrayInputStream(byteArrayOf(5, 1, 2))) }
        assertFailsWith<EOFException> { TvFrames.read(ByteArrayInputStream(byteArrayOf(0x80.toByte()))) }
        assertFailsWith<IOException> { TvFrames.read(ByteArrayInputStream(ByteArray(12) { -1 })) }
        // 256 KiB and one byte.
        assertFailsWith<IOException> { TvFrames.read(ByteArrayInputStream(byteArrayOf(0x81.toByte(), 0x80.toByte(), 0x10))) }
    }

    /** Waiting for the next message may be given up and begun again; half a message may not. */
    @Test
    fun aWaitCanOnlyBeResumedBetweenMessages() {
        val script = ArrayDeque(listOf(null, 2, 7, 8, null, 3, 1, null))
        val input = object : InputStream() {
            override fun read(): Int = script.removeFirst() ?: throw SocketTimeoutException()
            override fun read(b: ByteArray, off: Int, len: Int): Int = read().also { b[off] = it.toByte() }.let { 1 }
        }
        assertFailsWith<SocketTimeoutException> { TvFrames.read(input) }
        assertContentEquals(byteArrayOf(7, 8), TvFrames.read(input))
        assertFailsWith<SocketTimeoutException> { TvFrames.read(input) }
        assertFalse(assertFailsWith<IOException> { TvFrames.read(input) } is SocketTimeoutException)
    }

    /** A network hands bytes over as they come, seldom a whole message at a time. */
    private class InSmallPieces(bytes: ByteArray) : InputStream() {
        private val source = ByteArrayInputStream(bytes)
        override fun read(): Int = source.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = source.read(b, off, minOf(len, 1000))
    }
}
