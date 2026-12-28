package club.touchtech.openmemeband.protocol.features

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LivePaceTest {
    private val shown = LiveWords("Pedido a caminho", "Chega em 12 min", listOf("19:25"), 45)

    private fun after(now: LiveWords, navigation: Boolean = false, from: LiveWords = shown) = LivePace.after(from, now, navigation)

    @Test
    fun `other words go half a minute after the last message`() {
        assertEquals(30_000L, after(shown.copy(title = "Pedido na porta")))
        assertEquals(30_000L, after(shown.copy(text = "O entregador chegou")))
        assertEquals(30_000L, after(shown.copy(extras = listOf("agora"))))
        assertEquals(30_000L, after(shown.copy(extras = emptyList())))
        assertEquals(30_000L, after(shown.copy(title = "Pedido na porta", percent = 80)))
    }

    @Test
    fun `other numbers wait for a whole minute`() {
        assertEquals(60_000L, after(shown.copy(text = "Chega em 9 min")))
        assertEquals(60_000L, after(shown.copy(extras = listOf("19:31"))))
        assertEquals(60_000L, after(LiveWords("a", "faltam 800 m"), from = LiveWords("a", "faltam 1.200 m")))
        assertEquals(30_000L, after(LiveWords("a", "faltam 800 m"), from = LiveWords("a", "faltam 1,2 km")), "another unit is another word")
    }

    @Test
    fun `the bar alone moves by steps that can be seen`() {
        assertNull(after(shown.copy(percent = 46)))
        assertNull(after(shown.copy(percent = 49)))
        assertEquals(60_000L, after(shown.copy(percent = 50)))
        assertEquals(60_000L, after(shown.copy(percent = 40)), "back too")
        assertNull(after(shown.copy(percent = 41)))
        assertEquals(60_000L, after(shown.copy(percent = 100), from = shown.copy(percent = 97)), "the end is worth telling")
        assertEquals(60_000L, after(shown.copy(text = "Chega em 11 min", percent = 46)))
    }

    @Test
    fun `a bar that comes or goes is another look`() {
        assertEquals(30_000L, after(shown.copy(percent = null)))
        assertEquals(30_000L, after(shown, from = shown.copy(percent = null)))
    }

    @Test
    fun `the way to somewhere goes on every five seconds`() {
        assertEquals(5_000L, after(shown.copy(text = "Vire à direita"), navigation = true))
        assertEquals(5_000L, after(shown.copy(text = "Chega em 11 min"), navigation = true))
        assertEquals(5_000L, after(shown.copy(percent = 50), navigation = true))
        assertNull(after(shown.copy(percent = 46), navigation = true))
    }

    @Test
    fun `what the wrist already says is not said again`() {
        assertNull(after(shown.copy()))
        assertNull(after(shown.copy(), navigation = true))
        assertNull(after(shown.copy(extras = listOf("19:25", "12 min"))), "the text has it already")
    }

    @Test
    fun `only other words are news`() {
        assertTrue(LivePace.isNews(shown, shown.copy(title = "Pedido na porta")))
        assertTrue(LivePace.isNews(shown, shown.copy(text = "O entregador chegou")))
        assertTrue(LivePace.isNews(shown, shown.copy(extras = listOf("agora"))))
        assertFalse(LivePace.isNews(shown, shown.copy(text = "Chega em 9 min", extras = listOf("19:31"), percent = 80)))
        assertFalse(LivePace.isNews(shown, shown.copy(percent = null)), "a bar that goes says nothing by itself")
        assertFalse(LivePace.isNews(shown, shown.copy()))
    }
}
