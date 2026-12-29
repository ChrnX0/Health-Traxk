package club.touchtech.openmemeband.ui

import android.graphics.Color
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.halves
import club.touchtech.openmemeband.data.inGallery
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.protocol.session.Stage
import club.touchtech.openmemeband.ui.band.FacesAppsViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** While the app reaches the band by itself, it says that it is at it. To ask the person to connect then is to ask for nothing. */
class WhileConnectingTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }
    private val ways = listOf(LinkState.Connecting, LinkState.LoggingIn(Stage.entries.first()))

    private fun openConnected(height: Int = 3600) {
        open(height = height)
        band.connect()
        settle(1500)
    }

    /** What asks the person to connect, or says that the band is away and leaves it at that. */
    private fun asks() = texts().filter(ASKS::containsMatchIn)

    /** They said "connect", with a button for it, for as long as the app took to do so by itself. */
    @Test
    fun `the pages that need the band say that the app is connecting`() {
        val pages = listOf(
            Route.Alarms, Route.Tasks, Route.WorldClocks, Route.FacesApps, Route.SosContacts, Route.QuickReplies, Route.Vibrations, Route.DisplayLock,
            Route.SettingsSub(SettingsPage.BAND_USE), Route.SettingsSub(SettingsPage.SENSOR_PROFILES), Route.SettingsSub(SettingsPage.STRESS),
        )
        openConnected()
        for (link in ways) {
            band.disconnect(link)
            tap("Controle")
            assertGone("Conecte para consultar")
            for (page in pages) {
                go(page)
                assertSees("Conectando…")
                assertEquals("$page, $link: ${texts()}", emptyList<String>(), asks())
                back()
            }
        }
        // Out of reach, the person can have it look at once.
        band.disconnect()
        assertSees("Conecte para consultar")
        for (page in pages) {
            go(page)
            assertSees("Conectar")
            back()
        }
    }

    @Test
    fun `no page at all asks the person to connect`() {
        openConnected(height = 7000)
        app.features.update { it.copy(bandScreenshots = true) }
        // A change, for the history to offer its way back.
        go(Route.Alerts)
        tap("Acender a tela da pulseira")
        assertTrue(await { app.features.settingMemory.records.value.changes.any { it.before != null } })
        runBlocking { app.features.photoFaces.add(listOf(inGallery(halves(Color.RED)))) }
        band.disconnect(LinkState.Connecting)
        val found = mutableListOf<String>()
        for (tab in Tab.entries) {
            go(tab)
            settle(600)
            asks().forEach { found += "$tab: $it" }
        }
        for (group in listOf("Conexão e dados", "O aplicativo")) if (sees(group)) tap(group)
        settle(600)
        asks().forEach { found += "Controle: $it" }
        for (page in CONTROL_PAGES) {
            go(page)
            settle(300)
            // There "Conectar" is the way on to the next step, for whoever is setting the band up.
            asks().filterNot { page == Route.Setup && it == "Conectar" }.forEach { found += "$page: $it" }
            back()
        }
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `no sheet asks the person to connect`() {
        openConnected()
        app.features.qrCodes.add("Clube de compras", "7891234567895", "EAN_13")
        val sheets: List<Pair<String, () -> Unit>> = listOf(
            "goals" to { go(Tab.TODAY); tap("Editar") },
            "rest" to { go(Tab.TODAY); tap("Medir em repouso") },
            "workout" to { go(Tab.WORKOUTS); tap("Começar um treino") },
            "code" to { go(Route.QrCodes); tap("Clube de compras") },
            "PIN" to { go(Route.DisplayLock); tap("Criar PIN") },
        )
        for ((name, openIt) in sheets) {
            band.connect()
            settle(1500)
            openIt()
            settle(600)
            fun asks() = inFront().any { ASKS.containsMatchIn(words(it)) }
            band.disconnect(LinkState.Connecting)
            val waits = await { inFront().any { "Conectando" in words(it) } && !asks() }
            assertTrue("$name: ${inFront().map(::words)}", waits)
            band.disconnect()
            val asked = await { asks() }
            assertTrue("$name, out of reach: ${inFront().map(::words)}", asked)
            tap("Cancelar")
        }
    }

    /** The button stays, to say why nothing comes of it. */
    @Test
    fun `what is pressed meanwhile says to wait a moment`() {
        openConnected()
        runBlocking { app.features.photoFaces.add(listOf(inGallery(halves(Color.RED)))) }
        go(Route.PhotoFace)
        band.disconnect(LinkState.Connecting)
        assertSees("Conectando…")
        tap("Pôr na pulseira")
        assertSees("Conectando à pulseira. Tente de novo em instantes.")
        assertEquals("${texts()}", emptyList<String>(), asks())
        // A file for the band speaks from a card of its own, and not from a message.
        val file = Uri.parse("content://files/9")
        shadowOf(app.contentResolver).registerInputStream(file, byteArrayOf(1, 2, 3).inputStream())
        go(Route.FacesApps)
        ViewModelProvider(activity)[FacesAppsViewModel::class.java].installApp(file, Route.FacesApps)
        assertTrue("${app.features.files.job.value}", await { (app.features.files.job.value as? FileJob.Failed)?.message == "Conectando à pulseira. Tente de novo em instantes." })
        // Out of reach, there is nothing to wait for.
        band.disconnect()
        go(Route.PhotoFace)
        assertSees("Conectar")
        tap("Pôr na pulseira")
        assertSees("Pulseira desconectada")
    }

    /** The band tells it with its alarms, a moment after it connects. Connected, it was asked to be connected. */
    @Test
    fun `whether the band takes the days off is waited for`() {
        band.deafTo += "17/0"
        open()
        go(Route.DaysOff)
        flip(0)
        assertSees("Conecte a pulseira para ela dizer se aceita a lista")
        band.connect()
        assertSees("Consultando a pulseira…")
        assertGone("Conecte a pulseira")
        settle(11_000)
        assertSees("A pulseira ainda não respondeu sobre isso")
        band.disconnect(LinkState.Connecting)
        assertSees("Conectando…")
        assertGone("Conecte a pulseira")
        band.deafTo -= "17/0"
        band.connect()
        assertSees("A pulseira aceitou")
    }

    /** What the band answers is noted a minute after it connects. */
    @Test
    fun `with nothing noted yet the page of its answers tells a connected band's owner only to wait`() {
        open()
        go(Route.SettingsSub(SettingsPage.FIRMWARE_MAP))
        assertSees("Nada registrado ainda. Conecte a pulseira e aguarde um minuto.")
        band.disconnect(LinkState.Connecting)
        assertSees("Nada registrado ainda. Aguarde um minuto com a pulseira conectada.")
        assertEquals("${texts()}", emptyList<String>(), asks())
        band.connect()
        settle(1_000)
        assertSees("Nada registrado ainda. Aguarde um minuto com a pulseira conectada.")
    }

    /** That a question couldn't go out is over once the band is there. */
    @Test
    fun `what the inspector couldn't send says why for as long as it holds`() {
        val why = "Conecte a pulseira primeiro."
        open()
        go(Route.SettingsSub(SettingsPage.INSPECTOR))
        type("Tipo", "8")
        type("Subtipo", "1")
        tap("Enviar pedido")
        assertEquals("${texts()}", 1, texts().count { it == why })
        tap("Executar teste")
        assertEquals("${texts()}", 2, texts().count { it == why })
        band.disconnect(LinkState.Connecting)
        assertSees("Conectando…")
        assertGone(why)
        band.connect()
        assertGone("Conectando…")
        assertGone(why)
    }

    /** Only a band that isn't a Band 10 has this setting. */
    @Test
    fun `the camera's setting says that the app is connecting`() {
        open()
        band.connect(model = SimulatedBand.ANOTHER)
        settle(1_500)
        go(Route.SettingsSub(SettingsPage.CAMERA_BUTTON))
        assertSees("O app Câmera da pulseira tira a foto no app de câmera do celular")
        for (link in ways) {
            band.disconnect()
            assertSees("Conecte a pulseira para alterar")
            band.disconnect(link)
            assertSees("Controle da câmera Conectando…")
            assertGone("Conecte a pulseira para alterar")
        }
    }

    private companion object {
        val ASKS = Regex("""\bConecte\b|^Conectar$|Pulseira desconectada|^Desconectada$""")
    }
}
