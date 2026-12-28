package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** A list to pick one from says to the eye and to a screen reader which one is on. That no page draws its own is in [OneLookTest]. */
class ChoiceRowsTest : RealApp() {
    private val lastNight = LocalDate.now().minusDays(1).atTime(23, 10).atZone(ZoneId.systemDefault()).toEpochSecond()
    private val store get() = app.features.health.store

    private fun rows(): List<SemanticsNode> = inFront().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }

    private fun assertOn(vararg names: String, of: String) {
        assertTrue("no list with '$of': ${texts()}", await { rows().any { words(it).startsWith(of) } })
        assertEquals(names.toList(), rows().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map(::words))
    }

    @Test
    fun `the type of workout that the page shows is the one that is on`() {
        store.putDone(lastNight, sport = 1, seconds = 1800)
        store.putStrength(lastNight - 7200, seconds = 1800)
        open()
        go(Tab.WORKOUTS)
        tap("Todos os tipos")
        assertOn("Todos os tipos", of = "Treino de força")
        tap("Treino de força")
        assertGone("Tipo de treino")
        tap("Treino de força")
        assertOn("Treino de força", of = "Todos os tipos")
    }

    @Test
    fun `the sport of a planned workout is the one that is on`() {
        open()
        go(Route.TrainingCalendar)
        tap("Planejar treino")
        tap("Esporte")
        assertOn("Corrida ao ar livre", of = "Caminhada ao ar livre")
        tap("Caminhada ao ar livre")
        assertGone("Qual esporte?")
        tap("Esporte")
        assertOn("Caminhada ao ar livre", of = "Corrida ao ar livre")
    }

    @Test
    fun `what a record really was has nothing on until one says so`() {
        store.putSleep(
            HealthStore.Sleep(lastNight, lastNight + 25_200, -10_800, 60, 360, 0, 0, null, 55, 96, false),
            listOf(HealthStore.Stage(lastNight, lastNight + 25_200, SleepStage.LIGHT)), "night",
        )
        open()
        go(Route.Sleep())
        tap("Registro errado?")
        assertOn(of = "Cochilo")
        assertEquals(listOf("Sono principal", "Cochilo", "Não era sono: ocultar"), rows().map(::words))
        tap("Cochilo")
        assertGone("Sua noite")
        tap("Registro errado?")
        assertOn("Cochilo", of = "Sono principal")
    }
}
