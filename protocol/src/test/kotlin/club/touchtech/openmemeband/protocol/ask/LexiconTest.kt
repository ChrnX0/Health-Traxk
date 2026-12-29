package club.touchtech.openmemeband.protocol.ask

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LexiconTest {
    private val now = AskNow(LocalDate.of(2026, 12, 16))

    private fun lexicon(fill: Lexicon.() -> Unit) = Lexicon().apply(fill)

    /** What the words can be from the first one on, as "how many of them: what". */
    private fun Lexicon.all(text: String, at: Int = 0) = match(Tokens.of(text), at, now).map { (end, value) -> "$end: $value" }

    @Test
    fun `what may be left out, and one of several`() = lexicon { say("total", "[o] total [(geral|de tudo)]") }.run {
        for (text in listOf("total", "o total", "total geral", "o total geral", "total de tudo", "o total de tudo")) assertEquals("${text.split(' ').size}: total", all(text).last(), text)
        assertEquals(emptyList(), all("geral"))
        assertEquals(emptyList(), all("o geral"))
        assertEquals(setOf("o", "total", "geral", "de", "tudo"), known)
    }

    @Test
    fun `every way to read the words is told, the shorter one too`() = lexicon {
        say("a day", "sexta [feira]")
        say("the sixth", "sexta")
        say("a night", "sexta feira a noite; sexta a noite")
    }.run {
        assertEquals(listOf("1: a day", "1: the sixth", "2: a day", "4: a night"), all("sexta feira a noite").sorted())
        assertEquals(listOf("1: a day", "1: the sixth", "3: a night"), all("sexta à noite").sorted())
        assertEquals(listOf("3: a day", "3: the sixth"), all("foi na sexta", at = 2).sorted())
    }

    @Test
    fun `any form of a verb, and when it was`() = lexicon {
        forms("dormir", present = "durmo dorme", past = "dormi", other = "dormir")
        say("[eu] {dormir} [(muito|pouco)]") { "sleep $tense" }
    }.run {
        assertEquals(listOf("2: sleep PRESENT", "3: sleep PRESENT"), all("eu durmo pouco"))
        assertEquals(listOf("1: sleep PAST"), all("dormi"))
        assertEquals(listOf("1: sleep null"), all("dormir"))
        assertEquals(setOf("eu", "durmo", "dorme", "dormi", "dormir", "muito", "pouco"), known)
    }

    @Test
    fun `slots give their values in the order they are said`() = lexicon {
        slot("@day") { say(2, "segunda"); say(3, "terca [feira]") }
        say("(de|da) @day (a|ate) @day") { "from ${at<Int>(0)} to ${at<Int>(1)}" }
        say("[da] @day") { at<Int>(0).takeIf { it > 2 } }
    }.run {
        assertEquals(listOf("4: from 3 to 2"), all("de terça a segunda"))
        assertEquals(listOf("4: from 2 to 3", "5: from 2 to 3"), all("da segunda até terça feira"))
        assertEquals(emptyList(), all("segunda"), "What makes nothing of the words is no way to read them")
    }

    @Test
    fun `a pattern is not kept as every row of words that it stands for`() {
        // Sixty words that may each be there or not are more rows than there are grains of sand.
        val words = ('a'..'z').flatMap { listOf("${it}a", "${it}o", "${it}e") }.take(60)
        lexicon { say("all", words.joinToString(" ") { "[$it]" } + " fim") }.run {
            assertEquals(listOf("4: all"), all("ba ko te fim"))
            assertEquals(emptyList(), all("ko ba fim"))
        }
    }

    @Test
    fun `a pattern that is written wrong is told at once`() {
        for (wrong in listOf("(a|b", "a) b", "[a", "{dormir} bem", "no @mes")) assertFailsWith<IllegalArgumentException>(wrong) { lexicon { say("x", wrong) } }
    }
}
