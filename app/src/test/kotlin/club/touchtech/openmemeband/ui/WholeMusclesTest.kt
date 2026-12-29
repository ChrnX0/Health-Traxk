package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ExerciseMusclesStore
import club.touchtech.openmemeband.protocol.activity.ExerciseMuscles.Trained
import club.touchtech.openmemeband.protocol.activity.Muscle
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Test

/** The sets of each muscle are read whole at any text size, with the largest numbers and the longest names: a week, one muscle and the choice for an exercise. */
class WholeMusclesTest : WholeTexts() {
    private val first = Period.WEEK.startOf(today)

    /** So many [sets] of eight. */
    private fun many(sets: Int) = List(sets) { "8x60" }.joinToString(" ")

    @Test
    fun `a week with every muscle, and what one of them got`() {
        // From half past midnight on the week's first day, which may be today. The sets are a minute apart.
        app.putSession(at(0, 30, first.minusWeeks(11)), LONG to many(120))
        app.putSession(at(0, 30, first.minusWeeks(1)), LONG to many(111), "Levantamento terra com barra hexagonal" to many(222), "Supino" to many(111), "Panturrilha em pé" to many(7), "Abdominal" to many(1))
        atEverySize {
            go(Route.MuscleSets)
            assertSees(told(R.string.muscle_none_week))
            tap(told(R.string.today_prev_week))
            assertSees(told(R.string.muscle_glutes))
            tap(told(R.string.ux_explain))
            assertSees("Pelland")
            val week = still().map { "week: $it" }
            tap(told(R.string.muscle_shoulders))
            assertSees(LONG)
            assertSees(told(R.string.muscle_half))
            week + (still() + heldCharts()).map { "muscle: $it" }
        }
    }

    @Test
    fun `an exercise that nobody knows, and the choice of its muscles`() {
        app.putSession(at(0, 30, first), ALONE to many(3), LONG to many(4))
        atEverySize {
            ExerciseMusclesStore.undo(app, ALONE)
            ExerciseMusclesStore.undo(app, LONG)
            go(Route.MuscleSets)
            assertSees(told(R.string.muscle_unknown_title))
            val page = still().map { "page: $it" }
            tap(ALONE)
            assertSees(told(R.string.muscle_not_known))
            val asked = still().map { "asked: $it" }
            ExerciseMusclesStore.change(app, ALONE) { Trained(setOf(Muscle.HAMSTRINGS), setOf(Muscle.LOWER_BACK)) }
            await { !sees(told(R.string.muscle_none_of_them)) }
            val said = still().map { "said: $it" }
            ExerciseMusclesStore.change(app, LONG) { Trained(emptySet()) }
            go(Route.StrengthExercise(LONG))
            assertSees(told(R.string.muscle_trained_none))
            tap(told(R.string.muscle_row))
            assertSees(told(R.string.muscle_counts_none))
            val none = still().map { "none: $it" }
            go(Route.StrengthExercise(ALONE))
            assertSees(told(R.string.muscle_hamstrings))
            page + asked + said + none + still().map { "exercise: $it" }
        }
    }

    private companion object {
        const val LONG = "Desenvolvimento com halteres sentado, unilateral"
        const val ALONE = "Paralelepipedamente na barra"
    }
}
