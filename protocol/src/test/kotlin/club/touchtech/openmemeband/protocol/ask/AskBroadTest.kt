package club.touchtech.openmemeband.protocol.ask

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/** A broad question about the health is about everything, with no word left unknown. */
class AskBroadTest {
    private val now = AskNow(LocalDate.of(2026, 12, 16))

    private fun check(language: String, vararg texts: String) = texts.forEach {
        val read = QuestionReader(language).read(it, now) as? Understood.Asked
        assertEquals(About.Everything, read?.questions?.single()?.about, it)
        assertEquals(emptyList(), read?.unknown, it)
    }

    @Test
    fun portuguese() = check(
        QuestionReader.PORTUGUESE,
        "me dê um parecer da minha saude", "como estou?", "como está minha saúde?", "resumo da minha saúde", "faça uma avaliação da minha saúde", "avalie minha saúde",
    )

    @Test
    fun english() = check(QuestionReader.ENGLISH, "give me an assessment of my health", "how am i doing?", "health summary")
}
