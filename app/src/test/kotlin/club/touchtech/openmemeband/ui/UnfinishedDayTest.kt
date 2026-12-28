package club.touchtech.openmemeband.ui

import android.content.ContentValues
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.Period.Companion.firstDayOfWeek
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.TimeZone

/** Today beside the days that are over: what adds up through a day is still half of it, and an average doesn't take that for a whole day. */
class UnfinishedDayTest : InTheMorning() {
    private val today get() = LocalDate.now()

    /** The day [back] days ago, as its summary has it. */
    private fun day(back: Long, steps: Int, load: Int? = null, vitality: Int? = null, resting: Int? = null, kcal: Int? = null) {
        val row = ContentValues().apply {
            put("ts", today.minusDays(back).atStartOfDay(ZoneId.systemDefault()).toEpochSecond())
            put("tz", ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds)
            put("steps", steps)
            load?.let { put("load_day", it) }
            vitality?.let { put("vitality_total", it) }
            resting?.let { put("resting_hr", it) }
            kcal?.let { put("active_kcal", it) }
            put("updated_at", at("08:00", back))
        }
        store.writableDatabase.insertOrThrow("summaries", null, row)
    }

    private fun look() = open(height = 7000, width = 384)

    // --- the report for the doctor ---

    private fun report(): String {
        look()
        tap("Todas")
        tap("Relatório de saúde em PDF")
        tap("Leituras diárias")
        tap("Revisar relatório")
        return reviewedReport()
    }

    @Test
    fun `the report's average of steps is of the days that are over`() {
        day(0, steps = 1_000, resting = 50)
        day(1, steps = 10_000, resting = 60)
        day(2, steps = 8_000, resting = 58)
        val report = report()
        assertTrue(report, "Passos: média 9.000, de 8.000 a 10.000, em 2 de 7 dias.\nA conta dos passos não inclui hoje, que ainda não acabou." in report)
        assertTrue("today has its line all the same: $report", "Passos 1.000" in report)
        assertTrue("last night's resting pulse is whole already: $report", "Frequência em repouso: média 56, de 50 a 60, em 3 de 7 dias.\n" in report)
    }

    @Test
    fun `a report with nothing but today has its steps`() {
        day(0, steps = 1_000)
        val report = report()
        assertTrue(report, "Passos: média 1.000, de 1.000 a 1.000, em 1 de 7 dias." in report)
        assertFalse(report, "não inclui hoje" in report)
        // Going back to the choices, it can be asked for again.
        tap("Editar")
        assertGone("Revise antes de compartilhar")
        tap("Revisar relatório")
        assertSees("Revise antes de compartilhar")
    }

    // --- Histórico ---

    /**
     * The chart of these three months' card called [title]: the whole card, when a tap opens it, or the part of it that comes after its name.
     * The three months before have the same cards, ready beside these.
     */
    private fun chartOf(title: String): SemanticsNode? = nodes().dropWhile { "Estas 13 semanas" !in words(it) }.dropWhile { !words(it).startsWith(title) }
        .firstOrNull { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty().isNotEmpty() }

    /** What the last bar of that chart says to a screen reader, which starts there when it goes back with nothing picked yet. */
    private fun lastBar(title: String): String {
        assertTrue("no chart in '$title': ${texts().distinct().take(80)}", await { chartOf(title) != null })
        chartOf(title)!!.config[SemanticsActions.CustomActions].first { it.label == app.getString(R.string.chart_previous_value) }.action()
        fun said() = chartOf(title)?.config?.getOrNull(SemanticsProperties.StateDescription)
        await { said() != null }
        return said().orEmpty().replace('\u00a0', ' ')
    }

    @Test
    fun `this week's bar in three months is the average of its days that are over`() {
        for (back in 1L..100) day(back, steps = 8_000, load = 90, vitality = 70)
        day(0, steps = 1_000, load = 10, vitality = 70)
        look()
        go(Tab.TRENDS)
        tap("Trimestre")
        // On the first day of a week there is no other day to go by.
        val alone = today.dayOfWeek == firstDayOfWeek()
        val steps = lastBar("Passos")
        assertTrue(steps, steps.endsWith(if (alone) "média de 1.000 por dia" else "média de 8.000 por dia"))
        val load = lastBar("Carga de treino")
        assertTrue(load, load.endsWith(if (alone) "média de 10 por dia" else "média de 90 por dia"))
        assertSees("Barras: a média por dia de cada semana")
        assertSees("Barras: o total de 7 dias, na média de cada semana")
        assertGone("Barras: a carga de cada dia")
        assertGone("Barras: o total de 7 dias em cada dia")
        tap("Mês")
        assertSees("Barras: a carga de cada dia")
        assertSees("Barras: o total de 7 dias em cada dia")
    }

