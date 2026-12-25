package club.touchtech.openmemeband.ui

import android.Manifest
import android.content.ComponentName
import android.provider.Settings
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.features.FeatureSettings
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Trigger
import club.touchtech.openmemeband.ui.nav.Route
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * A setting can be on and do nothing: Android took its permission away, or the settings came to a new phone in a backup, where nothing
 * is allowed yet. The page of the setting tells it, and so must whatever else says how the setting stands.
 */
class PermissionGoneTest : RealApp() {
    private val phone by lazy { shadowOf(app) }
    private val band by lazy { SimulatedBand(app) }

    /** Android's own page, where the user lets an app read the notifications of the others. */
    private fun listen(may: Boolean) {
        val listener = ComponentName(app, BandNotificationListener::class.java).flattenToString()
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", if (may) listener else "")
    }

    /** Everything on, as it was on the phone of the backup. */
    @Before
    fun fromAnotherPhone() {
        listen(false)
        runBlocking {
            FeatureSettings(app).update {
                it.copy(
                    notificationsOn = true, allowedApps = setOf("com.example.a", "com.example.b"), callsOn = true, calendarOn = true, favouritesOn = true,
                    musicOn = true, navOn = true,
                )
            }
        }
    }

    @After
    fun asBefore() {
        band.disconnect()
        listen(false)
    }

    private fun row(name: String) = texts().firstOrNull { it.startsWith("$name ") }.orEmpty()

    private fun assertRow(name: String, says: String, never: String) {
        assertTrue("$name should say '$says', not '$never': '${row(name)}'", await { row(name).let { says in it && never !in it } })
    }

    /** The user goes to Android's settings and comes back. */
    private fun allowing(allow: () -> Unit) {
        leave()
        allow()
        comeBack()
    }

    @Test
    fun `Controle doesn't say that the band gets what Android keeps from the app`() {
        open()
        tap("Controle")
        assertRow("Alertas e chamadas", MISSING, never = "2 apps")
        tap("Alertas e chamadas")
        assertSees("Toque para permitir o acesso às notificações")
        back()
        allowing { listen(true) }
        assertRow("Alertas e chamadas", "2 apps", never = MISSING)
    }

    @Test
    fun `what the band carries waits for the same access`() {
        open()
        tap("Controle")
        tap("O que ela leva")
        assertRow("Clima e música", "música sem permissão", never = "música ativada")
        assertRow("Enviar rotas do Google Maps", MISSING, never = "Ativado")
        allowing { listen(true) }
        assertRow("Clima e música", "música ativada", never = "música sem permissão")
        assertTrue(row("Enviar rotas do Google Maps"), MISSING !in row("Enviar rotas do Google Maps"))
    }

    @Test
    fun `the search tells which settings wait for a permission`() {
        val settings = listOf<Triple<String, String, () -> Unit>>(
            Triple("recebida", "Mostrar chamadas recebidas") { phone.grantPermissions(Manifest.permission.READ_PHONE_STATE) },
            Triple("reuniões", "Calendário na pulseira") { phone.grantPermissions(Manifest.permission.READ_CALENDAR) },
            Triple("preferidos", "Contatos favoritos") { phone.grantPermissions(Manifest.permission.READ_CONTACTS) },
            Triple("Spotify", "Música") { listen(true) },
        )
        open()
        band.connect(model = SimulatedBand.ANOTHER) // a Band 10 has no favourite contacts
        tap("Controle")
        for ((word, name, allow) in settings) {
            listen(false)
            type("Buscar qualquer ajuste", word)
            assertRow(name, MISSING, never = "Ativado")
            allowing(allow)
            assertRow(name, "Ativado", never = MISSING)
            tap("Limpar")
        }
    }

    /** Who calls is in the notifications. When it is the phone itself that rings, Android tells only with the other. */
    @Test
    fun `the calls of other apps wait for two permissions`() {
        val calls = "Chamadas de outros apps"
        open()
        tap("Controle")
        type("Buscar qualquer ajuste", "whatsapp")
        assertRow(calls, MISSING, never = "Ativado")
        allowing { listen(true) }
        settle(500)
        assertRow(calls, MISSING, never = "Ativado")
        allowing { phone.grantPermissions(Manifest.permission.READ_PHONE_STATE) }
        assertRow(calls, "Ativado", never = MISSING)
        allowing { listen(false) }
        assertRow(calls, MISSING, never = "Ativado")
    }

    @Test
    fun `a rule says that nothing comes for it to hold`() {
        app.features.automations.edit { listOf(AutomationRule("quiet", Trigger.WorkoutStarted, Action.LetThrough(Audience.NOBODY))) }
        open()
        go(Route.Automations)
        assertSees("então não há o que segurar")
        allowing { listen(true) }
        assertGone("então não há o que segurar")
        allowing { listen(false) }
        assertSees("então não há o que segurar")
        allowing { phone.grantPermissions(Manifest.permission.READ_PHONE_STATE) }
        assertGone("então não há o que segurar")
    }

    private companion object {
        const val MISSING = "Falta permitir no Android"
    }
}
