package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** An app that was chosen for the band and isn't on this phone: it was uninstalled, or the choice came with a backup of another phone. */
class UninstalledAppTest : RealApp() {
    @Before
    fun twoChosen() {
        app.letReadNotifications()
        app.putApp(CHAT, "Conversas")
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT, RIDES), appRules = mapOf(RIDES to AppRule(titleOnly = true))) }
    }

    @Test
    fun `an app that isn't on the phone is neither counted nor listed`() {
        open()
        go(Route.Alerts)
        assertSees("1 app")
        assertFalse(sees("2 apps"))
        go(Route.AppRulesList)
        assertSees("Conversas")
        assertFalse("it has no name to be listed by: ${texts()}", sees(RIDES))
        go(Route.AppPicker)
        assertSees("Escolhidos: 1")
        go(Tab.BAND)
        assertUnder("Alertas e chamadas", "1 app")
    }

    /** Android keeps an app that was turned off in its settings, but it has no icon to open and tells nothing. */
    @Test
    fun `an app that is turned off in Android is as good as gone`() {
        app.putApp(RIDES, "Caronas", on = false)
        open()
        go(Route.Alerts)
        assertSees("1 app")
        go(Route.AppRulesList)
        assertSees("Conversas")
        assertFalse("${texts()}", sees("Caronas"))
    }

    @Test
    fun `an app that comes back to the phone is as it was chosen`() {
        open()
        go(Route.AppRulesList)
        assertSees("Conversas")
        leave()
        app.putApp(RIDES, "Caronas")
        comeBack()
        assertTrue("${texts()}", await { sees("Caronas") && sees("Só o título") })
        go(Route.Alerts)
        assertSees("2 apps")
    }

    private companion object {
        const val CHAT = "com.example.chat"
        const val RIDES = "com.example.rides"
    }
}
