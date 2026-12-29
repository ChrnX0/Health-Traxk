package club.touchtech.openmemeband.ui

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeLayoutState
import androidx.compose.ui.layout.SubcomposeSlotReusePolicy
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.settings.Figures
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import club.touchtech.openmemeband.ui.today.HeroStats
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Between two frames Compose prepares what comes next in a list, a piece at a time, in the place of a part that went out of view. A part that takes a `vararg`
 * is asked whether to stop there after what it was given is counted and before it is drawn. With another count than the part before had, Compose passed by what
 * was there and then took it away from where it no longer stood: the app closed as "Dia anterior" was pressed, by a card whose "Como é calculado" had two texts
 * where the day before had three.
 */
class PreparedAheadTest : RealApp() {
    /** Shows [part] with [before], then prepares it with [after] in the same place, stopping wherever it can, and shows that. How many pieces it took. */
    private fun <T> prepare(before: T, after: T, part: @Composable (T) -> Unit): Int {
        fun content(of: T): @Composable () -> Unit = { part(of) }
        val first = content(before)
        val second = content(after)
        val places = SubcomposeLayoutState(SubcomposeSlotReusePolicy(1))
        var shown by mutableStateOf<(@Composable () -> Unit)?>(first)
        activity.setContent {
            OpenMemeBandTheme(reduceMotion = true) {
                SubcomposeLayout(places) { room ->
                    val drawn = listOfNotNull(shown).flatMap { subcompose(it, it) }.map { it.measure(room.copy(minHeight = 0)) }
                    layout(room.maxWidth, room.maxHeight) { drawn.forEach { it.place(0, 0) } }
                }
            }
        }
        settle(200)
        shown = null
        settle(200)
        val ahead = places.createPausedPrecomposition(second, second)
        var pieces = 0
        while (!ahead.isComplete) {
            ahead.resume { true }
            pieces++
        }
        ahead.apply()
        shown = second
        settle(200)
        return pieces
    }

    private fun notes(n: Int) = List(n) { "texto ${it + 1}" }

    private val figures = listOf("Média" to "57", "Mais baixa" to "48", "Mais alta" to "104")

    @Test
    fun `an explanation is prepared where another had more texts, or fewer`() {
        open()
        for ((before, after) in listOf(3 to 2, 2 to 3, 3 to 0, 0 to 3)) {
            val pieces = prepare(before, after) { n ->
                Column {
                    Explain(*notes(n).toTypedArray(), label = "Como é calculado")
                    Text("o que vem depois")
                }
            }
            assertTrue("$before to $after: it never stopped", pieces > 1)
            assertEquals("$before to $after", listOf("Como é calculado", "o que vem depois"), texts())
            tap("Como é calculado")
            settle(200)
            assertEquals("$before to $after, open", listOf("Como é calculado") + notes(after) + "o que vem depois", texts())
        }
    }

    @Test
    fun `so is every other part that takes any number of texts or figures`() {
        open()
        val parts = mapOf<String, @Composable (Int) -> Unit>(
            "EmptyCard" to { n -> EmptyCard("Sem dados", *notes(n).toTypedArray()) },
            "SheetHead" to { n -> SheetHead("Título", *notes(n).toTypedArray()) },
            "HeroStats" to { n -> HeroStats(Color.Black, *figures.take(n).toTypedArray()) },
            "Figures" to { n -> Figures(*figures.take(n).toTypedArray()) },
        )
        val wrong = parts.flatMap { (name, part) ->
            listOf(3 to 2, 2 to 3).mapNotNull { (before, after) ->
                runCatching { prepare(before, after, part) }.exceptionOrNull()?.let { "$name, $before to $after: $it" }
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `nothing that takes a vararg is left out for being the same`() {
        val code = listOf("src/main/kotlin", "app/src/main/kotlin").map(::File).first { it.isDirectory }
        val found = code.walk().filter { it.extension == "kt" }.flatMap { file ->
            val text = file.readText()
            PART.findAll(text).mapNotNull { part ->
                val (marks, name) = part.destructured
                val given = text.given(part.range.last)
                val returns = text.startsWith(": ", part.range.last + given.length)
                name.takeIf { "vararg " in given && !returns && "@NonSkippableComposable" !in marks }?.let { "${file.name}: $it" }
            }
        }
        assertEquals("add @NonSkippableComposable, as Compose's own CompositionLocalProvider has", emptyList<String>(), found.toList())
    }

    /** What stands between the parenthesis at [open] and the one that closes it, both included. */
    private fun String.given(open: Int): String {
        var depth = 0
        val close = (open until length).first { i ->
            if (this[i] == '(') depth++
            this[i] == ')' && --depth == 0
        }
        return substring(open, close + 1)
    }

    private companion object {
        /** What is written over a composable, its name, and up to the parenthesis of what it takes. */
        val PART = Regex("((?:^[ \\t]*@[^\\n]*\\n)*^[ \\t]*@Composable\\n(?:^[ \\t]*@[^\\n]*\\n)*)[ \\t]*(?:(?:private|internal|public) )?fun (?:<[^>]+> )?(?:[\\w.]+\\.)?(\\w+)\\(", RegexOption.MULTILINE)
    }
}
