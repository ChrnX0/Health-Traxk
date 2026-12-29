package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.SleepDiaryStore.Factor
import club.touchtech.openmemeband.health.putCpap
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.random.Random

/** The cards of Sono that hold nights against others are read whole at any text size: with all they can have to say, and when the nights can't tell. */
class WholeComparedNightsTest : WholeTexts() {
    @Test
    fun `all that differs, with the nights behind it`() {
        worst()
        atEverySize {
            // How much the bedtime varies is told of the four weeks alone, and how one woke up can't be told by how one woke up, nor the mark of that night.
            listOf(R.string.traxk_diary_factor_screen to 1, R.string.traxk_exp_rested to 3).flatMap { (habit, left) ->
                val page = compared(today, told(habit))
                assertEquals("each measure in both cards: ${margins()}", 2 * Habits.Measure.entries.size - left, margins().size)
                val others = written().filter { "% das noites" in it || "% of the nights" in it }
                assertEquals("what else sets them apart, in both: $others", 8, others.size)
                back()
                page
            }
        }
    }

    /** Where the reminder to go to bed is set, with why the difference doesn't have to be its doing. */
    @Test
    fun `when one went to bed and how much that varies`() {
        worst()
        atEverySize {
            tap(activity.getString(R.string.ux_tool_all))
            tap(told(R.string.phase9_routine_title))
            assertSees(told(R.string.phase9_routine_caveat))
            assertEquals("${margins()}", 2, margins().size)
            still()
        }
    }

    @Test
    fun `what the nights can't tell`() {
        for (back in 0L..55L) any(back)
        atEverySize {
            val page = compared(today)
            for (unknown in listOf(R.string.traxk_sleep_cmp_unknown, R.string.traxk_exp_unknown)) assertSees(told(unknown).substringBefore(":"))
            page
        }
    }

    /** Months of a year gone by, so that each of their names has its year. */
    @Test
    fun `all that differs between two months, and the months there are to choose from`() {
        val now = YearMonth.of(today.year - 1, 9)
        worst(now.atEndOfMonth(), now.lengthOfMonth())
        for (months in listOf(2L, 3, 12)) nights(now.minusMonths(months)) { if (it.dayOfMonth <= 10) night(ago(it), mark = 3) }
        atEverySize {
            val page = compared(now)
            assertEquals("each measure: ${margins()}", Habits.Measure.entries.size, margins().size)
            val others = written().filter { "% das noites" in it || "% of the nights" in it }
            assertEquals("what else sets them apart: $others", 4, others.size)
            page
        }
    }

