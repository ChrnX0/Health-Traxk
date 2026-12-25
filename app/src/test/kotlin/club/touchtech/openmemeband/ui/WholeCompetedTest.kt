package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.withProfile
import club.touchtech.openmemeband.health.CompetedLiftStore
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Lift
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Test

/** Where a load stands among the people who compete is read whole at any text size: with the heaviest loads, what may be missing, and which lift it is. */
class WholeCompetedTest : WholeTexts() {
    private val store get() = app.features.health.store

    private fun person(age: Long = 41, sex: Int = 1, kg: Float = 78f) =
        app.features.update { it.withProfile(UserProfile(178, kg, today.minusYears(age).minusDays(100), sex, 8_000, 400)) }

    private fun noon(daysAgo: Long) = at(12, day = today.minusDays(daysAgo))

    @Test
    fun `the place, the loads of the others, how it is worked out and the question`() {
        app.putSession(noon(20), LONG to "10x900 10x850.25", "Agachamento livre" to "5x70")
        CompetedLiftStore.say(app, LONG, Lift.DEADLIFT)
        // One that a scale told has its day under it.
        store.putExternal(listOf(ExternalRow("w", "weight", noon(21), noon(21), null, 70.4, app = "com.scale")), 1)
        store.notifyChanged()
        atEverySize {
            person(age = 69, sex = 2)
            go(Route.StrengthExercise(LONG))
            assertSees(told(R.string.comp_title))
            tap(told(R.string.ux_explain))
            assertSees("OpenPowerlifting")
            val over = still().map { "over them all: $it" }
            tap(told(R.string.comp_compare))
            assertSees(told(R.string.comp_none_sub))
            val sheet = still().map { "sheet: $it" }
            tap(told(R.string.sheet_handle))
            person()
            go(Route.StrengthExercise("Agachamento livre"))
            assertSees(told(R.string.comp_note))
            over + sheet + still().map { "under half: $it" }
        }
    }

    @Test
    fun `what may be missing`() {
        app.putSession(noon(20), "Supino reto" to "5x80", "Agachamento livre" to "12x80", LONG to "5x80")
        atEverySize {
            app.features.update { it.copy(profile = null) }
            go(Route.StrengthExercise("Supino reto"))
            assertSees(told(R.string.comp_lacks_profile))
            val nobody = still().map { "no profile: $it" }
            person(age = 17)
            assertSees(told(R.string.comp_lacks_age).substringBefore("%").trim())
            val age = still().map { "too young: $it" }
            person(kg = 200f)
            assertSees(told(R.string.comp_lacks_weight).substringBefore("%").trim())
            val weight = still().map { "too heavy: $it" }
            go(Route.StrengthExercise("Agachamento livre"))
            assertSees(told(R.string.comp_lacks_estimate))
            nobody + age + weight + still().map { "no estimate: $it" }
        }
    }

    private companion object {
        const val LONG = "Desenvolvimento com halteres sentado, unilateral"
    }
}
