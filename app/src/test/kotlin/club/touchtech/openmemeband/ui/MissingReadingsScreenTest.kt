package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.bandNumber
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putUsage
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.features.UsageRecord.Line
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.ShortDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Why a piece of the day has no readings, by the band's own notes: on the page of each measure, in the day told by Hoje and for a night without sleep. */
class MissingReadingsScreenTest : RealUse() {
    @After
    fun bandAway() = band.disconnect()

    private val store get() = app.features.health.store
    private val today get() = LocalDate.now()

    /** A day that is over, and so are those around it. */
    private val day get() = today.minusDays(8)

    private fun at(hour: Int, minute: Int = 0, date: LocalDate = day) = date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond() + (hour * 60 + minute) * 60L

    private fun putOn(at: Long) = Line(1, "17", at, 0, "")

    private fun takenOff(at: Long) = Line(1, "18", at, 0, "")

    private fun charged(from: Long, until: Long, start: Int, end: Int) = Line(3, "3", from, until - from, "$start,${if (end == 100) 2 else 1},$end,4,0,0")

    private fun power(at: Long, what: String) = Line(3, "15", at, 0, "$what,0,0,0,0")

    private fun noted(vararg lines: Line) = store.putUsage(lines.toList(), store.bandNumber(SimulatedBand.ADDRESS))

