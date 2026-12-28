package club.touchtech.openmemeband.ui

import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.data.halves
import club.touchtech.openmemeband.data.inGallery
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.features.PhotoFaces
import club.touchtech.openmemeband.health.bandNumber
import club.touchtech.openmemeband.health.putCpap
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putNight
import club.touchtech.openmemeband.health.putUsage
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.protocol.features.UsageRecord.Line
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
import java.io.File
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Each page of the day, of the trends and of the workouts, with its figures and its charts. */
class WholePagesTest : WholeTexts() {
    @Test
    fun `the time left to recover keeps its words whole`() {
        aDay()
        show()
        go(Tab.TRENDS)
        assertEquals(listOf("Tempo de", "recuperação"), lines("Tempo de recuperação"))
        // Beside the arrow it lacks a hair for one line, and its neighbour has two as well.
        assertEquals(listOf("VO₂", "máximo"), lines("VO₂ máximo"))
        another()
        show("en-rUS")
        go(Tab.TRENDS)
        assertEquals(listOf("Recovery time"), lines("Recovery time"))
    }

    /** Everything beside the ribbon at 22:20: the night, the workout, now, and the hour to sleep. */
    private fun ribbon(language: String, fontScale: Float, twelve: Boolean, vararg names: String) {
        show(language, fontScale, twelve)
        names.forEach(::assertSees)
        assertWhole("Hoje in $language at $fontScale")
    }

    @Test
    fun `the ribbon names every moment whole with the largest text`() {
        aDay()
        ribbon("pt-rBR", 2f, false, "Acordou 06:16 · 6h 42m", "Treino de força 18:10 · 40 min", "Hora de dormir 23:28")
    }

    @Test
    fun `the ribbon names every moment whole with the hours in AM and PM`() {
        aDay()
        ribbon("en-rUS", 1.5f, true, "Awake 6:16 AM · 6h 42m", "Strength training 6:10 PM · 40 min", "Usual bedtime 11:28 PM")
        another()
        ribbon("en-rUS", 2f, true, "Awake 6:16 AM · 6h 42m", "Strength training 6:10 PM · 40 min", "Usual bedtime 11:28 PM")
    }

    @Test
    fun `the ribbon gives a long name of a sport whole at the usual text size`() {
        aDay(sport = INDOOR_WALK)
        ribbon("pt-rBR", 1f, false, "Caminhada em ambiente fechado 18:10 · 40 min")
    }

    @Test
    fun `the resting pulse is told beside the day's line, never over it`() {
        aDay()
        show()
        go(Route.MetricDetail(Metric.HEART_RATE))
        val line = chart("Frequência cardíaca").boundsInRoot
        assertSees("Repouso 55")
        val told = nodes().filter { words(it) == "Repouso 55" }.map { it.boundsInRoot }
        assertEquals("over the line", emptyList<Any>(), told.filter { it.overlaps(line) })
        assertTrue("the dashed line has no name below the chart: $told", told.any { it.top >= line.bottom })
    }

    /** While it comes from the band, the figure has one label more beside it. */
    @Test
    fun `the pulse of now is whole beside its label`() {
        aDay()
        band.counters = Counters(steps = 12_480, kcal = 1_020, heartRate = 128, standingHours = 11)
        atEach(sizes.filter { it.width == 320 }) { size ->
            assertSees("Ao vivo")
            assertWhole("Hoje at $size")
            go(Route.MetricDetail(Metric.HEART_RATE))
            assertSees("bpm agora")
            assertSees("Ao vivo")
            assertWhole("the pulse at $size")
        }
    }

