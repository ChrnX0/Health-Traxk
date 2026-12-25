package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** "Sua rotina", in Histórico, is read whole at any text size: a change of each kind, the days off, the days behind a change and how it is told. */
class WholeRoutineTest : WholeTexts() {
    @Test
    fun `what changed in the routine, with the days behind it`() {
        BrazilHoliday.entries.forEach { DaysOffStore.setHoliday(app, it, false) }
        atHour(22, 20)
        val month = Period.MONTH.startOf(today).minusMonths(1)
        val calendar = DaysOffStore.calendar(app)
        generateSequence(month.minusMonths(1)) { it.plusDays(1) }.takeWhile { it < today }.forEach { day -> put(day, now = day >= month, off = !calendar.works(day)) }
        atEverySize {
            go(Tab.TRENDS)
            tap(told(R.string.h_trend_month))
            press { words(it) == told(R.string.trends_prev_period) }
            val opens = told(R.string.traxk_evidence_show)
            fun lines() = inCard().count { opens in words(it) }
            await { lines() == 10 }
            assertEquals("five kinds of change, and five of the days off: ${inCard().map(::words)}", 10, lines())
            // Those of the days off are half as many, and the page still ends in this window.
            press(inCard().reversed()) { opens in words(it) }
            press(inCard()) { told(R.string.ux_explain) in words(it) }
            await { texts().any { told(R.string.traxk_patterns_how) in it } }
            still()
        }
    }

    /** Before, 9 h of sleep from 21:05 on and many steps; [now] all is later, shorter and less, and on a day [off] later still. */
    private fun put(day: LocalDate, now: Boolean, off: Boolean) {
        val later = (if (now) 168 else 0) + (if (off) 75 else 0)
        val start = at(21, 5, day.minusDays(1)) + later * 60
        val asleep = (if (now) 440 else 540) + (if (off) 100 else 0)
        put("sleep", "start" to start, "end_ts" to start + asleep * 60, "deep_min" to 80, "light_min" to asleep - 170, "rem_min" to 90, "awake_min" to 0, "is_nap" to 0)
        val steps = (if (now) 10_987 else 23_456) - (if (off) 4_321 else 0)
        put("summaries", "ts" to at(0, day = day), "steps" to steps, "resting_hr" to (if (now) 64 else 52) + (if (off) 5 else 0), "updated_at" to at(22, day = day))
    }

    /** What the card of the page in front has, from its title on. */
    private fun inCard() = nodes().filter(::inWindow).dropWhile { words(it) != told(R.string.traxk_patterns_title) }

    private fun press(among: List<SemanticsNode> = nodes().filter(::inWindow), what: (SemanticsNode) -> Boolean) {
        among.first { it.config.getOrNull(SemanticsActions.OnClick) != null && what(it) }.config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
    }
}
