package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** The page of the stress holds a day against the same hours of the days like it, and shows what is usual in each hour. */
class StressPageTest : InTheMorning() {
    private val today get() = LocalDate.now()

    /** The first day of the week before this one. */
    private val week: LocalDate get() = Period.WEEK.startOf(today).minusWeeks(1)

    /** From one day to the next the stress goes up or down by one or two. */
    private fun turn(date: LocalDate) = (date.toEpochDay() % 3).toInt()

    /** Two readings in each of [hours], lower asleep, and [more] than usual all along. */
    private fun day(date: LocalDate, hours: IntRange = 0..23, more: Int = 0) {
        val midnight = date.atStartOfDay(ZoneId.systemDefault())
        val readings = hours.flatMap { h -> listOf(10, 40).map { h * 60 + it to (if (h < 7) 16 else 40) + turn(date) + more } }
        store.putMinutes(midnight.offset.totalSeconds, readings.map { (minute, stress) -> MinuteSample(midnight.toEpochSecond() + minute * 60L, stress = stress) })
        store.notifyChanged()
    }

    private fun sixWeeks(more: (Long) -> Int = { 0 }) = (1L..42).forEach { day(today.minusDays(it), more = more(it)) }

    private fun page(period: Period = Period.DAY) {
        open()
        go(Route.MetricDetail(Metric.STRESS, period = period))
    }

    @Test
    fun `a morning is held against the mornings before it, not against whole days`() {
        daysOff()
        sixWeeks()
        day(today, 0..8)
        page()
        assertSees("No seu normal para as horas medidas")
        day(today, 0..8, more = 14)
        assertSees("Acima do seu normal para as horas medidas")
        day(today, 0..8, more = -14)
        assertSees("Abaixo do seu normal para as horas medidas")
        tap("Dia anterior")
        assertSees("No seu normal para as horas medidas")
        assertGone("Abaixo do seu normal")
    }

    @Test
    fun `a day off is held against the other days off, and choosing them moves it on the open page`() {
        daysOff(0, 1)
        sixWeeks(more = { if (it % 7 < 2) 0 else 20 })
        day(today, more = 20)
        page()
        assertSees("Acima do seu normal para as horas medidas nas folgas")
        daysOff()
        assertSees("No seu normal para as horas medidas")
        assertGone("nas folgas")
    }

