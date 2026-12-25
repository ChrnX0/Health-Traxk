package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.ReadinessCalc
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.health.putHrv
import club.touchtech.openmemeband.health.putMotion
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.NightBreathing
import club.touchtech.openmemeband.protocol.activity.NightMotion
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * The average of a week or a month is held against what is usual for an average, and not against the one before it. It moves less than the number
 * of one night, so its range is narrower, and it is the same wherever the average is shown.
 */
class AverageUsualTest : InTheMorning() {
    private val today get() = LocalDate.now()

    /** The first day of the week before this one, which is over. */
    private val week: LocalDate get() = Period.WEEK.startOf(today).minusWeeks(1)

    /** The night that ended on [date], after [asleep] minutes, and what was read in it. */
    private fun night(date: LocalDate, bpm: Int? = null, asleep: Int = 420, oxygen: Int? = null, hrv: Double? = null, breaths: Double? = null, nap: Boolean = false, pulse: Int? = null) {
        val back = ChronoUnit.DAYS.between(date, today)
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds
        val end = at("07:00", back)
        val start = end - asleep * 60
        store.putSleep(HealthStore.Sleep(start, end, offset, 0, asleep, 0, 0, null, pulse, oxygen, nap), listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "night$date")
        bpm?.let { store.putSummary(DailySummary(at("00:00", back), offset, restingHr = it), Instant.now().epochSecond) }
        hrv?.let { store.putHrv(HealthStore.Hrv(start, end, offset, it, 90, 90), "night$date") }
        breaths?.let { store.putMotion(HealthStore.Motion(start, end, offset, NightMotion(asleep * 60, 300, 40, 3_000), NightBreathing(it, 12, 17, asleep * 50)), "night$date") }
    }

    /** Six weeks up to [first], and what each night of them gave: it changes over five nights, whatever day this runs on. */
    private fun sixWeeksBefore(first: LocalDate, put: (date: LocalDate, turn: Int) -> Unit) = (1L..42L).forEach { put(first.minusDays(it), (it % 5).toInt()) }

    private fun eachOf(first: LocalDate, days: Int = 7, put: (LocalDate) -> Unit) = repeat(days) { put(first.plusDays(it.toLong())) }

    /** Histórico, one period back. It keeps the pages beside the one in front ready, each with arrows of its own. */
    private fun history(range: String? = null) {
        go(Tab.TRENDS)
        range?.let { tap(it) }
        nodes().first { inWindow(it) && words(it) == "Período anterior" }.config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
    }

    private fun page(metric: Metric, day: LocalDate = week, period: Period = Period.WEEK) = go(Route.MetricDetail(metric, day, period))

    private fun asleep(day: LocalDate = week, period: Period = Period.WEEK) = go(Route.Sleep(day, period))

    /** What is written on the page in front, text by text. */
    private fun onPage(): List<String> = parts().filter(::inWindow).map(::words).filter(String::isNotEmpty)

    private fun assertWritten(line: String) = assertTrue("'$line' is not written: ${onPage()}", await { line in onPage() })

    /** Where the average called [title] falls, as told in its own card, once it is told in the words of [start]. */
    private fun placeUnder(title: String, start: String = ""): String {
        fun found() = onPage().dropWhile { it != title }.firstOrNull { "seu normal para uma média" in it }
        await { found()?.startsWith(start) == true }
        return found() ?: throw AssertionError("nothing is said of $title: ${onPage()}")
    }

    @Test
    fun `a week a little high every night is out of what is usual for an average, though none of its nights is`() {
        sixWeeksBefore(week) { date, turn -> night(date, bpm = 50 + turn) }
        eachOf(week) { night(it, bpm = 55) }
        open()
        history()
        assertEquals("Acima do seu normal para uma média: 50 a 54 bpm", placeUnder(RESTING))
        assertNotEquals("out of it, in the colour that says so", colour("média por dia"), colour("Acima do seu normal para uma média: 50 a 54 bpm"))
        assertGone("Sua rotina")
        page(Metric.HEART_RATE)
        assertWritten("Acima do seu normal para uma média: 50 a 54 bpm")
        assertEquals("in the ink of its card", colour("média de bpm em repouso"), colour("Acima do seu normal para uma média: 50 a 54 bpm"))
        assertSees("No seu normal em 7 de 7 dias")
        assertWritten("Seu normal")
        assertGone("Média das noites")
        explain("Coração em repouso")
        assertSees("A faixa de cada dia vem das 6 semanas antes dele")
        assertSees("Ele é mais estreito que o de uma noite só, porque a média muda menos.")
    }

