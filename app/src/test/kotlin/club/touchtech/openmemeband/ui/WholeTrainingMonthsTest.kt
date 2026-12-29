package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import org.junit.Test

/** The months of training are read whole at any text size, with the largest numbers and the longest names: by each measure, and with all that the heart rate of the runs may tell. */
class WholeTrainingMonthsTest : WholeTexts() {
    private val store get() = app.features.health.store

    private fun first(back: Int): LocalDate = YearMonth.now().minusMonths(back.toLong()).atDay(1)

    /**
     * Rides of twenty-two hours, so many that a month takes four figures of kilometres and all of them five, and the two longest names.
     * No more months than these: at the largest text the tab has to end inside the window also on the first days of a month, when this week has a ride too.
     */
    private fun hard() {
        for (back in 0..7) store.putDone(at(0, 5, first(back)), RIDE, seconds = 79_200, metres = 780_400 - back * 1_000)
        for (day in 2..5) store.putDone(at(0, 5, first(1).plusDays(day.toLong())), RIDE, seconds = 79_200, metres = 780_400)
        store.putDone(at(0, 5, first(2).plusDays(3)), ICE_SKATING, seconds = 19_800)
        store.putDone(at(6, 0, first(2).plusDays(3)), CORE, seconds = 19_800)
    }

    @Test
    fun `the months of all of them and of one, by each measure`() {
        hard()
        atEverySize {
            go(Tab.WORKOUTS)
            assertSees(told(R.string.today_this_week))
            val tab = still().map { "tab: $it" }
            go(Route.TrainingMonths(day = first(1)))
            assertSees(told(R.string.months_sports).substringBefore("%"))
            explain(told(R.string.weeks_all), told(R.string.ux_explain))
            assertSees(told(R.string.months_how_same))
            val all = (still() + heldCharts()).map { "all: $it" }
            tap(told(R.string.h_workouts))
            val count = still().map { "all by number: $it" }
            go(Route.TrainingMonths("Outdoor cycling"))
            assertSees(told(R.string.h_distance))
            explain(told(R.string.sport_6), told(R.string.ux_explain))
            assertSees(told(R.string.months_how_running))
            val ride = (still() + heldCharts()).map { "ride: $it" }
            go(Route.TrainingMonths("Badminton"))
            assertSees(told(R.string.months_empty).substringBefore("%"))
            tab + all + count + ride + still().map { "none: $it" }
        }
    }

    /** Each page of the months behind has something else to tell: nothing without a resting heart rate, too few runs, one month alone, no change, and a change. */
    @Test
    fun `the heart rate of the runs, with all that it may tell`() {
        store.putResting(41, from = ChronoUnit.DAYS.between(first(7), LocalDate.now()))
        fun runs(back: Int, bpm: Int, count: Int = 4) = repeat(count) { i ->
            store.putDone(at(i * 2, 5, first(back)), TREADMILL, seconds = 8_400, metres = 10_000, avgHr = bpm + i)
        }
        runs(8, 190, count = 1)
        runs(7, 190, count = 1)
        runs(6, 190)
        runs(3, 190)
        runs(0, 120)
        atEverySize {
            listOf(0 to R.string.mheart_less, 3 to R.string.mheart_same, 6 to R.string.mheart_one, 7 to R.string.mheart_few_note, 8 to R.string.mheart_no_resting).flatMap { (back, said) ->
                go(Route.TrainingMonths("Treadmill", first(back)))
                assertSees(told(R.string.mheart_title))
                assertSees(told(said).substringAfter("%1\$d ").substringBefore("%"))
                if (said != R.string.mheart_no_resting) {
                    explain(told(R.string.mheart_title), told(R.string.ux_explain))
                    assertSees(told(R.string.hpace_how_treadmill))
                }
                (still() + heldCharts()).map { "$back back: $it" }
            }
        }
    }

    private companion object {
        const val TREADMILL = 3
        const val RIDE = 6
        /** "Fortalecimento do tronco" has the longest word of all sports, and "Patinação no gelo em pista coberta" is the longest name. */
        const val CORE = 303
        const val ICE_SKATING = 707
    }
}
