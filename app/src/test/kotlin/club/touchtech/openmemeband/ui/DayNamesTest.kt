package club.touchtech.openmemeband.ui

import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.SharedAccess
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.protocol.data.AccessGrant
import club.touchtech.openmemeband.ui.lists.PickDateDialog
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import club.touchtech.openmemeband.ui.today.Period
import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How a day is called: by the same words on every page, with a capital where a text begins, as "Hoje" and "Ontem" have, and with none inside one. */
class DayNamesTest : WholeTexts() {
    private val week = listOf("Seg.", "Ter.", "Qua.", "Qui.", "Sex.", "Sáb.", "Dom.")
    private val months = listOf("jan.", "fev.", "mar.", "abr.", "mai.", "jun.", "jul.", "ago.", "set.", "out.", "nov.", "dez.")

    /** At the start of a text: "Qua. 23 dez.", and "Ter. 23 dez. 2025" in another year. */
    private fun name(day: LocalDate) =
        "${week[day.dayOfWeek.ordinal]} ${day.dayOfMonth} ${months[day.monthValue - 1]}" + if (day.year == today.year) "" else " ${day.year}"

    /** They were "sáb., 20 de dez." on the pages of the workouts and "sáb. 20 dez." on the others. */
    @Test
    fun `a workout is of the same day as the light of that day`() {
        val day = today.minusDays(3)
        app.features.health.store.putDone(at(9, day = day), sport = 2, seconds = 1_800, metres = 2_500)
        show()
        go(Route.Workout(at(9, day = day)))
        assertSees("${name(day)} · 09:00 – 09:30")
        go(Tab.WORKOUTS)
        assertSees(name(day))
        go(Route.LightMovement(day))
        assertExactly(name(day))
    }

    @Test
    fun `a day of another year says its year, and not one of this year`() {
        val leave = LocalDate.of(today.year + 1, 1, 7)
        DaysOffStore.save(app, DaysOffStore.Own("a", "Férias", MarkedDays(leave, leave.plusDays(19), works = false, everyYear = false)))
        DaysOffStore.save(app, DaysOffStore.Own("b", "", MarkedDays(leave.plusDays(40), leave.plusDays(40), works = false, everyYear = false)))
        show()
        go(Route.Tasks)
        assertSees("Sáb. 28 dez. 2030 · 12:00")
        go(Route.DaysOff)
        assertSees("Folga · 7 – 26 jan. ${leave.year}")
        assertSees(name(leave.plusDays(40)))
    }

    /** They were "21 de dez. de 2026" in Descobertas, over the field, under the comparison of two weeks and in the table of the Explorador. */
    @Test
    fun `no page writes a day of this year with its year`() {
        aDay()
        show()
        val long = Regex("\\d (?:de )?\\p{L}+\\.? (?:de )?${today.year}")
        var days = 0
        fun look(page: String): List<String> {
            days += texts().count { Regex("\\d (?:${months.joinToString("|")})") in it }
            // A range that goes from one year into the next says both.
            return texts().filter { long in it && "${today.year - 1}" !in it && "${today.year + 1}" !in it }.distinct().map { "$page: $it" }
        }
        val found = listOf(Route.Discoveries, Route.RibbonField, Route.Sleep(today, Period.WEEK), Route.Sleep(today)).flatMap {
            go(it)
            settle(600)
            look("$it")
        } + "Registro errado?".let {
            tap(it)
            look(it)
        } + run {
            go(Route.Explorer)
            tap("Ver em texto")
            look("Explorador")
        }
        assertEquals("", found.joinToString("\n"))
        assertTrue("only $days days", days > 20)
    }

    /** The state of the band, its last connections, what changed in the permissions and who may read the data had each day as Android writes it: "28 de dez. de 2026, 20:43". */
    @Test
    fun `a day with its hour has the name that it has on every other page`() {
        SharedAccess.create(app, "Tasker", setOf(AccessGrant.Scope.STEPS), validDays = 3, pastDays = 7)
        show()
        val byAndroid = Regex("\\d de \\p{L}+\\.?(?: de \\d{4})?(?:,| às) \\d")
        fun look(page: String): List<String> {
            settle(600)
            assertTrue("$page tells no hour of today: ${texts()}", texts().any { Regex("(?i)hoje, \\d\\d:\\d\\d").containsMatchIn(it) })
            return texts().filter { byAndroid.containsMatchIn(it) }.map { "$page: $it" }
        }
        val pages = listOf(SettingsPage.BAND_CONDITION, SettingsPage.FIRMWARE_MAP, SettingsPage.CONNECTION, SettingsPage.PERMISSION_HISTORY)
        val found = pages.flatMap {
            go(Route.SettingsSub(it))
            look("$it")
        } + run {
            go(Route.SettingsSub(SettingsPage.SHARED_ACCESS))
            assertSees("Até ${name(today.plusDays(3)).lowercase()}, ")
            texts().filter { byAndroid.containsMatchIn(it) } + "Tasker".let {
                tap(it)
                texts().filter { byAndroid.containsMatchIn(it) }
            }
        }
        assertEquals("", found.joinToString("\n"))
    }

