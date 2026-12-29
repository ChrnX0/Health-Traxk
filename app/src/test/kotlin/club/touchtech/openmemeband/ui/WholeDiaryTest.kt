package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.SleepDiaryStore.Entry
import club.touchtech.openmemeband.health.SleepDiaryStore.Factor
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is said of a morning is whole where it is asked for and wherever it is told of, also in as many words of one's own as there is room for. */
class WholeDiaryTest : WholeTexts() {
    @Test
    fun `all that the card and the sheet of a morning can ask for`() {
        aDay()
        // What some morning of these weeks had is offered again.
        say(3, Entry(4, 3, Factor.entries.map { it.key }.toSet()))
        say(0, Entry(2, 1, WORDS + Factor.ILLNESS.key, "Acordei três vezes com tosse, tomei o remédio às quatro e só dormi de novo perto das seis."))
        val asked = WORDS.map { it.removePrefix(SleepDiaryStore.OWN) }
        atEverySize {
            go(Route.Sleep())
            assertSees(told(R.string.traxk_diary_unusual))
            val names = asked + listOf(R.string.traxk_diary_factor_shift_work, R.string.traxk_diary_factor_alcohol).map { told(it) }
            assertTrue("$names in ${texts()}", texts().containsAll(names))
            val card = still()
            tap(activity.getString(R.string.traxk_diary_edit))
            assertSees(told(R.string.traxk_diary_factors))
            assertTrue("$names in the sheet", inFront().map(::words).containsAll(names))
            card + still().map { "in the sheet: $it" }
        }
    }

    /** One night in four had five things in common, three measures say so, and the last one is one of them. */
    @Test
    fun `words of one's own where nights are held against each other`() {
        atHour(12)
        daysOff()
        val (many, few) = WORDS.toList().let { it.take(5) to it.drop(7) }
        for (back in 0L..40L) {
            val with = back % 4 == 0L
            night(back, light = if (with) 180 else 320, heart = if (with) 66 else 55, hrv = if (with) 32 else 50)
            say(back, Entry(quality = 4, factors = (if (with) many else few).toSet()))
        }
        val longest = many.first().removePrefix(SleepDiaryStore.OWN)
        atEverySize {
            go(Route.Sleep())
            assertSees("“$longest”")
            tap(activity.getString(R.string.ux_sleep_compare))
            explain(told(R.string.traxk_exp_title), longest)
            explain(told(R.string.traxk_exp_title), activity.getString(R.string.ux_explain))
            assertSees(told(R.string.traxk_exp_how_diary))
            assertSees("${many[1].removePrefix(SleepDiaryStore.OWN)}: 100%")
            val night = still()
            go(Route.Discoveries)
            assertUnder(longest, "100%")
            night + (still() + heldCharts()).map { "in Descobertas: $it" }
        }
    }

    private fun say(back: Long, entry: Entry) = SleepDiaryStore.save(app, today.minusDays(back).toEpochDay(), entry)

    private fun night(back: Long, light: Int, heart: Int, hrv: Int) {
        val day = today.minusDays(back)
        val start = at(23, day = day.minusDays(1))
        val end = start + (80 + 90 + 10 + light) * 60
        put("sleep", "start" to start, "end_ts" to end, "deep_min" to 80, "light_min" to light, "rem_min" to 90, "awake_min" to 10, "is_nap" to 0)
        put("hrv", "start" to start, "end_ts" to end, "rmssd" to hrv, "windows" to 90, "used" to 90, "account" to NightlyHrv.ACCOUNT)
        put("summaries", "ts" to at(0, day = day), "steps" to 6_300, "resting_hr" to heart, "updated_at" to at(8, day = day))
    }

    private companion object {
        /** Eight of them, the first as long as one can be. */
        val WORDS = listOf(
            "Barulho da rua e calor no quarto", "Chá de camomila com mel", "Dormi no sofá da sala", "Jantar pesado depois das dez", "Remédio para dor nas costas",
            "Tosse", "Visitas dormindo em casa", "Zumbido no ouvido esquerdo",
        ).map { SleepDiaryStore.OWN + it }.toSet()
    }
}
