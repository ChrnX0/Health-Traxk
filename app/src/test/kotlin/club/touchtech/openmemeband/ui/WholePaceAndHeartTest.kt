package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Test

/** What the heart rate of a run says next to its pace is read whole at any text size: against the runs before it, and from one half to the other. */
class WholePaceAndHeartTest : WholeTexts() {
    @Test
    fun `a long run whose heart rate rose`() {
        with(app.features.health.store) {
            putResting(54)
            (2L..6L).forEach { back -> putDone(at(12, day = today.minusDays(back)), RUN, seconds = 3_900, metres = 10_000, avgHr = 130) }
            putHour(at(12, day = today.minusDays(1)), from = 150, to = 175)
        }
        atEverySize {
            go(Route.Workout(at(12, day = today.minusDays(1))))
            assertSees(told(R.string.wstory_harder_for_pace))
            assertSees(told(R.string.hpace_halves))
            explain(told(R.string.hpace_title), told(R.string.ux_explain))
            assertSees(told(R.string.hpace_how_halves))
            still() + heldCharts()
        }
    }

    private companion object {
        const val RUN = 1
    }
}
