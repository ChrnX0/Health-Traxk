package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The figure that a row of a list is there for, as the distance of a run or the length of a night, stands in one place on every page that has such rows. */
class RowFiguresTest : WholeTexts() {
    private class Row(val name: SemanticsNode, val figure: SemanticsNode, val mark: SemanticsNode?)

    private fun rows(figure: Regex) = parts().filter { it.config.isMergingSemanticsOfDescendants && inWindow(it) }.mapNotNull { row ->
        val texts = all(row).filter { SemanticsActions.GetTextLayoutResult in it.config }
        texts.drop(1).firstOrNull { figure.matches(words(it)) }?.let { value -> Row(texts.first(), value, all(row).find { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("Recorde") }) }
    }

    /** Between the top and the bottom of the first line of what is written here. */
    private operator fun SemanticsNode.contains(y: Float): Boolean {
        val laid = mutableListOf<TextLayoutResult>().also { config[SemanticsActions.GetTextLayoutResult].action?.invoke(it) }.first()
        return y - boundsInRoot.top in laid.getLineTop(0)..laid.getLineBottom(0)
    }

    private fun assertOnTheNamesLine(page: String, figure: Regex): List<Row> {
        val rows = rows(figure)
        assertTrue("$page has only ${rows.map { words(it.figure) }}", rows.size > 2)
        for (row in rows) {
            val (name, value) = row.name.boundsInRoot to row.figure.boundsInRoot
            // Under the name, a trophy begins the line.
            val under = value.top >= name.bottom - 1 && abs((row.mark ?: row.figure).boundsInRoot.left - name.left) < 1
            assertTrue("$page: '${words(row.figure)}' stands beside the middle of '${words(row.name)}'", value.center.y in row.name || under)
        }
        return rows
    }

    /** On two lists it stood in the middle of a name of two lines and the line under it, which had half the row left for them. The trophy of a record had a line to itself. */
    @Test
    fun `with large text a figure stands on the line of the name, or under it`() {
        aDay()
        for (back in 1L..3L) {
            val start = at(7, 0, today.minusDays(back))
            app.features.health.store.putDone(start, sport = 1, seconds = 1_800, metres = 5_000 + 900 * back.toInt())
            for (minute in 1..25) put("minutes", "ts" to start + minute * 60, "hr" to 130, "steps" to 150, "intensity" to 3)
        }
        show(fontScale = 1.5f)
        go(Tab.WORKOUTS)
        settle(600)
        val marked = assertOnTheNamesLine("the workouts", Regex("""\d+,\d+ km""")).mapNotNull { row -> row.mark?.let { it.boundsInRoot to row.figure.boundsInRoot } }
        assertTrue("no workout holds a record", marked.isNotEmpty())
        for ((mark, figure) in marked) {
            assertEquals("the trophy beside the figure", figure.center.y, mark.center.y, 4f)
            assertTrue("the trophy comes after the figure", mark.right < figure.left)
        }
        go(Route.Sleep(period = Period.WEEK))
        settle(600)
        assertOnTheNamesLine("the nights", Regex("""\dh \d\dm"""))
        go(Route.ActiveMinutes(today))
        settle(600)
        assertOnTheNamesLine("what gave the active minutes", Regex("""\d+ min"""))
    }
}
