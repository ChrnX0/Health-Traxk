package club.touchtech.openmemeband.ui.nav

import club.touchtech.openmemeband.ui.today.Period
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NavigatorTest {
    @Test
    fun `an unfinished setup shows again in a new process`() {
        Navigator().start(onSetup = true)

        // The system ended the process: the activity comes back with a new navigator.
        val restored = Navigator()
        restored.start(onSetup = true)

        assertTrue(restored.setupRoot)
    }

    @Test
    fun `rotation does not bring back a setup that was skipped`() {
        val navigator = Navigator()
        navigator.start(onSetup = true)
        navigator.finishSetup()

        navigator.start(onSetup = true)

        assertFalse(navigator.setupRoot)
    }

    @Test
    fun `Back on another tab brings up Today before leaving the app`() {
        val navigator = Navigator()
        assertFalse(navigator.backGoesToToday)

        navigator.select(Tab.WORKOUTS)
        assertTrue(navigator.backGoesToToday)

        navigator.push(Route.SportZones)
        assertFalse(navigator.backGoesToToday)
        navigator.back()
        navigator.select(Tab.TODAY)
        assertFalse(navigator.backGoesToToday)
    }

    @Test
    fun `two nights are two different screens`() {
        val navigator = Navigator()
        val day = LocalDate.of(2026, 12, 14)
        navigator.push(Route.Sleep(day))
        navigator.push(Route.Sleep(day))
        navigator.push(Route.Sleep(day.minusDays(1)))

        assertEquals(listOf<Route>(Route.Sleep(day), Route.Sleep(day.minusDays(1))), navigator.stack.toList())
    }

    /** One notice each morning, tapped with the app where it was: Back must not go through every night since. */
    @Test
    fun `a page asked for from outside takes the place of the same page about another day`() {
        val navigator = Navigator()
        val day = LocalDate.of(2026, 12, 14)
        val below = Route.SettingsSub(SettingsPage.DATA_BACKUPS)
        navigator.push(below)
        for (route in listOf(Route.Sleep(day), Route.Sleep(day), Route.Sleep(day.plusDays(1)), Route.Sleep())) {
            navigator.open(route)
            assertEquals(listOf(below, route), navigator.stack.toList())
        }

        // Not that of anything else.
        val heart = Route.MetricDetail(Metric.HEART_RATE, day)
        navigator.open(heart)
        navigator.open(Route.MetricDetail(Metric.STRESS, day))
        navigator.open(Route.MetricDetail(Metric.STRESS))
        assertEquals(listOf(below, Route.Sleep(), heart, Route.MetricDetail(Metric.STRESS)), navigator.stack.toList())
    }

    @Test
    fun `two pages that lead to each other take turns instead of piling up`() {
        val navigator = Navigator()
        val recording = Route.NightRecording("5f")
        val day = LocalDate.of(2026, 12, 14)
        // Opened on the last night, without saying which day that is.
        navigator.push(Route.Sleep())
        // Each time tapped twice: the page on its way out can still be touched.
        repeat(2) { navigator.turnTo(recording) }
        assertEquals(listOf(Route.Sleep(), recording), navigator.stack.toList())
        repeat(2) { navigator.turnTo(Route.Sleep(day)) { it is Route.Sleep } }
        assertEquals(listOf<Route>(Route.Sleep()), navigator.stack.toList())
    }

    @Test
    fun `a page that is done gives way to the one it was opened for`() {
        val navigator = Navigator()
        // From its notification there is nothing below it.
        navigator.push(Route.WalkRun)
        // Asked for twice: the page on its way out is still composed.
        repeat(2) { navigator.giveWay(Route.WalkRun, Route.WalkTest) }
        assertEquals(listOf<Route>(Route.WalkTest), navigator.stack.toList())
        navigator.push(Route.WalkRun)
        navigator.giveWay(Route.WalkRun, Route.WalkTest)
        assertEquals(listOf<Route>(Route.WalkTest), navigator.stack.toList(), "not the same page twice")
        navigator.push(Route.HomeTests)
        navigator.giveWay(Route.WalkRun, Route.WalkTest)
        assertEquals(listOf<Route>(Route.WalkTest, Route.HomeTests), navigator.stack.toList(), "what is on top now is left alone")
    }

    @Test
    fun `only the page just below comes back, so none in between is lost`() {
        val navigator = Navigator()
        val recording = Route.NightRecording("5f")
        listOf(recording, Route.NightRecordings, Route.Sleep()).forEach(navigator::push)
        navigator.turnTo(recording)
        assertEquals(listOf(recording, Route.NightRecordings, Route.Sleep(), recording), navigator.stack.toList())
        navigator.turnTo(Route.NightRecording("60"))
        assertEquals(5, navigator.stack.size)
    }

    @Test
    fun `the app comes back to the screen Android closed`() {
        val navigator = Navigator()
        navigator.start(onSetup = true)
        navigator.finishSetup()
        navigator.select(Tab.TRENDS)
        navigator.push(Route.ControlHistory)
        navigator.push(Route.Sleep(LocalDate.of(2026, 12, 14), Period.WEEK))

        val restored = Navigator()
        restored.restore(navigator.snapshot())
        restored.start(onSetup = true)

        assertEquals(Tab.TRENDS, restored.tab)
        assertEquals(navigator.stack.toList(), restored.stack.toList())
        assertFalse(restored.setupRoot)
    }

    @Test
    fun `an unfinished setup is still there after a restore`() {
        val navigator = Navigator()
        navigator.start(onSetup = true)
        val restored = Navigator()
        restored.restore(navigator.snapshot())
        restored.start(onSetup = true)
        assertTrue(restored.setupRoot)
    }

    @Test
    fun `a saved state that does not fit opens on Today`() {
        val navigator = Navigator()
        navigator.restore(byteArrayOf(1, 2, 3))
        assertEquals(Tab.TODAY, navigator.tab)
        assertTrue(navigator.stack.isEmpty())
    }
}
