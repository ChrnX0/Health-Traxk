package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.FeatureHub
import club.touchtech.openmemeband.features.SettingOutcome
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The profile and the goals go to the band at each connection. A Band 10 never says that it got them, and nothing is wrong with that. */
class ProfileSentTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    private fun start(model: String = SimulatedBand.BAND_10) {
        open(width = 384)
        band.connect(model = model)
        assertTrue("the band wasn't told", await { band.fromPhone.height == 178 })
    }

    private fun save(height: String) {
        go(Route.SettingsSub(SettingsPage.PROFILE))
        tap("Editar perfil e metas")
        type("Altura (cm)", height)
        tap("Salvar")
    }

    private fun assertNoReply() =
        assertTrue(await { app.features.settingMemory.records.value.deliveries[FeatureHub.PROFILE]?.outcome == SettingOutcome.NO_REPLY })

    @Test
    fun `Controle says when it went, and that the band doesn't confirm it`() {
        start()
        tap("Controle")
        tap("Você e suas metas")
        assertSees("A pulseira não confirma este envio")
        assertFalse(sees("sem resposta"))
        assertEquals("nothing went wrong", colour("178 cm"), colour("A pulseira não confirma este envio"))
    }

    @Test
    fun `saved within reach it is on its way, and nothing alarming comes later`() {
        start()
        assertNoReply()
        save("179")
        assertSees("O perfil e as metas estão indo para a pulseira")
        assertTrue("the band was told ${band.fromPhone.height}", await { band.fromPhone.height == 179 })
        assertNoReply()
        settle(1_000)
        assertFalse("${texts()}", sees("não respondeu"))
    }

    @Test
    fun `saved as it was, nothing goes and nothing is said`() {
        start()
        save("178")
        settle(1_000)
        assertFalse("${texts()}", sees("Dados salvos"))
    }

    @Test
    fun `saved out of reach it goes at the next connection`() {
        start()
        band.disconnect()
        save("179")
        assertSees("O perfil e as metas serão enviados quando a pulseira conectar")
        assertEquals(178, band.fromPhone.height)
        band.connect()
        assertTrue(await { band.fromPhone.height == 179 })
    }

    @Test
    fun `the language with no answer is still a problem, and goes again`() {
        open(width = 384)
        band.deafTo += "2/6"
        // One that says yes to the profile.
        band.connect(model = SimulatedBand.ANOTHER)
        assertTrue(await { app.features.settingMemory.records.value.deliveries[FeatureHub.LANGUAGE]?.outcome == SettingOutcome.NO_REPLY })
        go(Route.DisplayLock)
        assertSees("sem resposta. Vai de novo na próxima conexão")
        assertFalse(sees("não confirma"))
    }

    @Test
    fun `a band that turns it down is heard`() {
        start(SimulatedBand.ANOTHER)
        band.writes = Answers.NO
        save("179")
        assertSees("Perfil: a pulseira recusou")
        back()
        tap("Controle")
        tap("Você e suas metas")
        assertSees("A pulseira recusou")
        assertNotEquals(colour("179 cm"), colour("A pulseira recusou"))
    }
}
