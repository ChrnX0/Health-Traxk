package club.touchtech.openmemeband.ui

import android.provider.Settings
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.ui.nav.Route
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** The page of the blood pressure in all that it can say, in both languages: no text cut, torn or covered, and none that a screen reader says alone. */
class WholePressureTest : WholeTexts() {
    private val clinic = "br.com.clinica.saude.pressao_arterial"
    private val once = "br.com.farmacia.medidor_de_pressao"

    private fun moment(back: Long, hour: Int, minute: Int): LocalDateTime = today.minusDays(back).atTime(hour, minute)

    private fun own(vararg readings: PressureReading) =
        app.features.health.store.putOmron(readings.mapIndexed { i, it -> OmronRecord(i, byteArrayOf(i.toByte()), it) }, OmronOwner("5f1c09aa", 0))

    private fun theirs(who: String, vararg times: LocalDateTime) = app.features.health.store.putExternal(
        times.map { time -> time.atZone(zone).toEpochSecond().let { ExternalRow("$who$it", "pressure", it, it, null, 159.0, 104.0, app = who) } }, 1,
    )

    private fun taken(at: LocalDateTime, systolic: Int, diastolic: Int, badly: Boolean = false) =
        PressureReading(at, systolic, diastolic, 118, moved = badly, irregular = true, cuffWell = !badly, wristWell = !badly)

    /** What is wrong with the page at each size of text and in each language, as [look] tells it. */
    private fun everywhere(look: () -> List<String>) {
        val found = mutableListOf<String>()
        for (language in listOf("pt-rBR", "en-rUS")) for (size in sizes) {
            if (language != "pt-rBR" || size !== sizes.first()) another()
            // Seven in the morning is longest where a day has twelve hours.
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, if (language == "en-rUS") "12" else "24")
            // All the readings at once, so that what comes after them is there too.
            open(language, height = 20_000, fontScale = size.fontScale, width = size.width, bold = size.bold)
            go(Route.OtherAppMetric("pressure"))
            look().forEach { found += "$language $size $it" }
        }
        assertEquals("", found.joinToString("\n"))
    }

    private fun with(what: String, vararg says: Int): List<String> {
        says.forEach { assertSees(told(it)) }
        return still().map { "$what: $it" }
    }

    /** Enough readings for a high average, some of each kind left out of it and the last one very high; then the ones who have too few for one. */
    @Test
    fun `all that is said of the readings is whole`() {
        val good = (1L..6L).flatMap { day -> listOf(7, 19).flatMap { hour -> listOf(10, 12).map { taken(moment(day, hour, it), 159, 104) } } }
        own(*good.toTypedArray(), taken(moment(2, 7, 14), 178, 109, badly = true), taken(moment(3, 7, 14), 140, 131), taken(moment(1, 19, 14), 183, 112))
        theirs(clinic, *(4L..7L).map { moment(it, 13, 25) }.toTypedArray())
        theirs(once, moment(9, 22, 25))
        everywhere {
            val together = with("together", R.string.omron_together, R.string.bp_alarm, R.string.bp_high, R.string.bp_high_sub, R.string.bp_second)
            tap(told(R.string.bp_how))
            tap(told(R.string.ux_explain))
            val explained = with("explained", R.string.bp_how_arm, R.string.bp_calc_out)
            tap(told(R.string.hcx_days_365))
            val year = with("a year", R.string.bp_by_week)
            tap(clinic)
            val few = with("too few", R.string.bp_so_far_high, R.string.bp_measured, R.string.bp_whole_days)
            tap(once)
            together + explained + year + few + with("a single one", R.string.bp_only_one)
        }
    }

    /** With all that a line can say of a reading, for as many days as fit in it. */
    @Test
    fun `its report is whole, while it is asked for and as it is read`() {
        val good = (1L..5L).flatMap { day -> listOf(7, 19).map { taken(moment(day, it, 10), 159, 104) } }
        own(*good.toTypedArray(), taken(moment(2, 7, 14), 178, 109, badly = true), taken(moment(3, 7, 14), 140, 131), taken(moment(0, 2, 14), 183, 112))
        theirs(clinic, moment(4, 13, 25))
        everywhere {
            tap(told(R.string.bp_report))
            tap(activity.getString(R.string.phase9_report_days, 90).replace('\u00a0', ' '))
            val asked = with("asked for", R.string.bp_report_title, R.string.bp_report_intro, R.string.bp_report_medicine)
            tap(told(R.string.phase9_report_review))
            assertSees(clinic)
            asked + with("read", R.string.bp_whole_days, R.string.bp_unlikely, R.string.bp_irregular, R.string.omron_flagged, R.string.bp_report_limit)
        }
    }

    @Test
    fun `it is whole where nothing counts, and before the first reading`() {
        everywhere {
            tap(told(R.string.bp_how))
            val none = with("none", R.string.omron_user_none, R.string.bp_how_arm)
            own(taken(moment(1, 7, 10), 178, 109, badly = true), taken(moment(1, 7, 12), 140, 131))
            val bad = with("none counts", R.string.bp_none_counts)
            app.features.health.store.writableDatabase.delete("pressure_readings", null, null)
            none + bad
        }
    }
}
