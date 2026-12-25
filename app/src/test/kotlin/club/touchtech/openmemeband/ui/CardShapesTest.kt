package club.touchtech.openmemeband.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cards of a page have the same corners, and what they say begins on one line, which is that of the rows of a group. Each card used to have a
 * margin and corners of its own, from 12 to 20 dp and from 16 to 36 dp, and the texts of a page began on four different lines.
 */
class CardShapesTest {
    private val code = listOf("src/main/kotlin", "app/src/main/kotlin").map(::File).first { it.isDirectory }

    /** A part that is cut to a [shape]: what its modifier says [before] and [after] that, and the [content] that follows. */
    private class Part(val where: String, val shape: String, val before: String, val after: String, val content: String)

    private val parts = code.walk().filter { it.extension == "kt" }.flatMap { file ->
        val text = file.readText()
        CLIP.findAll(text).map { m ->
            val open = m.range.last
            val from = past(text, open)
            val to = calls(text, from)
            Part(
                "${file.name}:${text.take(open).count { it == '\n' } + 1}", text.substring(open + 1, from - 1),
                text.substring(0, m.range.first).takeLast(BEFORE).substringAfterLast("odifier"), text.substring(from, to), text.substring(to).take(CONTENT),
            )
        }
    }.toList()

    /** The end of what is between the bracket [at] this place and the one that closes it. */
    private fun past(text: String, at: Int): Int {
        var depth = 0
        for (i in at until text.length) {
            if (text[i] in "({") depth++
            if (text[i] in ")}" && --depth == 0) return i + 1
        }
        return text.length
    }

    /** The end of the calls that go on [from] here, one after the other. */
    private fun calls(text: String, from: Int): Int {
        var at = from
        while (true) {
            val call = CALL.matchAt(text, at) ?: return at
            at = past(text, call.range.last)
            if (text.startsWith(" {", at)) at = past(text, at + 1)
        }
    }

    @Test
    fun `what a card says begins where the rows of a group do`() {
        // What is centred begins wherever that is, and a handle to drag the card by hangs in its margin.
        val cards = parts.filter { card ->
            card.shape in MARGINS && ".background(" in card.after && listOf("Alignment.CenterHorizontally", ".handle.").none { it in card.content }
        }
        assertTrue("found only ${cards.size} cards", cards.size > 80)
        val found = cards.mapNotNull { card ->
            // A card with no margin at its sides leaves it to its rows.
            val start = START.find(card.after.substringAfter(".background("))?.groupValues?.get(1)?.toInt()
            card.takeIf { start != null && start != MARGINS[card.shape] }?.let { "${it.where}: ${it.shape} with $start dp" }
        }
        assertEquals("a card has $MARGINS dp inside", "", found.joinToString("\n"))
    }

    @Test
    fun `a card takes its corners from the shapes that all share`() {
        val found = parts.filter { part ->
            val corner = CORNER.matchEntire(part.shape)?.groupValues?.get(1)?.toInt() ?: 0
            // What has a size of its own is a picture: a disc behind an icon, or a watch.
            corner >= ROUND && ".background(" in part.after && listOf("size(", "width(", "fillMaxSize(").none { it in part.before }
        }
        assertEquals("use one of OmbShapes", "", found.joinToString("\n") { "${it.where}: ${it.shape}" })
    }

    private companion object {
        val MARGINS = mapOf("OmbShapes.hero" to 20, "OmbShapes.group" to 16, "OmbShapes.tile" to 16)
        val CLIP = Regex("\\.clip\\(")
        val CALL = Regex("\\s*(?://[^\\n]*\\s*)*\\.\\w+\\(")
        val START = Regex("\\.padding\\((?:horizontal = |start = )?(\\d+)\\.dp")
        val CORNER = Regex("RoundedCornerShape\\((\\d+)\\.dp\\)")
        const val ROUND = 20
        const val BEFORE = 300
        const val CONTENT = 200
    }
}
