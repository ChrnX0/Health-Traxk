package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.RecordsStore
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The records are read whole at any text size, with long names and large numbers: on their page, on a workout's and in the list. */
class WholeRecordsTest : WholeTexts() {
    private fun noon(daysAgo: Long) = LocalDate.now().minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    @Test
    fun `the records and the workouts that hold them`() {
        val store = app.features.health.store
        store.putDone(noon(400), WALK, seconds = 80_000, metres = 100_200, climbed = 2_340)
        store.putDone(noon(20), WALK, seconds = 84_000, metres = 123_400, climbed = 3_210)
        store.putDone(noon(10), WALK, seconds = 85_000, metres = 140_000, climbed = 2_000)
        store.putDone(noon(9), CORE, seconds = 4_000)
        store.putDone(noon(8), CORE, seconds = 3_000)
        store.putDone(noon(7), ICE_SKATING, seconds = 80_000)
        RecordsStore.setCounted(app, noon(7), counted = false)
        atEverySize {
            go(Tab.WORKOUTS)
            assertSees(told(R.string.records_mark))
            val list = still().map { "list: $it" }
            go(Route.Records)
            assertSees(told(R.string.records_latest))
            tap(told(R.string.records_out_title))
            tap(told(R.string.ux_explain))
            assertSees(told(R.string.records_count_again))
            val page = still().map { "records: $it" }
            go(Route.Workout(noon(20)))
            assertSees(told(R.string.records_leave_out))
            val workout = still().map { "workout: $it" }
            go(Route.Workout(noon(7)))
            assertSees(told(R.string.records_left_out))
            list + page + workout + still().map { "left out: $it" }
        }
    }

    @Test
    fun `the best times over each distance`() {
        // Three marathons a long way down, each one faster than the one before.
        for ((daysAgo, speed) in listOf(400L to 2.4, 20L to 2.9, 3L to 3.1)) app.features.health.store.putRoute(noon(daysAgo), (8_700 / speed).toInt() * 5 to speed, down = 0.025)
        atEverySize {
            go(Route.Records)
            assertSees(told(R.string.records_fastest_marathon))
            tap(told(R.string.ux_explain))
            assertSees(told(R.string.records_how_down))
            val page = still().map { "records: $it" }
            go(Route.Workout(noon(20)))
            assertSees(told(R.string.wrace_half))
            explain(told(R.string.times_title), told(R.string.ux_explain))
            assertSees(told(R.string.times_how_down))
            page + still().map { "workout: $it" }
        }
    }

    @Test
    fun `what the wrist gets of them, with some that wait`() {
        val store = app.features.health.store
        val lately = Instant.now().epochSecond - 85_000
        store.putDone(noon(20), WALK, seconds = 80_000, metres = 100_200)
        store.putDone(lately, WALK, seconds = 84_000, metres = 123_400)
        store.putDone(noon(30), RIDE, seconds = 40_000, metres = 212_300)
        app.features.update { it.copy(sendRecordsToBand = true) }
        atEverySize {
            go(Route.Records)
            assertSees(told(R.string.wrist_records_sub))
            val records = still().map { "records: $it" }
            go(Route.SettingsSub(SettingsPage.WRIST_RECORDS))
            assertSees(told(R.string.wrist_records_waits).substringBefore('%'))
            assertSees(told(R.string.control_not_confirmed).substringAfter('$').drop(1))
            tap(told(R.string.ux_how_it_works))
            assertSees(told(R.string.wrist_records_how_off))
            records + still().map { "on the wrist: $it" }
        }
    }

    private companion object {
        /** "Fortalecimento do tronco" has the longest word of all sports, and "Patinação no gelo em pista coberta" is the longest name. */
        const val CORE = 303
        const val ICE_SKATING = 707
        const val WALK = 2
        const val RIDE = 6
    }
}
