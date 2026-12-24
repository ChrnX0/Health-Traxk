package club.touchtech.openmemeband.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * To Kotlin two references to a function written inside another one are equal, whatever each of them holds. Compose then keeps the
 * first, and in a part drawn inside another's content a touch acts on what the screen showed before: "sábado" touched after "Dias de
 * folga" was taken out of every day. A lambda is another one as soon as what it holds changes.
 */
class HandedFunctionsTest {
    private val code = listOf("src/main/kotlin", "app/src/main/kotlin").map(::File).first { it.isDirectory }

    @Test
    fun `a function written inside a screen goes to its parts in a lambda`() {
        val found = code.walk().filter { it.extension == "kt" && "@Composable" in it.readText() }.flatMap { file ->
            val text = file.readText()
            val inside = INSIDE.findAll(text).map { it.groupValues[1] }.toSet()
            REFERENCE.findAll(text).filter { it.groupValues[1] in inside && toAPart(text, it.range.first) }.map { "${file.name}: ${it.value}" }
        }
        assertEquals("write { name(it) } instead", emptyList<String>(), found.toList())
    }

    /** Whether what stands [at] a place is given to a composable, which has a name that starts with a capital. */
    private fun toAPart(text: String, at: Int): Boolean {
        var depth = 0
        val open = (at - 1 downTo 0).firstOrNull { i ->
            if (text[i] == ')') depth++
            text[i] == '(' && depth-- == 0
        } ?: return false
        return text.take(open).takeLastWhile { it.isLetterOrDigit() }.firstOrNull()?.isUpperCase() == true
    }

    private companion object {
        val INSIDE = Regex("^ {4,}(?:suspend )?fun (?:<[^>]+> )?(\\w+)\\(", RegexOption.MULTILINE)
        val REFERENCE = Regex("(?<![\\w)\\]>?])::(\\w+)")
    }
}
