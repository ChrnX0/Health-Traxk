package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.TraxkBandApp
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The switch of the repetitions that the wrist's Traxk counts by itself: what it does there, what the page says of it, and how it is found. */
class CountOnTheWristTest : WholeTexts() {
    private val heard get() = band.miniApps.running(TraxkBandApp.APP)?.heard.orEmpty()
    private val settings get() = heard.filter { it.getString("t") == "cfg" }
    private val now = System.currentTimeMillis() / 1000

    private fun traxk(version: Int = TraxkBandApp.COUNTS_FROM) {
        band.apps.removeAll { it.id == TraxkBandApp.APP }
        band.apps += SimulatedBand.QuickApp(TraxkBandApp.APP, "Traxk", version = version)
    }

    private fun start() {
        traxk()
        use()
        band.miniApps.open(TraxkBandApp.APP)
        assertTrue("the wrist heard $heard", await { settings.isNotEmpty() })
    }

    private fun closes(id: String, more: String = "") = band.miniApps.running(TraxkBandApp.APP)!!.says("""{"t":"notes","e":[{"i":"$id","k":"set","st":${now - 90},"at":${now - 10},"x":"Rosca direta","r":9$more}]}""")

    @Test
    fun `switched off in the app, the wrist hears it at once, and again when it is switched on`() {
        start()
        assertFalse("${settings.last()}", settings.last().has("c"))
        go(Route.TraxkBand)
        tap(TITLE)
        assertTrue("${settings.last()}", await { settings.last().let { it.has("c") && !it.getBoolean("c") } })
        assertFalse(app.features.state.value.countReps)
        tap(TITLE)
        assertTrue("${settings.last()}", await { !settings.last().has("c") })
        assertTrue(app.features.state.value.countReps)
    }

    /** Closed by Android in the middle of a workout, the app has the switch as it was left. */
    @Test
    fun `it stays off for who opens the wrist's Traxk after the app was closed`() {
        traxk()
        use()
        app.features.update { it.copy(countReps = false) }
        assertTrue(await { !app.features.state.value.countReps })
        closedByAndroid()
        open()
        connected()
        band.miniApps.open(TraxkBandApp.APP)
        assertTrue("the wrist heard $heard", await { settings.isNotEmpty() && settings.last().has("c") })
    }

    @Test
    fun `the first set that came with the wrist's count takes the mark of a test off the page`() {
        start()
        go(Route.TraxkBand)
        assertSees("em teste")
        tap("Como funciona")
        assertSees("ninguém ainda viu numa Band 10")
        closes("1")
        assertTrue("$heard", await { heard.any { it.getString("t") == "ok" } })
        assertSees("em teste")
        closes("2", ""","from":${now - 50},"to":${now - 12},"c":8""")
        assertGone("em teste")
        assertGone("ninguém ainda viu numa Band 10")
        assertSees("O movimento do braço não sai da pulseira")
        assertTrue(TraxkBandApp.COUNTED in app.features.settingMemory.records.value.proven)
    }

    /** Nobody should have to learn it from sets counted wrong. The numbers are those of docs/contagem-de-repeticoes.md. */
    @Test
    fun `the page says how often the count is right, and where it errs`() {
        traxk()
        use()
        go(Route.TraxkBand)
        tap("Como funciona")
        assertSees("exata em 64 de cada 100")
        assertSees("quase sempre conta a menos")
        assertSees("Com o braço parado")
    }

    @Test
    fun `a Traxk from before the counting is said to need its update`() {
        traxk(version = TraxkBandApp.COUNTS_FROM - 1)
        use()
        go(Route.TraxkBand)
        assertSees("O Traxk que está na pulseira é de antes da contagem. Atualize-o no fim desta página.")
        assertGone(SUB)
        traxk()
        app.features.files.refresh()
        assertSees(SUB)
        assertGone("de antes da contagem")
    }

    @Test
    fun `the search of Controle finds it by what people call it, switches it there, and leads to the page`() {
        fun row() = texts().firstOrNull { it.startsWith(TITLE) }.orEmpty()
        start()
        go(Tab.BAND)
        for (word in listOf("repetições", "contar", "série", "academia", "acelerômetro")) {
            type("Buscar qualquer ajuste", word)
            assertTrue("'$word' finds ${texts()}", await { "em teste" in row() })
            tap("Limpar")
        }
        type("Buscar qualquer ajuste", "repetições")
        tap(TITLE) // the switch, which is called only that; the row says more
        assertTrue("${settings.last()}", await { settings.last().has("c") })
        tap("$TITLE em teste")
        assertSees(SUB)
        assertFalse(app.features.state.value.countReps)
    }

    @Test
    fun `all that the page says of it is whole at every size`() {
        traxk()
        atEverySize {
            val found = mutableListOf<String>()
            go(Route.TraxkBand)
            assertSees(told(R.string.traxk_count_sub))
            tap(told(R.string.ux_how_it_works))
            assertSees(told(R.string.traxk_count_how_private))
            found += still()
            traxk(version = TraxkBandApp.COUNTS_FROM - 1)
            app.features.files.refresh()
            assertSees(told(R.string.traxk_count_old))
            found += still()
            traxk()
            found
        }
    }

    private companion object {
        const val TITLE = "Contar repetições no pulso"
        const val SUB = "O Traxk da pulseira conta pelo movimento do braço, e você confirma o número"
    }
}