    /** "Average of full days" left it to the reader which days those were. */
    @Test
    fun `an average without today says so`() {
        for (back in 0L..20) day(back, steps = 8_000)
        look()
        go(Tab.TRENDS)
        tap("Trimestre")
        assertExactly("média sem hoje")
        go(Route.MetricDetail(Metric.STEPS, today, Period.MONTH))
        assertExactly(if (today.dayOfMonth == 1) "Média por dia" else "Média sem hoje")
    }

    @Test
    fun `today without a reading yet is not a day without data`() {
        val over = today.dayOfMonth - 1
        // All of the month's days that are over but one, when there are enough of them.
        (1L..over).filter { over < 3 || it != 2L }.forEach { day(it, steps = 8_000) }
        look()
        go(Route.MetricDetail(Metric.STEPS, today, Period.MONTH))
        when {
            over == 0 -> assertGone("Dias com leitura")
            over < 3 -> assertUnder("Dias com leitura", "$over de $over.")
            else -> assertUnder("Dias com leitura", "${over - 1} de $over.")
        }
    }

    @Test
    fun `today counts from its first reading on`() {
        val over = today.dayOfMonth - 1
        (0L..over).forEach { day(it, steps = 1_000) }
        look()
        go(Route.MetricDetail(Metric.STEPS, today, Period.MONTH))
        assertUnder("Dias com leitura", "${over + 1} de ${over + 1}.")
    }

    // --- goals ---

    private fun days(n: Int) = if (n == 1) "1 dia" else "$n dias"

    /** Every page that says on how many days a goal was met, after a hundred days that met theirs. With [met], today's is met too. */
    private fun assertTallies(met: Boolean) {
        for (back in 1L..100) day(back, steps = 9_000, kcal = 700)
        day(0, steps = if (met) 8_500 else 1_000, kcal = if (met) 650 else 80)
        val more = if (met) 1 else 0
        fun tally(over: Int) = (over + more).let { if (it == 0) "0 de 1 dia" else "$it de ${days(it)}" }
        val week = Math.floorMod(today.dayOfWeek.value - firstDayOfWeek().value, 7)
        look()
        go(Tab.TRENDS)
        tap("Trimestre")
        assertSees("Meta atingida em ${tally(84 + week)}")
        assertSees("Calorias: meta atingida em ${tally(84 + week)}")
        for (metric in listOf(Metric.STEPS, Metric.CALORIES)) {
            go(Route.MetricDetail(metric))
            assertSees("Meta atingida em ${tally(week)}")
            go(Route.MetricDetail(metric, today, Period.MONTH))
            assertEquals(tally(today.dayOfMonth - 1), under("Meta atingida"))
        }
    }

    @Test
    fun `a goal still ahead today is not a day without it`() = assertTallies(met = false)

    @Test
    fun `today counts once its goal is met`() = assertTallies(met = true)

    @Test
    fun `the nights of a week that met their goal are counted as nights`() {
        val first = today.with(TemporalAdjusters.previousOrSame(firstDayOfWeek())).minusWeeks(1)
        fun back(day: Long) = ChronoUnit.DAYS.between(first.plusDays(day), today)
        night(back(2), "22:00" to "07:00")
        night(back(3), "01:00" to "07:00")
        look()
        go(Route.Sleep(first.plusDays(3), Period.WEEK))
        assertEquals("1 de 2 noites", under("Meta atingida"))
    }

    // --- what another app counted ---

    private fun fromAnotherApp(kind: String, back: Long, value: Double) = store.putExternal(
        listOf(ExternalRow("$kind-$back", kind, at("07:00", back), at("08:00", back), tz = null, value = value, app = "com.example")), 1,
    )

    private fun figures(average: String) = listOf(average, "Menor", "Maior").map(::under)

