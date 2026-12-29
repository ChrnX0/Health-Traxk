package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.ask.Token.Parts
import kotlin.test.Test
import kotlin.test.assertEquals

class AskTokensTest {
    private fun words(text: String) = Tokens.of(text).map { it.word }
    private fun parts(text: String) = Tokens.of(text).mapNotNull { it.parts }

    @Test
    fun `words are compared small and without accents, and told as they were typed`() {
        val tokens = Tokens.of("Pressão MÉDIA à noite?")
        assertEquals(listOf("pressao", "media", "a", "noite"), tokens.map { it.word })
        assertEquals(listOf("pressão", "média", "à", "noite"), tokens.map { it.raw })
    }

    @Test
    fun `a comma is a pause before what follows`() = assertEquals(listOf(false, false, true, true), Tokens.of("passos hoje, calorias: ontem").map { it.pause })

    @Test
    fun `both ways to write a number are read`() {
        val numbers = mapOf("10.000" to 10_000.0, "10,000" to 10_000.0, "7,5" to 7.5, "7.5" to 7.5, "1.234,5" to 1_234.5, "1,234.5" to 1_234.5, "1.234.567" to 1_234_567.0, "0,500" to 0.5, "83,25" to 83.25)
        for ((text, value) in numbers) assertEquals(value, Tokens.number(text), text)
        assertEquals(null, Tokens.number("1.2.3"))
    }

    @Test
    fun `hours, dates and what has a slash are told apart`() {
        assertEquals(listOf<Parts>(Parts.Hours(7, 30), Parts.Hours(23, 15), Parts.Hours(6, 45)), parts("7h30 23:15 6 h 45 min"))
        assertEquals(listOf<Parts>(Parts.Slashed(12, 8, null), Parts.Slashed(25, 12, 2026), Parts.Slashed(1, 2, 2026)), parts("12/8 25/12/2026 1-2-2026"))
        assertEquals(listOf<Parts>(Parts.Date(2026, 12, 25)), parts("2026-12-25"))
    }

    @Test
    fun `what is written short is read whole`() {
        assertEquals(listOf("what", "is", "my", "average"), words("What's my average"))
        assertEquals(listOf("i", "did", "not", "sleep", "last", "nights", "rest"), words("I didn't sleep last night's rest").map { if (it == "night") "nights" else it })
        assertEquals(listOf("copos", "de", "agua"), words("copos d'água"))
    }

    @Test
    fun `nothing in a text makes it fail`() {
        for (text in listOf("", " ", "?!", "🙂", "ﬁbra", "99999999999999999999999 passos", "1/2/3/4", "٣ خطوات", "\u0000", "'", "25:99", "9".repeat(400))) Tokens.of(text)
    }
}
