package club.touchtech.openmemeband.ui.today

import android.graphics.RenderNode
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The band says the pulse once a second, and it is written beside the ribbon. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "pt-rBR-w411dp-h2000dp-xhdpi")
class LiveRibbonTest {
    private val zone = ZoneId.systemDefault()
    private val midnight = LocalDate.of(2026, 12, 15).atStartOfDay(zone).toEpochSecond()
    private val now = midnight + 21 * 3_600L

    /** The pieces of a day, which tell how many times one was asked for: all of them, each time the ribbon is drawn. */
    private class Watched(private val slots: List<DayRibbon.Slot>) : AbstractList<DayRibbon.Slot>() {
        var asked = 0
        override val size get() = slots.size
        override fun get(index: Int): DayRibbon.Slot = slots[index].also { asked++ }
    }

    private fun day(pulse: Int): Pair<DayRibbon.Day, Watched> {
        val readings = (0 until 1_260 step 5).map { DayRibbon.Reading(midnight + it * 60L, pulse + it % 7, it % 40, null) }
        val day = DayRibbon.build(LocalDate.of(2026, 12, 15), zone, readings, emptyList(), emptyList(), DayRibbon.normal(readings, emptyList(), emptyList(), zone)).until(now)
        val slots = Watched(day.slots)
        return day.copy(slots = slots) to slots
    }

    @Test
    fun `a new pulse beside the ribbon does not draw the ribbon again`() {
        val (first, slots) = day(pulse = 60)
        var shown by mutableStateOf(first)
        var words by mutableStateOf("agora, 71 bpm")
        var steps by mutableStateOf("4.000 passos")
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().setContent { OpenMemeBandTheme(reduceMotion = true) { LivingRibbon(shown, emptyMap(), emptyList(), now, words, nowNote = steps) {} } }
        val window = controller.get().window.decorView
        val frame = RenderNode("frame")
        // As a phone draws: only what changed is written down again.
        fun draw() {
            repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }
            frame.setPosition(0, 0, window.width, window.height)
            window.draw(frame.beginRecording(window.width, window.height))
            frame.endRecording()
        }
        draw()
        assertTrue("the ribbon was never drawn", slots.asked > 0)

        val before = slots.asked
        words = "agora, 72 bpm"
        steps = "4.003 passos"
        draw()
        assertEquals("pieces of the ribbon drawn again for a new pulse", before, slots.asked)

        val (next, others) = day(pulse = 90)
        shown = next
        draw()
        assertTrue("a day with new readings has to be drawn", others.asked > 0)
        controller.pause().stop().destroy()
    }
}
