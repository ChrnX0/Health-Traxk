package club.touchtech.openmemeband.protocol.airsense

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Several of these come from the tests of hms-cpap (MIT, see NOTICE), and so does the frame that is written out. */
class AirSenseFramesTest {
    private val short = AirSenseFrame(AirSenseLane.SAID, """{"id":1}""".toByteArray())
    private val sealed = AirSenseFrame(AirSenseLane.SAID_SEALED, "0123456789abcdef0123456789abcdef".toByteArray())

    private fun AirSenseStream.all(bytes: ByteArray, size: Int): List<AirSenseFrame> =
        (bytes.indices step size).flatMap { add(bytes.copyOfRange(it, minOf(it + size, bytes.size))) }

    private fun assertSame(expected: List<AirSenseFrame>, heard: List<AirSenseFrame>) {
        assertEquals(expected.map { it.lane }, heard.map { it.lane })
        expected.zip(heard).forEach { (one, other) -> assertContentEquals(one.body, other.body) }
    }

    @Test
    fun `a message is written as the machine takes it`() {
        val frame = AirSenseFrame(AirSenseLane.ASKED, """{"id":1}""".toByteArray())
        assertEquals("bebafeca93030800c5f85d44476e769d7b226964223a317d", frame.bytes().toHexString())
    }

    @Test
    fun `each way has a number of its own, clear and sealed`() {
        assertEquals(
            mapOf(AirSenseLane.ASKED to "9303", AirSenseLane.SAID to "9203", AirSenseLane.ASKED_SEALED to "9703", AirSenseLane.SAID_SEALED to "9603"),
            AirSenseLane.entries.associateWith { AirSenseFrame(it, ByteArray(1)).bytes().copyOfRange(4, 6).toHexString() },
        )
    }

    @Test
    fun `what doesn't fit in one message isn't sent`() {
        assertEquals(16 + 0xFFFF, AirSenseFrame(AirSenseLane.ASKED, ByteArray(0xFFFF)).bytes().size)
        assertFailsWith<IllegalArgumentException> { AirSenseFrame(AirSenseLane.ASKED, ByteArray(0x10000)) }
    }

    @Test
    fun `an answer comes in pieces of any size`() {
        val bytes = short.bytes() + sealed.bytes()
        for (size in listOf(1, 3, 15, 16, 17, 20, 100)) assertSame(listOf(short, sealed), AirSenseStream().all(bytes, size))
    }

    /** The settings are the longest answer that it gives, far longer than a piece of a log. */
    @Test
    fun `a long answer comes whole`() {
        val long = AirSenseFrame(AirSenseLane.SAID_SEALED, Random(5).nextBytes(60_000))
        assertSame(listOf(long, short), AirSenseStream().all(long.bytes() + short.bytes(), 182))
    }

    @Test
    fun `noise before a message takes nothing from it`() {
        assertSame(listOf(short, sealed), AirSenseStream().add(byteArrayOf(0x11, 0x22, 0xBE.toByte()) + short.bytes() + sealed.bytes()))
    }

    /** What is lost is one message. The one after it is heard as soon as it is here, without waiting for the bytes that won't come. */
    @Test
    fun `a message that lost its middle doesn't take the next one along`() {
        val stream = AirSenseStream()
        assertEquals(emptyList(), stream.add(sealed.bytes().copyOf(20)))
        assertSame(listOf(short), stream.add(short.bytes()))
        assertSame(listOf(sealed), stream.add(sealed.bytes()))
    }

    @Test
    fun `a message that was changed on the way isn't heard`() {
        for (at in short.bytes().indices) {
            val changed = short.bytes().also { it[at] = (it[at].toInt() xor 0x10).toByte() }
            assertSame(listOf(sealed), AirSenseStream().all(changed + sealed.bytes(), 20))
        }
    }

    @Test
    fun `the four bytes that begin a message may be inside of one`() {
        val tricky = AirSenseFrame(AirSenseLane.SAID, short.bytes().copyOf(4) + ByteArray(12) { it.toByte() })
        assertSame(listOf(tricky), AirSenseStream().all(tricky.bytes(), 20))
        // Even a whole message inside of another one is only its content.
        val nested = AirSenseFrame(AirSenseLane.SAID, short.bytes())
        assertSame(listOf(nested), AirSenseStream().add(nested.bytes()))
    }

    @Test
    fun `a message of a kind that nobody knows is passed over`() {
        val strange = sealed.bytes().also { bytes ->
            bytes[4] = 0x55
            val head = java.util.zip.CRC32().apply { update(bytes, 4, 8) }.value
            for (i in 0 until 4) bytes[12 + i] = (head shr 8 * i).toByte()
        }
        assertSame(listOf(short), AirSenseStream().add(strange + short.bytes()))
    }

    @Test
    fun `endless noise fills no memory and hides no message`() {
        val stream = AirSenseStream()
        val noise = Random(7)
        repeat(3_000) { assertEquals(emptyList(), stream.add(noise.nextBytes(182))) }
        assertSame(listOf(short), stream.add(short.bytes()))
        // Nor does one that says that it is long and never ends.
        val endless = AirSenseFrame(AirSenseLane.SAID, ByteArray(0xFFFF)).bytes().copyOf(200)
        assertEquals(emptyList(), stream.add(endless))
        assertSame(listOf(short), stream.add(short.bytes()))
    }
}
