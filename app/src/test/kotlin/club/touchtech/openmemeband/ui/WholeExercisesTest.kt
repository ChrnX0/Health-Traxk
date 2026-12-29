package club.touchtech.openmemeband.ui

import android.app.NotificationManager
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.RepGoalsStore
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.ZoneId

/** The exercises are read whole at any text size, with long names and heavy loads: in the log, on their page and over their list, in a session, while one rests or once it is over too, and the sheets of a set and of a goal, among the records and on a workout's. */
class WholeExercisesTest : WholeTexts() {
    private fun noon(daysAgo: Long) = LocalDate.now().minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    @Test
    fun `the exercises, their records and their sessions`() {
        app.putSession(noon(400), LONG to "200x12.25 12x997.5", ALONE to "150")
        app.putSession(noon(20), LONG to "w200x997.75 10x998.75 5x1000 9x999.5 200x22.25", ALONE to "180 200")
        app.putSession(noon(10), LONG to "10x500", "Terra" to "3x200")
        app.features.health.store.putStrength(noon(20) - 300, 7_500)
        fun told(id: Int) = app.createConfigurationContext(activity.resources.configuration).getString(id)
        atEverySize {
            go(Route.StrengthLog)
            assertSees(told(R.string.lift_page))
            val log = still().map { "log: $it" }
            go(Route.StrengthExercises)
            assertSees(LONG)
            val exercises = still().map { "exercises: $it" }
            go(Route.StrengthExercise(LONG))
            assertSees(told(R.string.lift_by_reps))
            tap(told(R.string.ux_explain))
            assertSees("Brzycki")
            val exercise = (still() + heldCharts()).map { "exercise: $it" }
            go(Route.StrengthExercise(ALONE))
            assertSees(told(R.string.lift_set_reps))
            val alone = still().map { "body weight: $it" }
            go(Route.StrengthSession(System.currentTimeMillis() / 1000))
            assertSees(ALONE)
            val fresh = still().map { "new session: $it" }
            go(Route.StrengthSession(noon(20)))
            assertSees(told(R.string.lift_page))
            tap(told(R.string.later_more))
            type(told(R.string.traxk_strength_exercise), LONG)
            assertSees("1.000".takeIf { "pt" in activity.resources.configuration.locales[0].language } ?: "1,000")
            val session = still().map { "session: $it" }
            tap(written().first { it.startsWith("1. ") })
            tap(told(R.string.oneset_warm_up))
            assertSees(told(R.string.oneset_warm_up_out))
            val set = still().map { "one set: $it" }
            tap(told(R.string.sheet_handle))
            go(Route.Records)
            assertSees(told(R.string.lift_strength))
            val records = still().map { "records: $it" }
            go(Route.Workout(noon(20) - 300))
            assertSees(told(R.string.wstory_lifts))
            log + exercises + exercise + alone + fresh + session + set + records + still().map { "workout: $it" }
        }
    }

    @Test
    fun `the repetitions gone for, and what they say of the load`() {
        app.putSession(noon(10), LONG to "200x997.75 199x997.75 198x997.75")
        RepGoalsStore.choose(app, LONG, 20)
        atEverySize {
            go(Route.StrengthExercise(LONG))
            assertSees(told(R.string.heavier_goal))
            assertSees("1.017,8".takeIf { "pt" in activity.resources.configuration.locales[0].language } ?: "1,017.8")
            val up = still().map { "up: $it" }
            tap(told(R.string.heavier_goal))
            tap(told(R.string.ux_explain))
            assertSees(told(R.string.heavier_how_app))
            val goal = still().map { "goal: $it" }
            tap(told(R.string.sheet_handle))
            go(Route.StrengthSession(System.currentTimeMillis() / 1000))
            type(told(R.string.traxk_strength_exercise), LONG)
            assertSees("1.017,8".takeIf { "pt" in activity.resources.configuration.locales[0].language } ?: "1,017.8")
            up + goal + still().map { "session: $it" }
        }
    }

