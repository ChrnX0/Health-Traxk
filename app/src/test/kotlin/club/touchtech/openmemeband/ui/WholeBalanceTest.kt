package club.touchtech.openmemeband.ui

import android.os.Looper
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HomeTestStore
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes.CLOSED
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes.OPEN
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg
import club.touchtech.openmemeband.protocol.hometest.OneLegTry
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/** Both pages of the balance on one leg are read whole at any text size: what is said of a time at each age, what to do in each of the ways to stand, and the screen that a thumb covers. */
class WholeBalanceTest : WholeTexts() {
    private fun person(age: Long, sex: Int) =
        app.features.update { it.copy(profile = UserProfile(168, 70f, today.minusYears(age).minusDays(100), sex, 8_000, 400)) }

    private fun stood(at: Long, seconds: Double, eyes: Eyes, sway: Double? = 0.4567) = HomeTestStore.save(app, OneLegTry(at, eyes, Leg.LEFT, seconds, sway))

    private fun none() = HomeTestStore.deleteTries(app, HomeTestStore.tries(app).mapTo(HashSet()) { it.at })

    @Test
    fun `the results, at each age that has something else to be told, and one test with its tries`() {
        for (back in 0L..6L) {
            val begun = at(10, 50, today.minusDays(1 + back * 30))
            stood(begun, 40.4 - back, OPEN)
            stood(begun + 180, 38.8 - back, CLOSED)
        }
        val latest = at(10, 50, today.minusDays(1))
        for (i in 1..2) {
            stood(latest + 60L * i, 30.0 + i, OPEN)
            stood(latest + 180 + 60L * i, 20.0 + i, CLOSED)
        }
        atEverySize {
            person(age = 69, sex = WOMAN)
            go(Route.BalanceTest)
            assertSees(told(R.string.home_tests_latest))
            assertSees(told(R.string.balance_by_chance))
            tap(told(R.string.ux_explain))
            assertSees(told(R.string.balance_how_limits))
            val compared = still().map { "compared: $it" }
            person(age = 39, sex = WOMAN)
            assertSees(told(R.string.balance_average_stopped).substringBefore("%"))
            val average = still().map { "an average: $it" }
            tap(told(R.string.balance_both).substringBefore("%").trim())
            assertSees(told(R.string.home_tests_delete))
            val sheet = still().map { "sheet: $it" }
            tap(told(R.string.home_tests_delete))
            assertSees(told(R.string.balance_delete_q))
            compared + average + sheet + still().map { "question: $it" }
        }
    }

    @Test
    fun `nothing stood yet, a time that is over at once, and the whole minute`() {
        atEverySize {
            none()
            app.features.update { it.copy(profile = null) }
            go(Route.BalanceTest)
            assertSees(told(R.string.home_tests_none))
            assertSees(told(R.string.balance_profile))
            val nothing = still().map { "nothing: $it" }
            person(age = 74, sex = WOMAN)
            stood(at(0, 0), 2.2, OPEN)
            assertSees(told(R.string.balance_ten_under).substringAfterLast(". "))
            val short = still().map { "short: $it" }
            stood(at(0, 1), 60.0, OPEN)
            assertSees(told(R.string.balance_place_whole).substringBefore(","))
            nothing + short + still().map { "whole: $it" }
        }
    }

    @Test
    fun `what to do in each way to stand, the cover while somebody does, and how it went`() {
        atEverySize {
            none()
            val begun = System.currentTimeMillis() / 1000 - 600
            go(Route.BalanceTry)
            tap(told(R.string.balance_leg_left))
            val found = mutableListOf<String>()
            fun look(where: String) = still().forEach { found += "$where: $it" }
            for (eyes in Eyes.entries) {
                if (eyes == CLOSED) repeat(3) { stood(begun + 60 * it, 59.9, OPEN) }
                for (who in listOf(R.string.balance_timer_other, R.string.balance_timer_thumb)) {
                    tap(told(who))
                    assertSees(told(if (eyes == OPEN) R.string.balance_step_look else R.string.balance_step_close))
                    look("$eyes, ${told(who)}")
                }
            }
            stood(begun + 200, 28.8, CLOSED)
            tap(told(R.string.traxk_breath_start))
            assertSees(told(R.string.balance_cover_touch))
            look("cover")
            tap(told(R.string.balance_cover_touch))
            assertSees(told(R.string.balance_cover_let_go))
            look("cover while somebody stands")
            leave()
            comeBack()
            assertSees(told(R.string.balance_lost))
            look("cover after a call")
            tap(told(R.string.balance_cover_touch))
            assertSees(told(R.string.balance_cover_let_go))
            ShadowChoreographer.setPaused(true)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61))
            ShadowChoreographer.setPaused(false)
            assertSees(told(R.string.balance_longest))
            assertSees(told(R.string.balance_best_so_far).substringBefore("%"))
            look("the whole minute")
            tap(told(R.string.balance_try_delete_this))
            assertSees(told(R.string.balance_try_delete_q).substringBefore("%"))
            look("question")
            found
        }
    }

    private companion object {
        const val WOMAN = 2
    }
}
