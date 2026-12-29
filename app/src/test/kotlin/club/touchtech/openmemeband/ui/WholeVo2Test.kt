package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.WeeklyExerciseStore
import club.touchtech.openmemeband.health.importBatch
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.protocol.activity.RestingVo2.Exercise
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Test

/** The page of the VO₂ max is read whole at any text size, with its longest names and numbers: a year of values, the estimate alone, and each thing that may be missing. */
class WholeVo2Test : WholeTexts() {
    private val store get() = app.features.health.store

    private fun person(age: Long, sex: Int, cm: Int, kg: Float) =
        app.features.update { it.copy(profile = UserProfile(cm, kg, today.minusYears(age).minusDays(100), sex, 8_000, 400)) }

    private fun noon(daysAgo: Long) = at(12, day = today.minusDays(daysAgo))

    @Test
    fun `a year of values, with the estimate beside them and what it is made of`() {
        person(age = 69, sex = WOMAN, cm = 168, kg = 101.5f)
        store.putResting(58)
        for (back in 0L..5L) store.putDone(noon(1 + back * 60), if (back % 2 == 0L) ICE_SKATING else CORE, seconds = 4_000, vo2 = 100 - 10 * back.toInt())
        store.importBatch { it.vo2(noon(9), 88, 4) }
        store.putExternal(listOf(ExternalRow("v", "vo2", noon(2), noon(2), null, 41.5, app = "com.other")), 1)
        WeeklyExerciseStore.say(app, Exercise.UP_TO_AN_HOUR, today.minusDays(200))
        atEverySize {
            go(Tab.WORKOUTS)
            assertSees(told(R.string.trends_vo2))
            val tab = still().map { "tab: $it" }
            go(Route.Vo2Max)
            assertSees(told(R.string.vo2_all))
            tap(told(R.string.vo2_rest))
            assertSees(told(R.string.vo2_exercise))
            tap(told(R.string.ux_explain))
            assertSees(told(R.string.vo2_how_limits))
            val page = (still() + heldCharts()).map { "page: $it" }
            tap(told(R.string.vo2_exercise))
            assertSees(told(R.string.vo2_ask))
            tab + page + still().map { "sheet: $it" }
        }
    }

    @Test
    fun `nothing measured, and nothing answered yet`() {
        atEverySize {
            app.features.update { it.copy(profile = null) }
            go(Route.Vo2Max)
            assertSees(told(R.string.vo2_lacks_profile))
            val nobody = still().map { "no profile: $it" }
            person(age = 100, sex = WOMAN, cm = 168, kg = 70f)
            assertSees(told(R.string.vo2_lacks_age).substringBefore("%").trim())
            assertSees(told(R.string.vo2_table_ages))
            val age = still().map { "too old for it: $it" }
            person(age = 69, sex = WOMAN, cm = 168, kg = 70f)
            assertSees(told(R.string.vo2_lacks_exercise))
            val unanswered = still().map { "no answer: $it" }
            tap(told(R.string.vo2_answer))
            assertSees(told(R.string.vo2_ask))
            nobody + age + unanswered + still().map { "sheet: $it" }
        }
    }

    @Test
    fun `the estimate alone, and what it can't be made of`() {
        WeeklyExerciseStore.say(app, Exercise.OVER_THREE_HOURS, today.minusDays(1))
        atEverySize {
            person(age = 25, sex = 1, cm = 180, kg = 68f)
            store.writableDatabase.delete("summaries", null, null)
            store.notifyChanged()
            go(Route.Vo2Max)
            assertSees(told(R.string.vo2_lacks_resting))
            val night = still().map { "no night: $it" }
            store.putResting(45)
            store.notifyChanged()
            assertSees(told(R.string.vo2_rest_share))
            assertSees(told(R.string.trends_vo2_superior).lowercase())
            val estimate = still().map { "estimate: $it" }
            person(age = 25, sex = 1, cm = 100, kg = 200f)
            assertSees(told(R.string.vo2_lacks_numbers))
            night + estimate + still().map { "impossible: $it" }
        }
    }

    private companion object {
        const val WOMAN = 2
        /** "Fortalecimento do tronco" has the longest word of all sports, and "Patinação no gelo em pista coberta" is the longest name. */
        const val CORE = 303
        const val ICE_SKATING = 707
    }
}
