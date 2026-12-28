package club.touchtech.openmemeband.ui

import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.TrainingPlanStore
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.TrainingPlan
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.ui.discoveries.ExplorerViewModel
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/** A page left open while the day changes. The two zones are 24 hours apart: the same time, one day later. */
class MidnightTest : RealApp() {
    private val usual = TimeZone.getDefault()
    private val zone get() = ZoneId.systemDefault()

    @Before
    fun yesterday() = move("Etc/GMT+11")

    @After
    fun home() = move(usual.id)

    private fun move(id: String) {
        TimeZone.setDefault(TimeZone.getTimeZone(id))
        app.features.onClockChanged()
    }

    private fun midnightPasses() {
        move("Etc/GMT-13")
        ViewModelProvider(activity)[HealthViewModel::class.java].followDate()
        settle(1500)
    }

    /** Left on today, the app is on today the next morning too. Left on another day, it is there still. */
    @Test
    fun `an app that Android ended in the evening is opened in the morning`() {
        for ((left, found) in listOf(0L to 1L, -3L to -3L)) {
            yesterday()
            val evening = LocalDate.now()
            open()
            ViewModelProvider(activity)[HealthViewModel::class.java].showDay(evening.plusDays(left))
            settle(600)
            openAgainFrom(RouteRequest.intent(app), away = { move("Etc/GMT-13") })
            assertEquals(evening.plusDays(found), ViewModelProvider(activity)[HealthViewModel::class.java].day.value)
        }
    }

    private fun nights(count: Int) = repeat(count) { i ->
        val start = LocalDate.now().minusDays(i + 1L).atTime(23, 10).atZone(zone).toEpochSecond()
        app.features.health.store.putSleep(
            HealthStore.Sleep(start, start + 25_200, zone.rules.getOffset(java.time.Instant.now()).totalSeconds, 60, 360, 0, 0, null, 55, 96, false),
            listOf(HealthStore.Stage(start, start + 25_200, SleepStage.LIGHT)), "file$i",
        )
    }

    @Test
    fun `a session planned for the day that ended was not done`() {
        val planned = TrainingPlan.Session("a", LocalDate.now().toEpochDay(), null, 1, 30, null)
        TrainingPlanStore.save(app, listOf(planned))
        open()
        go(Route.TrainingCalendar)
        assertSees("Corrida")
        assertFalse(sees("Sem registro no dia"))
        midnightPasses()
        assertSees("Sem registro no dia")
    }

    @Test
    fun `what was today is called yesterday`() {
        WellbeingStore.save(app, Wellbeing.Pause("a", LocalDate.now().toEpochDay(), LocalDate.now().toEpochDay(), "Gripe"))
        open()
        go(Route.GoalPauses)
        assertSees("Gripe")
        assertFalse(sees("Ontem"))
        midnightPasses()
        assertSees("Ontem")
    }

    @Test
    fun `a period that goes on is a day longer`() {
        app.features.cycle.setEnabled(true)
        app.features.cycle.periodStarted(LocalDate.now().minusDays(1))
        open()
        go(Route.Cycle)
        assertSees("Menstruação · dia 2")
        midnightPasses()
        assertSees("Menstruação · dia 3")
        app.features.cycle.clearAll()
    }

    @Test
    fun `the explorer counts up to the new yesterday`() {
        nights(12)
        open()
        go(Route.Explorer)
        val model = ViewModelProvider(activity)[ExplorerViewModel::class.java]
        assertTrue(await { model.data.value?.last == LocalDate.now().minusDays(1) })
        midnightPasses()
        assertTrue("${model.data.value?.last}", await { model.data.value?.last == LocalDate.now().minusDays(1) })
    }
}
