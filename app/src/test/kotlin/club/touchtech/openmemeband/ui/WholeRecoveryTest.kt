package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ReadinessFeedbackStore
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.Readiness.Factor
import club.touchtech.openmemeband.protocol.activity.ReadinessFeedback.Felt
import club.touchtech.openmemeband.protocol.activity.ReadinessFeedback.LOOKS
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Test

/** The recovery score read whole at any text size, with all that stands under it: its parts, its question, and what the answers brought so far. */
class WholeRecoveryTest : WholeTexts() {
    /** Three weeks of nights with all that the score is made of. */
    private fun measured() {
        aDay()
        for (back in 0L..20L) put("hrv", "start" to at(23, 28, today.minusDays(back + 1)), "end_ts" to at(6, 16, today.minusDays(back)), "rmssd" to 44 + back % 5, "windows" to 60, "used" to 60, "account" to NightlyHrv.ACCOUNT)
        for (back in 1L..20L) put("summaries", "ts" to at(0, day = today.minusDays(back)), "steps" to 6_000 + back, "resting_hr" to 54 + back % 3)
    }

    /** Fourteen mornings, six of them after a short night, and how each kind was [felt]. */
    private fun answered(felt: (short: Boolean) -> Felt?) = (1L..14).forEach { back ->
        val short = back in setOf(1L, 3L, 6L, 10L, 11L, 12L)
        val parts = Factor.entries.map { Readiness.Part(it, if (it == Factor.SLEEP && short) 30 else 75, Readiness.DEFAULT_WEIGHTS.getValue(it)) }
        ReadinessFeedbackStore.setAnswer(app, today.toEpochDay() - back, Readiness.Score(75, Readiness.Level.READY, parts, null), felt(short))
    }

    private fun change(sql: String) = app.features.health.store.writableDatabase.execSQL(sql)

    private fun counted(id: Int, vararg more: Any) = activity.resources.getQuantityString(id, 14, 14, *more).replace('\u00a0', ' ')

    @Test
    fun `the parts of the score, the question, and what came of the answers`() {
        measured()
        atEverySize {
            val found = mutableListOf<String>()
            fun look(where: String) = still().forEach { found += "$where: $it" }
            answered { null }
            go(Tab.TODAY)
            tap(told(R.string.ux_dial_recovery))
            assertSees(counted(R.plurals.ready_left))
            look("before any answer")
            answered { Felt.SAME }
            assertSees(counted(R.plurals.ready_looked, 14, 14))
            look("with nothing to offer")
            answered { short -> if (short) Felt.WORSE else Felt.SAME }
            assertSees(told(R.string.ready_apply))
            look("with other weights")
            found
        }
    }

    /** Two hours less than on the other working days, after a week of much training: every line at its longest. And then how it is all worked out. */
    @Test
    fun `what lowered the score, what each part was, and how it is worked out`() {
        measured()
        change("UPDATE sleep SET start = start + 7200, light_min = light_min - 120 WHERE end_ts = ${at(6, 16)}")
        for (back in 21L..56L) put("summaries", "ts" to at(0, day = today.minusDays(back)), "steps" to 6_000, "resting_hr" to 55)
        change("UPDATE summaries SET load_day = CASE WHEN ts < ${at(0, day = today.minusDays(7))} THEN 50 ELSE 150 END")
        atEverySize {
            go(Tab.TODAY)
            tap(told(R.string.ux_dial_recovery))
            assertSees(told(R.string.readiness_reason_sleep_work))
            assertSees(told(R.string.trends_form_overreaching))
            val sheet = still().map { "the sheet: $it" }
            tap(activity.getString(R.string.info_about, activity.getString(R.string.readiness_title)))
            assertSees(LOOKS.last().toString())
            sheet + still().map { "how it is worked out: $it" }
        }
    }
}
