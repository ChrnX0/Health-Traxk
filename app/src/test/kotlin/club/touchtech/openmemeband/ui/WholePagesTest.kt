package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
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
        assertEquals(listOf("VO2 máximo"), lines("VO2 máximo"))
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
        noticed()
        show(language, fontScale, twelve, bold, width)
        val found = mutableListOf<String>()
        fun note(where: Any) = wrong().forEach { found += "$where $it" }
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
        for (route in listOf(Route.Sleep(), Route.Sleep(period = Period.MONTH), Route.Workout(at(18, 10)), Route.ActiveMinutes(), Route.Tasks, Route.RibbonField) + details) {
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
            val bubble = nodes().first { words(it) == told }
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

    private companion object {
        const val INDOOR_WALK = 333
    }
}