    /** It used to say "4 acima da semana anterior". */
    @Test
    fun `an ordinary week says so, whatever the one before it was like`() {
        sixWeeksBefore(week) { date, turn -> night(date, bpm = 50 + turn) }
        eachOf(week.minusWeeks(1)) { night(it, bpm = 48) }
        eachOf(week) { night(it, bpm = 52) }
        open()
        history()
        assertTrue(placeUnder(RESTING).startsWith("No seu normal para uma média: "))
        assertGone("acima da semana anterior")
    }

    @Test
    fun `a month is held against the six weeks before it`() {
        val month = Period.MONTH.startOf(today).minusMonths(1)
        sixWeeksBefore(month) { date, turn -> night(date, bpm = 50 + turn, asleep = 400 + turn * 10) }
        eachOf(month, month.lengthOfMonth()) { night(it, bpm = 55, asleep = 420) }
        open()
        history("Mês")
        assertEquals("Acima do seu normal para uma média: 51 a 53 bpm", placeUnder(RESTING))
        assertGone("acima do mês anterior")
        assertWritten("Em comparação com os ${month.minusMonths(1).lengthOfMonth()} dias anteriores")
        page(Metric.HEART_RATE, month, Period.MONTH)
        assertWritten("Acima do seu normal para uma média: 51 a 53 bpm")
        asleep(month, Period.MONTH)
        assertTrue(placeUnder("Média por noite"), placeUnder("Média por noite").startsWith("No seu normal para uma média: 6h "))
    }

    @Test
    fun `and so are thirteen weeks`() {
        val first = Period.WEEK.startOf(today).minusWeeks(25)
        sixWeeksBefore(first) { date, turn -> night(date, bpm = 50 + turn) }
        eachOf(first, 91) { night(it, bpm = 49) }
        open()
        history("Trimestre")
        assertEquals("Abaixo do seu normal para uma média: 51 a 53 bpm", placeUnder(RESTING))
        assertGone("13 semanas anteriores")
    }

    /** From 51.5 to 52.5 there is one number to write. */
    @Test
    fun `a range that rounds to one number is written as one`() {
        val first = Period.WEEK.startOf(today).minusWeeks(25)
        sixWeeksBefore(first) { date, _ -> night(date, bpm = 52) }
        eachOf(first, 91) { night(it, bpm = 52) }
        open()
        history("Trimestre")
        assertEquals("No seu normal para uma média: 52 bpm", placeUnder(RESTING))
    }

    /** Six hours and a half before work and two more before a day off, ten minutes more or less. */
    private fun length(date: LocalDate) = (if (date.dayOfWeek in WorkWeekStore.WEEKEND) 510 else 390) + Math.floorMod(date.toEpochDay(), 3) * 10 - 10

    /** Four nights before work: held against all nights they would pass for short ones. */
    @Test
    fun `the time asleep of a week is held against nights before days like its own`() {
        noHolidays()
        for (i in 1L..42L) night(week.minusDays(i), asleep = length(week.minusDays(i)))
        (0L..6L).map(week::plusDays).filter { it.dayOfWeek !in WorkWeekStore.WEEKEND }.take(4).forEach { night(it, asleep = length(it)) }
        open()
        history()
        val place = placeUnder(SLEEP)
        assertTrue(place, Regex("No seu normal para uma média: 6h 1\\dm a 6h 4\\dm").matches(place))
        asleep()
        assertEquals(place, placeUnder("Média por noite"))
        explain("Por noite")
        assertSees("cada noite conta com o normal de um dia como o dela: folga ou trabalho")
    }

    @Test
    fun `half an hour less every night of the week is told`() {
        noHolidays()
        for (i in 1L..42L) night(week.minusDays(i), asleep = length(week.minusDays(i)))
        eachOf(week) { night(it, asleep = length(it) - 30) }
        open()
        history()
        val place = placeUnder(SLEEP)
        assertTrue(place, place.startsWith("Abaixo do seu normal para uma média: 6h "))
        asleep()
        assertEquals(place, placeUnder("Média por noite"))
        assertEquals("in the ink of its card", colour("Média por noite"), colour(place))
    }

