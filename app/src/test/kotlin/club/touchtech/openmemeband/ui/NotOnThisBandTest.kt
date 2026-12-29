package club.touchtech.openmemeband.ui

import android.Manifest
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandTraining
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.PhoneContacts
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.FeatureSettings
import club.touchtech.openmemeband.features.SettingOutcome
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * What the program of a Band 10 (firmware 3.2.7) takes no notice of: the phone's starred contacts, another list of workouts, and the
 * wish for pictures of its screen. The app doesn't offer them there, says why to whoever looks for them, and sends nothing of the kind.
 * Another band may have all three.
 */
class NotOnThisBandTest : RealUse() {
    private val contacts by lazy { PhoneContacts.setUp() }

    /** All of it switched on already, as on the phone of someone who had believed the app. */
    private fun allOn(model: String = SimulatedBand.BAND_10) {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        contacts.starred += "Bia" to "+5511911111111"
        runBlocking { FeatureSettings(app).update { it.copy(favouritesOn = true, bandScreenshots = true) } }
        band.model = model
        useAtRest()
        assertTrue("the last of its settings was never asked for", await { "7/6" in band.commands })
    }

    private fun search(word: String) {
        type("Buscar qualquer ajuste", word)
        settle(600)
    }

    private fun hasSwitch(name: String) = nodes().any { words(it).startsWith(name) && it.config.contains(SemanticsProperties.ToggleableState) }

    @Test
    fun `its pages leave them out`() {
        allOn()
        go(Route.Alerts)
        assertSees("Calendário na pulseira")
        assertTrue("the heading is of the calendar alone: ${texts()}", "Calendário" in texts())
        assertFalse(sees("Contatos favoritos"))
        back()
        go(Route.BandLayout)
        assertSees("Clima")
        assertFalse("nothing to choose between: ${texts()}", "Apps" in texts())
        back()
        go(Route.DisplayLock)
        assertSees("Idioma da pulseira")
        assertFalse(sees("Capturas de tela"))
        assertFalse(sees("Salvar as capturas da pulseira"))
        back()
        // The page itself can still be there, as the one that was open when the app was updated.
        go(Route.FavouriteContacts)
        // It says so as every other page does that has nothing for this band.
        assertUnder("Indisponível nesta pulseira", "A Band 10 não tem lista de contatos favoritos, por isso o app não oferece")
        assertFalse(hasSwitch("Sincronizar contatos favoritos"))
    }

    @Test
    fun `the search says why`() {
        allOn()
        tap("Controle")
        for ((word, name, why) in listOf(
            Triple("preferidos", "Contatos favoritos", "A Band 10 não tem lista de contatos favoritos, por isso o app não oferece"),
            Triple("esportes", "Lista de treinos", "A pulseira não deixa o celular mudar a lista de treinos, por isso o app não oferece"),
            Triple("print", "Salvar as capturas da pulseira", "A Band 10 não faz capturas da própria tela, por isso o app não oferece"),
        )) {
            search(word)
            assertSees(name)
            assertUnder(name, why)
            assertFalse("$name can be switched", hasSwitch(name))
            tap("Limpar")
        }
    }

    @Test
    fun `none of it is asked for or sent`() {
        allOn()
        go(Route.BandLayout) // which reads its lists again
        assertSees("Clima")
        settle(1_500)
        contacts.starred += "Ana" to "+5511922222222"
        app.features.contacts.refresh()
        app.features.update { it.copy(favouritesOn = false) }
        assertTrue(await { !app.features.state.value.favouritesOn })
        runBlocking { app.features.screenshots.request() }
        app.features.screenshots.onPermissionQuery()
        settle(600)
        assertEquals(emptyList<String>(), band.commands.filter { it in setOf("2/39", "2/40", "2/108", "2/113", "21/7") })
        assertFalse("told that the phone wants its pictures", app.bandManager.connection.takesScreenshots)
    }

    @Test
    fun `another band is offered them, and gets them`() {
        allOn(SimulatedBand.ANOTHER)
        assertTrue(await { band.fromPhone.favourites == listOf("Bia" to "+5511911111111") })
        assertTrue(app.bandManager.connection.takesScreenshots)
        runBlocking { app.features.screenshots.request() }
        assertTrue(await { "2/108" in band.commands })
        go(Route.Alerts)
        assertSees("Calendário e contatos")
        assertSees("Contatos favoritos")
        back()
        go(Route.FavouriteContacts)
        assertTrue(await { hasSwitch("Sincronizar contatos favoritos") })
        back()
        go(Route.DisplayLock)
        assertSees("Capturas de tela")
        back()
        go(Route.BandLayout)
        tap("Treinos")
        assertSees("Lista de treinos")
        back()
        tap("Controle")
        search("preferidos")
        assertSees("Contatos favoritos")
        assertFalse(sees("por isso o app não oferece"))
        tap("Limpar")
        search("print")
        assertTrue(await { hasSwitch("Salvar as capturas da pulseira") })
        tap("Limpar")
        search("esportes")
        assertSees("${BandTraining.SPORTS.size} à mostra")
    }

    /** As with the page open while the phone goes from one band to the other. */
    @Test
    fun `a page left on the workouts goes to the apps with a band that has no such list`() {
        allOn(SimulatedBand.ANOTHER)
        go(Route.BandLayout)
        tap("Treinos")
        assertSees("Lista de treinos")
        band.disconnect()
        band.connect(model = SimulatedBand.BAND_10)
        assertTrue(await { !sees("Lista de treinos") })
        assertSees("Apps na pulseira")
    }

    /** Which band it is, and so what it has, is only known once it has said its model. */
    @Test
    fun `pictures are wanted of the band that takes them, and no longer of the next one`() {
        allOn(SimulatedBand.ANOTHER)
        assertTrue(await { app.bandManager.connection.takesScreenshots })
        band.disconnect()
        band.connect(model = SimulatedBand.BAND_10)
        assertTrue(await { !app.bandManager.connection.takesScreenshots })
        band.disconnect()
        band.connect(model = SimulatedBand.ANOTHER)
        assertTrue(await { app.bandManager.connection.takesScreenshots })
    }

    /** The change was made while the app still offered it. */
    @Test
    fun `an old change of its workouts can't be undone, and nothing is promised`() {
        useAtRest()
        val key = BandSupport.setting(SettingKind.WORKOUT_LIST)
        val before = band.workoutList.value.toHexString()
        app.features.settingMemory.clearChanges()
        app.features.settingMemory.sent(key, before, after = before.dropLast(2) + "00")
        app.features.settingMemory.ended(key, SettingOutcome.CONFIRMED)
        go(Route.ControlHistory)
        assertSees("Lista de treinos")
        assertFalse(sees("Desfazer"))
        band.carryAway()
        assertTrue(await { app.bandManager.link.value !is LinkState.Connected })
        settle(600)
        assertSees("Lista de treinos")
        assertFalse(sees("Conecte a pulseira para desfazer"))
    }

    @Test
    fun `the page of what the band answers counts them among what isn't asked`() {
        useAtRest()
        go(Route.SettingsSub(SettingsPage.FIRMWARE_MAP))
        assertSees("Não perguntado neste modelo")
        for (name in listOf("Contatos favoritos", "Lista de treinos", "Capturas de tela")) assertSees(name)
        assertSees("a pulseira recusa estes, não responde a eles ou não faz nada com eles")
    }
}
