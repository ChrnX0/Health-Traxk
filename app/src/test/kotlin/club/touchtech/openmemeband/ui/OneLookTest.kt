package club.touchtech.openmemeband.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An option to choose, a switch and a field to type in look the same on every page. Eight pages had Material's chips with square corners beside the app's round
 * ones, and as many had fields of another shape than the rest.
 */
class OneLookTest {
    private val code = listOf("src/main/kotlin", "app/src/main/kotlin").map(::File).first { it.isDirectory }

    @Test
    fun `what the app draws in its own way is drawn by Material nowhere else`() {
        val used = code.walk().filter { it.extension == "kt" }.flatMap { file ->
            MATERIAL.findAll(file.readText()).map { it.groupValues[1] }.filter { it in OWN }.map { it to file.name }
        }.toList()
        assertTrue("the switch isn't found: $used", "Switch" to "Components.kt" in used)
        assertEquals(emptyList<String>(), used.filter { (part, file) -> OWN[part] != file }.map { (part, file) -> "$file draws Material's $part" })
    }

    /** The second button of a page had an outline on some and a veil on others, and here and there both, one under the other. */
    @Test
    fun `an outlined button lies on a card with a colour of its own and takes its ink`() {
        val outlined = code.walk().filter { it.extension == "kt" }.flatMap { file ->
            val text = file.readText()
            text.split("PillButton(").drop(1).map { it.call() }.filter { "PillStyle.OUTLINED" in it && "PillStyle.TONAL ->" !in it }.map { file.name to it }
        }.toList()
        assertTrue("only $outlined", outlined.size >= 5)
        assertEquals("", outlined.filterNot { (_, call) -> INK.containsMatchIn(call) }.joinToString("\n") { (file, call) -> "$file: PillButton(${call.replace(Regex("\\s+"), " ")}" })
    }

    /** Up to the bracket that closes the one before. */
    private fun String.call(): String {
        var depth = 1
        return takeWhile { char ->
            if (char == '(') depth++
            if (char == ')') depth--
            depth > 0
        }
    }

    private companion object {
        val INK = Regex("""content = (?:fg|c\.on\w+)""")
        val MATERIAL = Regex("""import androidx\.compose\.(?:material3|foundation\.text)\.(\w+)""")

        /** Material's part, and the only file that may draw it: around it stands the app's own. */
        val OWN = mapOf(
            "FilterChip" to null, "ElevatedFilterChip" to null, "InputChip" to null, "AssistChip" to null, "SuggestionChip" to null,
            "Switch" to "Components.kt",
            "TextField" to null, "OutlinedTextField" to null, "SecureTextField" to null, "OutlinedSecureTextField" to null,
            "BasicTextField" to "Fields.kt", "BasicSecureTextField" to "Fields.kt",
        )
    }
}
