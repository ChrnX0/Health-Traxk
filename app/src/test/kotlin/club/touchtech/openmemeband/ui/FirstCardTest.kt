package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import org.junit.Assert.assertEquals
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
}
