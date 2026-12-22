package club.touchtech.openmemeband.ui.rules

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class SentenceTest {
    private fun sentence(template: String, vararg words: Pair<Slot, String>): List<Piece> =
        Sentence.pieces(String.format(template, *Sentence.marks(words.size)), words.toList())

    @Test
    fun `each word keeps its place and what it changes`() {
        assertEquals(
            listOf(Piece("When I "), Piece("fall asleep", Slot.TRIGGER), Piece(", "), Piece("let only calls through", Slot.ACTION), Piece(".")),
            sentence("When I %1\$s, %2\$s.", Slot.TRIGGER to "fall asleep", Slot.ACTION to "let only calls through"),
        )
    }

    @Test
    fun `a translation may put the words in another order`() {
        assertEquals(
            listOf(Piece("b", Slot.ACTION), Piece(" / "), Piece("a", Slot.LEAD)),
            sentence("%2\$s / %1\$s", Slot.LEAD to "a", Slot.ACTION to "b"),
        )
    }

    @Test
    fun `what the user typed is never read as part of the template`() {
        val name = "50% %1\$s " + Sentence.marks(1)[0]
        assertEquals(listOf(Piece(name, Slot.ACTION), Piece("!")), sentence("%1\$s!", Slot.ACTION to name))
    }
}
