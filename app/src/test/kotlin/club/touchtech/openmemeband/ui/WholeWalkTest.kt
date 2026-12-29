package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HomeTestStore
import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery.Drop
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.hometest.WalkBody
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import club.touchtech.openmemeband.protocol.hometest.WalkDone.Course
import club.touchtech.openmemeband.protocol.hometest.Walked
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Test

/** The pages of the walk of six minutes are read whole at any text size, whatever there is to say of a walk. */
class WholeWalkTest : WholeTexts() {
    /** A woman. At 56, with the 78 kg that [open] gave everybody, nine in ten like her walk 395 to 649 m. */
    private fun person(age: Long) = app.features.update { it.copy(profile = UserProfile(168, 70f, today.minusYears(age).minusDays(100), 2, 8_000, 400)) }

    private fun walked(
        at: Long, metres: Double, end: Int = 138, drop: Drop = Drop(18, exact = false), stops: Int = 0, hilly: Boolean = false, grade: Grade = Grade.GOOD, course: Course? = null,
        effort: Int? = null,
    ) {
        val walked = Walked(metres, List(6) { metres / 6 }, stops, stops * 85, hilly, MetricQuality(grade, 300, 98))
        HomeTestStore.save(app, WalkDone(at, walked, WalkBody.Told(88, end, end + 6, drop, 1_044), course, effort))
    }

    private fun none() = HomeTestStore.walks(app).forEach { HomeTestStore.deleteWalk(app, it.at) }

    @Test
    fun `the results, wherever a walk stands among people alike, and one walk with all there is of it`() {
        for (back in 1L..6L) walked(at(10, 50, today.minusDays(1 + back * 30)), 488.0 + back)
        walked(at(10, 50, today.minusDays(20)), 444.0, course = Course(30.0, 15))
        val latest = at(10, 50, today.minusDays(1))
        walked(latest + 40 * 60, 460.0, effort = 8)
        atEverySize {
            val found = mutableListOf<String>()
            fun look(where: String) = still().forEach { found += "$where: $it" }
            person(age = 56)
            walked(latest, 508.0, stops = 2, hilly = true, grade = Grade.WEAK)
            go(Route.WalkTest)
            assertSees(told(R.string.walk6_hilly))
            assertSees(told(R.string.walk6_by_chance))
            assertSees(told(R.string.walk6_only_gps))
            tap(told(R.string.ux_explain))
            assertSees(told(R.string.walk6_how_limits))
            look("within")
            walked(latest, 1_088.0)
            assertSees(told(R.string.walk6_above).substringAfterLast(". "))
            look("above")
            walked(latest, 388.0)
            walked(latest + 40 * 60, 380.0, effort = 8)
            assertSees(told(R.string.walk6_below).substringAfterLast(". "))
            look("below")
            person(age = 82)
            assertSees(told(R.string.walk6_unlike).substringBefore("%"))
            look("unlike anybody")
            person(age = 56)
            tap("380 m")
            assertSees(told(R.string.walk6_shorter))
            look("sheet")
            tap(told(R.string.felt_change))
            assertSees(told(R.string.walk6_felt_whole))
            look("effort")
            back()
            found
        }
    }

    @Test
    fun `nothing walked yet, and the first walk of all`() {
        atEverySize {
            val found = mutableListOf<String>()
            fun look(where: String) = still().forEach { found += "$where: $it" }
            none()
            go(Route.WalkTest)
            assertSees(told(R.string.home_tests_none))
            look("nothing")
            app.features.update { it.copy(profile = null) }
            val begun = System.currentTimeMillis() / 1000 - 600
            walked(begun, 488.8, end = 94, course = Course(12.5, 1), grade = Grade.FAIR)
            assertSees(told(R.string.walk6_felt_ask))
            assertSees(told(R.string.walk6_profile))
            assertSees(told(R.string.walk6_again_from).substringBefore("%"))
            assertSees(told(R.string.walk6_rise_small).substringAfterLast(". "))
            look("the first")
            walked(begun, 488.8, end = 80, course = Course(12.5, 39))
            assertSees(told(R.string.walk6_rise_none).substringBefore("."))
            look("a pulse that didn't rise")
            found
        }
    }
}
