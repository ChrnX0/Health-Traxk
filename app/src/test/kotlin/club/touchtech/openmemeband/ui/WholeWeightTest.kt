package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.omron.BodyReading
import java.time.LocalDateTime
import org.junit.Test

/** The pages of the weight and of the body fat. */
class WholeWeightTest : WholeMeasures() {
    private val gym = "br.com.academia.balanca_inteligente"
    private val clinic = "br.com.clinica.saude.peso_corporal"
    private val once = "br.com.farmacia.pesagem_de_balcao"

    private fun weighed(at: LocalDateTime, kg: Double, fat: Double) =
        BodyReading(at, kg, fat, muscle = null, visceral = null, bmr = null, bmi = null, number = at.dayOfYear * 100 + at.minute)

    /** Every other day for most of a year, over a hundred kilos, which are the longest numbers there are, and two days with somebody else. */
    private fun losing() = own(
        *(0L..200L step 2).map { weighed(moment(it, 7, 10), 118 + it / 10.0, 41 + it / 20.0) }.toTypedArray(), weighed(moment(0, 7, 40), 62.4, 33.0), weighed(moment(2, 7, 40), 63.1, 33.2),
    )

    /** One with too little of a change to believe in it, one with too short a time and one with a single day. */
    private fun others() {
        for ((kind, value) in listOf("weight" to 117.9, "body_fat" to 41.6)) {
            theirs(clinic, kind, moment(1, 13, 25), moment(20, 13, 25)) { value + it * 0.7 to null }
            theirs(gym, kind, moment(3, 21, 25), moment(9, 21, 25)) { value + it * 0.7 to null }
            theirs(once, kind, moment(11, 22, 25)) { value to null }
        }
    }

    @Test
    fun `all that is said of the weight is whole`() {
        losing()
        others()
        everywhere("weight") {
            val month = with("a month", R.string.omron_together, R.string.wt_down, R.string.wt_a_week, R.string.wt_more_than_water, R.string.wt_out, R.string.wt_parts_margin)
            tap(told(R.string.wt_how))
            tap(told(R.string.ux_explain))
            val explained = with("explained", R.string.wt_how_implant, R.string.wt_calc_water, R.string.wt_calc_fat, R.string.wt_calc_out)
            tap(told(R.string.hcx_days_365))
            val year = with("a year", R.string.wt_each_week, R.string.wt_a_month) + heldCharts()
            tap(clinic)
            val little = with("a little", R.string.wt_same, R.string.wt_may_be_water, R.string.wt_same_since)
            tap(gym)
            val short = with("a short time", R.string.wt_no_change_yet)
            tap(once)
            month + explained + year + little + short + with("a single one", R.string.wt_only_one)
        }
    }

    @Test
    fun `all that is said of the fat is whole`() {
        losing()
        others()
        everywhere("body_fat") {
            val month = with("a month", R.string.wt_from_to, R.string.wt_may_be_error)
            tap(told(R.string.ux_explain))
            tap(told(R.string.hcx_days_365))
            val year = with("a year", R.string.wt_down, R.string.wt_from_to, R.string.wt_more_than_error, R.string.wt_calc_fat) + heldCharts()
            tap(clinic)
            val little = with("a little", R.string.wt_same, R.string.wt_from_to, R.string.wt_may_be_error)
            tap(gym)
            val short = with("a short time", R.string.wt_no_change_yet)
            tap(once)
            month + year + little + short + with("a single one", R.string.wt_only_one)
        }
    }

    @Test
    fun `it is whole before the first weighing, with nobody's of late, and where none is in the trend`() {
        everywhere("weight") {
            tap(told(R.string.wt_how))
            val none = with("none", R.string.omron_user_none, R.string.wt_how_implant)
            own(weighed(moment(40, 7, 10), 118.0, 41.0), weighed(moment(41, 7, 10), 118.0, 41.0), weighed(moment(42, 7, 10), 118.0, 41.0))
            val old = with("none of late", R.string.hcx_nothing_here)
            own(weighed(moment(29, 7, 10), 62.4, 33.0))
            val left = with("none in the trend", R.string.wt_out)
            app.features.health.store.writableDatabase.delete("body_readings", null, null)
            none + old + left
        }
    }
}
