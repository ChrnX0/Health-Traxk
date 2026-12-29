package club.touchtech.openmemeband.protocol.ask

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class QuestionReaderTest {
    private val now = AskNow(LocalDate.of(2026, 12, 16))
    private val reader = QuestionReader(QuestionReader.PORTUGUESE)
    private fun asked(text: String) = assertIs<Understood.Asked>(reader.read(text, now), text)

    @Test
    fun `a question is read in the language it was asked in, whichever the phone's is`() {
        val english = QuestionReader(QuestionReader.ENGLISH)
        for ((text, key) in listOf("quantos passos dei ontem?" to "steps", "how many steps did I take yesterday?" to "steps", "peso de ontem" to "weight", "yesterday's weight" to "weight")) {
            for (one in listOf(reader, english)) {
                val read = assertIs<Understood.Asked>(one.read(text, now), text)
                assertEquals(About.Number(key), read.questions.single().about, text)
                assertEquals(emptyList(), read.unknown, text)
            }
        }
    }

    @Test
    fun `what no rule could use is told back as it was typed`() {
        assertEquals(listOf("Açaí"), asked("quantos passos dei com Açaí ontem?").unknown.map { it.replaceFirstChar(Char::uppercase) })
        assertEquals(emptyList(), asked("quantos passos dei ontem?").unknown)
    }

    @Test
    fun `a mended word is told, with what was typed`() = assertEquals(listOf("batimneto" to "batimento"), asked("batimneto de ontem").fixed)

    @Test
    fun `at most six questions are answered at once`() {
        val read = asked("passos, calorias, sono, estresse, peso, oxigênio, pressão e temperatura de ontem")
        assertEquals(6, read.questions.size)
    }

    @Test
    fun `nothing asked is nothing understood`() {
        for (text in listOf("", "   ", "?", "🙂🙂", "oi", "hello", "asdf qwer")) assertEquals(Understood.Why.NOTHING, assertIs<Understood.Refused>(reader.read(text, now), text).why, text)
    }

    /** Whatever words come in whatever order, a question that was read has to be one that can be answered. */
    @Test
    fun `no row of words makes the reader fail`() {
        val random = Random(20261216)
        val languages = listOf(portuguese(), english()).map { it.lexicon.known.sorted() }
        val extra = listOf("7h30", "23:15", "10.000", "7,5", "12/8", "31/12", "2026", "2025", "5", "30", "+", "<", "%", ",", "?", "xyz", "14/9", "80")
        var before: Understood.Asked? = null
        var today = now
        repeat(2_000) { round ->
            val words = languages[round % 2]
            val text = List(1 + random.nextInt(9)) { if (random.nextInt(6) == 0) extra.random(random) else words.random(random) }.joinToString(" ")
            // One question goes on from another on the same day.
            val goesOn = random.nextInt(4) == 0
            if (!goesOn) today = AskNow(LocalDate.of(2026, 1, 1).plusDays(random.nextLong(800)), DayOfWeek.entries.random(random), random.nextBoolean())
            val read = try {
                reader.read(text, today, before.takeIf { goesOn })
            } catch (e: Exception) {
                throw AssertionError("\"$text\" on ${today.today}", e)
            }
            before = read as? Understood.Asked
            for (question in before?.questions.orEmpty()) sound(question, today, text)
        }
    }

    private fun sound(question: Question, now: AskNow, text: String) {
        val told = "\"$text\" on ${now.today}: $question"
        for (span in listOfNotNull(question.span, question.than)) assertTrue(span.last <= now.today, told)
        assertTrue(question.top in 1..1_000, told)
        when (question.want) {
            Want.AGAINST -> assertTrue(question.than != null || question.other != null || question.span == null, told)
            Want.TOGETHER -> assertTrue(question.other != null, told)
            Want.GROUPS -> assertTrue(question.beside != null, told)
            else -> {}
        }
        (question.about as? About.Number)?.let { AskNumbers[it.key] }
        (question.other as? About.Number)?.let { AskNumbers[it.key] }
    }
}
