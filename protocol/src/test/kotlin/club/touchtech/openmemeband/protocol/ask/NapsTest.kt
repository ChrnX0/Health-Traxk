package club.touchtech.openmemeband.protocol.ask

import kotlin.test.Test
import kotlin.test.assertEquals

/** How long somebody napped is told in time. On which days they did is what the diary of the night tells. */
class NapsTest {
    private fun made() = MadeHistory().apply { put("naps", day(1), 30); put("naps", day(3), 50); tag(day(1), "nap") }

    private fun MadeHistory.about(words: String): About = ask(words).question.about

    @Test
    fun `how long a nap was is asked of its minutes`() = made().run {
        for (words in listOf("cochilos, quanto tempo", "quanto tempo cochilei ontem?", "quantos minutos de cochilo ontem?", "how long did I nap yesterday?"))
            assertEquals(About.Number("naps"), about(words), words)
        assertEquals(30.0, said<Said.One>("quanto tempo cochilei ontem?").amount.value)
    }

    @Test
    fun `on which days is still of what was noted`() = made().run {
        for (words in listOf("quantos dias cochilei?", "há quanto tempo não cochilo?", "how many days did I nap?"))
            assertEquals(About.Tag("nap"), about(words), words)
    }
}
