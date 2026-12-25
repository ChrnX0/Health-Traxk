package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.SleepDiaryStore.Factor
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.random.Random

/** The two cards of Sono that hold nights against others are read whole at any text size: with all they can have to say, and when the nights can't tell. */
class WholeComparedNightsTest : WholeTexts() {
    @Test
    fun `all that differs, with the nights behind it`() {
        worst()
        atEverySize {
            val page = compared(today)
            val told = written().filter { told(R.string.traxk_exp_margin).substringBefore("%") in it }
            // How much the bedtime varies is told of the four weeks alone.
            assertEquals("each measure in both cards: $told", 2 * Habits.Measure.entries.size - 1, told.size)
            val others = written().filter { "% das noites" in it || "% of the nights" in it }
            assertEquals("what else sets them apart, in both: $others", 8, others.size)
            page
        }
    }

    @Test
    fun `what the nights can't tell`() {
        for (back in 0L..55L) {
            val random = Random(back * 7 + 1)
            night(
                back, hour = random.nextInt(-180, 180), deep = random.nextInt(20, 150), rem = random.nextInt(20, 150), light = random.nextInt(150, 420), awake = random.nextInt(0, 120),
                heart = random.nextInt(45, 76), hrv = random.nextInt(20, 91), oxygen = random.nextInt(88, 100), mark = random.nextInt(1, 6), Factor.CAFFEINE.takeIf { back % 2 == 0L },
            )
        }
        atEverySize {
            val page = compared(today)
            for (unknown in listOf(R.string.traxk_sleep_cmp_unknown, R.string.traxk_exp_unknown)) assertSees(told(unknown).substringBefore(":"))
            page
        }
    }

    /** Too few nights, and enough of them with none to hold against another: the last four weeks are days off, and the four before them working days. */
    @Test
    fun `why nights are not compared`() {
        BrazilHoliday.entries.forEach { DaysOffStore.setHoliday(app, it, false) }
        for (back in listOf(0L, 5L, 9L, 30L, 33L, 38L, 41L)) night(back, mark = 3, factors = arrayOf(Factor.ALCOHOL.takeIf { back < 9 }))
        val leave = today.minusDays(200)
        DaysOffStore.save(app, DaysOffStore.Own("leave", "Férias", MarkedDays(leave.minusDays(27), leave, works = false, everyYear = false)))
        for (back in 200L..255L) if (back <= 227 || today.minusDays(back).dayOfWeek !in listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)) night(back, mark = 3)
        atEverySize {
            val few = compared(today)
            assertSees(told(R.string.traxk_sleep_cmp_need_more).substringBefore("%"))
            assertSees(told(R.string.traxk_exp_need_more).substringBefore("%"))
            back()
            val apart = compared(leave)
            assertSees(told(R.string.traxk_sleep_cmp_other_days))
            few + apart
        }
    }

    /** What is wrong on the page of the night that ended on [day] with both cards open, with why and the nights they went by, where they have them. */
    private fun compared(day: LocalDate): List<String> {
        go(Route.Sleep(day))
        tap(activity.getString(R.string.ux_sleep_compare))
        val cards = listOf(R.string.traxk_sleep_cmp_title, R.string.traxk_exp_title).map { told(it) }
        await { cards.all { title -> written().any { it == title } } }
        // Where no habit was marked there are no nights behind it, and nothing to explain.
        val nights = sees(activity.getString(R.string.traxk_evidence_show_nights))
        val open = if (nights) cards else cards.take(1)
        open.forEach { explain(it, activity.getString(R.string.ux_explain)) }
        await { listOf(R.string.traxk_sleep_cmp_how_kind, R.string.traxk_exp_how_kind).take(open.size).all { how -> texts().any { told(how) in it } } }
        if (nights) tap(activity.getString(R.string.traxk_evidence_show_nights))
        return still().map { "$day: $it" }
    }

    /**
     * Every number of the last four weeks is far from what it was in the four before them, and so is every habit, but for the workouts. The shorter nights are the
     * ones with more deep sleep and REM: less of them would be no more than what a shorter night has.
     */
    private fun worst() {
        BrazilHoliday.entries.forEach { DaysOffStore.setHoliday(app, it, false) }
        for (back in 0L..55L) {
            val now = back < 28
            val some = (back * 5 % 7).toInt()
            night(
                back, hour = if (now) 75 + (back * 11 % 13).toInt() * 14 else -70 + some, deep = (if (now) 118 else 32) + some, rem = (if (now) 126 else 38) + some,
                light = (if (now) 84 else 516) + some * 3, awake = (if (now) 104 else 18) + some, heart = (if (now) 71 else 52) + some % 3, hrv = (if (now) 22 else 58) + some,
                oxygen = (if (now) 91 else 97) + some % 2, mark = if (now) 1 + some % 2 else 4 + some % 2,
                *(if (now) arrayOf(Factor.CAFFEINE, Factor.LATE_WORKOUT, Factor.SCREEN, Factor.STRESS) else arrayOf(Factor.NAP, Factor.NOISE)),
                Factor.SHIFT_WORK.takeIf { back == 9L || back == 40L },
            )
            if (back % 3 == 1L) put("workouts", "start" to at(17, day = today.minusDays(back)), "end_ts" to at(18, day = today.minusDays(back)), "sport" to STRENGTH, "duration_s" to 3_600)
        }
    }

    /** The night that ended [back] days ago, begun [hour] minutes from midnight, with a [mark] and the [factors] of its diary. */
    private fun night(
        back: Long, hour: Int = -60, deep: Int = 80, rem: Int = 90, light: Int = 260, awake: Int = 10, heart: Int = 55, hrv: Int = 45, oxygen: Int = 96, mark: Int, vararg factors: Factor?,
    ) {
        val day = today.minusDays(back)
        val start = at(0, day = day) + hour * 60L
        val end = start + (deep + rem + light + awake) * 60
        put(
            "sleep", "start" to start, "end_ts" to end, "deep_min" to deep, "light_min" to light, "rem_min" to rem, "awake_min" to awake, "is_nap" to 0, "avg_hr" to heart + 4,
            "avg_spo2" to oxygen,
        )
        put("hrv", "start" to start, "end_ts" to end, "rmssd" to hrv, "windows" to 90, "used" to 90)
        put("summaries", "ts" to at(0, day = day), "steps" to 6_300, "resting_hr" to heart, "updated_at" to at(22, day = day))
        SleepDiaryStore.save(app, day.toEpochDay(), SleepDiaryStore.Entry(mark, mark, factors.filterNotNull().map { it.key }.toSet()))
    }
}