    @Test
    fun `how much more is lifted than before, for one exercise and for all of them`() {
        // Every line that the two cards have: a year, light sessions, a load that went up, repetitions that went down, two of no clear change and one too new.
        repeat(8) { app.putSession(noon(360L - 7 * it), LONG to "10x${50 + it}") }
        repeat(12) {
            app.putSession(
                noon(79L - 7 * it),
                LONG to if (it == 5) "8x60" else "10x${150 + 8 * it}", ALONE to "${200 - 6 * it}",
                OTHER to if (it % 2 == 0) "10x20" else "8x20", "Remada" to "10x60", *(if (it > 9) arrayOf("Terra" to "3x200") else emptyArray()),
            )
        }
        atEverySize {
            go(Route.StrengthExercises)
            explain(told(R.string.gain_title), told(R.string.ux_explain))
            assertSees(told(R.string.gain_list_chance))
            val all = still().map { "all: $it" }
            go(Route.StrengthExercise(LONG))
            explain(told(R.string.gain_title), told(R.string.ux_explain))
            assertSees(told(R.string.gain_how_year))
            val up = (still() + heldCharts()).map { "up: $it" }
            go(Route.StrengthExercise(ALONE))
            explain(told(R.string.gain_title), told(R.string.ux_explain))
            assertSees(told(R.string.gain_how_limits_body))
            val down = still().map { "down: $it" }
            go(Route.StrengthExercise(OTHER))
            assertSees(told(R.string.gain_none))
            val neither = still().map { "neither: $it" }
            go(Route.StrengthExercise("Terra"))
            assertSees(told(R.string.lift_progress))
            all + up + down + neither + still().map { "too new: $it" }
        }
    }

    @Test
    fun `how high the heart rate went with each set, in its session and in the workout`() {
        // Two sessions of one workout: its page opens each of them.
        val times = app.features.health.store.putLifts(noon(20), 118, 128, 199)
        app.putSession(times.take(2), LONG to "w200x997.75 10x998.75")
        app.putSession(times.drop(2), ALONE to "200")
        atEverySize {
            go(Route.StrengthSession(times.first()))
            tap(told(R.string.seth_how))
            assertSees(told(R.string.seth_how_none))
            val session = still().map { "session: $it" }
            go(Route.Workout(noon(20)))
            assertSees(told(R.string.seth_session_sub))
            session + (still() + heldCharts()).map { "workout: $it" }
        }
    }

    @Test
    fun `the session under way, and another that it can be joined with`() {
        val now = System.currentTimeMillis() / 1000
        app.putSession(now - 5_400, LONG to "w200x997.75 10x998.75")
        app.putSession(now - 1_800, ALONE to "180 200", LONG to "w200x997.75 12x997.5")
        atEverySize {
            go(Route.StrengthLog)
            assertSees(told(R.string.going_title))
            assertSees(told(R.string.going_end))
            val going = still().map { "going on: $it" }
            go(Route.StrengthSession(now - 1_800))
            val join = told(R.string.join_with).substringBefore("%")
            assertSees(join)
            assertSees(told(R.string.going_end))
            val session = still().map { "session: $it" }
            tap(join)
            assertSees(told(R.string.join_q))
            val asked = still().map { "asked: $it" }
            tap(told(R.string.cancel))
            going + session + asked
        }
    }

    @Test
    fun `the sets that are written down once their workout was over`() {
        val now = System.currentTimeMillis() / 1000
        // As many alike as came in a row the last time are written down with one tap.
        app.putSession(noon(10), LONG to List(12) { "200x998.75" }.joinToString(" "))
        app.features.health.store.putStrength(noon(3), 3_000)
        app.features.health.store.putStrength(now - 3_700, 700)
        app.putSession(now - 3_600, ALONE to "200", LONG to "200x998.75")
        fun twelve(id: Int, vararg more: Any) = activity.resources.getQuantityString(id, 12, 12, *more).replace('\u00a0', ' ')
        atEverySize {
            go(Route.StrengthLog)
            assertSees(told(R.string.later_workout).substringAfter("s "))
            val log = still().map { "log: $it" }
            go(Route.Workout(noon(3)))
            assertSees(told(R.string.later_none))
            val asked = still().map { "asked for: $it" }
            tap(told(R.string.later_write))
            assertSees(told(R.string.later_over))
            type(told(R.string.traxk_strength_exercise), LONG)
            assertSees(twelve(R.plurals.later_add))
            val none = still().map { "none yet: $it" }
            tap(twelve(R.plurals.later_add))
            assertSees(twelve(R.plurals.later_added, LONG))
            val written = still().map { "written down: $it" }
            tap(told(R.string.band_undo))
            assertGone(told(R.string.band_undo))
            go(Route.StrengthSession(now - 3_600))
            tap(told(R.string.later_more))
            assertSees(told(R.string.later_training))
            log + asked + none + written + still().map { "one more: $it" }
        }
    }

    @Test
    fun `a rest that goes on, its time and what is said of it`() {
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        val start = System.currentTimeMillis() / 1000 - 30
        app.putSession(start, LONG to "w200x997.75")
        atEverySize {
            go(Route.StrengthSession(start))
            assertSees(told(R.string.rest_tell_band_only))
            tap(told(R.string.rest_how))
            assertSees(told(R.string.rest_how_band))
            still().map { "rest: $it" }
        }
    }

    private companion object {
        const val LONG = "Desenvolvimento com halteres sentado, unilateral"
        const val ALONE = "Paralelepipedamente na barra"
        const val OTHER = "Elevação lateral com halteres, alternada"
    }
}
