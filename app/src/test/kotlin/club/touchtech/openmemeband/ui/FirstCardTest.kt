package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.ChartFocus
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.LocalChartFocus
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A page with long lists gives each card its gap itself, and so its first one began 8 dp lower than on all other pages. */
class FirstCardTest : RealApp() {
    /** Where the cards of a page begin, in dp under its title bar, and how far apart they are. */
    private fun places(gap: Dp, content: LazyListScope.() -> Unit): List<Float> {
        activity.setContent { OpenMemeBandTheme(reduceMotion = true) { PushedScreen("Título", {}, gap = gap, content = content) } }
        settle(400)
        val page: Bitmap = screen()
        val back = nodes().first { words(it) == "Voltar" }
        val dp = back.layoutInfo.density.density
        val bar = (back.boundsInRoot.center.y * 2).toInt()
        val red = (bar until page.height).filter { near(page.getPixel(page.width / 2, it), android.graphics.Color.RED) }
        val starts = red.filter { it - 1 !in red }
        val ends = red.filter { it + 1 !in red }
        return starts.mapIndexed { i, y -> (y - if (i == 0) bar else ends[i - 1] + 1) / dp }
    }

    @Test
    fun `the first card of every page stands as near to its title`() {
        open()
        val red = Modifier.fillMaxWidth().height(80.dp).background(Color.Red)
        val usual = places(CARD_GAP) { repeat(2) { item { Box(red) } } }
        assertEquals(listOf(4f, 12f), usual)
        assertEquals("of cards", usual, places(0.dp) { repeat(2) { card("$it") { Box(red) } } })
        assertEquals("of a card over rows", listOf(4f, 16f), places(0.dp) { card("a") { Box(red) }; rowItems(listOf(1), { it }, gap = CARD_GAP + 4.dp) { Box(red) } })
        assertEquals("of rows", listOf(4f), places(0.dp) { rowItems(listOf(1), { it }, gap = CARD_GAP) { Box(red) } })
    }

    /** A list makes the cards that come out of those that have gone, and Compose then takes the gap of the old one for that of the new. */
    @Test
    fun `the card of a held chart is lit where it is drawn, also when it was made out of the first one`() {
        open(width = 384, height = 640)
        val focus = ChartFocus()
        activity.setContent {
            CompositionLocalProvider(LocalChartFocus provides focus) {
                OpenMemeBandTheme(reduceMotion = true) {
                    PushedScreen("Título", {}, gap = 0.dp) {
                        for (n in 'A'..'L') {
                            card(n) {
                                Box(Modifier.fillMaxWidth().chartCard(OmbShapes.tile)) {
                                    ChartScrub(7, "Gráfico $n", { "Dia $it" }) { Box(Modifier.fillMaxWidth().height(160.dp)) }
                                }
                            }
                        }
                    }
                }
            }
        }
        settle(400)
        // As slowly as a finger goes, so that the first one is gone when the next one comes.
        repeat(12) {
            nodes().single { SemanticsActions.ScrollBy in it.config }.config[SemanticsActions.ScrollBy].action?.invoke(0f, 120f)
            settle(300)
        }
        val whole = ('A'..'L').filter { sees("Gráfico $it") && chart("Gráfico $it").run { boundsInRoot.height.toInt() == size.height } }
        assertTrue("$whole", whole.size > 1 && 'A' !in whole)
        for (n in whole) {
            val at = chart("Gráfico $n").boundsInRoot
            val down = SystemClock.uptimeMillis()
            fun send(action: Int) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.center.x, at.center.y, 0).let {
                (chart("Gráfico $n").root as View).dispatchTouchEvent(it)
                it.recycle()
            }
            send(MotionEvent.ACTION_DOWN)
            assertTrue("$n isn't held", await { focus.holder != null })
            assertEquals("chart $n", at, focus.cardAt)
            send(MotionEvent.ACTION_UP)
            assertTrue("$n is still held", await { focus.holder == null })
            settle(600)
        }
    }
}
