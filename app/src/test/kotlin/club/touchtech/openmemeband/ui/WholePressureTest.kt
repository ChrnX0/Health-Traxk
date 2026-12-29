package club.touchtech.openmemeband.ui

import android.app.NotificationManager
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.PressureReminder.Week
import club.touchtech.openmemeband.protocol.activity.PressureWeek.Plan
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.ui.components.ScreenClock
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.After
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The page of the blood pressure and its report. */
class WholePressureTest : WholeMeasures() {
    private val clinic = "br.com.clinica.saude.pressao_arterial"
    private val once = "br.com.farmacia.medidor_de_pressao"

    private fun theirs(who: String, vararg times: LocalDateTime) = theirs(who, "pressure", *times) { 159.0 to 104.0 }

    private fun taken(at: LocalDateTime, systolic: Int, diastolic: Int, badly: Boolean = false) =
        PressureReading(at, systolic, diastolic, 118, moved = badly, irregular = true, cuffWell = !badly, wristWell = !badly)

    @After
    fun rightTime() {
        ScreenClock.millis = System::currentTimeMillis
    }

    /** It is twenty to eleven in the morning on the page. */
    private fun morning() {
        val at = at(10, 40) * 1_000
        ScreenClock.millis = { at }
    }

    /**
     * A week that began that many days [ago], at the hours that take the most room, and three readings each morning and evening since, but [without] so
     * many of the last ones; with one of this morning once today has [begun].
     */
    private fun week(ago: Long, days: Int, without: Int = 0, begun: Boolean = false) {
        forget()
        val since = (1L..ago).flatMap { day -> listOf(10, 20).flatMap { hour -> (31..33).map { taken(moment(day, hour, it), 126, 78) } } }.drop(without)
        own(*since.toTypedArray(), *if (begun) arrayOf(taken(moment(0, 10, 31), 126, 78)) else emptyArray())
        app.features.pressureWeek.keep(Week(Plan(today.minusDays(ago), days, LocalTime.of(10, 30), LocalTime.of(20, 30)), reminds = true))
    }

    private fun forget() {
        app.features.pressureWeek.keep(null)
        app.features.health.store.writableDatabase.delete("pressure_readings", null, null)
    }

    /** Enough readings for a high average, some of each kind left out of it and the last one very high; then the ones who have too few for one. */
    @Test
    fun `all that is said of the readings is whole`() {
        val good = (1L..6L).flatMap { day -> listOf(7, 19).flatMap { hour -> listOf(10, 12).map { taken(moment(day, hour, it), 159, 104) } } }
        own(*good.toTypedArray(), taken(moment(2, 7, 14), 178, 109, badly = true), taken(moment(3, 7, 14), 140, 131), taken(moment(1, 19, 14), 183, 112))
        theirs(clinic, *(4L..7L).map { moment(it, 13, 25) }.toTypedArray())
        theirs(once, moment(9, 22, 25))
        everywhere("pressure") {
            val together = with("together", R.string.omron_together, R.string.bp_alarm, R.string.bp_high, R.string.bp_high_sub, R.string.bp_second)
            tap(told(R.string.bp_how))
            tap(told(R.string.ux_explain))
            val explained = with("explained", R.string.bp_how_arm, R.string.bp_calc_out)
            tap(told(R.string.hcx_days_365))
            val year = with("a year", R.string.bp_by_week) + heldCharts()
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
        everywhere("pressure") {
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
        everywhere("pressure") {
            tap(told(R.string.bp_how))
            val none = with("none", R.string.omron_user_none, R.string.bp_how_arm)
            own(taken(moment(1, 7, 10), 178, 109, badly = true), taken(moment(1, 7, 12), 140, 131))
            val bad = with("none counts", R.string.bp_none_counts)
            app.features.health.store.writableDatabase.delete("pressure_readings", null, null)
            none + bad
        }
    }

    /** The phone shows no notification, which it says too, and the last day is that of a week with the most days there can be. */
    @Test
    fun `the week of measurements is whole from its offer to its last day`() {
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        morning()
        everywhere("pressure") {
            val offered = with("offered", R.string.bp_week_why)
            tap(told(R.string.bp_week_begin))
            val chosen = with("chosen", R.string.bp_week_hours, R.string.bp_week_remind_sub, R.string.rest_tell_band_only, R.string.bp_week_today)
            tap(told(R.string.bp_week_begin))
            val first = with("its first day", R.string.bp_week_now, R.string.bp_week_remind_how, R.string.rest_tell_band_only, R.string.bp_week_pair)
            week(-1, 6)
            val waiting = with("before it begins", R.string.bp_week_begins, R.string.bp_week_next)
            week(6, 7, begun = true)
            val last = with("its last day", R.string.bp_week_remind_how)
            tap(told(R.string.bp_week_change))
            val changed = with("changed", R.string.bp_week_change_title, R.string.bp_week_save)
            tap(told(R.string.bp_week_end))
            val asked = with("ended early", R.string.bp_week_end_question)
            tap(told(R.string.bp_week_close))
            forget()
            offered + chosen + first + waiting + last + changed + asked
        }
    }

    @Test
    fun `the end of the week of measurements is whole, whatever came of it`() {
        morning()
        everywhere("pressure") {
            week(6, 6)
            val enough = with("enough", R.string.bp_week_enough, R.string.bp_week_done)
            week(4, 4, without = 12)
            val more = with("more days", R.string.bp_week_missing, R.string.bp_week_close)
            week(6, 6, without = 30)
            val late = with("too late", R.string.bp_week_too_late, R.string.bp_week_another)
            forget()
            enough + more + late
        }
    }
}
