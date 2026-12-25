package club.touchtech.openmemeband.ui.control

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ControlSearchTest {
    private val items = listOf(
        SearchText("Frequência cardíaca", "batimento coração bpm pulso alerta"),
        SearchText("Vibração por tipo de aviso", "vibrar tremer padrão"),
        SearchText("Meta atingida", "objetivo vibrar passos"),
        SearchText("Tela sempre ativa", "aod always on relógio"),
        SearchText("Bloquear ao tirar do pulso", "senha pin pagamento segurança"),
        SearchText("Encontrar o celular", "perdido achar"),
        SearchText("Encontrar a pulseira", "perdida achar"),
    )

    private fun find(query: String) = ControlSearch.find(query, items) { it }.map { it.title }

    @Test
    fun `accents and capitals do not count`() {
        assertEquals(listOf("Frequência cardíaca"), find("FREQUENCIA"))
        assertEquals(listOf("Frequência cardíaca"), find("coracao"))
    }

    @Test
    fun `half a word is enough`() = assertEquals(listOf("Bloquear ao tirar do pulso"), find("bloq"))

    @Test
    fun `a setting named after the word comes before one that only mentions it`() =
        assertEquals(listOf("Bloquear ao tirar do pulso", "Frequência cardíaca"), find("pulso"))

    @Test
    fun `every word typed has to match`() {
        assertEquals(listOf("Meta atingida"), find("vibrar meta"))
        assertTrue(find("vibrar banana").isEmpty())
    }

    @Test
    fun `words of the same family match`() = assertEquals(listOf("Vibração por tipo de aviso", "Meta atingida"), find("vibrando"))

    @Test
    fun `small joining words are ignored`() {
        assertEquals(listOf("Frequência cardíaca"), find("alerta de batimento"))
        assertEquals(listOf("Bloquear ao tirar do pulso"), find("bloquear com senha"))
        assertEquals(listOf("Meta atingida"), find("como vibrar na meta"))
        assertEquals(listOf("Meta atingida"), find("onde fica a meta"))
        assertEquals(listOf("Bloquear ao tirar do pulso"), find("where is the pin"))
        // Typed alone, it is a word as any other.
        assertEquals(listOf("Vibração por tipo de aviso"), find("por"))
    }

    @Test
    fun `the band may be named or not`() {
        assertEquals(listOf("Frequência cardíaca"), find("batimento da pulseira"))
        assertEquals(listOf("Bloquear ao tirar do pulso"), find("senha do relógio"))
        // While it is being typed.
        assertEquals(listOf("Frequência cardíaca"), find("batimento da pulse"))
        // What says it too comes first.
        assertEquals(listOf("Encontrar a pulseira", "Encontrar o celular"), find("achar pulseira"))
        assertEquals(listOf("Encontrar a pulseira"), find("pulseira"))
        assertTrue(find("banana da pulseira").isEmpty())
        assertTrue(find("band watch").isEmpty())
    }

    @Test
    fun `nothing typed finds nothing`() {
        assertTrue(find("").isEmpty())
        assertTrue(find("  - ").isEmpty())
    }
}
