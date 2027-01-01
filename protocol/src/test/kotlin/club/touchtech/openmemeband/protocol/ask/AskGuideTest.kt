package club.touchtech.openmemeband.protocol.ask

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/** "What should I do?" is answered with what the data asks for, and never gets in the way of a question about a number. */
class AskGuideTest {
    private val now = AskNow(LocalDate.of(2026, 12, 16))

    private fun why(language: String, text: String) = (QuestionReader(language).read(text, now) as? Understood.Refused)?.why
    private fun about(language: String, text: String) = (QuestionReader(language).read(text, now) as Understood.Asked).questions.single().about

    @Test
    fun `asking what to do with no number named`() {
        listOf("o que devo fazer hoje?", "o que eu faço para ficar mais saudável?", "me dá uma dica", "o que você recomenda?", "alguma dica?", "me orienta").forEach {
            assertEquals(Understood.Why.WHAT_TO_DO, why(QuestionReader.PORTUGUESE, it), it)
        }
        listOf("what should i do today?", "how can i stay healthy?", "give me a tip", "what do you recommend?").forEach {
            assertEquals(Understood.Why.WHAT_TO_DO, why(QuestionReader.ENGLISH, it), it)
        }
    }

    @Test
    fun `a number that is named is still asked about, and medicine is still no advice`() {
        assertEquals(About.Number("sleep"), about(QuestionReader.PORTUGUESE, "o que devo fazer para dormir melhor?"))
        assertEquals(About.Number("sleep"), about(QuestionReader.PORTUGUESE, "me dá uma dica para melhorar o sono"))
        assertEquals(Understood.Why.ADVICE, why(QuestionReader.PORTUGUESE, "me dá uma dica de remédio"))
        // A word that no rule knows is not guessed at.
        assertEquals(Understood.Why.NOTHING, why(QuestionReader.PORTUGUESE, "o que devo fazer com o xaxim?"))
    }

    @Test
    fun `asking what to do after a number is not asking for the number again`() {
        val reader = QuestionReader(QuestionReader.PORTUGUESE)
        val slept = reader.read("quanto dormi hoje?", now) as Understood.Asked
        assertEquals(Understood.Why.WHAT_TO_DO, (reader.read("o que devo fazer hoje?", now, slept) as? Understood.Refused)?.why)
        assertEquals(About.Number("sleep"), (reader.read("o que devo fazer para dormir melhor?", now, slept) as Understood.Asked).questions.single().about)
    }
}