    /** Pulse and steps each minute, and stress every half an hour, as the band gives them. */
    private fun worn(from: Long, until: Long) {
        val tz = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(from)).totalSeconds
        store.putMinutes(tz, (from until until step 60).map { MinuteSample(it, heartRate = 60 + (it / 60 % 7).toInt(), steps = 4, stress = if (it % 1_800 == 0L) 30 else null) })
    }

    /** On the charger in the morning, off the wrist after lunch and turned off at night. */
    private fun aDayInPieces() {
        noted(
            putOn(at(-20)), takenOff(at(7, 10)), charged(at(7, 12), at(7, 58), 35, 100), putOn(at(8, 5)), takenOff(at(14)), putOn(at(17)),
            power(at(23), "1,1"), power(at(30), "2,0"),
        )
        worn(at(0), at(7, 10))
        worn(at(8, 5), at(14))
        worn(at(17), at(23))
    }

    private fun show(metric: Metric, language: String = "pt-rBR") {
        open(language, height = 5200, width = 384)
        go(Route.MetricDetail(metric, day))
    }

    /** What is told of the times without a reading, in the order it is told. */
    private fun reasons(vararg causes: String = arrayOf("Fora do pulso", "No carregador", "Desligada", "Sem bateria")) =
        texts().filter { said -> causes.any { said.startsWith("$it ") } }

    private val charging = "No carregador 07:10 – 08:05 · carga de 35% a 100% 55 min"
    private val off = "Fora do pulso 14:00 – 17:00 3h 00m"
    private val turnedOff = "Desligada 23:00 – 00:00 1h 00m"

    /** What a day without readings says when nobody knows why. */
    private val waiting = "Os dados aparecem aqui após a sincronização"

    @Test
    fun `the page of the pulse says why each piece of the day is missing, when and for how long`() {
        aDayInPieces()
        show(Metric.HEART_RATE)
        assertSees("Por que faltam leituras")
        assertEquals(listOf(charging, off, turnedOff), reasons())
    }

    /** Stress comes every half an hour: with one before and one after the charge, no hour is without it. */
    @Test
    fun `a measure that comes seldom is only told of the hours it misses`() {
        aDayInPieces()
        show(Metric.STRESS)
        assertSees("Por que faltam leituras")
        assertEquals(listOf(off, turnedOff), reasons())
    }

    @Test
    fun `steps say why hours of them are not known`() {
        aDayInPieces()
        show(Metric.STEPS)
        assertSees("Por que faltam leituras")
        assertEquals(listOf(off, turnedOff), reasons())
    }

    @Test
    fun `an hour without readings says why under the finger`() {
        aDayInPieces()
        show(Metric.HEART_RATE)
        val tips = tips("Horas com leitura")
        assertTrue("$tips", "15:00 · 0 leituras · Fora do pulso" in tips)
        assertTrue("$tips", "23:00 · 0 leituras · Desligada" in tips)
        assertTrue("$tips", "13:00 · 60 leituras" in tips)
    }

    @Test
    fun `a day in which everything was read has no such part`() {
        noted(putOn(at(-20)))
        worn(at(0), at(24))
        show(Metric.HEART_RATE)
        assertSees("Horas com leitura")
        assertGone("Por que faltam leituras")
    }

    @Test
    fun `a day without a single reading says why too`() {
        noted(putOn(at(-60)), takenOff(at(-30)), putOn(at(40)))
        for (metric in Metric.entries) {
            show(metric)
            assertSees("Sem registros neste dia")
            assertSees("Por que faltam leituras")
            assertEquals("$metric", listOf("Fora do pulso o dia todo 24h 00m"), reasons())
            assertGone(waiting)
        }
    }

    /** What isn't explained may still come from the band. */
    @Test
    fun `a day without a reading of which little is known still waits for a sync`() {
        noted(putOn(at(-60)), takenOff(at(14)), putOn(at(17)))
        show(Metric.HEART_RATE)
        assertSees("Sem registros neste dia")
        assertEquals(listOf(off), reasons())
        assertSees(waiting)
    }

    @Test
    fun `Hoje says of an empty day where the band was`() {
        noted(putOn(at(-60)), takenOff(at(-30)), putOn(at(40)))
        open(height = 5200, width = 384)
        repeat(8) { tap("Dia anterior") }
        for (classic in listOf(false, true)) {
            app.features.update { it.copy(todayClassic = classic) }
            assertSees("Sem registros neste dia")
            // The newer one opens with it.
            assertTimes(if (classic) 1 else 2, "Fora do pulso · o dia todo")
            assertGone(waiting)
        }
        app.features.update { it.copy(todayClassic = false) }
    }

    @Test
    fun `of many times the longest are in sight, and the others one tap away`() {
        val minutes = listOf(12, 40, 15, 90, 14, 25, 11)
        val taken = minutes.mapIndexed { i, long -> at(8 + 2 * i) to at(8 + 2 * i, long) }
        noted(putOn(at(-20)), *taken.flatMap { (from, until) -> listOf(takenOff(from), putOn(until)) }.toTypedArray())
        (listOf(at(0)) + taken.map { it.second }).zip(taken.map { it.first } + at(24)).forEach { (from, until) -> worn(from, until) }
        show(Metric.HEART_RATE)
        assertSees("Por que faltam leituras")
        assertEquals(
            listOf("10:00 – 10:40 40 min", "12:00 – 12:15 15 min", "14:00 – 15:30 1h 30m", "16:00 – 16:14 14 min", "18:00 – 18:25 25 min"),
            reasons().map { it.removePrefix("Fora do pulso ") },
        )
        tap("Mostrar mais 2")
        assertTrue(await { reasons().size == 7 })
        assertEquals(List(7) { "%02d:00".format(8 + 2 * it) }, reasons().map { it.removePrefix("Fora do pulso ").take(5) })
        assertGone("Mostrar mais")
    }

    @Test
    fun `the same in English`() {
        aDayInPieces()
        show(Metric.HEART_RATE, "en-rUS")
        assertSees("Why readings are missing")
        val said = reasons("On the charger", "Off the wrist", "Turned off").map { it.replace(' ', ' ') }
        assertEquals(listOf("On the charger 7:10 AM–8:05 AM · charged from 35% to 100% 55 min", "Off the wrist 2:00 PM–5:00 PM 3h 00m", "Turned off 11:00 PM–12:00 AM 1h 00m"), said)
    }

    /** Hoje, moment by moment: as a ribbon with names beside it, and as a list. */
    @Test
    fun `the day told by Hoje names what the band was doing, and opens the pulse of that day`() {
        atHour(22, 30)
        noted(putOn(at(-20, date = today)), takenOff(at(14, date = today)), charged(at(14, 5, today), at(14, 50, today), 35, 100), putOn(at(17, date = today)))
        worn(at(0, date = today), at(14, date = today))
        worn(at(17, date = today), at(22, 20, today))
        open(height = 5200, width = 384)
        tap(app.getString(R.string.line_open_day))
        assertSees("Fora do pulso 14:00 · 3h 00m")
        app.features.update { it.copy(todayList = true) }
        assertSees("Fora do pulso, 3h 00m, carga de 35% a 100%")
        tap("Fora do pulso, 3h 00m, carga de 35% a 100%")
        assertSees("Por que faltam leituras")
        assertEquals(listOf("Fora do pulso 14:00 – 17:00 · carga de 35% a 100% 3h 00m"), reasons())
    }

    @Test
    fun `what the band tells later is told in the open page`() {
        worn(at(0), at(14))
        worn(at(17), at(24))
        show(Metric.HEART_RATE)
        assertSees("Horas com leitura")
        assertGone("Por que faltam leituras")
        band.connect()
        band.diary.files += listOf("1,17,${at(-20)},0", "1,18,${at(14)},0", "1,17,${at(17)},0")
        app.features.usage.refresh()
        assertSees(off)
    }

    private fun morningAfter(vararg lines: Line) {
        noted(*lines)
        worn(at(7, 10, today), at(8, date = today))
        open(height = 5200, width = 384)
        assertSees("Nenhum sono registrado nesta noite")
    }

    private fun night(date: LocalDate) {
        val (start, end) = at(-1, date = date) to at(7, date = date)
        val tz = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(start)).totalSeconds
        store.putSleep(HealthStore.Sleep(start, end, tz, 60, 360, 60, 0, null, 55, 96, false), listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "night$date")
    }

    private val month get() = today.minusMonths(1).withDayOfMonth(1)

    private fun showMonth() {
        night(today)
        open(height = 5200, width = 384)
        go(Route.Sleep())
        tap("Mês")
        tap("Mês anterior")
        assertSees("Dias sem registro de sono")
    }

    /** As [texts] gives it, with plain spaces. */
    private fun said(day: Int) = ShortDate.DAY.format(Locale.forLanguageTag("pt-BR")).format(month.withDayOfMonth(day)).replace('\u00A0', ' ')

    /** Three nights in a drawer, one on the charger, and two that nobody can explain. */
    @Test
    fun `the month of sleep says why nights are missing from it`() {
        atHour(14)
        for (day in 1..month.lengthOfMonth()) if (day !in setOf(5, 6, 7, 12, 20, 25)) night(month.withDayOfMonth(day))
        fun on(day: Int, hour: Int, minute: Int = 0) = at(hour, minute, month.withDayOfMonth(day))
        noted(
            putOn(on(1, 8)), takenOff(on(4, 20)), putOn(on(7, 9)),
            takenOff(on(11, 22)), charged(on(11, 22, 5), on(12, 5), 20, 100), putOn(on(12, 7, 30)),
        )
        showMonth()
        assertSees("Fora do pulso 5 – ${said(7)}")
        assertSees("No carregador ${said(12)}")
        assertSees("Sem motivo anotado ${said(20)} · ${said(25)}")
        assertSees("A pulseira pode não ter sido usada")
    }

    @Test
    fun `a month with no night at all says it too`() {
        atHour(14)
        noted(putOn(at(8, date = month.minusDays(9))), takenOff(at(8, date = month.minusDays(3))), putOn(at(8, date = month.plusMonths(1))))
        showMonth()
        assertSees("Fora do pulso 1 – ${said(month.lengthOfMonth())}")
        assertGone("Sem motivo anotado")
        assertGone("A pulseira pode não ter sido usada")
        assertGone(waiting)
    }

    /** What Hoje opens with, and what its card of the sleep says. */
    private fun assertTwice(text: String) = assertTimes(2, text)

    private fun assertTimes(times: Int, text: String) {
        fun told() = texts().sumOf { it.windowed(text.length).count(text::equals) }
        await { told() == times }
        assertEquals("$text in ${texts().take(60)}", times, told())
    }

    @Test
    fun `a night without sleep says what the band was doing`() {
        atHour(8, 10)
        morningAfter(putOn(at(-40, date = today)), takenOff(at(-2, 40, today)), putOn(at(7, 10, today)))
        assertTwice("A pulseira ficou fora do pulso das 22:40 às 07:10.")
        assertGone("sincronize para trazer a noite")
    }

    @Test
    fun `a band that ran out of battery in the night says when`() {
        atHour(8, 10)
        morningAfter(putOn(at(-40, date = today)), power(at(1, 12, today), "1,2"), power(at(7, 8, today), "2,0"))
        assertTwice("A pulseira ficou sem bateria das 01:12 às 07:08.")
    }

    @Test
    fun `after days in a drawer it is the whole night that is told`() {
        atHour(8, 10)
        morningAfter(putOn(at(-100, date = today)), takenOff(at(-80, date = today)), putOn(at(7, 10, today)))
        assertTwice("A pulseira passou a noite fora do pulso.")
    }

    @Test
    fun `without a reason a night that may be waiting still asks for a sync`() {
        atHour(8, 10)
        morningAfter(putOn(at(-40, date = today)), takenOff(at(-4, date = today)), charged(at(-4, 5, today), at(-3, date = today), 20, 80), putOn(at(-2, 50, today)))
        assertSees("Se você dormiu com a pulseira, sincronize para trazer a noite.")
        assertGone("A pulseira ficou")
    }
}
