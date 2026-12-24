package club.touchtech.openmemeband.ui

import android.content.ContentValues
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * The charts on the cards of Histórico. A tap opens the card, so a chart there gives a value only to a finger held on
 * it, or to a screen reader stepping through it. Cards side by side are also asked how tall they are, to come out
 * equal, and the value shown over a chart has to stand that.
 */
class HeldChartTest : RealApp() {
    private val cards = 4 // steps, resting pulse, stress and oxygen; the calories have no chart and there is no sleep here

    private fun history(range: String, fontScale: Float = 1f) {
        val zone = ZoneId.systemDefault()
        for (back in 0L..120L) {
            val start = LocalDate.now(zone).minusDays(back).atStartOfDay(zone).toEpochSecond()
            val row = ContentValues().apply {
                put("ts", start); put("tz", -10_800); put("steps", 15_481); put("active_kcal", 640)
                put("resting_hr", 55); put("avg_stress", 30); put("avg_spo2", 96); put("updated_at", start)
            }
            app.features.health.store.writableDatabase.insertOrThrow("summaries", null, row)
        }
        open(height = 7000, width = 384, fontScale = fontScale)
        ViewModelProvider(activity)[Navigator::class.java].select(Tab.TRENDS)
        assertTrue("no cards", await { sees("FC em repouso") })
        tap(range)
        settle(1500)
    }

    private fun inside(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::inside)

    /** The charts by themselves, where [nodes] has a card and the chart on it as one. */
    private fun charts(): List<SemanticsNode> = nodes().map { it.root }.distinct().flatMap { inside((it as RootForTest).semanticsOwner.unmergedRootSemanticsNode) }
        .filter { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty().isNotEmpty() && it.boundsInRoot.width > 0 }

    /** What each chart says of its first value, the only one any day of the week has, while a finger is held there. */
    private fun held(): List<String> = charts().indices.map { i ->
        val chart = charts()[i]
        val at = chart.boundsInRoot
        val down = SystemClock.uptimeMillis()
        fun send(action: Int) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.left + at.width * 0.05f, at.center.y, 0).let {
            (chart.root as View).dispatchTouchEvent(it)
            it.recycle()
        }
        fun said() = charts()[i].config.getOrNull(SemanticsProperties.StateDescription)
        send(MotionEvent.ACTION_DOWN)
        assertTrue("chart $i says nothing under a finger", await { said() != null })
        settle(300)
        val said = said()!!
        assertEquals("cut over chart $i", emptyList<String>(), cutTexts().filter { it == said })
        send(MotionEvent.ACTION_UP)
        assertTrue("chart $i still says $said", await { said() == null })
        said
    }

    @Test
    fun `a finger held on the chart of a card reads a day of the week`() {
        history("Semana")
        val said = held()
        assertEquals("$said", cards, said.size)
        assertTrue("$said", said.any { it.endsWith("15.481") })
    }

    @Test
    fun `a finger held on the chart of a card reads a week of the quarter whole`() {
        history("Trimestre")
        val said = held()
        assertEquals("$said", cards, said.size)
        assertTrue("$said", said.any { it.endsWith("15.481 por dia") })
    }

    @Test
    fun `a week of the quarter is read whole with the largest text`() {
        history("Trimestre", fontScale = 2f)
        assertEquals(cards, held().size)
    }

    @Test
    fun `a screen reader steps through the chart of a card`() {
        history("Semana")
        fun card() = nodes().first { words(it).startsWith("Passos") }
        card().config[SemanticsActions.CustomActions].first { it.label == app.getString(R.string.chart_next_value) }.action()
        assertTrue("${card().config}", await { card().config.getOrNull(SemanticsProperties.StateDescription).orEmpty().endsWith("15.481") })
    }
}