    /** For each chart of this page, what makes it tell its next value, as under a finger. */
    private fun nextValues() = nodes().mapNotNull { n -> n.config.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label == app.getString(R.string.chart_next_value) } }

    /** What is wrong with the texts of this page, then with what each of its charts says while a finger is on it: that lies over the chart, and may hide a part of it. */
    private fun wrong(): List<String> {
        val bad = badTexts()
        val unread = unreadTexts()
        val held = nextValues().flatMap {
            it.action()
            settle(240)
            badTexts() - bad.toSet()
        }
        return bad + unread + held.distinct().map { "with a chart held $it" }
    }

    /** Every tab and every page with numbers of the band's: nothing cut, torn, or left without its unit. */
    private fun everyNumber(language: String, fontScale: Float, twelve: Boolean = false, bold: Boolean = false, width: Int = 384) {
        aDay()
        lit()
        noticed()
        show(language, fontScale, twelve, bold, width)
        val found = mutableListOf<String>()
        fun note(where: Any) = (wrong() + unnamed().map { "has no name for $it" } + scraps()).forEach { found += "$where $it" }
        for (tab in Tab.entries) {
            go(tab)
            note(tab)
        }
        go(Tab.TRENDS)
        for (range in if (language == "en-rUS") listOf("Month", "Quarter") else listOf("Mês", "Trimestre")) {
            tap(range)
            settle(1500)
            note(range)
        }
        val details = Metric.entries.flatMap { listOf(Route.MetricDetail(it), Route.MetricDetail(it, period = Period.WEEK)) }
        val others = listOf(Route.ActiveMinutes(), Route.LightMovement(), Route.Tasks, Route.RibbonField)
        for (route in listOf(Route.Sleep(), Route.Sleep(period = Period.MONTH), Route.Workout(at(18, 10))) + others + details) {
            go(route)
            note(route)
            back()
        }
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `every number is whole at the usual text size`() = everyNumber("pt-rBR", 1f)

    /** Android's step above the usual size, the last one with cards side by side. */
    @Test
    fun `every number is whole with the text a little larger`() = everyNumber("pt-rBR", 1.15f)

    @Test
    fun `every number is whole with the text a little larger and the hours in AM and PM`() = everyNumber("en-rUS", 1.15f, twelve = true)

    @Test
    fun `every number is whole with bold text a little larger`() = everyNumber("en-rUS", 1.15f, twelve = true, bold = true)

    /** Not a step of Android's own, but other makers have it. */
    @Test
    fun `every number is whole between two steps of the text size`() = everyNumber("pt-rBR", 1.25f)

    @Test
    fun `every number is whole with the largest text`() = everyNumber("pt-rBR", 2f)

    @Test
    fun `every number is whole with the largest text and the hours in AM and PM`() = everyNumber("en-rUS", 2f, twelve = true)

    /** The phone's largest screen zoom leaves the app 320 dp, the least that Android gives it. */
    @Test
    fun `every number is whole with the screen zoom at its largest`() = everyNumber("pt-rBR", 1f, width = 320)

    /** The least room of all for the cards that change only with large text. */
    @Test
    fun `every number is whole in bold a little larger with the screen zoom at its largest`() = everyNumber("pt-rBR", 1.15f, bold = true, width = 320)

    @Test
    fun `every number is whole in bold a little larger with the screen zoom at its largest in English`() =
        everyNumber("en-rUS", 1.15f, twelve = true, bold = true, width = 320)

    @Test
    fun `every number is whole with the screen zoom and the text at their largest`() = everyNumber("pt-rBR", 2f, width = 320)

    @Test
    fun `every number is whole with the screen zoom and the text at their largest in English`() = everyNumber("en-rUS", 2f, twelve = true, width = 320)

    /** Under its curves they begin after the names of the stages, which leaves them the least room. */
    @Test
    fun `the hours when a night began and ended are read apart`() {
        atHour(22, 20)
        put("sleep", "start" to at(23, 28, today.minusDays(1)), "end_ts" to at(10, 16), "light_min" to 648, "is_nap" to 0)
        show("en-rUS", 2f, twelve = true)
        go(Route.Sleep())
        assertSees("10:16 AM")
        assertWhole("the night")
    }

    /** Beside the names of the stages these charts are narrow, but what they say under a finger may lie over the names too. */
    @Test
    fun `the charts of a night tell a value and its hour in few lines`() {
        aDay()
        val asleep = at(23, 28, today.minusDays(1))
        val hours = listOf(asleep, at(1, 10), at(2, 40), at(4, 5), at(6, 16))
        listOf(SleepStage.LIGHT, SleepStage.DEEP, SleepStage.REM, SleepStage.LIGHT).forEachIndexed { i, stage ->
            app.features.health.store.writableDatabase.execSQL("INSERT INTO sleep_stages VALUES ($asleep, ${hours[i]}, ${hours[i + 1]}, ${stage.ordinal})")
        }
        show("en-rUS", 2f, twelve = true, width = 320)
        go(Route.Sleep())
        assertSees("Heart rate (bpm)")
        nextValues().forEach { it.action() }
        settle(240)
        for (told in listOf("Light · 11:28 PM–1:10 AM · 1h 42m", "Heart rate (bpm) · 60 at 12:00 AM")) {
            assertTrue("${lines(told)}", lines(told).size <= 3)
            val bubble = parts().first { words(it) == told }
            assertEquals("'$told' ends where its card does", bubble.size.width, bubble.boundsInRoot.width.toInt())
        }
    }

    @Test
    fun `a long walk has its calories and its pace whole`() {
        aDay(WALK, "distance_m" to 12_400, "duration_s" to 9_114, "avg_pace_s" to 735, "kcal" to 1_234)
        show()
        go(Route.Workout(at(18, 10)))
        assertSees("1.234 kcal")
        assertSees("12:15 /km")
        assertWhole("the workout")
    }

    /** Its rests, what came after the end and the workouts like it, with each chart held and the account of it open. */
    @Test
    fun `how far the heart rate falls is whole with all it has to say`() {
        atHour(22, 20)
        val store = app.features.health.store
        (2L..6L).forEach { store.putSets(at(11, 50, today.minusDays(it)), 20, 21, 19, 20, 20) }
        store.putSets(at(11, 50), 40, 41, 39, 40, 40, on = 130)
        atEverySize {
            go(Route.Workout(at(11, 50)))
            explain(app.getString(R.string.wfall_title), app.getString(R.string.ux_explain))
            assertSees(app.getString(R.string.wfall_alike))
            wrong()
        }
    }

    /** Of a day and of its two weeks, and of the night on its own page, with each chart held and the account of each number open. */
    @Test
    fun `the light and the movement are whole with all they have to say`() {
        aDay()
        lit()
        atEverySize {
            go(Route.LightMovement())
            for (title in listOf(
                R.string.light_got, R.string.today_through_day, R.string.light_levels, R.string.light_night, R.string.light_movement, R.string.light_each_day, R.string.light_rhythm,
            )) explain(app.getString(title), app.getString(R.string.ux_explain))
            assertSees(app.getString(R.string.light_how_routine))
            tap(app.getString(R.string.traxk_table_open))
            assertSees(app.getString(R.string.today_by_hour))
            val table = still().map { "in words $it" }
            tap(app.getString(R.string.sheet_handle))
            table + wrong() + run {
                go(Route.Sleep())
                explain(app.getString(R.string.light_night), app.getString(R.string.ux_explain))
                wrong().map { "the night $it" }
            }
        }
    }

    /** What there is to choose from, then the four of them two by two, with the account of each pair. */
    @Test
    fun `the light and the movement are whole in the Explorer`() {
        aDay()
        lit(days = 40)
        fun name(id: Int) = app.getString(id)
        fun field(label: Int, now: Int) = "${name(label)} ${name(now)}"
        atEverySize {
            go(Route.Explorer)
            tap(field(R.string.ux_explore_first, R.string.h_steps))
            assertSees(name(R.string.light_before_sleep))
            val found = still().map { "to choose from: $it" }.toMutableList()
            tap(name(R.string.light_level_bright))
            tap(field(R.string.ux_explore_second, R.string.disc_metric_sleep))
            tap(name(R.string.light_while_asleep))
            assertSees(app.getString(R.string.ux_explore_high, name(R.string.light_level_bright)))
            tap(name(R.string.ux_explain))
            found += wrong()
            tap(field(R.string.ux_explore_first, R.string.light_level_bright))
            tap(name(R.string.light_movement))
            tap(field(R.string.ux_explore_second, R.string.light_while_asleep))
            tap(name(R.string.light_before_sleep))
            assertSees(app.getString(R.string.ux_explore_high, name(R.string.light_movement)))
            found + wrong()
        }
    }

    /** Six on one day, folded and opened, then the month they are in. */
    @Test
    fun `what the band noticed by itself is whole, with how it was reached`() {
        atHour(22, 20)
        noticed(more = 4)
        wholeAtEverySize(Route.MetricDetail(Metric.HEART_RATE), "6 vezes") {
            tap("Fora do limite")
            explain("Frequência baixa")
            explain("Ritmo irregular")
            assertSees("fora de um treino")
            assertSees("batidas fora de hora")
            assertWhole("the day, all open")
            go(Route.MetricDetail(Metric.HEART_RATE, period = Period.MONTH))
            assertSees("Frequência alta · 5 vezes")
        }
    }

    /** Every reason to light the screen, each for hours and hundreds of times, days off the wrist, and all that is said of the battery. */
    @Test
    fun `what the band noted of its own use is whole`() {
        atHour(22, 20)
        fun ago(days: Long, hour: Int, minute: Int = 0) = at(hour, minute, today.minusDays(days))
        fun line(code: Int, at: Long, seconds: Long = 0, type: Int = 1, rest: String = "") = Line(type, "$code", at, seconds, rest)
        val lit = (0L..8L).flatMap { day ->
            REASONS.flatMapIndexed { i, code -> List(120) { line(code, ago(day, 2 * i) + it * 60, 59) } } + line(ALWAYS_ON, ago(day, 0), 86_000)
        }
        val off = listOf(line(PUT_ON, ago(9, 3)), line(TAKEN_OFF, ago(7, 11, 48)), line(PUT_ON, ago(5, 22, 59))) +
            (1L..4L).flatMap { listOf(line(TAKEN_OFF, ago(it, 10, 40)), line(PUT_ON, ago(it, 12, 50)), line(TAKEN_OFF, ago(it, 20, 40)), line(PUT_ON, ago(it, 22, 50))) } +
            line(TAKEN_OFF, ago(0, 10, 48))
        val battery = listOf(170L to 100, 142L to 100, 118L to 88, 90L to 100, 61L to 90, 33L to 100, 8L to 97)
            .map { (day, to) -> line(3, ago(day, 22, 48), 7_140, type = 3, rest = "12,${if (to == 100) 2 else 1},$to,4,0,0") }
        val power = listOf(141L to "1,2", 141L to "2,0", 60L to "1,1", 59L to "2,0", 32L to "4,0", 7L to "1,2").map { (day, what) -> line(15, ago(day, 23, 59), type = 3, rest = "$what,0,0,0,0") }
        app.features.health.store.let { it.putUsage((lit + off + battery + power).filter { line -> line.at <= at(22, 20) }, it.bandNumber(SimulatedBand.ADDRESS)) }
        atEverySize {
            go(Route.SettingsSub(SettingsPage.BAND_USE))
            await { sees("12%") }
            // Each of the three lists to its end, and then how it is all reached.
            fun next() = nodes().map(::words).firstOrNull { Regex("(Mostrar mais|Show) \\d.*").matches(it) }
            repeat(3) { next()?.let(::tap) }
            assertEquals("still folded", null, next())
            tap(app.resources.getString(R.string.ux_explain))
            still()
        }
    }

    /**
     * Off the wrist for each reason there is, the hours of the longest names and with a charge: many times in one day, a whole day, last
     * night, and nights here and there of the month before.
     */
    @Test
    fun `why readings are missing is whole on each page that says it`() {
        atHour(22, 20)
        fun ago(days: Long, hour: Int, minute: Int = 0) = at(hour, minute, today.minusDays(days))
        fun off(from: Long, to: Long, charge: LongRange? = null) = listOfNotNull(
            Line(1, "$TAKEN_OFF", from, 0, ""), charge?.let { Line(3, "3", it.first, it.last - it.first, "12,2,100,4,0,0") }, Line(1, "$PUT_ON", to, 0, ""),
        )
        fun dark(from: Long, to: Long, empty: Boolean) = listOf(Line(3, "15", from, 0, "1,${if (empty) 2 else 1},0,0,0,0"), Line(3, "15", to, 0, "2,0,0,0,0,0"))
        val month = today.minusMonths(1).withDayOfMonth(1)
        fun night(day: Int, wake: Int = day, away: (Long, Long) -> List<Line>) = away(at(22, 48, month.withDayOfMonth(day).minusDays(1)), at(10, 40, month.withDayOfMonth(wake)))
        val nights = listOf(2 to 5, 8 to 8, 10 to 12, 16 to 16, 18 to 18, 22 to 27).flatMap { (from, to) -> night(from, to) { a, b -> off(a, b) } } +
            night(6) { a, b -> off(a, b, a + 60..b - 60) } + night(14) { a, b -> dark(a, b, empty = true) } + night(20) { a, b -> dark(a, b, empty = false) }
        val pieces = dark(ago(2, 22, 48), ago(1, 10, 10), empty = false) + off(ago(1, 10, 40), ago(1, 12, 50), ago(1, 11, 50)..ago(1, 12, 48)) +
            off(ago(1, 13, 10), ago(1, 14, 40), ago(1, 13, 11)..ago(1, 14, 39)) + dark(ago(1, 15, 10), ago(1, 16, 50), empty = true) +
            listOf(17, 18, 19).flatMap { off(ago(1, it, 10), ago(1, it, 25)) }
        val rest = off(ago(5, 22, 48), ago(3, 10, 40)) + pieces + off(ago(1, 22, 48), ago(0, 10, 40), ago(1, 22, 50)..ago(0, 9))
        app.features.health.store.let { store ->
            store.putUsage(listOf(Line(1, "$PUT_ON", at(8, 0, month.minusDays(9)), 0, "")) + nights + rest, store.bandNumber(SimulatedBand.ADDRESS))
            val worn = listOf(ago(1, 10, 10) to ago(1, 10, 40), ago(1, 12, 50) to ago(1, 13, 10), ago(1, 14, 40) to ago(1, 15, 10), ago(1, 16, 50) to ago(1, 22, 48), ago(0, 10, 40) to ago(0, 22, 20))
            store.putMinutes(zone.rules.getOffset(Instant.now()).totalSeconds, worn.flatMap { (from, to) -> (from until to step 600).map { MinuteSample(it, heartRate = 64, steps = 9) } })
        }
        for (day in listOf(1, 7, 9, 13, 15)) put("sleep", "start" to at(1, 0, month.withDayOfMonth(day)), "end_ts" to at(6, 16, month.withDayOfMonth(day)), "light_min" to 316, "is_nap" to 0)
        atEverySize {
            fun word(id: Int, vararg with: Any) = app.resources.getString(id, *with)
            val found = mutableListOf<String>()
            fun look(where: String) = still().forEach { found += "$where $it" }
            assertSees(word(R.string.missing_night_charging, "22:48", "10:40"))
            look("last night in Hoje")
            app.features.update { it.copy(todayList = true) }
            assertSees(word(R.string.missing_charging) + ",")
            look("today as a list")
            tap(word(R.string.day_previous))
            assertSees(word(R.string.missing_empty) + ",")
            look("yesterday as a list")
            app.features.update { it.copy(todayList = false) }
            assertSees(word(R.string.missing_empty))
            look("yesterday as a ribbon")
            repeat(3) { tap(word(R.string.day_previous)) }
            assertSees(word(R.string.missing_all_day))
            look("a day without readings in Hoje")
            go(Route.MetricDetail(Metric.HEART_RATE, today.minusDays(4)))
            assertSees(word(R.string.missing_title))
            look("a day without readings")
            go(Route.MetricDetail(Metric.HEART_RATE, today.minusDays(1)))
            tap(word(R.string.band_use_more, 3))
            explain(word(R.string.missing_title), word(R.string.ux_explain))
            look("a day in pieces")
            go(Route.Sleep(month.withDayOfMonth(15)))
            tap(word(R.string.today_period_month))
            assertSees(word(R.string.missing_unknown))
            look("the nights of a month")
            found
        }
    }

    /** Off the wrist between its three parts and once more before the end, with the wider hours too. */
    @Test
    fun `the readings of a night and its times off the wrist are whole`() {
        atHour(22, 20)
        val night = today.minusDays(1)
        app.features.health.store.let {
            val band = it.bandNumber(SimulatedBand.ADDRESS)
            it.putNight(band, BandSleep(at(20, 40, night), listOf(1 to 120)), BandSleep(at(23, 50, night), listOf(2 to 100, 3 to 60)), BandSleep(at(3, 30), listOf(1 to 160, 0 to 50, 1 to 30)))
            val changes = listOf(at(22, 45, night) to at(23, 40, night), at(2, 38) to at(3, 20), at(6, 12) to at(6, 58))
            it.putUsage(changes.flatMap { (off, on) -> listOf(Line(1, "$TAKEN_OFF", off, 0, ""), Line(1, "$PUT_ON", on, 0, "")) }, band)
        }
        fun look(times: String): List<String> {
            go(Route.Sleep())
            tap(app.resources.getString(R.string.ux_sleep_readings))
            assertSees(times)
            return still()
        }
        val off = listOf("22:45" to "23:40", "02:38" to "03:20", "06:12" to "06:58")
        atEverySize { look(off.joinToString(postfix = ".") { (from, to) -> app.resources.getString(R.string.today_time_range, from, to).replace('\u00a0', ' ') }) }
        another()
        show("en-rUS", 2f, twelve = true, width = 320)
        assertEquals(emptyList<String>(), look("10:45 PM–11:40 PM, 2:38 AM–3:20 AM, 6:12 AM–6:58 AM."))
    }

    /** In four parts of the night, the first of them from its beginning, with what the CPAP noted there, beside them, while awake and without an hour. */
    @Test
    fun `the signs of pauses in the breathing of a night are whole with all they have to say`() {
        atHour(22, 20)
        val asleep = at(23, 0, today.minusDays(1))
        val stops = listOf(0 until 50, 100 until 140, 200 until 240, 400 until 460)
        val events = (0L until 480).map { minute -> (asleep + minute * 60 + 30).let { BreathingEvent("obstructiveApnea", it - 20, it, 20) } }
        app.features.health.store.let {
            val slept = BandSleep(asleep, listOf(1 to 300, 0 to 30, 1 to 150))
            it.putNight(it.bandNumber(SimulatedBand.ADDRESS), slept, pauses = { second -> if (stops.any { stop -> (second - asleep) / 60 in stop }) 45.0 else 0.0 })
            val mask = listOf(MachineEvent("maskOn", asleep - 600), MachineEvent("maskOff", asleep + 490 * 60))
            it.putCpap(listOf(CpapNight(today.minusDays(1), usageMinutes = 500, breathing = events + List(12) { BreathingEvent("hypopnea", null, null, 12) }, machine = mask)))
        }
        atEverySize {
            go(Route.Sleep())
            tap(app.getString(R.string.ux_sleep_readings))
            assertSees(app.resources.getQuantityString(R.plurals.truth_pauses_parts, 4, 4).replace('\u00a0', ' '))
            explain(app.getString(R.string.truth_pauses), app.getString(R.string.ux_explain))
            assertSees(told(R.string.truth_pauses_how_band))
            wrong()
        }
    }

    /** The band with only a face of a long name on it, which gives its place to one of the person's own photos. */
    private fun longNamed() {
        band.faces.clear()
        band.faces += SimulatedBand.Face(LONG_NAMED, "Cronógrafo azul-marinho de aventura, com segundos", current = true, removable = true)
    }

    /** The page with no photo yet, with ten of them and all that can go on them, what is said before the first one, and what is asked after it. */
    @Test
    fun `a face of one's own photos is whole from the first photo to the wrist`() = withPhotos { faces ->
        fun word(id: Int) = app.resources.getString(id)
        atEverySize {
            val found = mutableListOf<String>()
            fun look(where: String) = still().forEach { found += "$where $it" }
            longNamed()
            app.features.files.run { clearResult(); refresh() }
            faces.change { it.copy(photos = emptyList()) }
            go(Route.PhotoFace)
            assertSees(word(R.string.photo_face_choose))
            look("with no photo")
            runBlocking { faces.add(List(10) { inGallery(halves(Color.RED, Color.BLUE, width = 212, height = 520)) }) }
            assertSees(word(R.string.photo_face_remove))
            tap(word(R.string.ux_how_it_works))
            look("the clock")
            tap(word(R.string.photo_face_tab_data))
            look("the data")
            tap(word(R.string.photo_face_tab_turns))
            look("the turns")
            tap(word(R.string.photo_face_install))
            assertSees(word(R.string.photo_face_first_risk))
            look("before the first one")
            tap(word(R.string.band_install))
            assertSees(word(R.string.photo_face_wrong_back))
            look("after it")
            found
        }
    }

    /** Once one came out right, a tap brings back the face from before, whatever its name; and with the band away, what is made stays. */
    @Test
    fun `the way back from a face of one's own photos is whole`() = withPhotos { faces ->
        runBlocking { faces.add(List(2) { inGallery(halves(Color.RED, Color.BLUE)) }) }
        faces.tookThePlaceOf(LONG_NAMED)
        atEverySize {
            app.features.settingMemory.proved(BandListKeys.PHOTO_FACE)
            longNamed()
            band.faces.single().current = false
            band.faces += SimulatedBand.Face(PhotoFaces.ID, app.resources.getString(R.string.photo_face_name), current = true, removable = true)
            app.features.files.refresh()
            go(Route.PhotoFace)
            assertSees("Cronógrafo azul-marinho")
            still().map { "on the wrist $it" } + run {
                band.disconnect()
                assertSees(app.resources.getString(R.string.photo_face_connect))
                still().map { "with the band away $it" }
            }
        }
    }

    private fun withPhotos(look: (PhotoFaces) -> Unit) = try {
        look(app.features.photoFaces)
    } finally {
        listOf("photo-face", "face-previews").forEach { File(app.filesDir, it).deleteRecursively() }
    }

    private companion object {
        const val INDOOR_WALK = 333
        const val LONG_NAMED = "903"

        /** What the band writes down when its screen lights: one of each kind that the page tells apart. */
        val REASONS = listOf(5, 1, 7, 11, 9, 10, 8, 23, 19, 25)
        const val ALWAYS_ON = 22
        const val PUT_ON = 17
        const val TAKEN_OFF = 18
    }
}
