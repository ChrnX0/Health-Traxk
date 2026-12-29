package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.FeltEffortStore
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Test

/** The number that a workout is given is read whole at any text size, with its longest words: the question, the sheet to answer on and the card. */
class WholeFeltEffortTest : WholeTexts() {
    /** A workout of almost ten hours that ended so many [days] and ten minutes ago. */
    private fun done(days: Int = 0): Span {
        val end = System.currentTimeMillis() / 1000 - days * 86_400L - 600
        app.features.health.store.putDone(end - LASTS, ICE_SKATING, seconds = LASTS)
        return Span(end - LASTS, end)
    }

    @Test
    fun `the question, the numbers to choose from and what the chosen one says`() {
        for (day in 1..12) FeltEffortStore.rate(app, done(day), 7 + day % 3)
        val mine = done()
        atEverySize {
            FeltEffortStore.rate(app, mine, null)
            go(Route.Workout(mine.start))
            assertSees(told(R.string.felt_ask))
            val asked = still().map { "asked: $it" }
            tap(told(R.string.felt_give))
            assertSees(told(R.string.felt_whole))
            val numbers = still().map { "numbers: $it" }
            tap(told(R.string.felt_past_very_hard))
            assertSees(told(R.string.felt_change))
            tap(told(R.string.felt_change))
            assertSees(told(R.string.felt_remove))
            val change = still().map { "to change it: $it" }
            tap(told(R.string.sheet_handle))
            explain(told(R.string.felt_title), told(R.string.ux_explain))
            assertSees(told(R.string.felt_how_limits))
            asked + numbers + change + (still() + heldCharts()).map { "card: $it" }
        }
    }

    @Test
    fun `a card with one workout to hold it against, and with none`() {
        val (before, mine) = done(2) to done(1)
        FeltEffortStore.rate(app, mine, 6)
        atEverySize {
            FeltEffortStore.rate(app, before, 9)
            go(Route.Workout(mine.start))
            assertSees(told(R.string.felt_only).substringBefore("%"))
            val one = still().map { "one: $it" }
            FeltEffortStore.rate(app, before, null)
            assertGone(told(R.string.felt_only).substringBefore("%"))
            one + still().map { "none: $it" }
        }
    }

    @Test
    fun `the question on the tab, the numbers there and what is said after`() {
        for (day in 1..3) FeltEffortStore.rate(app, done(day), null)
        FeltEffortStore.rate(app, done(4), 5)
        val mine = done()
        atEverySize {
            FeltEffortStore.forget(app, mine)
            go(Tab.WORKOUTS)
            assertSees(told(R.string.felt_ask))
            val asked = still().map { "asked: $it" }
            tap(told(R.string.felt_give))
            assertSees(told(R.string.felt_whole))
            val numbers = still().map { "numbers: $it" }
            tap(told(R.string.felt_past_very_hard))
            assertSees(told(R.string.felt_kept).substringBefore(":"))
            val kept = still().map { "kept: $it" }
            FeltEffortStore.forget(app, mine)
            assertSees(told(R.string.felt_ask))
            tap(told(R.string.perm_not_now))
            assertGone(told(R.string.felt_ask))
            asked + numbers + kept + still().map { "left: $it" }
        }
    }

    private companion object {
        /** "Patinação no gelo em pista coberta", the longest name of a sport. */
        const val ICE_SKATING = 707
        const val LASTS = 35_940
    }
}
