package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import club.touchtech.openmemeband.data.SavedBand
import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.ActivitySyncer
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.IndicatorDisc
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.bannerFor
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import club.touchtech.openmemeband.ui.today.TodaySyncCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The disc that a warning begins with. Most of them held a dot in a ring, which is how Android draws the one option that is chosen, or a square on its corner,
 * and neither told what the warning is about.
 */
class SignsTest : RealApp() {
    private fun show(content: @Composable () -> Unit) {
        open()
        activity.setContent { OpenMemeBandTheme(reduceMotion = true) { Column(Modifier.background(Color.White)) { content() } } }
        settle(400)
    }

    /** Whether the disc number [at] from the top looks the same when it is turned by a quarter, as a dot and a square do, and a picture of something doesn't. */
    private fun Bitmap.turnsUnseen(at: Int): Boolean {
        val side = 88
        fun ink(x: Int, y: Int) = near(getPixel(x, at * side + y), Color.Black.toArgb())
        val inside = 16 until side - 16
        assertTrue("nothing is drawn in disc $at", inside.any { x -> inside.any { y -> ink(x, y) } })
        val other = inside.sumOf { x -> inside.count { y -> ink(x, y) != ink(side - 1 - y, x) } }
        return other < 60
    }

    @Test
    fun `the sign of a warning is a picture and no chosen option`() {
        // One turns while something goes on, one counts the seconds, and the ring with a line is for what the band doesn't have.
        val signs = Indicator.entries - setOf(Indicator.SPINNER, Indicator.COUNTDOWN, Indicator.DASHED)
        show { signs.forEach { IndicatorDisc(it, mark = Color.Black, disc = Color.White) } }
        val drawn = screen()
        assertEquals(emptyList<Indicator>(), signs.filterIndexed { i, _ -> drawn.turnsUnseen(i) })
    }

    /** "Pulseira não configurada" began in Hoje with the arrows of a sync, as if something were on its way, and in Controle with a band. */
    @Test
    fun `that there is no band yet has another sign in Hoje than what is in sync`() {
        show {
            TodaySyncCard(LinkState.Idle, ActivitySyncer.Status(), {}, {}, onDetails = {}, onSetup = {})
            TodaySyncCard(LinkState.Idle, ActivitySyncer.Status(), {}, {}, onDetails = {})
        }
        val drawn = screen()
        val (none, away) = parts().filter { SemanticsActions.OnClick in it.config && it.boundsInRoot.width > 600 }.map { card ->
            val (left, top) = card.boundsInRoot.left.toInt() + 32 to card.boundsInRoot.top.toInt() + 24
            val ground = drawn.getPixel(left + 40, top + 8)
            (0 until 80 * 80).map { !near(drawn.getPixel(left + it % 80, top + it / 80), ground) }
        }
        assertTrue("nothing is drawn", away.count { it } > 100)
        assertTrue("both have the same picture", none.indices.count { none[it] != away[it] } > 100)
    }

    @Test
    fun `what keeps the band away has a sign of its own`() {
        val ready = SetupUiState(band = SavedBand("AA:BB:CC:DD:EE:FF", "Smart Band 10"), savedKey = (AuthKey.parse("00112233445566778899aabbccddeeff") as AuthKey.ParseResult.Valid).key)
        val states = listOf(SetupUiState()) + listOf(LinkError.BLUETOOTH_OFF, LinkError.WRONG_KEY, LinkError.CANT_REACH).map { ready.copy(link = LinkState.Failed(it)) }
        val signs = mutableMapOf<String, Indicator>()
        show { states.forEach { state -> bannerFor(state, 0)!!.let { signs[it.title] = it.indicator } } }
        assertEquals("$signs", states.size, signs.values.distinct().size)
    }

    /** With large letters the button goes under the words, and a banner that has none kept the room for it: its words stood nearer to the top than to the foot. */
    @Test
    fun `a banner with no button keeps no room for one`() {
        show { for (under in listOf(false, true)) StatusBanner(Tone.WARN, Indicator.ATTENTION, "Aviso", "Por quê", null, {}, Modifier.saidAsOne(), under = under) }
        val (beside, under) = nodes().filter { "Aviso" in words(it) }.map { it.boundsInRoot.height }
        assertEquals(beside, under)
    }
}
