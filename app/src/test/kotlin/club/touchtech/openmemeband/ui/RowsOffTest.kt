package club.touchtech.openmemeband.ui

import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A row that can't be pressed for a while says so with all that it has, and one that has nothing to open is a line to read. */
class RowsOffTest : RealApp() {
    private fun show(content: @Composable () -> Unit) {
        open()
        activity.setContent { OpenMemeBandTheme(reduceMotion = true) { Column(Modifier.background(Color.White)) { content() } } }
        settle(400)
    }

    @Test
    fun `the picture and the arrow of a row that is off fade with its words`() {
        show {
            NavRow("Aberta", "Uma linha", R.drawable.ic_download, enabled = true) {}
            NavRow("Fechada", "Uma linha", R.drawable.ic_download, enabled = false) {}
            SwitchListRow("Ligável", "Uma linha", checked = false, icon = R.drawable.ic_download) {}
            SwitchListRow("Parada", "Uma linha", checked = false, enabled = false, icon = R.drawable.ic_download) {}
        }
        val page = screen()
        fun faded(part: String, on: Pair<String, String>, from: Int, to: Int) {
            val (strong, weak) = page.ink(on.first, from, to) to page.ink(on.second, from, to)
            assertTrue("$part of '${on.second}' is $weak strong, and that of '${on.first}' $strong", weak in strong * 4 / 10..strong * 6 / 10)
        }
        faded("the picture", "Aberta" to "Fechada", 16, 56)
        faded("the arrow", "Aberta" to "Fechada", -36, -16)
        faded("the picture", "Ligável" to "Parada", 16, 56)
        assertEquals(colour("Fechada").alpha, 0.5f, 0.01f)
    }

    private fun assertOnlyRead(title: String) {
        val row = rowSaying(title)
        assertFalse("'$title' says that it could be pressed", SemanticsActions.OnClick in row.config || SemanticsProperties.Disabled in row.config)
        assertEquals("'$title' is faded", 1f, colour(title).alpha, 0f)
        // Its note goes as far as the arrow would be, which ends where the round corner of the card begins.
        val texts = parts().filter { SemanticsActions.GetTextLayoutResult in it.config && it.boundsInRoot.center.y in row.boundsInRoot.top..row.boundsInRoot.bottom }
        val end = (texts.maxOf { it.boundsInRoot.right } - row.boundsInRoot.right) / row.layoutInfo.density.density
        assertEquals("something stands beside the texts of '$title'", 0, screen().ink(title, end.toInt() + 1, -16))
    }

    /** "IA externa" without a key and "Conexões recentes" without one stood there faded, with an arrow to a page that there is none of. */
    @Test
    fun `what has nothing to open is a line to read`() {
        open(height = 5_000)
        go(Route.SettingsSub(SettingsPage.PERMISSION_HISTORY))
        assertOnlyRead("IA externa")
        go(Route.SettingsSub(SettingsPage.CONNECTION))
        assertSees("Nenhum evento de conexão registrado ainda")
        assertOnlyRead("Conexões recentes")
    }

    /** "Permitido quando o registro começou · hoje, 10:00" broke wherever the line was full. */
    @Test
    fun `when an access changed has a line of its own`() {
        open(height = 5_000)
        go(Route.SettingsSub(SettingsPage.PERMISSION_HISTORY))
        assertSees("Mudanças percebidas")
        val times = parts().filter { SemanticsActions.GetTextLayoutResult in it.config }.map(::words).filter { Regex("\\d\\d:\\d\\d").containsMatchIn(it) }
        assertTrue("no change says when: ${texts()}", times.isNotEmpty())
        assertEquals(emptyList<String>(), times.filterNot { Regex("Hoje, \\d\\d:\\d\\d").matches(it) })
    }
}
