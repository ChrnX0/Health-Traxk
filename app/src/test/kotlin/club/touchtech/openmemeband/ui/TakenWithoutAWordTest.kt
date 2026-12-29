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

/**
 * The profile with its goals and the language go to the band at each connection. A Band 10 never says that it got them, and nothing
 * is wrong with that.
 */
class TakenWithoutAWordTest : RealApp() {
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

    private fun outcome(key: String) = app.features.settingMemory.records.value.deliveries[key]?.outcome

    private fun assertNoReply(key: String = FeatureHub.PROFILE) = assertTrue(await { outcome(key) == SettingOutcome.NO_REPLY })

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

    /** The app's own goals go no higher. And the band drops the whole profile, without a word, when a number in it has no room there. */
    @Test
    fun `a goal higher than the app has isn't taken, and the window says how high it goes`() {
        start()
        go(Route.SettingsSub(SettingsPage.PROFILE))
        tap("Editar perfil e metas")
        for ((goal, most) in listOf("Passos diários" to 50_000, "Calorias diárias (kcal)" to 5_000, "Horas em pé" to 16)) {
            type(goal, "${most + 1}")
            assertSees("no máximo 50.000 passos, 5.000 kcal e 16 horas em pé")
            type(goal, "$most")
            assertFalse("$most isn't taken: ${texts()}", sees("Confira os valores"))
        }
        tap("Salvar")
        assertTrue("the band was told ${band.fromPhone.stepGoal}", await { band.fromPhone.stepGoal == 50_000 })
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
    fun `the language isn't confirmed either, sent by itself or by hand`() {
        start()
        go(Route.DisplayLock)
        assertSees("A pulseira não confirma este envio")
        tap("Idioma da pulseira")
        assertTrue(await { outcome(FeatureHub.LANGUAGE) == SettingOutcome.WAITING })
        assertNoReply(FeatureHub.LANGUAGE)
        settle(1_000)
        assertFalse("${texts()}", sees("não respondeu") || sees("sem resposta"))
        assertSees("A pulseira não confirma este envio")
    }

    /** It may have been set up anew meanwhile, and nothing would tell. */
    @Test
    fun `the language goes again at the next connection`() {
        start()
        fun sent() = band.commands.count { it == "2/6" }
        assertTrue(await { sent() == 1 })
        assertNoReply(FeatureHub.LANGUAGE)
        band.disconnect()
        band.connect()
        assertTrue("${band.commands}", await { sent() == 2 })
    }

    @Test
    fun `a band that turns it down is heard`() {
        start(SimulatedBand.ANOTHER)
        band.writes = Answers.NO
        save("179")
        assertSees("Perfil e metas: a pulseira recusou")
        back()
        tap("Controle")
        tap("Você e suas metas")
        assertSees("A pulseira recusou")
        assertNotEquals(colour("179 cm"), colour("A pulseira recusou"))
    }
}
