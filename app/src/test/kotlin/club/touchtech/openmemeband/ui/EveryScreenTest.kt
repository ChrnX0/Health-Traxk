package club.touchtech.openmemeband.ui

import android.provider.Settings
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every page that Controle and the settings lead to. */
internal val CONTROL_PAGES = listOf(
    Route.LifeModes, Route.MarkDays(LocalDate.of(2025, 12, 28), LocalDate.of(2026, 1, 3)), Route.Alarms, Route.DaysOff, Route.PhoneAlarm, Route.Tasks, Route.WorldClocks,
    Route.FacesApps, Route.PhotoFace, Route.Navigation, Route.QrCodes, Route.TraxkBand, Route.TvRemote,
    Route.DisplayLock, Route.BandLayout, Route.BandWidgets, Route.WeatherMusic, Route.Cycle, Route.Alerts, Route.AppPicker, Route.AppRulesList,
    Route.AppRules("com.example.chat"), Route.Automations, Route.QuickReplies, Route.Vibrations, Route.VibrationEditor(), Route.FavouriteContacts, Route.SosContacts,
    Route.GoalPauses, Route.WristQuestions, Route.Setup, Route.ControlHistory, Route.NightRecordings, Route.NightSounds, Route.Cpap,
    Route.Omron(OmronModel.SCALE), Route.Omron(OmronModel.PRESSURE), Route.OnlyOnBand(), Route.HeartMovers, Route.HeartMoversAll, Route.Ask, Route.AskChat,
) + SettingsPage.entries.map(Route::SettingsSub)

/** Control and settings, screen by screen: nothing is cut, torn or covered, and a screen reader has words for all that can be tapped. */
class EveryScreenTest : RealApp() {
    /** Of [CONTROL_PAGES], those that have more to show with a band that takes what a Band 10 doesn't. */
    private val fuller = listOf(Route.DisplayLock, Route.BandLayout, Route.Alerts, Route.FavouriteContacts, Route.SosContacts, Route.OnlyOnBand())

    @After
    fun clockBack() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    // As wide as a Galaxy S25+, and tall enough for every row of a list to be drawn.
    private fun look(fontScale: Float, language: String = "pt-rBR", control: String = "Controle", width: Int = 384, bold: Boolean = false) {
        open(language, height = if (width < 384) 14_000 else 7000, fontScale = fontScale, width = width, bold = bold)
        val band = SimulatedBand(app)
        // A face that can be given other styles from here.
        band.faces.forEach { it.current = false }
        band.faces += SimulatedBand.Face("120917355543", "Gravado", current = true, removable = true, styles = List(8) { "样式${it + 1}" }, builtIn = true)
        band.connect()
        settle(1500)
        val found = mutableListOf<String>()
        fun note(where: String) {
            (badTexts() + unreadTexts()).forEach { found += "$where $it" }
            unnamed().forEach { found += "$where has no name for $it" }
            scraps().forEach { found += "$where $it" }
        }
        tap(control)
        settle(1000)
        note(control)
        for (route in CONTROL_PAGES) {
            go(route)
            note("$route")
            back()
        }
        band.disconnect()
        band.connect(model = SimulatedBand.ANOTHER)
        settle(1500)
        for (route in fuller) {
            go(route)
            note("$route of another band")
            back()
        }
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `at the usual text size`() = look(1f)

    @Test
    fun `with large text`() = look(1.5f)

    @Test
    fun `with the largest text`() = look(2f)

    @Test
    fun `in English with the largest text and the hours in AM and PM`() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        look(2f, "en-rUS", "Control")
    }

    /** The phone's largest screen zoom leaves the app 320 dp. This is the least room of all for what changes only with large text. */
    @Test
    fun `in bold a little larger with the screen zoom at its largest`() = look(1.15f, width = 320, bold = true)

    @Test
    fun `with the screen zoom and the text at their largest`() = look(2f, width = 320)

    @Test
    fun `in English with the screen zoom and the text at their largest`() = look(2f, "en-rUS", "Control", width = 320)
}
