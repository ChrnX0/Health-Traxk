package club.touchtech.openmemeband.protocol.overview

import kotlin.test.Test
import kotlin.test.assertEquals

class JudgedTest {
    private val items = listOf("Sleep: 6h 10min on average, 35min less than before, over 24 nights. SpO2 96%", "Stress: 5 points less")

    private fun message(item: Int, text: String, why: String = "because", tip: String = "") = Judged.Message(item, text, why, tip)

    private fun check(vararg said: Judged.Message) = Judged.check(items, said.toList())

    @Test
    fun `keeps what uses only the numbers of its own item`() {
        val kept = check(message(1, "You slept 6h10, 35min less.", "Across 24 nights, with SpO2 at 96."))
        assertEquals(1, kept.messages.size)
        assertEquals(0, kept.refused)
    }

    @Test
    fun `refuses a number that was worked out, converted or taken from another item`() {
        assertEquals(1, check(message(1, "You slept 370 minutes.")).refused)
        assertEquals(1, check(message(1, "Sleep less than 7 hours.")).refused)
        assertEquals(1, check(message(2, "Your sleep fell 35min.")).refused)
        assertEquals(1, check(message(1, "Fine.", tip = "Go to bed at 22:00.")).refused)
        assertEquals(1, check(message(1, "About 6,5h.")).refused)
    }

    @Test
    fun `refuses what names no item, repeats one or says nothing`() {
        assertEquals(1, check(message(3, "x")).refused)
        assertEquals(1, check(message(0, "x")).refused)
        assertEquals(1, check(message(1, " ")).refused)
        assertEquals(1, check(message(1, "x", why = "")).refused)
        assertEquals(1, check(message(2, "x"), message(2, "y")).refused)
    }

    @Test
    fun `never more than three`() {
        val four = listOf("a", "b", "c", "d")
        val kept = Judged.check(four, four.indices.map { message(it + 1, "x") })
        assertEquals(listOf(1, 2, 3), kept.messages.map { it.item })
        assertEquals(0, kept.refused)
    }
}
