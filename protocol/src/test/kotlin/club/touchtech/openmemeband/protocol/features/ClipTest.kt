package club.touchtech.openmemeband.protocol.features

import kotlin.test.Test
import kotlin.test.assertEquals

class ClipTest {
    @Test
    fun `an emoji on the limit is left out whole`() {
        assertEquals("ab", "ab\uD83C\uDF89".clip(3))
        assertEquals("ab\uD83C\uDF89", "ab\uD83C\uDF89c".clip(4))
        assertEquals("abc", "abc".clip(3))
        assertEquals("abc", "abcd".clip(3))
        assertEquals("", "\uD83C\uDF89".clip(1))
        assertEquals("", "abc".clip(0))
    }

    @Test
    fun `a text ends with a whole word`() {
        val text = "Reunião de condomínio, na quinta"
        assertEquals(text, text.clipWords(text.length))
        assertEquals("Reunião de condomínio, na", text.clipWords(28))
        assertEquals("Reunião de condomínio, na", text.clipWords(25))
        assertEquals("Reunião de condomínio", text.clipWords(24))
        assertEquals("Reunião (condomínio)", "Reunião (condomínio) na quinta".clipWords(22))
    }

    @Test
    fun `with no space, a text ends at another mark`() {
        assertEquals("restaurante-do-porto", "restaurante-do-porto.example.com".clipWords(24))
        assertEquals("vendas.por.atacado", "vendas.por.atacado@example.com.br".clipWords(24))
    }

    /** "O" alone would say nothing. */
    @Test
    fun `a short word is not left alone by a long one`() {
        assertEquals("O otorrinolaringologista", "O otorrinolaringologista-chefe".clipWords(24))
        assertEquals("O otorrinola", "O otorrinolaringologista".clipWords(12))
    }

    @Test
    fun `a single long word is cut where it has to be`() {
        assertEquals("789123456789", "7891234567895".clipWords(12))
        assertEquals("ab", "ab\uD83C\uDF89\uD83C\uDF89".clipWords(3))
        assertEquals("---", "--- --- ---".clipWords(3))
        assertEquals("", "abc".clipWords(0))
    }
}
