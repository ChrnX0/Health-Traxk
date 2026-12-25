package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** The page of the pulse holds the hours awake and without walking against the same hours of the days like it, and shows what is usual behind the line of the day. */
class PulsePageTest : InTheMorning() {
    private val today get() = LocalDate.now()

    /** At three in the afternoon the hours up to two are read. */
    @Before
    fun afternoon() = clockReads(15)

    /** From one day to the next the pulse goes up or down by one or two. */
    private fun turn(back: Long) = ((today.toEpochDay() - back) % 3).toInt()

    /**
     * A day read every five minutes [from] one hour of it [until] another: at 52 while asleep, from eleven to seven, at 110 in the walk that begins
     * each of the hours [walked], and else at 72, with [more] from seven on and [later] from noon on. [slept]: whether its night came.
     */
    private fun day(
        back: Long, from: Int = 0, until: Int = 24, more: Int = 0, later: Int = more, walked: Set<Int> = setOf(8, 18), slept: Boolean = true,
    ) {
        if (slept) night(back, "23:00" to "07:00")
        val midnight = today.minusDays(back).atStartOfDay(ZoneId.systemDefault())
        store.putMinutes(midnight.offset.totalSeconds, (from * 60 until until * 60 step 5).map { minute ->
            val walk = minute / 60 in walked && minute % 60 < 30
            val pulse = if (minute < 420 || minute >= 1380) 52 else (if (walk) 110 else 72) + if (minute < 720) more else later
            MinuteSample(midnight.toEpochSecond() + minute * 60L, steps = if (walk) 90 else null, heartRate = pulse + turn(back))
        })
        store.notifyChanged()
    }

    private fun sixWeeks(more: (Long) -> Int = { 0 }) = (1L..42).forEach { day(it, more = more(it)) }

    private fun page(day: LocalDate? = null) {
        open()
        go(Route.MetricDetail(Metric.HEART_RATE, day))
    }

    /** The first text on the page in front that begins with [words], as it is read out. */
    private fun read(words: String): String {
        fun found() = nodes().filter(::inWindow).map(::words).firstOrNull { it.startsWith(words) }
        await { found() != null }
        return found() ?: "nothing begins with '$words' in ${texts().distinct().take(80)}"
    }

    /** The average of the day at the top of the page. */
    private fun average(): Int = nodes().map(::words).firstNotNullOf { Regex("Média (\\d+)").matchEntire(it)?.groupValues?.get(1)?.toInt() }

    private val usual = "seu normal para as horas medidas: 72 a 74 bpm"

    @Test
    fun `a day is held against the same hours of other days by the pulse of when there was no walking`() {
        daysOff()
        sixWeeks()
        day(0, until = 14)
        page()
        assertSees("No $usual")
        assertEquals("Média sem andar ${72 + turn(0)} bpm No $usual", read("Média sem andar"))
        // Three walks more lift the average of the day, and leave this one as it was.
        val before = average()
        day(0, until = 14, walked = setOf(8, 10, 11, 13))
        assertTrue("walked more", await { average() > before + 2 })
        assertEquals("Média sem andar ${72 + turn(0)} bpm No $usual", read("Média sem andar"))
        val within = colour("No $usual")
        day(0, until = 14, more = 8)
        assertSees("Acima do $usual")
        assertEquals("Média sem andar ${80 + turn(0)} bpm Acima do $usual", read("Média sem andar"))
        assertNotEquals("out of it, in the colour that says so", within, colour("Acima do $usual"))
        // Two of its seven hours are 2 higher, so it is 0.57 higher.
        day(0, until = 14, later = 2)
        assertSees("Média sem andar ${73 + turn(0)} bpm ${if (turn(0) == 2) "Acima do" else "No"} $usual")
        day(0, until = 14, more = -8)
        assertSees("Abaixo do $usual")
        tap("Dia anterior")
        assertSees("Média sem andar ${72 + turn(1)} bpm No $usual")
        assertGone("Abaixo do $usual")
    }