    /** Opens what there is to know about the variability, from its card. */
    private fun aboutTheVariability() {
        assertSees("Sobre VFC noturna")
        nodes().first { inWindow(it) && words(it) == "Sobre VFC noturna" }.config[SemanticsActions.OnClick].action?.invoke()
        assertSees("O QUE É")
    }

    @Test
    fun `seven nights of variability have a range of their own beside that of the last one`() {
        sixWeeksBefore(week) { date, turn -> night(date, hrv = 50.0 + turn * 3) }
        eachOf(week) { night(it, hrv = 50.0) }
        open()
        history()
        assertWritten("Média de 7 dias: 50 ms")
        assertEquals("Abaixo do seu normal para uma média: 51 a 61 ms", placeUnder("VFC noturna"))
        assertWritten("Dentro do habitual")
        aboutTheVariability()
        assertSees("O normal de uma média vem das 6 semanas antes da primeira noite dela")
        back()
        asleep()
        assertEquals("Abaixo do seu normal para uma média: 51 a 61 ms", placeUnder("VFC noturna"))
    }

    /** Its last seven nights began the week before, and the nights that say what was usual end before those. */
    @Test
    fun `on the first day of a week the seven nights of variability are those of the week before`() {
        for (back in 42L..48L) night(week.minusDays(back), hrv = 60.0 + back % 5)
        for (back in 0L..2L) night(week.minusDays(back), hrv = 40.0)
        open()
        history()
        assertWritten("Média de 7 dias: 40 ms")
        val place = placeUnder("VFC noturna")
        assertTrue(place, place.startsWith("Abaixo do seu normal para uma média: "))
    }

    @Test
    fun `two nights are too few for an average of seven days`() {
        sixWeeksBefore(week.minusDays(6)) { date, turn -> night(date, hrv = 50.0 + turn * 3) }
        for (back in 0L..1L) night(week.minusDays(back), hrv = 20.0)
        open()
        history()
        assertWritten("Abaixo do habitual")
        assertGone("Média de 7 dias")
        assertEquals("only the time asleep has an average", listOf(placeUnder(SLEEP)), onPage().filter { "para uma média" in it })
        aboutTheVariability()
        assertGone("O normal de uma média")
    }

    /** Rounded night by night first, these seven would be 46. */
    @Test
    fun `the average of the variability is the same number on both pages`() {
        eachOf(week) { night(it, hrv = if (it < week.plusDays(4)) 46.45 else 47.45) }
        open()
        history()
        assertWritten("Média de 7 dias: 47 ms")
        asleep()
        assertWritten("47 ms")
    }

    @Test
    fun `the oxygen and the breathing of a week asleep say it too`() {
        sixWeeksBefore(week) { date, turn -> night(date, oxygen = 95 + turn % 3, breaths = 13.4 + turn * 0.3) }
        eachOf(week) { night(it, oxygen = 94, breaths = 14.8) }
        open()
        page(Metric.SPO2)
        assertWritten("Média das noites: 94%")
        assertEquals("Abaixo do seu normal para uma média: 95% a 97%", placeUnder("Durante o sono"))
        asleep()
        assertEquals("Abaixo do seu normal para uma média: 95% a 97%", placeUnder("SpO₂ média"))
        assertEquals("Acima do seu normal para uma média: 13,5 a 14,5 por minuto", placeUnder("Respiração no sono"))
    }

    @Test
    fun `with fewer than seven nights before it nothing is said of an average`() {
        for (i in 1L..6L) night(week.minusDays(i), bpm = 50 + (i % 5).toInt(), oxygen = 96, hrv = 50.0, breaths = 14.0)
        eachOf(week) { night(it, bpm = 66, oxygen = 90, hrv = 20.0, breaths = 18.0) }
        open()
        history()
        assertWritten("Média de 7 dias: 20 ms")
        assertGone("para uma média")
        aboutTheVariability()
        assertGone("O normal de uma média")
        back()
        val pages = mapOf({ page(Metric.HEART_RATE) } to "66", { page(Metric.SPO2) } to "Média das noites: 90%", { asleep() } to "90%")
        for ((page, average) in pages) {
            page()
            assertWritten(average)
            assertGone("para uma média")
        }
        // With no usual to tell of, the chart of the nights on Sono has nothing to explain.
        val nights = onPage().dropWhile { it != "Por noite" }.takeWhile { it != "Horário médio de dormir" }
        assertEquals("$nights", listOf("Por noite", false), listOf(nights.firstOrNull(), nights.any { "Como é calculado" in it }))
    }

