package club.touchtech.openmemeband.protocol.ask

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TyposTest {
    private val known = setOf("dormi", "dormir", "corro", "corri", "batimento", "batimentos", "frequencia", "passos", "sono", "novembro", "calorias", "semana", "media")

    @Test
    fun `the slips that fingers make are followed`() {
        for ((typed, meant) in listOf("dromi" to "dormi", "passsos" to "passos", "batimeto" to "batimento", "novenbro" to "novembro", "frequensia" to "frequencia", "calroias" to "calorias", "semanaa" to "semana")) {
            assertEquals(meant, Typos.fix(typed, known), typed)
        }
    }

    @Test
    fun `two slips are followed only in a long word`() {
        assertEquals("batimentos", Typos.fix("baitmenots", known))
        assertNull(Typos.fix("seamnna", known))
    }

    @Test
    fun `a word that is as near but that nobody mistypes so stays what it is`() {
        for (word in listOf("carro", "torre", "somo", "sino", "forma")) assertNull(Typos.fix(word, known), word)
    }

    @Test
    fun `a short word is not guessed at`() = assertNull(Typos.fix("snoo", setOf("son", "no")))

    @Test
    fun `where two words lie as near none is taken`() = assertNull(Typos.fix("passeo", setOf("passei", "passeio")))

    @Test
    fun `nobody misses the first letter`() = assertNull(Typos.fix("natimento", known))

    @Test
    fun `a word that is real is no slip`() {
        assertEquals("passos", Typos.fix("passoss", known))
        assertNull(Typos.fix("passoss", known, real = setOf("passoss")))
    }

    /** Each of them was put there because the repair would have taken it for something else. One that no longer would is noise, and hides those that count. */
    @Test
    fun `the lists of real words hold nothing needless`() {
        for (language in listOf(portuguese(), english())) {
            val needless = language.real.filter { it in language.lexicon.known || Typos.fix(it, language.lexicon.known) == null }
            assertEquals(emptyList(), needless, "in ${language.tag}")
        }
    }
}