    @Test
    fun `a day off is held against the other days off, and marked days against none, on the open page`() {
        daysOff(0, 1)
        sixWeeks(more = { if (it % 7 < 2) 0 else 20 })
        day(0, until = 14, more = 20)
        page()
        assertSees("Acima do $usual nas folgas")
        daysOff()
        assertSees("No seu normal para as horas medidas")
        assertGone("nas folgas")
        // Without the days that were like the days at work, those off are most of what is left.
        for (back in 1L..42) if (back % 7 >= 2) SleepDiaryStore.save(app, today.toEpochDay() - back, SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        assertSees("Acima do $usual")
    }

    @Test
    fun `without the night of a day nothing is told of its morning, and what is usual is still behind the line`() {
        daysOff()
        sixWeeks()
        day(0, until = 14, slept = false)
        page()
        assertSees("Seu normal em cada hora")
        assertGone("Média sem andar")
        night(0, "23:00" to "07:00")
        store.notifyChanged()
        assertSees("Média sem andar ${72 + turn(0)} bpm No $usual")
    }

    @Test
    fun `until a week of days is known it says how many are missing, and the line has nothing behind it`() {
        daysOff()
        for (back in 1L..4) day(back)
        day(0, until = 14)
        page()
        assertSees("Média sem andar ${72 + turn(0)} bpm Faltam 3 dias para saber seu normal nestas horas")
        assertGone("Seu normal em cada hora")
        explain("Ao longo do dia")
        assertSees("A linha é a média de cada 15 minutos")
        assertGone("A faixa cinza")
        val chart = picture("Frequência cardíaca")
        assertNotEquals("the colour under the line", chart.at(20.5f / 24, 72), chart.at(10.5f / 24, 60))
        for (back in 5L..9) day(back)
        assertSees("Seu normal em cada hora")
    }

    @Test
    fun `what is usual in each hour is drawn behind the line, also for the hours to come, and all of it fits`() {
        daysOff()
        for (back in 2L..42) day(back)
        // Without the night, which is usually lower than all of this: the scale of the day alone would begin at 60.
        day(1, from = 9, until = 23)
        // So far only the night: the scale of the day alone would end at 60.
        day(0, until = 7)
        page()
        assertSees("Seu normal em cada hora")
        assertGone("Média sem andar")
        assertEquals("06:52 · ${52 + turn(0)} bpm · seu normal: 52 a 54", touched("Frequência cardíaca", 6.88f / 24))
        val chart = picture("Frequência cardíaca")
        val empty = chart.at(12.5f / 24, 100)
        assertNotEquals("usual in the afternoon, still to come", empty, chart.at(12.5f / 24, 73))
        assertEquals("above it", empty, chart.at(12.5f / 24, 84))
        assertEquals("under it", empty, chart.at(12.5f / 24, 60))
        assertEquals("and under the line, where the colour of the chart would hide it", empty, chart.at(3.5f / 24, 45))
        // Half of this hour is walked every day, so its quarters go from 72 to 114.
        assertNotEquals("the highest of a day still to come", empty, chart.at(18.5f / 24, 112))
        assertEquals("beyond all that was read", empty, chart.at(18.5f / 24, 118))
        explain("Ao longo do dia")
        assertSees("A faixa cinza é o seu normal em cada hora")
        tap("Dia anterior")
        assertSees("Média sem andar")
        assertNotEquals("the lowest of a day read from nine to eleven at night", empty, picture("Frequência cardíaca").at(4.5f / 24, 53))
    }

    @Test
    fun `it says what the average is of, and what is left out of it`() {
        daysOff()
        sixWeeks()
        day(0, until = 14)
        page()
        assertSees("Média sem andar")
        explain("Média sem andar")
        assertSees("12 minutos")
        assertSees("Ficam de fora")
        assertSees("ele é comparado só com as mesmas horas dos outros dias")
        assertSees("6 semanas antes dele")
    }

    /** The scale of the chart, from the numbers beside it; "00" is an hour under it. */
    private fun scale(): ClosedRange<Int> = written().mapNotNull { it.toIntOrNull() }.filter { it > 0 && it % 10 == 0 }.let { it.min()..it.max() }

    /** The pixel [part] of the way across, at the height of [value]. */
    private fun Bitmap.at(part: Float, value: Int): Int = scale().let { s ->
        assertTrue("$value isn't in $s", value in s)
        getPixel((width * part).toInt(), (height * (s.endInclusive - value) / (s.endInclusive - s.start)).coerceIn(0, height - 1))
    }
}