    /** Ten days of an illness make almost anything usual, until they are marked. */
    @Test
    fun `marking the days of an illness moves the usual of an average on the open pages`() {
        fun ill(i: Int) = i in 3..12
        fun mark(on: Boolean) = (3L..12L).forEach { SleepDiaryStore.save(app, week.minusDays(it).toEpochDay(), SleepDiaryStore.Entry(factors = if (on) setOf(SleepDiaryStore.Factor.ILLNESS.key) else emptySet())) }
        for (i in 1..42) night(week.minusDays(i.toLong()), bpm = if (ill(i)) 68 else 50 + i % 5, asleep = if (ill(i)) 600 else 400 + i % 5 * 10)
        eachOf(week) { night(it, bpm = 55, asleep = 450) }
        open()
        val pages = mapOf(
            { history() } to listOf(RESTING, SLEEP),
            { page(Metric.HEART_RATE) } to listOf("Semana"),
            { asleep() } to listOf("Média por noite"),
        )
        for ((page, titles) in pages) {
            page()
            fun assertPlaces(start: String) = titles.forEach { title -> placeUnder(title, start).let { assertTrue("$title: $it", it.startsWith(start)) } }
            assertPlaces("No seu normal para uma média: ")
            mark(true)
            assertPlaces("Acima do seu normal para uma média: ")
            mark(false)
        }
    }

    @Test
    fun `a day with only a nap is no night of the averages asleep`() {
        fun put(date: LocalDate, asleep: Int, pulse: Int, oxygen: Int, breaths: Double) = night(date, asleep = asleep, pulse = pulse, oxygen = oxygen, breaths = breaths, nap = date == week)
        // The six nights have 55.5 of mean, which is written as 56.
        eachOf(week) { if (it == week) put(it, 40, 90, 82, 25.0) else put(it, 420, if (it == week.plusDays(1)) 53 else 56, 96, 14.0) }
        open()
        asleep()
        assertWritten("56 bpm")
        assertWritten("96%")
        assertWritten("14,0 por minuto")
    }

    /** The page of a week had only its own mornings: on the third of them it told another average than the page of thirteen weeks. */
    @Test
    fun `the recovery of the last seven mornings is one number, however few of them the page has`() = assertOneRecovery(week.plusDays(2))

    @Test
    fun `on the first day of a week the seven mornings of recovery are those of the week before`() = assertOneRecovery(week)

    /** Seven weeks of nights up to the [last] one, with the last three better than the others. */
    private fun assertOneRecovery(last: LocalDate) {
        for (back in 0L..48L) night(last.minusDays(back), hrv = if (back < 3) 70.0 else 44.0 + back % 5 * 3)
        val mornings = ReadinessCalc.days(store, List(7) { last.minusDays(6L - it) }, ZoneId.systemDefault()).map { it.score!!.value }
        assertNotEquals("three mornings would do", mornings.average().roundToInt(), mornings.takeLast(3).average().roundToInt())
        open()
        history()
        assertEquals(mornings.average().roundToInt().toString(), recovery())
        tap("Trimestre")
        assertEquals(mornings.average().roundToInt().toString(), recovery())
    }

    /** The average of seven mornings in the card of recovery. */
    private fun recovery(): String {
        fun found() = onPage().dropWhile { it != "Recuperação" }.firstOrNull { "Média de 7 dias: " in it }
        await { found() != null }
        return found()?.substringAfter("Média de 7 dias: ") ?: throw AssertionError("nothing is said of the recovery: ${onPage()}")
    }

    @Test
    fun `a week without a night doesn't tell the recovery of the week before it`() {
        for (back in 1L..30L) night(week.minusDays(back), hrv = 44.0 + back % 5 * 3)
        eachOf(week) { store.putSummary(DailySummary(at("00:00", ChronoUnit.DAYS.between(it, today)), ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds, steps = 7_000), Instant.now().epochSecond) }
        open()
        history()
        assertWritten("7.000")
        assertTrue("${onPage()}", "Recuperação" !in onPage())
    }

    private companion object {
        const val RESTING = "Frequência em repouso"
        const val SLEEP = "Sono · média por noite"
    }
}
