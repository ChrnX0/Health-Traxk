package club.touchtech.openmemeband.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Turning the phone builds the screen again, and what `remember` holds is lost: a sheet closes while it's being read, and a question
 * goes away with no answer. What opens a window is kept with `rememberSaveable`, or with `retain` if it can't or must not go to disk.
 */
class KeptWindowsTest {
    private val code = sources("app")

    @Test
    fun `what opens a window is there after the phone is turned`() {
        val lost = code.flatMap { (file, text) ->
            LOST.findAll(text).filter { opensAWindow(it.groupValues[1], text.substring(it.range.last).substringBefore("\n}")) }
                .map { "$file: ${it.groupValues[1]}" }.toList()
        }
        assertEquals("keep it with rememberSaveable or retain", emptyList<String>(), lost)
    }

    /** Back at where it began, it makes the window ask about something else: an alarm moved to 06:45 was to be moved "from 06:30 to 06:30". */
    @Test
    fun `what a window reads is there too`() {
        val lost = code.flatMap { (file, text) ->
            FRESH.findAll(text).filter { readInAWindow(it.groupValues[1], text.substring(it.range.last).substringBefore("\n}")) }
                .map { "$file: ${it.groupValues[1]}" }.toList()
        }
        assertEquals("keep it with rememberSaveable or retain", emptyList<String>(), lost)
    }

    /** Null can always be written out. So all goes well until someone leaves the app with the window open, and then it closes. */
    @Test
    fun `what is kept on disk can be written there`() {
        val types = code.values.flatMap { text -> SAVED.findAll(text).flatMap { NAME.findAll(it.groupValues[1]) }.map { it.value }.toList() }.toSet() - PLAIN
        val everything = code.values + sources("protocol").values
        assertEquals("keep it with retain", emptyList<String>(), types.filterNot { canBeWritten(it, everything) })
    }

    /** A list alone forgets its place while its cards are still being read: Histórico was back at its top each time that Android had ended the app. */
    @Test
    fun `every list is one that keeps its place`() {
        assertEquals("use CardList", listOf("Components.kt"), code.filter { (_, text) -> "LazyColumn(" in text }.keys.toList())
    }

    /** Whether [type], such as `LinkError` or `TrainingPlan.Session`, is an enum or says of itself that it can be written out. */
    private fun canBeWritten(type: String, among: List<String>): Boolean {
        val outer = type.substringBeforeLast('.', "").substringAfterLast('.')
        val inside = among.filter { outer.isEmpty() || Regex("\\b(?:class|object|interface) $outer\\b").containsMatchIn(it) }
        return inside.any { text ->
            Regex("\\b(enum )?(?:class|object|interface) ${type.substringAfterLast('.')}\\b").findAll(text).any { found ->
                val after = found.range.last + 1
                val line = text.substring(if (text.getOrNull(after) == '(') closed(text, after) else after).substringBefore('\n')
                found.groupValues[1].isNotEmpty() || Regex("\\b(?:Serializable|Parcelable)\\b").containsMatchIn(line)
            }
        }
    }

    /** `if (asking) PermissionSheet(…)`, `copy?.let { ConfirmDialog(…) }` and the like, in the rest of the [function] that has [name]. */
    private fun opensAWindow(name: String, function: String): Boolean {
        val same = Regex("val (\\w+) = $name\\n").findAll(function).map { it.groupValues[1] }
        return (sequenceOf(name) + same).any { n ->
            Regex("if (?=\\([^\\n]*\\b$n\\b)|\\b$n\\?\\.(?:takeIf \\{[^\\n]*?\\}\\?\\.)?let (?=\\{)|when (?=\\($n\\))").findAll(function).any {
                WINDOW.containsMatchIn(inside(function, it.range.last + 1))
            }
        }
    }

    /** Not what it only sets, or only counts up to have something read again. */
    private fun readInAWindow(name: String, function: String): Boolean = Regex("if (?=\\()|\\?\\.(?:takeIf \\{[^\\n]*?\\}\\?\\.)?let (?=\\{)|when (?=\\()").findAll(function).any {
        val body = inside(function, it.range.last + 1)
        WINDOW.containsMatchIn(body) && Regex("\\b$name\\b(?!\\+\\+| = )").containsMatchIn(body)
    }

    /** What stands in the braces that start at [at], or after the condition that does. */
    private fun inside(text: String, at: Int): String {
        val end = closed(text, at)
        if (text[at] == '{') return text.substring(at, end)
        val next = (end until text.length).firstOrNull { !text[it].isWhitespace() } ?: return ""
        if (text[next] == '{') return text.substring(next, closed(text, next))
        // A call goes on to its last bracket, some lines below.
        val call = text.indexOf('(', next).takeIf { it in next until text.indexOf('\n', next) } ?: return text.substring(next).substringBefore('\n')
        return text.substring(next, closed(text, call)) + text.substring(closed(text, call)).substringBefore('\n')
    }

    /** After the bracket that closes the one [at] this place. */
    private fun closed(text: String, at: Int): Int {
        val (open, close) = if (text[at] == '{') '{' to '}' else '(' to ')'
        var depth = 0
        return (at until text.length).firstOrNull { i ->
            if (text[i] == open) depth++
            text[i] == close && --depth == 0
        }?.plus(1) ?: text.length
    }

    private companion object {
        fun sources(module: String) = listOf("../$module", module).map { File("$it/src/main/kotlin") }.first { it.isDirectory }.walk()
            .filter { it.extension == "kt" }.associate { it.name to it.readText() }

        val LOST = Regex("var (\\w+) by remember(?:\\([^\\n]*?\\))? \\{ mutable\\w*StateOf")
        val FRESH = Regex("var (\\w+) by remember(?:\\([^\\n]*?\\))? \\{ mutable\\w*StateOf(?:<[^\\n]*>)?\\((?:0L?|null|true|false|\"\")\\) \\}")
        val WINDOW = Regex("\\b\\w*(?:Sheet|Dialog|Picker)\\(")
        val SAVED = Regex("rememberSaveable(?:\\([^\\n]*?\\))? \\{ mutableStateOf<([^(\\n]+)>\\(")
        val NAME = Regex("[A-Z][\\w.]*")
        val PLAIN = setOf("Boolean", "Int", "Long", "Float", "Double", "String", "List", "Set", "Map", "Pair", "LocalDate", "LocalTime", "YearMonth")
    }
}
