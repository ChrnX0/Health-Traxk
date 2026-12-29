package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What a page says while it has nothing to show: what is missing and, under it, what brings it. There were six ways to say it: with the text 6 dp under the
 * title or 12, with a picture before or over them, with a whole sentence as the title, with the title alone and with the text alone.
 */
class EmptyPagesTest : RealApp() {
    private val today = LocalDate.now()

    @Test
    fun `every page says in one way that it has nothing to show`() {
        open()
        val places = listOf(
            Tab.TRENDS to "Sem registros neste período",
            Tab.HEALTH to "Sem dados nas últimas 4 semanas",
            Tab.WORKOUTS to "Sem treinos",
            Route.HealthArea(HealthArea.HEART) to "Sem dados nas últimas 4 semanas",
            Route.MetricDetail(Metric.HEART_RATE, today) to "Sem registros neste dia",
            Route.LightMovement(today) to "Sem registros neste dia",
            Route.ActiveMinutes(today) to "Sem registros nesta semana",
            Route.Sleep(today) to "Sem dados de sono",
            Route.TrainingWeeks() to "Nenhum treino nestas 12 semanas",
            Route.TrainingMonths() to "Nenhum treino nestes 12 meses",
            Route.StrengthExercises to "Nenhum exercício anotado",
            Route.MuscleSets to "Nenhuma série anotada",
            Route.Records to "Sem recordes ainda",
            Route.SettingsSub(SettingsPage.WRIST_RECORDS) to "Ainda não há recorde para enviar",
            Route.Discoveries to "Sem noites ainda",
            Route.Automations to "Nenhuma regra ainda",
            Route.NightRecordings to "Nenhuma noite por enquanto",
            Route.OtherAppMetric("pressure") to "Nenhuma medida ainda",
            Route.OtherAppMetric("weight") to "Nenhuma medida ainda",
        )
        val found = places.mapNotNull { (place, title) ->
            if (place is Route) go(place) else go(place as Tab)
            settle(600)
            emptyCard(title)?.let { "$place: $it" }
        }
        assertEquals("", found.joinToString("\n"))
    }

    /** A Band 10 doesn't offer them to the app, so nobody saw this on one. */
    @Test
    fun `a band that takes contacts to call for help says in the same way that it has none`() {
        open()
        val band = SimulatedBand(app)
        try {
            band.connect(model = SimulatedBand.ANOTHER)
            go(Route.SosContacts)
            assertSees("Nenhum contato de emergência")
            assertEquals(null, emptyCard("Nenhum contato de emergência"))
        } finally {
            band.disconnect()
        }
    }

    /** Each said it in a small text on the page itself, and most of them nothing of what brings one. */
    @Test
    fun `so do the lists that the band keeps, and that of the latest changes`() {
        open()
        app.features.settingMemory.clearChanges()
        val band = SimulatedBand(app)
        band.alarms.clear()
        band.tasks.clear()
        band.clocks.clear()
        try {
            band.connect()
            val lists = listOf(
                Route.Alarms to "Nenhum alarme na pulseira",
                Route.Tasks to "Nenhuma tarefa na pulseira",
                Route.WorldClocks to "Nenhum relógio mundial",
                Route.FacesApps to "Nenhum app instalado",
                Route.Vibrations to "Nenhuma vibração sua",
                Route.TraxkBand to "Nenhuma nota de humor ainda",
                Route.ControlHistory to "Nenhuma mudança ainda",
            )
            val found = lists.mapNotNull { (page, title) ->
                go(page)
                await { sees("Nenhum") }
                settle(600)
                emptyCard(title)?.let { "$page: $it" }
            }
            assertEquals("", found.joinToString("\n"))
        } finally {
            band.disconnect()
        }
    }

    @Test
    fun `a period with nothing in it says so as an empty page does, and when the last time was`() {
        val then = LocalDate.now().minusDays(60).atTime(7, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        app.features.health.store.putExternal(listOf(ExternalRow("w", "bmr", then, then, null, 1_700.0, app = "com.scale")), 1)
        open()
        go(Route.OtherAppMetric("bmr"))
        assertSees("O registro mais recente é de")
        assertEquals(null, emptyCard("Nada gravado neste período"))
    }
}