    @Test
    fun `another app's day that isn't over is neither its lowest nor in its average`() {
        fromAnotherApp("steps", 0, 500.0)
        fromAnotherApp("steps", 1, 10_000.0)
        fromAnotherApp("steps", 2, 8_000.0)
        look()
        go(Route.OtherAppMetric("steps"))
        for (range in listOf("30 dias", "90 dias", "1 ano")) {
            tap(range)
            assertEquals(range, listOf("9.000", "8.000", "10.000"), figures("Média por dia"))
            assertSees("Hoje fica fora da média e do menor, porque ainda não acabou.")
        }
        assertEquals("the week that today is in", "9.000", texts()[texts().indexOf("Por semana") + 1].substringAfterLast(" "))
    }

    @Test
    fun `a day that isn't over can already be the highest`() {
        fromAnotherApp("water", 0, 3_000.0)
        fromAnotherApp("water", 1, 1_500.0)
        fromAnotherApp("water", 2, 2_500.0)
        look()
        go(Route.OtherAppMetric("water"))
        assertEquals(listOf("2.000 ml", "1.500 ml", "3.000 ml"), figures("Média por dia"))
    }

    @Test
    fun `another app's first day is all there is`() {
        fromAnotherApp("steps", 0, 500.0)
        look()
        go(Route.OtherAppMetric("steps"))
        assertEquals(listOf("500", "500", "500"), figures("Média por dia"))
        assertFalse("${texts()}", sees("Hoje fica fora"))
    }

    @Test
    fun `last night and this morning's workout from another app are over`() {
        for (kind in listOf("sleep", "exercise")) {
            fromAnotherApp(kind, 0, 360.0)
            fromAnotherApp(kind, 1, 480.0)
        }
        look()
        for (kind in listOf("sleep", "exercise")) {
            go(Route.OtherAppMetric(kind))
            assertEquals(kind, listOf("7h 00m", "6h 00m", "8h 00m"), figures("Média por dia"))
            assertFalse("$kind: ${texts()}", sees("Hoje fica fora"))
            back()
        }
    }

    @Test
    fun `a year has the highest and the lowest day that its last month has`() {
        fromAnotherApp("lean_mass", 10, 82.0)
        fromAnotherApp("lean_mass", 9, 80.0)
        fromAnotherApp("lean_mass", 1, 79.0)
        fromAnotherApp("lean_mass", 0, 81.0)
        look()
        go(Route.OtherAppMetric("lean_mass"))
        fun said() = figures("Média") + texts().single { " desde " in it }
        val month = said()
        assertEquals(listOf("80,5 kg", "79,0 kg", "82,0 kg"), month.take(3))
        tap("1 ano")
        assertEquals(month, said())
    }

    // --- how much of today was measured ---

    @Test
    fun `nothing is missing yet from the hour that has just begun`() {
        // Five past nine whenever this runs: one that ends in the middle of the test has a reading missing.
        val now = OffsetDateTime.now()
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofTotalSeconds(now.offset.totalSeconds + (5 - now.minute) * 60)))
        app.features.onClockChanged()
        store.putMinutes(0, (0..8).map { MinuteSample(at("0$it:30"), steps = 20, heartRate = 60, spo2 = 96) })
        look()
        go(Route.MetricDetail(Metric.SPO2))
        assertSees("Bem medido: 100% coberto")
        assertSees("9 leituras em 9 de 9 horas")
        back()
        go(Route.MetricDetail(Metric.STEPS))
        assertUnder("Horas com leitura", "9 de 9.")
    }

    @Test
    fun `the hours still to come don't make the readings of a morning sparse`() {
        clockReads(6)
        store.putMinutes(0, (0 until 36).map { MinuteSample(at("0${it / 6}:${it % 6}0"), heartRate = 60) })
        look()
        go(Route.MetricDetail(Metric.HEART_RATE))
        tap("Sobre estas leituras")
        assertSees("Leituras bem distribuídas pelo dia")
    }

    @Test
    fun `oxygen read once an hour isn't sparse where the same card calls it well measured`() {
        store.putMinutes(0, (0..8).map { MinuteSample(at("0$it:30"), spo2 = 96) })
        look()
        go(Route.MetricDetail(Metric.SPO2))
        assertSees("Bem medido:")
        tap("Sobre estas leituras")
        assertSees("Leituras bem distribuídas pelo dia")
        assertFalse(texts().any { "Horas com poucas leituras" in it })
    }
}
