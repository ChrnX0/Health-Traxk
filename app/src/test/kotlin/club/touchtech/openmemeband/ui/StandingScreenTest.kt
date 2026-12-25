package club.touchtech.openmemeband.ui

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Standing hours on the steps page: which hours of a day, and at what hours over a week or a month. */
class StandingScreenTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()
    private val day = today.minusDays(1)

    /** A week that is over whatever day the test runs on. */
    private val week = Period.WEEK.startOf(today, DayOfWeek.SUNDAY).minusWeeks(1)
    private var band: SimulatedBand? = null

    /** A count that comes between two tests leaves the next one's screen blank. */
    @After
    fun quiet() {
        band?.disconnect()
    }

    private fun put(table: String, vararg values: Pair<String, Number>) {
        val row = ContentValues()
        values.forEach { (k, v) -> row.put(k, v.toLong()) }
        app.features.health.store.writableDatabase.insertWithOnConflict(table, null, row, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun at(date: LocalDate, hour: Int, minute: Int = 0) = date.atTime(hour, minute).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    /** The band on the wrist, with steps in the hours of [walked]. */
    private fun worn(date: LocalDate, hours: Iterable<Int> = 0..23, walked: Set<Int> = emptySet()) = hours.forEach { h ->
        for (m in listOf(20, 50)) put("minutes", "ts" to at(date, h, m), "tz" to offset(at(date, h)), "hr" to 70, "steps" to if (h in walked) 40 else 0)
    }

    private fun stood(date: LocalDate, vararg hours: Int) =
        put("summaries", "ts" to at(date, 0), "tz" to offset(at(date, 0)), "standing_mask" to hours.fold(0) { mask, h -> mask or (1 shl h) })

    /** The night into [date], from 23:30 to 6:40. */
    private fun slept(date: LocalDate) {
        val from = at(date.minusDays(1), 23, 30)
        put("sleep", "start" to from, "end_ts" to at(date, 6, 40), "tz" to offset(from), "light_min" to 430, "is_nap" to 0)
    }

    private fun aDay() {
        slept(day)
        worn(day, (0..23) - 10, walked = setOf(7, 8, 9, 12, 13, 18, 19, 20, 21))
        stood(day, 7, 8, 9, 12, 13, 18, 19, 20, 21)
        // A reading of the next day closes this one.
        worn(today, listOf(0))
    }

    /** Seven days of the six weeks before [date], with five to eleven hours on one's feet. */
    private fun before(date: LocalDate) = (1..7).forEach { i ->
        worn(date.minusDays(i * 6L), 8..17)
        stood(date.minusDays(i * 6L), *IntArray(4 + i) { 8 + it })
    }

    private fun aWeek() = (0L..6L).forEach { i ->
        slept(week.plusDays(i))
        worn(week.plusDays(i))
        stood(week.plusDays(i), *(if (i < 3) intArrayOf(7, 8, 12, 15, 19) else intArrayOf(7, 8, 12, 19)))
    }

    /** As wide as a Galaxy S25+, which is narrower than most. */
    private fun show(date: LocalDate = day, period: Period = Period.DAY, fontScale: Float = 1f, language: String = "pt-rBR") {
        open(language, height = 6000, fontScale = fontScale, width = 384)
        go(Route.MetricDetail(Metric.STEPS, date, period))
    }

    private fun hour(h: Int) = "%02d:00".format(h)

    @Test
    fun `each hour of the day says how it was`() {
        aDay()
        show()
        assertSees("Horas em pé")
        assertSees("9 de 12 h")
        assertSees("O maior período parado foi das 14:00 às 18:00")
        assertSees("Bem medido")
        val expected = List(7) { "dormindo" } + List(3) { "em pé" } + listOf("sem leitura", "hora parada") + List(2) { "em pé" } + List(4) { "hora parada" } + List(4) { "em pé" } + List(2) { "hora parada" }
        assertEquals(expected.mapIndexed { h, was -> "${hour(h)} · $was" }, tips("Horas em pé ao longo do dia"))
        tap("Como é calculado")
        assertSees("Ficar em pé sem andar não conta")
    }

    @Test
    fun `a count without its hours has no chart and says why`() {
        worn(day, walked = setOf(8, 9))
        stood(day, *IntArray(9) { it })
        show()
        assertSees("9 de 12 h")
        assertSees("Só se sabe quantas horas foram")
        assertFalse(sees("Horas em pé ao longo do dia"))
        assertFalse(sees("O maior período parado"))
    }

    @Test
    fun `a day nobody counted says nothing of standing`() {
        worn(day, walked = setOf(8))
        show()
        assertSees("Por hora")
        assertFalse(sees("Horas em pé"))
    }

    @Test
    fun `today has the band's latest count and the hours it already sent`() {
        val now = LocalTime.now().hour
        worn(today, 0..now, walked = setOf(0))
        stood(today, 0)
        open(height = 6000, width = 384)
        band = SimulatedBand(app).apply {
            counters = Counters(steps = 8_100, kcal = 300, heartRate = 88, standingHours = 3)
            connect()
        }
        assertSees("8.100")
        go(Route.MetricDetail(Metric.STEPS))
        assertSees("3 de 12 h")
        assertSees("2 dessas horas ainda não estão no gráfico")
        assertEquals("any of the hours since can be one of the two", listOf("${hour(0)} · em pé"), tips("Horas em pé ao longo do dia"))
        assertFalse(sees("O maior período parado"))
    }

    @Test
    fun `today says which hours were still up to the last sync`() {
        val now = LocalTime.now().hour
        worn(today, 0..now, walked = setOf(0))
        stood(today, 0)
        show(today)
        assertSees("1 de 12 h")
        assertEquals(List(maxOf(now, 1)) { h -> "${hour(h)} · ${if (h == 0) "em pé" else "hora parada"}" }, tips("Horas em pé ao longo do dia"))
    }

    private fun beforeTheFirstSync(standingHours: Int) {
        worn(today, 0..0, walked = setOf(0))
        open(height = 6000, width = 384)
        band = SimulatedBand(app).apply {
            counters = Counters(steps = 8_100, kcal = 300, heartRate = 88, standingHours = standingHours)
            connect()
        }
        assertSees("8.100")
        go(Route.MetricDetail(Metric.STEPS))
        assertSees("$standingHours de 12 h")
        assertSees("O gráfico por hora chega na próxima sincronização")
        assertFalse(sees("Só se sabe quantas horas foram"))
    }

    @Test
    fun `before the first sync of the day there is a count and no chart`() = beforeTheFirstSync(1)

    @Test
    fun `none so far is not an import either`() = beforeTheFirstSync(0)

    @Test
    fun `the usual count says how far back it looks`() {
        aDay()
        before(day)
        show()
        assertSees("Seu normal das últimas 6 semanas: 8 h por dia")
    }

    @Test
    fun `marking the days of an illness brings the usual count back, on the open page`() {
        // Nobody has a day off here, so that it says the same on whatever weekday it runs.
        WorkWeekStore.change(app) { emptySet() }
        BrazilHoliday.entries.forEach { DaysOffStore.setHoliday(app, it, false) }
        aDay()
        before(day)
        val ill = listOf<Long>(1, 2, 3, 4, 5, 7, 8, 9).map(day::minusDays)
        ill.forEach {
            worn(it, 8..17)
            stood(it, 9)
        }
        show()
        assertSees("Seu normal das últimas 6 semanas: 1 h por dia")
        ill.forEach { SleepDiaryStore.save(app, it.toEpochDay(), SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key))) }
        assertSees("Seu normal das últimas 6 semanas: 8 h por dia")
    }

    @Test
    fun `without a week of days nothing is usual yet`() {
        aDay()
        before(day)
        app.features.health.store.writableDatabase.delete("summaries", "ts = ?", arrayOf(at(day.minusDays(6), 0).toString()))
        show()
        assertSees("9 de 12 h")
        assertFalse(sees("Seu normal"))
    }

    @Test
    fun `a week says at what hours the user is on their feet`() {
        aWeek()
        show(week, Period.WEEK)
        assertSees("Horas em pé")
        assertSees("4 h por dia")
        assertSees("O período mais parado costuma ser das 13:00 às 19:00")
        val said = tips("Horas em pé, hora a hora")
        assertEquals("an hour always asleep has nothing to say", hour(7), said.first().take(5))
        assertEquals("07:00 · em pé em 7 de 7 dias", said.first())
        assertEquals("15:00 · em pé em 3 de 7 dias", said.single { it.startsWith("15:00") })
        assertEquals("16:00 · em pé em 0 de 7 dias", said.single { it.startsWith("16:00") })
    }

    @Test
    fun `today is no missing day before its hours are in`() {
        val over = today.dayOfMonth - 1
        (1..over).forEach {
            worn(today.withDayOfMonth(it))
            stood(today.withDayOfMonth(it), 7, 8, 12, 19)
        }
        show(today, Period.MONTH)
        if (over >= 3) assertSees("Bem medido: 100% coberto")
        assertEquals(over >= 3, sees("Horas em pé"))
    }

    @Test
    fun `two days are no habit`() {
        aWeek()
        (2L..6L).forEach { app.features.health.store.writableDatabase.delete("summaries", "ts = ?", arrayOf(at(week.plusDays(it), 0).toString())) }
        show(week, Period.WEEK)
        assertSees("Dia a dia")
        assertFalse(sees("Horas em pé"))
    }

    private fun look(fontScale: Float = 1f, language: String = "pt-rBR", date: LocalDate = day, period: Period = Period.DAY) {
        if (period == Period.DAY) aDay().also { before(day) } else aWeek()
        show(date, period, fontScale, language)
        assertSees(if (language == "pt-rBR") "Horas em pé" else "Standing hours")
        assertEquals(emptyList<String>(), cutTexts())
        assertEquals(emptyList<String>(), brokenWords())
        assertEquals(emptyList<String>(), unnamed())
    }

    @Test
    fun `nothing is cut at the usual size`() = look()

    @Test
    fun `nothing is cut with the largest text of Android`() = look(2f)

    @Test
    fun `nothing is cut in English`() = look(1.3f, "en-rUS")

    @Test
    fun `nothing of the week is cut with the largest text of Android`() = look(2f, date = week, period = Period.WEEK)

    @Test
    fun `nothing of the week is cut in English`() = look(1.3f, "en-rUS", week, Period.WEEK)
}
