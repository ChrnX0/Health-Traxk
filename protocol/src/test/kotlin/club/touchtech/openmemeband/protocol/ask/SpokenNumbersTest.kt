package club.touchtech.openmemeband.protocol.ask

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Numbers as people say them. */
class SpokenNumbersTest {
    private val portuguese = Numbers(PORTUGUESE_NUMBERS)
    private val english = Numbers(ENGLISH_NUMBERS)

    /** What all of [text] can be, which is what counts: a part of it is a part of the number. */
    private fun Numbers.whole(text: String): Set<Any> = Tokens.of(text).let { words -> (values(words, 0) + clocks(words, 0)).filter { it.first == words.size }.map { it.second }.toSet() }

    private fun Numbers.amount(text: String, value: Double, unit: Measure? = null) = assertTrue(Sense.Value(value, unit) in whole(text), "$text: ${whole(text)}")
    private fun Numbers.clock(text: String, hour: Int, minute: Int = 0) {
        val clocks = whole(text).filterIsInstance<Sense.Clock>()
        assertTrue(clocks.any { it.minute == hour * 60 + minute }, "$text: $clocks")
    }

    @Test
    fun `numbers in words`() {
        portuguese.amount("dez mil passos", 10_000.0, Measure.STEPS)
        portuguese.amount("cento e vinte e cinco", 125.0)
        portuguese.amount("dois mil e quinhentos", 2_500.0)
        portuguese.amount("mil passos", 1_000.0, Measure.STEPS)
        portuguese.amount("vinte e um dias", 21.0, Measure.DAYS)
        english.amount("two hundred and fifty", 250.0)
        english.amount("ten thousand steps", 10_000.0, Measure.STEPS)
        english.amount("twenty five", 25.0)
        english.amount("a hundred bpm", 100.0, Measure.BPM)
    }

    @Test
    fun `halves`() {
        portuguese.amount("sete horas e meia", 7.5, Measure.HOURS)
        portuguese.amount("sete e meia", 7.5)
        portuguese.amount("meia hora", 0.5, Measure.HOURS)
        portuguese.amount("uma hora e meia", 1.5, Measure.HOURS)
        english.amount("seven and a half hours", 7.5, Measure.HOURS)
        english.amount("half an hour", 0.5, Measure.HOURS)
        english.amount("an hour and a half", 1.5, Measure.HOURS)
    }

    @Test
    fun `hours and minutes`() {
        portuguese.amount("6h30", 6.5, Measure.HOURS)
        portuguese.amount("sete horas e trinta minutos", 7.5, Measure.HOURS)
        english.amount("7 hours 45 minutes", 7.75, Measure.HOURS)
    }

    @Test
    fun `fourteen by nine is said of 140 by 90`() {
        val pressure = Sense.Value(140.0, lower = 90.0)
        for (text in listOf("14 por 9", "14x9", "140 por 90", "14/9")) assertTrue(pressure in portuguese.whole(text), text)
        assertTrue(pressure in english.whole("140 over 90"))
        assertEquals(emptySet(), portuguese.whole("2 por 9"))
    }

    @Test
    fun `times of the day`() {
        portuguese.clock("onze da noite", 23)
        portuguese.clock("meia noite", 0)
        portuguese.clock("meia noite e meia", 0, 30)
        portuguese.clock("meio dia", 12)
        portuguese.clock("duas da manhã", 2)
        portuguese.clock("uma da manhã", 1)
        portuguese.clock("três da tarde", 15)
        portuguese.clock("doze da noite", 0)
        portuguese.clock("dez e quinze da noite", 22, 15)
        portuguese.clock("23h", 23)
        portuguese.clock("22:30", 22, 30)
        english.clock("eleven pm", 23)
        english.clock("12 am", 0)
        english.clock("12 pm", 12)
        english.clock("7:15 in the evening", 19, 15)
        english.clock("ten at night", 22)
        english.clock("one in the morning", 1)
    }

    @Test
    fun `no day has a 25th hour`() = assertEquals(emptyList(), portuguese.whole("25 horas").filterIsInstance<Sense.Clock>())
}
