package club.touchtech.openmemeband.ui

import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.ui.components.OptionPill
import club.touchtech.openmemeband.ui.components.Options
import club.touchtech.openmemeband.ui.components.Pick
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import org.junit.Assert.assertEquals
import org.junit.Test

/** The options that a page or a sheet offers: what a tap does to them, and what each kind says to a screen reader. That no page draws its own is in [OneLookTest]. */
class OptionsTest : RealApp() {
    override val drawsPages = false
    private val names = listOf("Café", "Treino tarde", "Viagem")
    private var on by mutableStateOf(emptySet<String>())

    /** Three options of the kind [pick], with [first] on, kept the way the pages keep them. */
    private fun show(pick: Pick, vararg first: String, enabled: Boolean = true) {
        on = first.toSet()
        open()
        activity.setContent {
            OpenMemeBandTheme(reduceMotion = true) {
                Options { names.forEach { name -> OptionPill(name, name in on, pick, enabled) { on = if (name in on) on - name else if (pick == Pick.ANY) on + name else setOf(name) } } }
            }
        }
        settle(100)
    }

    private fun options(): List<SemanticsNode> = names.map { name -> parts().single { SemanticsActions.OnClick in it.config && all(it).any { part -> words(part) == name } } }

    private fun roles() = options().map { it.config.getOrNull(SemanticsProperties.Role) }.distinct()

    private fun places(): List<Rect> = options().map { it.boundsInRoot }

    @Test
    fun `where one is always on, a tap on that one changes nothing`() {
        show(Pick.ONE, "Café")
        assertEquals(listOf(Role.RadioButton), roles())
        tap("Café")
        assertEquals(setOf("Café"), on)
        tap("Viagem")
        assertEquals(setOf("Viagem"), on)
        assertEquals(listOf(false, false, true), options().map { it.config.getOrNull(SemanticsProperties.Selected) })
    }

    /** TalkBack offers no tap on a radio button that is on, so what can be taken back is told as a box that is ticked. */
    @Test
    fun `where one or none is on, a second tap takes it back`() {
        show(Pick.ONE_OR_NONE)
        assertEquals(listOf(Role.Checkbox), roles())
        val before = places()
        tap("Café")
        tap("Viagem")
        assertEquals(setOf("Viagem"), on)
        assertEquals(listOf(ToggleableState.Off, ToggleableState.Off, ToggleableState.On), options().map { it.config.getOrNull(SemanticsProperties.ToggleableState) })
        assertEquals(before, places())
        tap("Viagem")
        assertEquals(emptySet<String>(), on)
    }

    @Test
    fun `where each stands by itself, a tap moves none of the others`() {
        show(Pick.ANY, "Viagem")
        assertEquals(listOf(Role.Checkbox), roles())
        val before = places()
        tap("Café")
        assertEquals(setOf("Café", "Viagem"), on)
        assertEquals(before, places())
        tap("Viagem")
        assertEquals(setOf("Café"), on)
        assertEquals(before, places())
    }

    @Test
    fun `an option that can't be picked now says so`() {
        for (pick in Pick.entries) {
            if (pick != Pick.entries.first()) dropScreen()
            show(pick, "Café", enabled = false)
            assertEquals("$pick", listOf(true, true, true), options().map { SemanticsProperties.Disabled in it.config })
        }
    }
}
