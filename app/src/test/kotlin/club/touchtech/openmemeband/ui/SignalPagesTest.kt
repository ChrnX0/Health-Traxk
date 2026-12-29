package club.touchtech.openmemeband.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.putAlerts
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.AlertReading
import club.touchtech.openmemeband.protocol.activity.BandAlert
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** The pages of the pulse and of the oxygen hold what a night gave against what was usual that morning, as Hoje and the discoveries do. */
class SignalPagesTest : InTheMorning() {
    private val today get() = LocalDate.now()

    /** The first day of the week before this one. */
    private val week: LocalDate get() = Period.WEEK.startOf(today).minusWeeks(1)

    /** The night that ended [back] days ago and the day after it: [bpm] at rest, and [oxygen] asleep. */
    private fun day(back: Long, bpm: Int = 50 + (back % 5).toInt(), oxygen: Int = 95 + (back % 3).toInt()) {
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds
        val (start, end) = at("23:00", back) to at("06:00", back)
        store.putSleep(HealthStore.Sleep(start, end, offset, 0, 420, 0, 0, null, 55, oxygen, false), listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "night$start")
        store.putSummary(DailySummary(at("00:00", back), offset, restingHr = bpm, avgHr = 70, minHr = 48, maxHr = 120, avgSpo2 = 96, minSpo2 = 93), Instant.now().epochSecond)
        store.notifyChanged()
    }

    private fun day(date: LocalDate, bpm: Int = 52, oxygen: Int = 96) = day(ChronoUnit.DAYS.between(date, today), bpm, oxygen)

    /** What the discoveries say is usual of [signal], as "49 a 55 bpm". */
    private fun usual(signal: String): String {
        go(Route.Discoveries)
        return said("$signal: ", "seu normal: ").substringAfter("seu normal: ").also { back() }
    }

    /** [line] is written on the page as it stands, and not only told to who can't see the chart. */
    private fun assertWritten(line: String) = assertTrue("'$line' is not written: ${texts()}", await { line in texts() })

    /** What the chart called [name] says of each of its days, without their dates. */
    private fun days(name: String) = tips(name).map { it.substringAfter(" · ").removeSuffix(" ›") }

    @Test
    fun `the resting pulse of a day is held against what was usual that morning`() {
        for (back in 0L..20) day(back)
        day(0, bpm = 66)
        open()
        val usual = usual("Frequência em repouso")
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertWritten("Acima do seu normal: $usual")
        tap("Dia anterior")
        assertSees("No seu normal: ")
        assertGone("Acima do seu normal")
    }

