package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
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

    private fun SemanticsNode.laid() = mutableListOf<TextLayoutResult>().also { config[SemanticsActions.GetTextLayoutResult].action?.invoke(it) }.first()

    /** What is wrong with the card that says [title] on the page in front. */
    private fun wrong(title: String): String? {
        val texts = parts().filter { SemanticsActions.GetTextLayoutResult in it.config && inWindow(it) }.sortedBy { it.boundsInRoot.top }
        val head = texts.firstOrNull { words(it) == title } ?: return "nothing says '$title': ${texts.map(::words)}"
        val dp = head.layoutInfo.density.density
        val left = head.boundsInRoot.left / dp
        val body = texts.firstOrNull { it.boundsInRoot.top >= head.boundsInRoot.bottom && it.boundsInRoot.left == head.boundsInRoot.left } ?: return "nothing under '$title'"
        val gap = (body.boundsInRoot.top - head.boundsInRoot.bottom) / dp
        return listOfNotNull(
            "it begins at $left dp".takeIf { left != 32f },
            "the title is of ${head.laid().layoutInput.style.fontSize}".takeIf { head.laid().layoutInput.style.fontSize != 16.sp },
            "the text '${words(body).take(40)}' is of ${body.laid().layoutInput.style.fontSize}".takeIf { body.laid().layoutInput.style.fontSize != 15.sp },
            "the text '${words(body).take(40)}' stands $gap dp under it".takeIf { gap != 6f },
        ).ifEmpty { null }?.joinToString(", ", "'$title': ")
    }

    @Test
    fun `every page says in one way that it has nothing to show`() {
        open()
        val places = listOf(
            Tab.TRENDS to "Sem registros neste período",
            Tab.WORKOUTS to "Sem treinos",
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
            Route.OtherAppMetric("pressure") to "Nenhuma medida ainda",
            Route.OtherAppMetric("weight") to "Nenhuma medida ainda",
        )
        val found = places.mapNotNull { (place, title) ->
            if (place is Route) go(place) else go(place as Tab)
            settle(600)
            wrong(title)?.let { "$place: $it" }
        }
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `a period with nothing in it says so as an empty page does, and when the last time was`() {
        val then = LocalDate.now().minusDays(60).atTime(7, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        app.features.health.store.putExternal(listOf(ExternalRow("w", "bmr", then, then, null, 1_700.0, app = "com.scale")), 1)
        open()
        go(Route.OtherAppMetric("bmr"))
        assertSees("O registro mais recente é de")
        assertEquals(null, wrong("Nada gravado neste período"))
    }
}
