package club.touchtech.openmemeband.ui.overview

import club.touchtech.openmemeband.health.BedtimeReminder
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a note offers to do: it opens where that is done, and switches nothing on by itself. */
@RunWith(RobolectricTestRunner::class)
class NoteActionsTest : RealOverview() {
    @Test
    fun `a short sleep offers the reminder, which stays off until turned on there`() {
        // Four weeks of five-hour nights, under what is advised for every adult.
        for (back in 27L downTo 0) life.night(back, asleep = 300, resting = 55, hrv = 45.0, breaths = 14.4)
        store.notifyChanged()
        openTab()
        go(Route.DayNotes)
        tap("Lembrar a hora de dormir")
        assertSees("Rotina para dormir")
        assertFalse(BedtimeReminder.enabled(app))
    }
}
