package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Test

/** Control and settings, screen by screen: nothing is cut, and a screen reader has words for all that can be tapped. */
class EveryScreenTest : RealApp() {
    private val routes = listOf(
        Route.LifeModes, Route.Alarms, Route.DaysOff, Route.PhoneAlarm, Route.Tasks, Route.WorldClocks, Route.FacesApps, Route.Navigation, Route.QrCodes, Route.TraxkBand,
        Route.DisplayLock, Route.BandLayout, Route.BandWidgets, Route.WeatherMusic, Route.Cycle, Route.Alerts, Route.AppPicker, Route.AppRulesList,
        Route.AppRules("com.example.chat"), Route.Automations, Route.QuickReplies, Route.Vibrations, Route.VibrationEditor(), Route.FavouriteContacts, Route.SosContacts,
        Route.GoalPauses, Route.WristQuestions, Route.Setup, Route.ControlHistory,
    ) + SettingsPage.entries.map(Route::SettingsSub)

    private fun look(fontScale: Float) {
        open(fontScale = fontScale)
        SimulatedBand(app).connect()
        settle(1500)
        val found = mutableListOf<String>()
        fun note(where: String) {
            cutTexts().forEach { found += "$where cuts '$it'" }
            unnamed().forEach { found += "$where has no name for $it" }
        }
        tap("Controle")
        settle(1000)
        note("Controle")
        for (route in routes) {
            go(route)
            note("$route")
            back()
        }
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `at the usual text size`() = look(1f)

    @Test
    fun `with large text`() = look(1.5f)
}