    /** One that can tell nothing for sure, one with few nights, and one all of days off with a month of working days before it. */
    @Test
    fun `what two months can't tell, and why they are not compared`() {
        noHolidays()
        val unsure = YearMonth.of(today.year - 1, 9)
        for (month in listOf(unsure, unsure.minusMonths(1))) nights(month) { any(ago(it)) }
        val few = unsure.plusMonths(1)
        nights(few) { if (it.dayOfMonth <= 9) night(ago(it), mark = 3) }
        val leave = unsure.minusMonths(4)
        DaysOffStore.save(app, DaysOffStore.Own("leave", "Férias", MarkedDays(leave.atDay(1), leave.atEndOfMonth(), works = false, everyYear = false)))
        nights(leave) { night(ago(it), mark = 3) }
        nights(leave.minusMonths(1)) { if (it.dayOfWeek !in listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)) night(ago(it), mark = 3) }
        atEverySize {
            listOf(unsure to R.string.traxk_sleep_cmp_unknown, few to R.string.traxk_sleep_cmp_need_more, leave to R.string.traxk_sleep_cmp_other_days).flatMap { (month, said) ->
                val page = compared(month)
                assertSees(told(said).substringBefore("%"))
                back()
                page
            }
        }
    }

    /** What the app knows of by itself: how much there was of it or where that comes from, how its nights are told apart, and what else those nights had. */
    @Test
    fun `what nobody had to write down`() {
        daysOff()
        for (back in 0L..55L) known(back, listOf(0, 0, 1, 2, 2)[(back % 5).toInt()])
        val habits = listOf(
            R.string.traxk_exp_steps, R.string.traxk_exp_stress, R.string.traxk_exp_late_bed, R.string.traxk_exp_cpap,
            R.string.traxk_diary_factor_nap, R.string.traxk_diary_factor_workout, R.string.traxk_exp_trained, R.string.traxk_exp_rested,
        )
        atEverySize {
            compared(today) + habits.flatMap { habit ->
                explain(told(R.string.traxk_exp_title), told(habit))
                val others = written().dropWhile { it != told(R.string.traxk_exp_confounders) }.count { "100%" in it }
                assertEquals("what else the nights of ${told(habit)} had", 4, others)
                tap(activity.getString(R.string.traxk_evidence_show_nights))
                still().map { "${told(habit)}: $it" }
            }
        }
    }

    /** Eleven days with steps: too few with many of them. Long before, as many nights and nothing known of the days before them. */
    @Test
    fun `too little of what nobody had to write down`() {
        daysOff()
        val nights = listOf(0L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 30L, 33L, 38L)
        for (back in nights) known(back, listOf(0, 0, 1, 2, 2)[(back % 5).toInt()], only = true)
        val long = today.minusDays(200)
        for (back in nights) night(200 + back, mark = 3)
        atEverySize {
            val few = compared(today)
            assertSees(told(R.string.traxk_exp_need_more_groups).substringBefore("%"))
            assertSees(told(R.string.traxk_exp_diary))
            back()
            val none = compared(long)
            assertSees(told(R.string.traxk_exp_unmarked))
            few + none
        }
    }

    /** Too few nights, and enough of them with none to hold against another: the last four weeks are days off, and the four before them working days. */
    @Test
    fun `why nights are not compared`() {
        noHolidays()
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

    /** Each line that says between what a difference should be. */
    private fun margins() = written().filter { told(R.string.traxk_exp_margin).substringBefore("%") in it }

    /**
     * What is wrong on the page of the night that ended on [day] with both cards open, with why and the nights they went by, where they have them. Of the
     * habits it shows the one that comes first, or [habit].
     */
    private fun compared(day: LocalDate, habit: String? = null): List<String> {
        go(Route.Sleep(day))
        tap(activity.getString(R.string.ux_sleep_compare))
        val cards = listOf(R.string.traxk_sleep_cmp_title, R.string.traxk_exp_title).map { told(it) }
        assertTrue("one of $cards isn't there", await { cards.all { title -> written().any { it == title } } })
        if (habit != null) explain(cards.last(), habit)
        // Where no habit was marked there are no nights behind it, and nothing to explain.
        val nights = sees(activity.getString(R.string.traxk_evidence_show_nights))
        val open = if (nights) cards else cards.take(1)
        open.forEach { explain(it, activity.getString(R.string.ux_explain)) }
        await { listOf(R.string.traxk_sleep_cmp_how_kind, R.string.traxk_exp_how_kind).take(open.size).all { how -> texts().any { told(how) in it } } }
        if (nights) tap(activity.getString(R.string.traxk_evidence_show_nights))
        return still().map { "$day: $it" }
    }

    /** The same on the page of a [month], which holds it against the one before. */
    private fun compared(month: YearMonth): List<String> {
        go(Route.Sleep(month.atDay(10), Period.MONTH))
        explain(told(R.string.traxk_sleep_month_title), activity.getString(R.string.ux_explain))
        assertTrue("what $month is held against isn't told", await { texts().any { told(R.string.traxk_sleep_month_how_kind) in it } })
        return still().map { "$month: $it" }
    }

    private fun ago(day: LocalDate) = ChronoUnit.DAYS.between(day, today)
    private fun nights(month: YearMonth, night: (LocalDate) -> Unit) = (1..month.lengthOfMonth()).forEach { night(month.atDay(it)) }

    /** One that has nothing in common with the others. */
    private fun any(back: Long) {
        val random = Random(back * 7 + 1)
        night(
            back, hour = random.nextInt(-180, 180), deep = random.nextInt(20, 150), rem = random.nextInt(20, 150), light = random.nextInt(150, 420), awake = random.nextInt(0, 120),
            heart = random.nextInt(45, 76), hrv = random.nextInt(20, 91), oxygen = random.nextInt(88, 100), mark = random.nextInt(1, 6), Factor.CAFFEINE.takeIf { back % 2 == 0L },
        )
    }

    /**
     * Every number of the [days] up to [last] is far from what it was in as many before them, and so is every habit, but for the workouts. The shorter nights are
     * the ones with more deep sleep and REM: less of them would be no more than what a shorter night has.
     */
    private fun worst(last: LocalDate = today, days: Int = Habits.PERIOD_DAYS) {
        noHolidays()
        for (i in 0L until 2 * days) {
            val back = ago(last) + i
            val now = i < days
            val some = (i * 5 % 7).toInt()
            night(
                back, hour = if (now) 75 + (i * 11 % 13).toInt() * 14 else -70 + some, deep = (if (now) 118 else 32) + some, rem = (if (now) 126 else 38) + some,
                light = (if (now) 84 else 516) + some * 3, awake = (if (now) 104 else 18) + some, heart = (if (now) 71 else 52) + some % 3, hrv = (if (now) 22 else 58) + some,
                oxygen = (if (now) 91 else 97) + some % 2, mark = if (now) 1 + some % 2 else 4 + some % 2,
                *(if (now) arrayOf(Factor.CAFFEINE, Factor.LATE_WORKOUT, Factor.SCREEN, Factor.STRESS) else arrayOf(Factor.NAP, Factor.NOISE)),
                Factor.SHIFT_WORK.takeIf { i == 9L || i == 40L },
            )
            if (i % 3 == 1L) put("workouts", "start" to at(17, day = today.minusDays(back)), "end_ts" to at(18, day = today.minusDays(back)), "sport" to STRENGTH, "duration_s" to 3_600)
        }
    }

    /**
     * The night that ended [back] days ago after a day with little (0), much (2) or neither of everything that nobody has to write down, and as far from the
     * others in every number. With steps [only] all nights are the same.
     *
     * Most nights of a level begin at the same minute, and the others further from the middle one, so that no third ends within a level, whatever the date.
     */
    private fun known(back: Long, level: Int, only: Boolean = false) {
        val some = (back * 5 % 7).toInt()
        val further = maxOf(0, some - 3) * 4
        fun of(vararg levels: Int) = levels[level]
        if (only) night(back, mark = 3) else night(
            back, hour = of(-70 - further, 10, 95 + further), deep = of(32, 75, 118) + some, rem = of(38, 82, 126) + some, light = of(516, 300, 84) + some * 3, awake = of(18, 61, 104) + some,
            heart = of(52, 61, 71) + some % 3, hrv = of(58, 40, 22) + some, oxygen = of(97, 94, 91) + some % 2, mark = of(4, 3, 1) + some % 2,
        )
        val day = today.minusDays(back + 1)
        val store = app.features.health.store
        val steps = listOf(120, 170, 220)[level]
        store.putMinutes(offset(day), List(56) { MinuteSample(at(8, day = day) + it * 900, heartRate = 70, steps = steps, stress = if (only) null else 20 + 25 * level) })
        if (only) return
        store.putCpap(listOf(CpapNight(day, usageMinutes = if (level == 2) 400 else 100)))
        if (level < 2) return
        put("workouts", "start" to at(20, day = day), "end_ts" to at(21, day = day), "sport" to STRENGTH, "duration_s" to 3_600)
        val nap = at(14, day = day)
        store.putSleep(HealthStore.Sleep(nap, nap + 2_400, offset(day), 0, 40, 0, 0, null, 55, 96, nap = true), listOf(HealthStore.Stage(nap, nap + 2_400, SleepStage.LIGHT)), "nap$nap")
    }

    private fun offset(day: LocalDate) = zone.rules.getOffset(day.atTime(12, 0)).totalSeconds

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
        put("hrv", "start" to start, "end_ts" to end, "rmssd" to hrv, "windows" to 90, "used" to 90, "account" to NightlyHrv.ACCOUNT)
        put("summaries", "ts" to at(0, day = day), "steps" to 6_300, "resting_hr" to heart, "updated_at" to at(22, day = day))
        SleepDiaryStore.save(app, day.toEpochDay(), SleepDiaryStore.Entry(mark, mark, factors.filterNotNull().map { it.key }.toSet()))
    }
}
