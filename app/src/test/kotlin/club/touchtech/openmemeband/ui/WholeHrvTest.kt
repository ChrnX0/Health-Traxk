package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthIngest
import club.touchtech.openmemeband.health.NewHrvScale
import club.touchtech.openmemeband.health.nightFile
import club.touchtech.openmemeband.health.putRaw
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** What is said of a night's variability read whole at any text size: that its scale changed, how it is worked out, and why a night has none. */
class WholeHrvTest : WholeTexts() {
    private val store get() = app.features.health.store

    /** The note on Hoje, in both of its forms, and what it leads to. */
    @Test
    fun `that the scale changed, and how it is worked out`() {
        aDay()
        NewHrvScale.changes(app)
        atEverySize {
            val found = mutableListOf<String>()
            for (classic in listOf(true, false)) {
                runBlocking { app.features.update { it.copy(todayClassic = classic) } }
                go(Tab.TODAY)
                assertSees(told(R.string.hrv_scale_title))
                still().forEach { found += "Hoje${if (classic) ", as cards" else ""}: $it" }
                tap(told(R.string.ux_explain))
                assertSees(told(R.string.trends_hrv_title))
                still().forEach { found += "how it is worked out: $it" }
                tap("OK")
                assertGone(told(R.string.trends_hrv_title))
            }
            found
        }
    }

    /** A night without beats, one with too few of them, and one whose heart hardly varied. */
    @Test
    fun `why a night has none`() {
        atHour(12)
        val nights = mapOf<Int, ((Long, Long) -> Double?)?>(
            R.string.sleep_no_hrv_beats to null,
            R.string.sleep_no_hrv_few to { bed, second -> if (second < bed + 40 * 60) 14.0 else null },
            R.string.sleep_no_hrv_steady to { _, _ -> 0.0 },
        ).entries.mapIndexed { back, (why, breaths) ->
            val day = today.minusDays(back.toLong())
            val bed = at(23, day = day.minusDays(1))
            val file = nightFile(bed, minutes = 480, breaths = breaths?.let { { second -> it(bed, second) } })
            store.putRaw(file)
            HealthIngest(store).ingest(file)
            day to why
        }
        atEverySize {
            nights.flatMap { (day, why) ->
                go(Route.Sleep(day))
                assertSees(told(why))
                still().map { "${told(why)}: $it" }.also { back() }
            }
        }
    }
}