    /** A record was of "16 de dez. de 2026, 08:40" as Android writes it, the last one of "16 dez.", and the day of two sources of "15 dez. 2026". */
    @Test
    fun `what other apps wrote is of the same days as the app's own`() {
        atHour(12)
        fun row(kind: String, back: Long, value: Double) = at(8, 40, today.minusDays(back)).let { ExternalRow("$kind-$back", kind, it, it + 600, null, value, app = "com.example") }
        val values = listOf("weight" to 80.0, "lean_mass" to 60.0, "steps" to 6_000.0)
        app.features.health.store.putExternal(values.flatMap { (kind, value) -> listOf(0L, 1, 5).map { row(kind, it, value + it / 10.0) } }, 1)
        val before = name(today.minusDays(5))
        show()
        for ((kind, inside) in listOf("weight" to "foi ${before.lowercase()}, e a mudança", "lean_mass" to "desde ${before.lowercase()}")) {
            go(Route.OtherAppMetric(kind))
            listOf("Hoje, 08:40", "Ontem, 08:40", "$before, 08:40", inside, "· hoje").forEach { assertSees(it) }
        }
        go(Route.OtherAppMetric("steps"))
        listOf("Hoje", "Ontem", before).forEach { assertExactly(it) }
        go(Route.SettingsSub(SettingsPage.COMPARE_SOURCES))
        assertSees("Dia Ontem")
    }

    /** "Próximo toque: Amanhã", and tomorrow's date on pages that know today by its name. */
    @Test
    fun `the day after today is tomorrow, with a small letter inside a text`() {
        atHour(12)
        val tomorrow = today.plusDays(1)
        DaysOffStore.save(app, DaysOffStore.Own("a", "", MarkedDays(tomorrow, tomorrow, works = true, everyYear = false)))
        DaysOffStore.setOnBand(app, true)
        band.alarms.clear()
        band.alarms += 1 to Fields().message(2, SimulatedBand.time(6, 30)).int(3, 2).bool(5, true).int(7, 2).encode()
        band.alarms += 2 to Fields().message(2, SimulatedBand.time(9, 0)).int(3, 0).bool(5, true).int(7, 2).encode()
        show()
        go(Route.Alarms)
        assertSees("Próximo toque: amanhã")
        assertSees("Uma vez · amanhã")
        go(Route.DaysOff)
        assertSees("Amanhã")
        assertGone(name(tomorrow))
    }

    /** "sáb., dom." and "nenhum" stood alone under "Seus dias livres". */
    @Test
    fun `the days that somebody has free begin their line with a capital`() {
        show()
        go(Route.DaysOff)
        assertSees("Seus dias livres Sáb., dom.")
        WorkWeekStore.change(app) { setOf(DayOfWeek.WEDNESDAY) }
        assertSees("Seus dias livres Qua.")
        WorkWeekStore.change(app) { emptySet() }
        assertSees("Seus dias livres Nenhum")
    }

    @Test
    fun `the month over the days of the calendar begins with a capital`() {
        open()
        activity.setContent { OpenMemeBandTheme { PickDateDialog(LocalDate.of(2026, 12, 24), {}, {}) } }
        assertSees("Dezembro de 2026")
    }

    /** The app's own page of the week has "Seg. 21" where it says of which day a bar is. */
    @Test
    fun `a touched day of a chart begins with a capital`() {
        aDay()
        show()
        go(Tab.TRENDS)
        val told = tips("Passos").single { "6.300" in it }
        assertTrue(told, told.startsWith("${week[today.dayOfWeek.ordinal]} ${today.dayOfMonth} · "))
    }

    /** The table of Histórico has a day to a row. */
    @Test
    fun `a day has the same name where the charts are told as text`() {
        aDay()
        show()
        go(Tab.TRENDS)
        // The week before is ready beside this one, with a button of its own.
        nodes().first { inWindow(it) && words(it) == "Ver em texto" }.config[SemanticsActions.OnClick].action?.invoke()
        for (day in Period.WEEK.startOf(today).datesUntil(today.plusDays(1))) {
            assertSees(if (day == today) "Hoje " else if (day == today.minusDays(1)) "Ontem " else "${name(day)} ")
        }
    }
}
