package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AssistantAnswerComparisonTest {
    private val claude = """
        ## Resumo
        - O sono profundo somou 52 minutos, abaixo da sua média recente.
        - A frequência cardíaca mínima foi 48 bpm durante a madrugada.
        Talvez o despertar às 4h tenha reduzido o sono REM.
    """.trimIndent()

    private val gemini = """
        O sono profundo ficou em 52 minutos, abaixo da média recente.
        Houve 3 despertares registrados pela pulseira.
        Não é possível confirmar a causa sem dados do diário.
    """.trimIndent()

    @Test
    fun `pairs sentences that share the same measurements`() {
        val result = AssistantAnswerComparison.compare(claude, gemini)
        assertEquals(1, result.agreements.size)
        assertTrue(result.agreements.single().first.contains("52 minutos"))
        assertTrue(result.agreements.single().second.contains("52 minutos"))
        assertTrue(result.onlyFirst.any { it.contains("48 bpm") })
        assertTrue(result.onlySecond.any { it.contains("3 despertares") })
    }

    @Test
    fun `flags hedged sentences as uncertainty in both languages`() {
        val result = AssistantAnswerComparison.compare(claude, gemini)
        assertTrue(result.uncertainFirst.single().startsWith("Talvez"))
        assertTrue(result.uncertainSecond.single().startsWith("Não é possível"))
        assertTrue(AssistantAnswerComparison.isUncertain("This may reflect a late caffeine intake."))
        assertFalse(AssistantAnswerComparison.isUncertain("Deep sleep lasted 52 minutes."))
    }

    @Test
    fun `strips markdown and drops fragments without content`() {
        val sentences = AssistantAnswerComparison.sentences("## Resumo\n1) Sono profundo durou 52 minutos.\n- ok")
        assertEquals(listOf("Sono profundo durou 52 minutos."), sentences)
    }

    @Test
    fun `identical answers agree fully and unrelated answers do not`() {
        val same = AssistantAnswerComparison.compare(gemini, gemini)
        assertEquals(1.0, same.overallSimilarity)
        assertTrue(same.onlyFirst.isEmpty() && same.onlySecond.isEmpty())
        val unrelated = AssistantAnswerComparison.compare(
            "Caminhadas leves ajudam na recuperação muscular.",
            "The resting heart rate stayed stable overnight.",
        )
        assertTrue(unrelated.agreements.isEmpty())
        assertEquals(0.0, unrelated.overallSimilarity)
    }

    @Test
    fun `empty answers produce an empty comparison`() {
        val result = AssistantAnswerComparison.compare("", "")
        assertTrue(result.agreements.isEmpty())
        assertEquals(0.0, result.overallSimilarity)
    }

    @Test
    fun `fingerprint changes with question or data`() {
        val base = AssistantAnswerComparison.fingerprint("Pergunta", "{\"a\":1}")
        assertEquals(12, base.length)
        assertEquals(base, AssistantAnswerComparison.fingerprint("Pergunta", "{\"a\":1}"))
        assertNotEquals(base, AssistantAnswerComparison.fingerprint("Pergunta", "{\"a\":2}"))
        assertNotEquals(base, AssistantAnswerComparison.fingerprint("Outra", "{\"a\":1}"))
        assertNotEquals(
            AssistantAnswerComparison.fingerprint("ab", "c"),
            AssistantAnswerComparison.fingerprint("a", "bc"),
        )
    }
}
