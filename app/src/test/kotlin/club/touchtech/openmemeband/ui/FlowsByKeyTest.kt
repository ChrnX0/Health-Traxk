package club.touchtech.openmemeband.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `collectAsStateWithLifecycle` holds on to its value when it is given another flow, and doesn't look at the first value given with that one. Of
 * another day or another app, the page would show what the one before had, under the new name, until the new flow says something.
 */
class FlowsByKeyTest {
    private val code = listOf("src/main/kotlin", "app/src/main/kotlin").map(::File).first { it.isDirectory }

    @Test
    fun `a flow of another thing begins with what is known of that thing`() {
        val found = code.walk().filter { it.extension == "kt" }.flatMap { file ->
            val text = file.readText()
            KEYED.findAll(text).filter { HELD.matchesAt(text, afterBlock(text, it.range.last)) }.map { "${file.name}: ${it.value.trim()}" }
        }
        assertEquals(
            "write stateOf(thing, { known }) { flow }; where a key only stands for a newer version of the same thing, remember the flow in a val of its own",
            emptyList<String>(), found.toList(),
        )
    }

    /** Where the block that opens [at] a brace is over. */
    private fun afterBlock(text: String, at: Int): Int {
        var depth = 0
        return (at until text.length).first { i ->
            if (text[i] == '{') depth++
            text[i] == '}' && --depth == 0
        } + 1
    }

    private companion object {
        /** `remember` with keys, which may have calls in them, up to its block. */
        val KEYED = Regex("""\bremember\((?!\))(?:[^()]|\([^()]*\))*\) \{""")

        /** Collected on the spot, with a first value. */
        val HELD = Regex("""\s*\??\.collectAsState(?:WithLifecycle)?\((?!\))""")
    }
}
