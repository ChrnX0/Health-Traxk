package club.touchtech.openmemeband.ui

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** A row or a chart that goes over to another thing while the page is open: all of it is of the one, or all of the other. */
class InPlaceOfAnotherTest : LitDays() {
    /** Found by the search, an app takes the row that another one had. */
    @Test
    fun `the icon comes with the app that a row is given to`() {
        val names = listOf("Agenda", "Banco", "Correio", "Dicas", "Esportes", "Fotos", "Mapas")
        names.forEachIndexed { i, name ->
            app.putApp("com.example.$i", name)
            shadowOf(app.packageManager).setApplicationIcon("com.example.$i", ColorDrawable(if (name == "Mapas") Color.GREEN else Color.RED))
        }
        app.features.update { s -> s.copy(notificationsOn = true, allowedApps = names.indices.mapTo(mutableSetOf()) { "com.example.$it" }) }
        open(height = 900)
        go(Route.AppRulesList)
        assertIcon("Agenda", Color.RED)
        type("Buscar apps permitidos", "Mapas")
        assertGone("Agenda")
        assertIcon("Mapas", Color.GREEN)
    }

    private fun assertIcon(name: String, colour: Int) {
        assertSees(name)
        fun seen(): Int {
            val row = nodes().last { words(it).startsWith(name) }
            val (x, y) = row.boundsInRoot.let { it.left + 34 * row.layoutInfo.density.density to it.center.y }
            return screen().run { getPixel(x.toInt(), y.toInt()).also { recycle() } }
        }
        // Not with await, which would draw the whole screen hundreds of times.
        val right = (1..30).any {
            Thread.sleep(100)
            settle(180)
            near(seen(), colour)
        }
        assertTrue("beside '$name' there is ${Integer.toHexString(seen())}", right)
    }

    /** Read only when it is asked for. Until then the last month isn't the whole year. */
    @Test
    fun `the chart of a year comes with the year's own readings`() {
        val drunk = listOf(3L to 1_500.0, 10L to 2_500.0, 200L to 4_000.0).map { (ago, ml) ->
            val then = at(9, date = today.minusDays(ago))
            ExternalRow("water $ago", "water", then, then, null, ml, app = "com.example")
        }
        app.features.health.store.putExternal(drunk, 1)
        open()
        go(Route.OtherAppMetric("water"))
        assertUnder("Maior", "2.500 ml")
        val month = texts()
        busyDatabase()
        tap("1 ano")
        assertEquals(month, texts())
        freeDatabase()
        assertUnder("Maior", "4.000 ml")
    }
}