    @Test
    fun `the days of an illness marked in the diary don't count`() {
        daysOff()
        sixWeeks(more = { if (it in 2..16) 30 else 0 })
        day(today, more = 14)
        page()
        assertSees("No seu normal para as horas medidas")
        for (back in 2L..16) SleepDiaryStore.save(app, today.toEpochDay() - back, SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        assertSees("Acima do seu normal para as horas medidas")
    }

    @Test
    fun `what is usual in each hour is drawn behind the line, also for the hours to come`() {
        daysOff()
        sixWeeks()
        day(today, 0..8)
        page()
        assertSees("Seu normal em cada hora")
        // The other days were read at 40, 41 and 42.
        assertEquals("08:07 · ${40 + turn(today)} · leve · seu normal: 40 a 42", touched("Estresse", 8.1f / 24))
        val chart = picture("Estresse")
        val empty = chart.at(15.5f / 24, 80)
        assertNotEquals("usual in the afternoon, still to come", empty, chart.at(15.5f / 24, 41))
        assertEquals("above it", empty, chart.at(15.5f / 24, 62))
        // Away from the guide, which stands at the reading that is touched.
        assertEquals("and under the line, where the colour of the chart would hide it", empty, chart.at(7.5f / 24, 20))
        explain("Ao longo do dia")
        assertSees("Atrás da linha está o seu normal em cada hora")
    }

    /** The pixel [part] of the way across, at the height of [value]. */
    private fun Bitmap.at(part: Float, value: Int): Int = getPixel((width * part).toInt(), (height * (1 - value / 100f)).toInt())

    /** The line is drawn by the quarter of an hour, so what is usual behind it has to be of quarters too: the average of an hour goes up and down less than they do. */
    @Test
    fun `an hour that is always half calm and half tense is as wide as both`() {
        daysOff()
        for (back in 0L..42) {
            val midnight = today.minusDays(back).atStartOfDay(ZoneId.systemDefault())
            val readings = (0..23).flatMap { h -> listOf(10 to 25, 40 to 55).map { (minute, stress) -> MinuteSample(midnight.toEpochSecond() + (h * 60 + minute) * 60L, stress = stress) } }
            store.putMinutes(midnight.offset.totalSeconds, readings)
        }
        page()
        // The averages of those hours are all 40.
        val (low, high) = touched("Estresse", 8.1f / 24)!!.substringAfter("seu normal: ").split(" a ").map { it.toInt() }
        assertTrue("$low to $high", low in 5..25 && high in 55..75)
    }

    @Test
    fun `an hour that is usually read on fewer than seven days has nothing drawn`() {
        daysOff()
        for (back in 1L..42) day(today.minusDays(back), if (back <= 5) 0..23 else 0..11)
        day(today)
        page()
        assertEquals("15:07 · ${40 + turn(today)} · leve", touched("Estresse", 15.1f / 24))
        assertEquals("seu normal: 40 a 42", touched("Estresse", 10.1f / 24)?.substringAfter("leve · "))
    }

    @Test
    fun `until a week of days is known it says how many are missing, and of a day hardly read nothing`() {
        daysOff()
        for (back in 1L..4) day(today.minusDays(back))
        day(today, 0..8)
        page()
        assertSees("Faltam 3 dias para saber seu normal nestas horas")
        assertGone("Seu normal em cada hora")
        for (back in 5L..20) day(today.minusDays(back), if (back == 5L) 0..1 else 0..23)
        assertSees("No seu normal para as horas medidas")
        go(Route.MetricDetail(Metric.STRESS, today.minusDays(5)))
        assertSees("Ao longo do dia")
        assertGone("seu normal")
    }

    @Test
    fun `a week tells on how many of its days the stress was out of the usual, and which they were`() {
        daysOff()
        for (back in 0L..50) day(today.minusDays(back))
        day(week.plusDays(2), more = 15)
        day(week.plusDays(5), more = -15)
        page()
        assertSees("No seu normal para as horas medidas")
        tap("Semana")
        tap("Semana anterior")
        assertSees("Fora do seu normal em 2 de 7 dias")
        assertSees("leve · Acima do seu normal")
        val places = List(7) { i -> when (i) { 2 -> "Acima do seu normal"; 5 -> "Abaixo do seu normal"; else -> "No seu normal" } }
        assertEquals(places, tips("Estresse por dia").map { it.substringAfterLast(" · ").removeSuffix(" ›") })
        explain("Por dia")
        assertSees("ele é comparado só com as mesmas horas dos outros dias")
        assertGone("Atrás da linha")
    }

    /** The colour of a bar tells the level of its day, so it can't tell this too. */
    @Test
    fun `a day out of the usual has an arrow over its bar, and the legend says what the arrow is`() {
        daysOff()
        for (back in 0L..50) day(today.minusDays(back))
        page(Period.WEEK)
        tap("Semana anterior")
        assertSees("No seu normal em 7 de 7 dias")
        assertEquals(List(7) { "" }, arrows())
        assertFalse("Acima do seu normal" in texts())
        day(week.plusDays(2), more = 15)
        assertSees("Fora do seu normal em 1 de 7 dias")
        assertEquals(List(7) { if (it == 2) "up" else "" }, arrows())
        assertTrue("Acima do seu normal" in texts())
        assertFalse("Abaixo do seu normal" in texts())
        day(week.plusDays(5), more = -15)
        assertSees("Fora do seu normal em 2 de 7 dias")
        assertEquals(listOf("", "", "up", "", "", "down", ""), arrows())
        assertTrue("Abaixo do seu normal" in texts())
    }

    /** What is over the bar of each day of the week before this one. */
    private fun arrows(): List<String> {
        val chart = picture("Estresse por dia")
        return (0..6).map { i ->
            val middle = (chart.width * (i + 0.5f) / 7).toInt()
            val reach = middle - chart.width / 28..middle + chart.width / 28
            // How much of each row is drawn on, from the top. The last thing is the bar, and before it comes what is over it.
            val rows = (0 until chart.height).map { y -> reach.count { chart.getPixel(it, y) != chart.getPixel(middle, 0) } }
            val over = rows.dropWhile { it == 0 }.takeWhile { it > 0 }
            if (rows.dropWhile { it == 0 }.drop(over.size).all { it == 0 }) "" else if (over.first() < over.last()) "up" else "down"
        }
    }

    @Test
    fun `a month before anything is known says nothing of what is usual`() {
        daysOff()
        for (back in 0L..5) day(today.minusDays(back))
        page(Period.MONTH)
        assertSees("Por dia")
        assertGone("seu normal")
        assertNull(tips("Estresse por dia").firstOrNull { "normal" in it })
    }
}
