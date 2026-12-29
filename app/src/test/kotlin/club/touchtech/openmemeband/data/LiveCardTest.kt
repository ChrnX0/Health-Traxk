package club.touchtech.openmemeband.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The simulated band refuses what the program of a real one would trip over, or no test would tell. */
class LiveCardTest {
    private val green = byteArrayOf(-1, 1, 2, 3)

    private fun words(text: String) = Fields().text(1, text)
    private fun two(layout: Int = 1) = Fields().int(1, layout).message(2, words("Timer")).message(3, words("até 14:05"))
    private fun Fields.note(colour: ByteArray? = green) = message(4, words("45%").also { if (colour != null) it.bytes(2, colour) })
    private fun Fields.bar() = message(5, Fields().int(1, 1).int(2, 45))
    private fun read(live: Fields) = LiveCard.read(Message(live.encode())).toString()

    @Test
    fun `it reads both layouts`() {
        assertEquals("Timer | até 14:05", read(two()))
        assertEquals("Timer | até 14:05 | 45% | bar at 45 | quiet", read(two(3).note().bar().bool(6, true)))
    }

    @Test
    fun `a bar needs its line, the line needs its colour, and the hour needs the bar`() {
        listOf(two(3), two(3).bar(), two(3).note(), two(3).note(colour = null).bar(), two(3).note(byteArrayOf(0, 1, 2, 3)).bar(), two(3).message(4, Fields().bytes(2, green)).bar()).forEach { live ->
            assertThrows(IllegalStateException::class.java) { read(live) }
        }
    }

    @Test
    fun `nothing goes that the layout wouldn't show, and no order number`() {
        listOf(two().note(), two().bar(), two(0), two(5), two().int(7, 1)).forEach { live ->
            assertThrows(IllegalStateException::class.java) { read(live) }
        }
        listOf(Fields().int(1, 1).message(3, words("x")), Fields().int(1, 1).message(2, words("x"))).forEach { live ->
            assertThrows(IllegalStateException::class.java) { read(live) }
        }
    }
}
