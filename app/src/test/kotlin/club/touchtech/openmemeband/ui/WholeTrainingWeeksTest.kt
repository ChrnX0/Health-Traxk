package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.FeltEffortStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putSamples
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The weeks of training are read whole at any text size, with the largest numbers: on the tab, on their page by each measure and on a workout's. */
class WholeTrainingWeeksTest : WholeTexts() {
    private val store get() = app.features.health.store

    /** So many weeks [back], a little after midnight of a [day] of the week. */
    private fun early(back: Int, day: Int = 0): Long = at(0, 5, Period.WEEK.startOf(LocalDate.now()).minusWeeks(back.toLong()).plusDays(day.toLong()))

    /**
     * A ride of twenty-two hours in each week, through every zone, and this week the two longest names, with half of their heart rate. All of them
     * the hardest ever, but for one without a number. No more than that: the list of the tab has to end before its window does.
     */
    private fun hard() {
        for (back in 1..9) beats(early(back), RIDE, seconds = 79_200, metres = 680_400 - back * 1_000, rating = 10) { i -> listOf(80, 100, 120, 140, 160, 175)[(i + back) % 6] }
        beats(early(0), ICE_SKATING, seconds = 19_800, rating = 10) { i -> if (i < 330) 175 else null }
        beats(early(0) + 19_800, CORE, seconds = 19_800) { i -> if (i < 330) 175 else null }
    }

    /** A workout with a reading every half minute, which is as long as one holds. */
    private fun beats(at: Long, sport: Int, seconds: Int, metres: Int? = null, rating: Int? = null, bpm: (Int) -> Int?) {
        store.putDone(at, sport, seconds, metres)
        if (rating != null) FeltEffortStore.rate(app, Span(at, at + seconds), rating)
        store.putSamples(at, (0..seconds / 30).mapNotNull { i -> bpm(i)?.let { HealthStore.Sample(at + i * 30, it, null, null) } })
    }

    @Test
    fun `the weeks by each measure, and what one workout gives its week`() {
        hard()
        atEverySize {
            go(Tab.WORKOUTS)
            assertSees(told(R.string.today_this_week))
            val card = still().map { "card: $it" }
            go(Route.TrainingWeeks())
            assertSees(told(R.string.weeks_zones))
            explain(told(R.string.weeks_all), told(R.string.ux_explain))
            assertSees(told(R.string.weeks_how_basis))
            explain(told(R.string.weeks_zones), told(R.string.ux_explain))
            assertSees(told(R.string.weeks_how_split))
            val now = (still() + heldCharts()).map { "effort: $it" }
            val others = listOf(R.string.weeks_hard, R.string.workouts_time, R.string.felt_title).flatMap { measure ->
                tap(told(measure))
                assertSees(told(R.string.weeks_how_limits_time))
                still().map { "${told(measure)}: $it" }
            }
            tap(told(R.string.today_prev_week))
            assertSees(told(R.string.weeks_workouts))
            val before = still().map { "week before: $it" }
            go(Route.Workout(early(0)))
            assertSees(told(R.string.live_effort))
            card + now + others + before + (still() + heldCharts()).map { "workout: $it" }
        }
    }

    @Test
    fun `the weeks with only their time and a number to tell, and without any`() {
        store.putDone(early(0), ICE_SKATING, seconds = 19_800)
        FeltEffortStore.rate(app, Span(early(0), early(0) + 19_800), 10)
        atEverySize {
            runBlocking { app.features.update { it.copy(profile = null) } }
            go(Route.TrainingWeeks())
            assertSees(told(R.string.effort_open_profile))
            val time = still().map { "time only: $it" }
            tap(told(R.string.felt_title))
            assertSees(told(R.string.effort_open_profile))
            val number = still().map { "number: $it" }
            go(Route.TrainingWeeks("Badminton"))
            assertSees(told(R.string.weeks_empty).substringBefore("%"))
            time + number + still().map { "none: $it" }
        }
    }

    private companion object {
        const val RIDE = 6
        /** "Fortalecimento do tronco" has the longest word of all sports, and "Patinação no gelo em pista coberta" is the longest name. */
        const val CORE = 303
        const val ICE_SKATING = 707
    }
}
