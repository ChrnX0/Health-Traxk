package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.toHex
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveNoticeTest {
    private val delivery = LiveNotice(
        id = 2_000_007,
        packageName = "com.example.food",
        appName = "Comida",
        words = LiveWords("Pedido a caminho", "Rua das Flores, 12", listOf("19:25"), percent = 45),
        postedAt = LocalDateTime.of(2026, 12, 28, 19, 5, 7),
        quiet = false,
    )

    /** The notice as the band reads it, and in it what makes it a live one. */
    private fun notice(n: LiveNotice): ProtoMessage = ProtoMessage.parse(Alerts.live(n)).message(9)!!.message(3)!!.message(1)!!
    private fun live(n: LiveNotice): ProtoMessage = notice(n).message(14)!!

    @Test
    fun `a live notice is a notice like any other, with one part more`() {
        val command = ProtoMessage.parse(Alerts.live(delivery))
        assertEquals(7, command.int(1))
        assertEquals(0, command.int(2))
        val n = notice(delivery)
        assertEquals("com.example.food", n.string(1))
        assertEquals("Comida", n.string(2))
        assertEquals("Pedido a caminho", n.string(3))
        assertEquals("", n.string(4))
        assertEquals("Rua das Flores, 12", n.string(5))
        assertEquals("20261228T190507", n.string(6))
        assertEquals(2_000_007, n.int(7))
        assertEquals(setOf(1, 2, 3, 4, 5, 6, 7, 14), n.fieldNumbers, "nor a call, nor a button that opens the phone")
    }

    @Test
    fun `when the phone knows how far it is, there is a bar with a line over it`() {
        val live = live(delivery)
        assertEquals(3, live.int(1), "the title, the text, a line and a bar")
        assertEquals("Pedido a caminho", live.message(2)!!.string(1))
        assertEquals("Rua das Flores, 12", live.message(3)!!.string(1))
        assertEquals("45%\u00A0· 19:25", live.message(4)!!.string(1))
        assertEquals("ff7fd6ae", live.message(4)!!.bytes(2)!!.toHex(), "without a colour of its own the band draws this line in black")
        assertEquals(1, live.message(5)!!.int(1))
        assertEquals(45, live.message(5)!!.int(2))
        assertEquals("ff7fd6ae", live.message(5)!!.bytes(3)!!.toHex())
    }

    @Test
    fun `when nobody knows how far it is, two lines tell it all`() {
        val live = live(delivery.copy(words = delivery.words.copy(percent = null)))
        assertEquals(1, live.int(1))
        assertEquals("Pedido a caminho", live.message(2)!!.string(1))
        assertEquals("Rua das Flores, 12\u00A0· 19:25", live.message(3)!!.string(1))
        assertFalse(live.has(4) || live.has(5), "a bar without a value would stop at zero")
    }

    @Test
    fun `only what is quiet is told as a mere renewal`() {
        assertEquals(false, live(delivery).bool(6))
        assertEquals(true, live(delivery.copy(quiet = true)).bool(6))
    }

    @Test
    fun `no order number goes, or the band would ignore what comes with a smaller one`() {
        assertFalse(live(delivery).has(7))
        assertFalse(live(delivery.copy(quiet = true)).has(7))
    }

    @Test
    fun `a bar stays between nothing and all of it`() {
        fun bar(percent: Int) = live(delivery.copy(words = delivery.words.copy(percent = percent))).message(5)!!.int(2)
        assertEquals(0, bar(-3))
        assertEquals(0, bar(0))
        assertEquals(100, bar(100))
        assertEquals(100, bar(260), "one number too large and the band drops the whole message")
    }

    @Test
    fun `words with nothing in them are sent all the same, because the band reads them without looking`() {
        val live = live(delivery.copy(words = LiveWords("", "")))
        assertEquals("", live.message(2)!!.string(1))
        assertEquals("", live.message(3)!!.string(1))
    }

    @Test
    fun `a long text is cut as in any notice`() {
        val long = LiveNotice(1, "a.b", "", LiveWords("á".repeat(100), "é".repeat(400), listOf("í".repeat(100)), 7), delivery.postedAt, quiet = false)
        val n = notice(long)
        assertEquals("UNKNOWN", n.string(2))
        val live = live(long)
        listOf(2 to 64, 3 to 512, 4 to 64).forEach { (field, max) ->
            val text = live.message(field)!!.string(1)!!
            assertTrue(text.toByteArray().size in max - 2..max && text.endsWith("…"), "$field: ${text.toByteArray().size}")
        }
        assertEquals(n.string(3), live.message(2)!!.string(1))
        assertEquals(n.string(5), live.message(3)!!.string(1))
    }

    @Test
    fun `the bytes of a small one`() {
        val small = LiveNotice(1, "a", "b", LiveWords("t", "x", percent = 5), LocalDateTime.of(2026, 1, 2, 3, 4, 5), quiet = true)
        assertEquals(
            hex(
                """
                08 07 10 00 4a 4d 1a 4b 0a 49
                   0a 01 61  12 01 62  1a 01 74  22 00  2a 01 78  32 0f 3230323630313032543033303430 35  38 01
                   72 26
                      08 03  12 03 0a 01 74  1a 03 0a 01 78
                      22 0a 0a 02 35 25 12 04 ff 7f d6 ae
                      2a 0a 08 01 10 05 1a 04 ff 7f d6 ae
                      30 01
                """,
            ).toHex(),
            Alerts.live(small).toHex(),
        )
    }
}