    @Test
    fun `with the weeks before it drawn, and the days that don't count told apart`() {
        for (back in 0L..20) day(back)
        SleepDiaryStore.save(app, today.toEpochDay() - 3, SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        open()
        go(Route.MetricDetail(Metric.HEART_RATE))
        val chart = said("Frequência em repouso: ", "seu normal")
        assertEquals("Frequência em repouso: 50 bpm", chart.substringBefore(". "))
        assertEquals(listOf("50 bpm", "51 bpm", "53 bpm · não conta"), listOf(0, 1, 3).map { back -> touched(chart, (20.5f - back) / 21)?.substringAfter(" · ") })
        explain("Frequência em repouso")
        assertSees("A faixa de cada dia vem das 6 semanas antes dele, sem os dias que você marcou como atípicos.")
        assertSees("Os pontos vazados são noites que não contam para a faixa.")
    }

    @Test
    fun `until enough nights are known the page of the pulse says how many are missing`() {
        for (back in 0L..4) day(back)
        open()
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertSees("Faltam 3 noites para saber seu normal")
        tap("Semana")
        assertSees("Por dia")
        assertGone("seu normal")
        assertGone("Frequência em repouso, dia a dia")
    }

    @Test
    fun `a week tells on how many of its days the resting pulse was out of the usual, and which they were`() {
        for (back in 0L..45) day(back)
        day(week.plusDays(2), bpm = 66)
        day(week.plusDays(5), bpm = 40)
        for (i in listOf(0L, 1, 3, 4, 6)) day(week.plusDays(i))
        open()
        go(Route.MetricDetail(Metric.HEART_RATE, period = Period.WEEK))
        tap("Semana anterior")
        assertSees("Fora do seu normal em 2 de 7 dias")
        val within = "52 bpm · No seu normal"
        assertEquals(listOf(within, within, "66 bpm · Acima do seu normal", within, within, "40 bpm · Abaixo do seu normal", within), days("Frequência em repouso, dia a dia"))
        assertEquals("the days out, in the colour that says so", 2, spots("Frequência em repouso, dia a dia", colour("Fora do seu normal em 2 de 7 dias")))
        day(week.plusDays(3), bpm = 65)
        assertSees("Fora do seu normal em 3 de 7 dias")
    }

    /** At how many places across the chart called [name] something is drawn in [colour]. */
    private fun spots(name: String, colour: Color): Int = picture(name).let { p ->
        val across = List(p.width) { x -> (0 until p.height).any { y -> p.getPixel(x, y) == colour.toArgb() } }
        across.indices.count { across[it] && !across.getOrElse(it - 1) { false } }
    }

    @Test
    fun `an ordinary month says that every day of it was usual`() {
        val first = Period.MONTH.startOf(today).minusMonths(1)
        for (back in 0L..ChronoUnit.DAYS.between(first.minusDays(10), today)) day(back)
        open()
        go(Route.MetricDetail(Metric.HEART_RATE, period = Period.MONTH))
        tap("Mês anterior")
        assertSees("No seu normal em ${first.lengthOfMonth()} de ${first.lengthOfMonth()} dias")
    }

    /** With nothing read near its last day, only the nights before the month say what was usual on its first ones. */
    @Test
    fun `the first days of a month are held against the nights before it`() {
        val first = Period.MONTH.startOf(today).minusMonths(1)
        for (before in 17L..36) day(ChronoUnit.DAYS.between(first, today) + before)
        for (i in 0L..2) day(first.plusDays(i))
        open()
        go(Route.MetricDetail(Metric.HEART_RATE, period = Period.MONTH))
        tap("Mês anterior")
        assertSees("No seu normal em 3 de 3 dias")
    }

    @Test
    fun `marking the days of an illness brings the usual back on the open week`() {
        for (back in 0L..45) day(back)
        for (i in 3L..12) day(week.minusDays(i), bpm = 68)
        for (i in 0L..6) day(week.plusDays(i))
        day(week.plusDays(4), bpm = 60)
        open()
        go(Route.MetricDetail(Metric.HEART_RATE, period = Period.WEEK))
        tap("Semana anterior")
        assertSees("No seu normal em 7 de 7 dias")
        for (i in 3L..12) SleepDiaryStore.save(app, week.minusDays(i).toEpochDay(), SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        assertSees("Fora do seu normal em 1 de 7 dias")
    }

    @Test
    fun `the oxygen of the night is held against what was usual, by the day and by the week`() {
        for (back in 0L..45) day(back)
        for (i in 0L..6) day(week.plusDays(i))
        day(week.plusDays(1), oxygen = 88)
        day(0, oxygen = 87)
        store.putMinutes(ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds, listOf("01:00" to 88, "02:00" to 86, "03:00" to 95, "08:00" to 84).map { (at, read) -> MinuteSample(at(at), spo2 = read) })
        open()
        val usual = usual("Oxigênio no sangue")
        go(Route.MetricDetail(Metric.SPO2))
        assertWritten("Abaixo do seu normal: $usual")
        assertEquals("Durante o sono: 87%", said("Durante o sono: ", "seu normal").substringBefore(". "))
        assertSees("No trecho do sono neste dia, abaixo de 93%: 2 de 3 leituras.")
        explain("Durante o sono")
        assertSees("O número é a média registrada para a noite inteira.")
        tap("Semana")
        tap("Semana anterior")
        assertSees("Fora do seu normal em 1 de 7 dias")
        assertEquals("88% · Abaixo do seu normal", days("Durante o sono, dia a dia")[1])
    }

    /** What Mi Fitness exports of a day can be this alone, and Hoje shows it. */
    @Test
    fun `a day of which only the resting pulse is known tells it`() {
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds
        for (back in 0L..20) store.putSummary(DailySummary(at("00:00", back), offset, restingHr = 50 + (back % 5).toInt()), Instant.now().epochSecond)
        open()
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertWritten("50 bpm em repouso")
        assertSees("Só o resumo deste dia chegou")
        assertSees("No seu normal: ")
        assertGone("Sem registros neste dia")
        assertGone("—")
        tap("Semana")
        assertSees("média de bpm em repouso")
    }

    /** The sleep that ended on [date], of which only its [oxygen] is known. */
    private fun oxygenOnly(date: LocalDate, oxygen: Int, nap: Boolean = false) {
        val back = ChronoUnit.DAYS.between(date, today)
        val (start, end) = if (nap) at("08:00", back) to at("08:30", back) else at("23:00", back) to at("06:00", back)
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds
        store.putSleep(HealthStore.Sleep(start, end, offset, 0, ((end - start) / 60).toInt(), 0, 0, null, null, oxygen, nap), listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "sleep$start")
    }

    /** Hoje and Sono told the oxygen of such a night, and the page of the oxygen said that there was no record. */
    @Test
    fun `a night whose oxygen is all there is of it tells it, on its day and in its week`() {
        for (back in 0L..20) oxygenOnly(today.minusDays(back), 95 + (back % 3).toInt())
        open()
        go(Route.MetricDetail(Metric.SPO2))
        said("Durante o sono: 95%", "No seu normal: ")
        assertGone("Sem registros neste dia")
        store.putAlerts(listOf(BandAlert(BandAlertKind.LOW_SPO2, at("02:00"), at("02:10"), 90, listOf(AlertReading(at("02:00"), 85)))), ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds, band = 1)
        store.notifyChanged()
        assertSees("Fora do limite")
        tap("Semana")
        assertSees("Fora do limite")
        assertSees("Média das noites: ")
        assertSees("No seu normal em ")
        assertGone("Sem registros nesta semana")
    }

    @Test
    fun `and so does a nap`() {
        oxygenOnly(today, 93, nap = true)
        open()
        go(Route.MetricDetail(Metric.SPO2))
        assertSees("Média registrada: 93%")
        assertGone("Sem registros neste dia")
        tap("Dia anterior")
        assertSees("Sem registros neste dia")
    }

    @Test
    fun `the oxygen asleep of a week has its average before anything is known of what is usual`() {
        for ((i, oxygen) in listOf(94, 96, 98).withIndex()) oxygenOnly(week.plusDays(i.toLong()), oxygen)
        open()
        go(Route.MetricDetail(Metric.SPO2, week, Period.WEEK))
        assertWritten("Média das noites: 96%")
        assertEquals(listOf("94%", "96%", "98%") + List(4) { "Sem registro" }, days("Durante o sono, dia a dia"))
        assertGone("eu normal")
        explain("Durante o sono")
        assertSees("O número é a média registrada para a noite inteira.")
        assertGone("A faixa de cada dia")
        assertGone("O normal de uma média")
        tap("Semana anterior")
        assertSees("Sem registros nesta semana")
    }

    /** A page reads its days before their nights. */
    @Test
    fun `while the nights are being read, nobody says that there is no oxygen`() {
        for (back in 0L..20) oxygenOnly(today.minusDays(back), 95 + (back % 3).toInt())
        open()
        // Hoje has already read what was usual this morning, and nobody that of the day before.
        for ((period, nothing) in listOf(Period.DAY to "Sem registros neste dia", Period.WEEK to "Sem registros nesta semana")) {
            // The reader of the nights asks the diary which ones are marked, and waits as long as an answer is being changed.
            SleepDiaryStore.update(app, 0) { answer ->
                go(Route.MetricDetail(Metric.SPO2, if (period == Period.DAY) today.minusDays(1) else week, period))
                assertSees("Oxigênio no sangue")
                assertTrue("$period: ${texts()}", texts().none { nothing in it || "eu normal" in it })
                answer
            }
            assertSees("No seu normal")
            back()
        }
    }

    @Test
    fun `a day with no night says nothing of what is usual`() {
        for (back in 1L..20) day(back)
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds
        store.putSummary(DailySummary(at("00:00"), offset, avgHr = 70, minHr = 48, maxHr = 120, avgSpo2 = 96, minSpo2 = 93), Instant.now().epochSecond)
        open()
        for (metric in listOf(Metric.HEART_RATE, Metric.SPO2)) {
            go(Route.MetricDetail(metric))
            assertGone("seu normal")
            tap("Dia anterior")
            assertSees("No seu normal: ")
            // The day looked at stays for the next page.
            tap("Próximo dia")
            back()
        }
    }
}
