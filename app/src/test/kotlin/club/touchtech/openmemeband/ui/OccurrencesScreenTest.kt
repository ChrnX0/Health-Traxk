package club.touchtech.openmemeband.ui

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.putAlerts
import club.touchtech.openmemeband.protocol.activity.AlertReading
import club.touchtech.openmemeband.protocol.activity.BandAlert
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** What the band noticed by itself: a pulse, oxygen or stress beyond the limit of its alert, and an irregular rhythm. */
class OccurrencesScreenTest : RealApp() {
    private val zone = ZoneId.systemDefault()

    /** Its week and the days around it are all in the past. */
    private val day = LocalDate.now().minusDays(8)

    private fun at(hour: Int, minute: Int = 0, date: LocalDate = day) = date.atTime(hour, minute).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    /** A reading every half an hour of [date], in the column [of]. */
    private fun measured(of: String, value: Int, date: LocalDate = day) = (0..47).forEach { i ->
        val at = at(i / 2, i % 2 * 30, date)
        val row = ContentValues().apply { listOf("ts" to at, "tz" to offset(at), of to value).forEach { (k, v) -> put(k, v.toLong()) } }
        app.features.health.store.writableDatabase.insertWithOnConflict("minutes", null, row, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun kept(kind: BandAlertKind, from: Long, minutes: Number = 10, limit: Int? = null, vararg values: Int) = app.features.health.store.putAlerts(
        listOf(BandAlert(kind, from, from + (minutes.toDouble() * 60).toLong(), limit, values.mapIndexed { i, v -> AlertReading(from + i * 60L, v) })), offset(from), band = 1,
    )

    private fun show(metric: Metric = Metric.HEART_RATE, period: Period = Period.DAY, date: LocalDate = day, language: String = "pt-rBR") {
        // As wide as a Galaxy S25+, which is narrower than most.
        open(language, height = 5200, width = 384)
        go(Route.MetricDetail(metric, date, period))
    }

    private fun says(text: String) = assertTrue("no text is '$text': ${texts().distinct().take(80)}", await { texts().any { it == text } })

    private fun inOrder(vararg wanted: String) = assertEquals(wanted.toList(), texts().filter { it in wanted }.distinct())

    @Test
    fun `a pulse beyond its limit says when, the limit and how far it went`() {
        measured("hr", 70)
        // Two pieces of one episode, and the other alert earlier in the day.
        kept(BandAlertKind.HIGH_HEART_RATE, at(14), 10, 100, 104, 125, 118)
        kept(BandAlertKind.HIGH_HEART_RATE, at(14, 15), 10, 100, 109, 121)
        kept(BandAlertKind.LOW_HEART_RATE, at(3, 5), 12, 40, 39, 38)
        show()
        says("Fora do limite")
        says("14:00 – 14:25 · limite de 100 bpm")
        says("até 125 bpm")
        says("03:05 – 03:17 · limite de 40 bpm")
        says("até 38 bpm")
        inOrder("Ao longo do dia", "Fora do limite", "Frequência baixa", "Frequência alta")
        assertEquals(listOf("14:00 – 14:25 ·", "limite de 100 bpm"), lines("14:00 – 14:25 · limite de 100 bpm"))
        explain("Fora do limite")
        assertSees("só guarda isto enquanto o alerta está ligado")
        assertSees("10 minutos seguidos")
        assertGone("Não é um diagnóstico")
    }

    @Test
    fun `a day like any other has no such part`() {
        measured("hr", 70)
        kept(BandAlertKind.HIGH_HEART_RATE, at(23, 50, day.minusDays(1)), 40, 100, 120)
        kept(BandAlertKind.HIGH_HEART_RATE, at(0, 0, day.plusDays(1)), 40, 100, 120)
        kept(BandAlertKind.LOW_SPO2, at(14), 10, 90, 85)
        show()
        says("Ao longo do dia")
        assertGone("Fora do limite")
        assertGone("Ritmo irregular")
        measured("hr", 70, day.minusDays(14))
        go(Route.MetricDetail(Metric.HEART_RATE, day.minusDays(14), Period.WEEK))
        says("Por dia")
        assertGone("Fora do limite")
        assertGone("Ritmo irregular")
    }

    @Test
    fun `low oxygen is on the page of the oxygen`() {
        measured("spo2", 97)
        kept(BandAlertKind.LOW_SPO2, at(14), 25, 90, 88, 84, 87)
        kept(BandAlertKind.HIGH_HEART_RATE, at(16), 10, 100, 120)
        show(Metric.SPO2)
        says("Saturação baixa")
        says("14:00 – 14:25 · limite de 90%")
        says("até 84%")
        assertGone("Frequência alta")
        explain("Fora do limite")
        assertSees("fora do sono")
    }

    @Test
    fun `high stress is on the page of the stress`() {
        measured("stress", 30)
        kept(BandAlertKind.HIGH_STRESS, at(14), 8, 80, 84, 92, 81)
        show(Metric.STRESS)
        says("Estresse alto")
        says("14:00 – 14:08 · limite de 80")
        says("até 92")
        inOrder("Ao longo do dia", "Fora do limite", "Tempo em cada nível de estresse")
        explain("Fora do limite")
        assertSees("três medições")
        go(Route.MetricDetail(Metric.STRESS, day, Period.WEEK))
        assertSees("Estresse alto · 14:00 – 14:08")
        inOrder("Por dia", "Fora do limite", "Dia a dia")
    }

    @Test
    fun `an irregular rhythm comes before the chart, says how long it took, and is no diagnosis`() {
        measured("hr", 70)
        kept(BandAlertKind.IRREGULAR_RHYTHM, at(14, 2), 18)
        kept(BandAlertKind.HIGH_HEART_RATE, at(16), 10, 100, 120)
        show()
        says("14:02 – 14:20")
        says("18 min")
        assertSees("Não é um diagnóstico")
        assertSees("procure ajuda")
        inOrder("Ritmo irregular", "Ao longo do dia", "Fora do limite")
        explain("Ritmo irregular")
        assertSees("Movimento e batidas fora de hora")
    }

    @Test
    fun `what the band did not tell is left out`() {
        measured("hr", 70)
        // The first version of its file has no limit, and an end before the start is no end.
        kept(BandAlertKind.HIGH_HEART_RATE, at(10), 10, null, 120)
        kept(BandAlertKind.HIGH_HEART_RATE, at(16), 0, 100, 131)
        kept(BandAlertKind.IRREGULAR_RHYTHM, at(20), 0)
        kept(BandAlertKind.IRREGULAR_RHYTHM, at(22), 0.75)
        show()
        says("10:00 – 10:10")
        says("16:00 · limite de 100 bpm")
        says("20:00")
        says("1 min")
        assertGone("0 min")
    }

    @Test
    fun `a day known only by what the band noticed is not empty`() {
        kept(BandAlertKind.HIGH_HEART_RATE, at(14), 10, 100, 120)
        show()
        says("até 120 bpm")
        assertGone("Sem registros neste dia")
        dropScreen()
        kept(BandAlertKind.LOW_SPO2, at(14), 25, 90, 84)
        show(Metric.SPO2)
        says("até 84%")
        assertGone("Sem registros neste dia")
        dropScreen()
        kept(BandAlertKind.HIGH_STRESS, at(14), 8, 80, 92)
        show(Metric.STRESS)
        says("até 92")
        assertGone("Sem registros neste dia")
        dropScreen()
        kept(BandAlertKind.IRREGULAR_RHYTHM, at(20, 0, day.minusDays(1)), 18)
        show(date = day.minusDays(1))
        says("18 min")
        assertGone("Sem registros neste dia")
        dropScreen()
        show(date = day.minusDays(2))
        says("Sem registros neste dia")
        assertGone("Fora do limite")
    }

    @Test
    fun `many of one day take one line until it is opened`() {
        measured("hr", 70)
        for (hour in 9..13) kept(BandAlertKind.HIGH_HEART_RATE, at(hour), 10, 100, 100 + hour)
        show()
        says("13:00 – 13:10 · limite de 100 bpm")
        assertEquals(5, texts().count { it == "Frequência alta" })
        dropScreen()
        kept(BandAlertKind.HIGH_HEART_RATE, at(14), 10, 100, 114)
        show()
        assertSees("6 vezes")
        assertGone("Frequência alta")
        tap("Fora do limite")
        says("14:00 – 14:10 · limite de 100 bpm")
        assertEquals(6, texts().count { it == "Frequência alta" })
    }

    @Test
    fun `a week has a line for each day and kind, which opens the day`() {
        val first = Period.WEEK.startOf(day)
        (0L..6L).forEach { measured("hr", 70, first.plusDays(it)) }
        val monday = first.plusDays(1)
        kept(BandAlertKind.HIGH_HEART_RATE, at(14, 2, monday), 10, 100, 120)
        kept(BandAlertKind.HIGH_HEART_RATE, at(18, 0, monday), 10, 100, 131)
        kept(BandAlertKind.LOW_HEART_RATE, at(4, 0, first.plusDays(3)), 12, 40, 37)
        kept(BandAlertKind.HIGH_HEART_RATE, at(9, 0, first.plusDays(3)), 10, 100, 119)
        kept(BandAlertKind.IRREGULAR_RHYTHM, at(20, 0, monday), 18)
        // Into the day after: all of it is told on the day it began.
        kept(BandAlertKind.IRREGULAR_RHYTHM, at(23, 50, monday), 20)
        show(period = Period.WEEK)
        assertSees("Frequência alta · 2 vezes")
        assertSees("até 131 bpm")
        assertSees("Frequência baixa · 04:00 – 04:12")
        assertSees("até 37 bpm")
        assertSees("38 min")
        assertSees("Não é um diagnóstico")
        inOrder("Ritmo irregular", "Por dia", "Fora do limite", "Dia a dia")
        val rows = listOf("Frequência alta · 2 vezes", "Frequência alta · 09:00 – 09:10", "Frequência baixa · 04:00 – 04:12")
        assertEquals(rows, texts().mapNotNull { text -> rows.firstOrNull { it in text } })
        tap("Frequência baixa · 04:00 – 04:12")
        says("04:00 – 04:12 · limite de 40 bpm")
        assertGone("Dia a dia")
    }

    @Test
    fun `a month says on how many days there were any`() {
        val first = LocalDate.now().minusMonths(1).withDayOfMonth(1)
        measured("spo2", 97, first)
        for (i in 0L..5L) kept(BandAlertKind.LOW_SPO2, at(14, 0, first.plusDays(2 * i)), 25, 90, 88)
        kept(BandAlertKind.LOW_SPO2, at(20, 0, first), 25, 90, 82)
        show(Metric.SPO2, Period.MONTH, first)
        assertSees("7 vezes em 6 dias")
        assertGone("Saturação baixa")
        tap("Fora do limite")
        assertSees("Saturação baixa · 2 vezes")
        assertSees("até 82%")
        dropScreen()
        // Two kinds on one day are two lines, and still one day.
        measured("hr", 70, first)
        for (i in 0L..5L) kept(BandAlertKind.HIGH_HEART_RATE, at(14, 0, first.plusDays(2 * i)), 10, 100, 120)
        kept(BandAlertKind.LOW_HEART_RATE, at(4, 0, first), 10, 40, 38)
        show(Metric.HEART_RATE, Period.MONTH, first)
        assertSees("7 vezes em 6 dias")
    }

    @Test
    fun `a week known only by what the band noticed is not empty`() {
        kept(BandAlertKind.HIGH_STRESS, at(14), 8, 80, 92)
        kept(BandAlertKind.LOW_SPO2, at(15), 25, 90, 84)
        kept(BandAlertKind.LOW_HEART_RATE, at(3), 12, 40, 37)
        val told = mapOf(Metric.STRESS to "Estresse alto · 14:00 – 14:08", Metric.SPO2 to "Saturação baixa · 15:00 – 15:25", Metric.HEART_RATE to "Frequência baixa · 03:00 – 03:12")
        show(Metric.STRESS, Period.WEEK)
        told.forEach { (metric, line) ->
            go(Route.MetricDetail(metric, day, Period.WEEK))
            assertSees(line)
            assertGone("Sem registros nesta semana")
        }
    }

    /** The lines of Hoje about it. One that can be tapped reads its title and what it says as one text. */
    private fun rows() = texts().filter { it.startsWith("Ritmo irregular") }

    @Test
    fun `Hoje says when the rhythm of the day it shows was irregular, and opens that day`() {
        val yesterday = LocalDate.now().minusDays(1)
        measured("hr", 70, yesterday)
        kept(BandAlertKind.IRREGULAR_RHYTHM, at(14, 2, yesterday), 18)
        kept(BandAlertKind.HIGH_HEART_RATE, at(16, 0, yesterday), 10, 100, 120)
        open(height = 5200, width = 384)
        assertSees("Em detalhe")
        assertGone("Ritmo irregular")
        tap("Dia anterior")
        assertSees("Ritmo irregular")
        assertTrue("${rows()}", "14:02 – 14:20" in rows().single())
        // The others are on the page of what they measure.
        assertGone("Frequência alta")
        assertGone("Fora do limite")
        // Before everything else about the day: nobody should have to look for it.
        val story = texts().indexOfFirst { it == "Nada foi lido nesse dia" }
        assertTrue("${texts()}", texts().indexOf(rows().single()) in 0..<story)
        tap("Ritmo irregular")
        says("18 min")
        says("Ao longo do dia")
        assertSees("Não é um diagnóstico")
    }

    @Test
    fun `Hoje says how many times, and follows what the band sends`() {
        val today = LocalDate.now()
        open(height = 5200, width = 384)
        assertSees("Em detalhe")
        assertGone("Ritmo irregular")
        kept(BandAlertKind.IRREGULAR_RHYTHM, at(0, 5, today), 10)
        app.features.health.store.notifyChanged()
        assertSees("Ritmo irregular")
        assertTrue("${rows()}", "00:05 – 00:15" in rows().single())
        kept(BandAlertKind.IRREGULAR_RHYTHM, at(0, 40, today), 10)
        app.features.health.store.notifyChanged()
        assertSees("2 vezes")
        assertTrue("${rows()}", "2 vezes" in rows().single())
        assertGone("00:05 – 00:15")
    }

    @Test
    fun `the classic Hoje says it too, once`() {
        val yesterday = LocalDate.now().minusDays(1)
        measured("hr", 70, yesterday)
        kept(BandAlertKind.IRREGULAR_RHYTHM, at(14, 2, yesterday), 18)
        open(height = 5200, width = 384)
        runBlocking { app.features.update { it.copy(todayClassic = true) } }
        assertSees("Escolher cartões do resumo")
        assertSees("Metas do dia")
        assertGone("Ritmo irregular")
        // The week's strip: the letter and the number of each day.
        tap("${yesterday.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.forLanguageTag("pt-BR"))} ${yesterday.dayOfMonth}")
        assertSees("Ritmo irregular")
        assertTrue("${rows()}", "14:02 – 14:20" in rows().single())
        tap("Ritmo irregular")
        says("18 min")
        assertSees("Não é um diagnóstico")
        runBlocking { app.features.update { it.copy(todayClassic = false) } }
    }
}
