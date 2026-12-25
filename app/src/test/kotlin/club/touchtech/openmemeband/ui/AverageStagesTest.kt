package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * The average of each stage over a week or a month of sleep is held against what is usual for the average of nights as long: short nights have less REM
 * and light sleep whatever the body does. The ranges were worked out by hand from the six weeks before. The other averages: [AverageUsualTest].
 */
class AverageStagesTest : InTheMorning() {
    private val today get() = LocalDate.now()

    /** The first day of the week before this one, which is over. */
    private val week: LocalDate get() = Period.WEEK.startOf(today).minusWeeks(1)
    private val month: LocalDate get() = Period.MONTH.startOf(today).minusMonths(1)

    /** The night that ended on [date], with REM in a third of what goes past two hours. [told] as the band does, or only drawn. */
    private fun night(date: LocalDate, asleep: Int = 350, deep: Int = 75, rem: Int = (asleep - 120) / 3, awake: Int = 22, told: Boolean = true) {
        val back = ChronoUnit.DAYS.between(date, today)
        val end = at("07:00", back)
        var from = end - (asleep + awake) * 60
        val stages = listOf(SleepStage.DEEP to deep, SleepStage.LIGHT to asleep - deep - rem, SleepStage.REM to rem, SleepStage.AWAKE to awake)
            .map { (stage, minutes) -> HealthStore.Stage(from, from + minutes * 60, stage).also { from = it.end } }
        fun minutes(of: Int) = of.takeIf { told }
        store.putSleep(
            HealthStore.Sleep(
                stages.first().start, end, ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds,
                minutes(deep), minutes(asleep - deep - rem), minutes(rem), minutes(awake), null, 55, 96, false,
            ),
            stages, "night$date",
        )
    }

    /** Six weeks of nights of 6 to 8 hours up to [first], none quite like the one before. */
    private fun sixWeeksBefore(first: LocalDate, nights: Int = 42) = (1..nights).forEach { back ->
        val asleep = 360 + back * 37 % 121
        night(first.minusDays(back.toLong()), asleep, deep = 63 + back % 5 * 6, rem = (asleep - 120) / 3 + back % 7 * 5 - 15, awake = 20 + back % 6 * 3)
    }

    private fun eachOf(first: LocalDate, days: Int = 7, put: (LocalDate) -> Unit) = repeat(days) { put(first.plusDays(it.toLong())) }

    private fun asleep(day: LocalDate = week, period: Period = Period.WEEK) = go(Route.Sleep(day, period))

    /** The card of the averages, text by text. */
    private fun card(): List<String> = parts().filter(::inWindow).map(::words).filter(String::isNotEmpty).dropWhile { it != "Médias por estágio" }

    /** What the card says of the usual. The cards below it have an average too, and say so: "No seu normal para uma média: …". */
    private fun usual(): List<String> = card().filter { it.startsWith("O seu normal aqui") || Regex("(No|Abaixo do|Acima do) seu normal: .+").matches(it) }

    /** The average of each stage, and what is said of it. */
    private fun told(): Map<String, List<String>> = STAGES.associateWith { stage -> card().dropWhile { it != stage }.drop(1).takeWhile { it !in STAGES }.take(2) }

    private fun assertTold(vararg stages: Pair<String, List<String>>) {
        await { stages.all { (stage, said) -> told()[stage] == said } }
        assertEquals(stages.toMap(), told().filterKeys { it in stages.toMap() })
    }

    @Test
    fun `a week of short nights has each stage in its usual, for it goes by nights as short`() {
        sixWeeksBefore(week)
        eachOf(week) { night(it) }
        open()
        asleep()
        assertTold(
            "Profundo" to listOf("1h 15m · 20%", "No seu normal: 1h 02m a 1h 22m"),
            "Leve" to listOf("3h 19m · 54%", "No seu normal: 3h 10m a 3h 38m"),
            "REM" to listOf("1h 16m · 20%", "No seu normal: 1h 02m a 1h 27m"),
            "Acordado" to listOf("22 min · 6%", "No seu normal: 18 a 27 min"),
        )
        assertEquals("one line for each stage, and what they are the usual of", 5, usual().size)
        assertEquals("O seu normal aqui é o da média de noites com esta duração.", usual().last())
        explain("Médias por estágio")
        assertSees("Uma noite curta tem menos REM, porque a maior parte dele vem perto da manhã.")
        assertSees("Ele é mais estreito que o de uma noite só, porque a média muda menos.")
    }

    /** The square with a stage's colour stood beside its time, and with the usual under that still lower. */
    @Test
    fun `the colour of a stage stands beside its name`() {
        sixWeeksBefore(week)
        eachOf(week) { night(it) }
        open()
        asleep()
        assertTold("Profundo" to listOf("1h 15m · 20%", "No seu normal: 1h 02m a 1h 22m"))
        val page = screen()
        val card = parts().filter { inWindow(it) && SemanticsActions.GetTextLayoutResult in it.config }.dropWhile { words(it) != "Médias por estágio" }
        STAGES.forEach { stage ->
            val name = card.first { words(it) == stage }
            val mark = page.iconBeside(name, wide = 14f)
            assertEquals(stage, name.size.height / 2f, (mark.first + mark.last) / 2f - name.boundsInRoot.top, 4f)
        }
    }

    @Test
    fun `a little less REM every night of a week is told of its average, though of none of its nights`() {
        sixWeeksBefore(week)
        eachOf(week) { night(it, rem = 60) }
        open()
        asleep()
        assertTold("REM" to listOf("1h 00m · 16%", "Abaixo do seu normal: 1h 02m a 1h 27m"), "Profundo" to listOf("1h 15m · 20%", "No seu normal: 1h 02m a 1h 22m"))
        assertNotEquals("out of it, in the colour that says so", colour("No seu normal: 1h 02m a 1h 22m"), colour("Abaixo do seu normal: 1h 02m a 1h 27m"))
        go(Route.Sleep(week, Period.DAY))
        assertSees("No seu normal: 53 min a 1h 36m")
    }

    @Test
    fun `a month is held against the six weeks before it, more narrowly`() {
        sixWeeksBefore(month)
        eachOf(month, month.lengthOfMonth()) { night(it, deep = 60, awake = 40) }
        open()
        asleep(month, Period.MONTH)
        assertTold(
            "Profundo" to listOf("1h 00m · 15%", "Abaixo do seu normal: 1h 04m a 1h 19m"),
            "REM" to listOf("1h 16m · 20%", "No seu normal: 1h 05m a 1h 24m"),
            "Acordado" to listOf("40 min · 10%", "Acima do seu normal: 21 a 27 min"),
        )
    }

    @Test
    fun `with fewer than seven nights before it nothing is said of a stage`() {
        sixWeeksBefore(week, nights = 6)
        eachOf(week) { night(it, rem = 20) }
        open()
        asleep()
        assertTold("REM" to listOf("20 min · 5%"))
        // The night before is read for the same page: once its number has a place, the stages would have theirs.
        settle(600)
        assertEquals(emptyList<String>(), usual())
    }

    /** Ten nights of an illness make almost any deep sleep usual, until they are marked. */
    @Test
    fun `marking the days of an illness moves the usual of the stages on the open page`() {
        sixWeeksBefore(week)
        for (i in 3L..12L) night(week.minusDays(i), asleep = 420, deep = 10, awake = 90)
        eachOf(week) { night(it, deep = 50) }
        open()
        asleep()
        fun place() = told().getValue("Profundo").getOrNull(1).orEmpty()
        assertTrue(place(), await { place().startsWith("No seu normal: ") })
        for (i in 3L..12L) SleepDiaryStore.save(app, week.minusDays(i).toEpochDay(), SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        assertTrue(place(), await { place().startsWith("Abaixo do seu normal: ") })
    }

    /** A night whose stages are only drawn counts in the averages, and nobody knows it when the usual is worked out. */
    @Test
    fun `what is usual for the average of other nights than those on the card isn't told`() {
        sixWeeksBefore(week)
        eachOf(week) { night(it, told = it != week.plusDays(2)) }
        open()
        asleep()
        assertTrue("${card()}", await { "Médias calculadas em 7 noites com todos os estágios registrados." in card() })
        settle(600)
        assertEquals(emptyList<String>(), usual())
    }

    private companion object {
        val STAGES = listOf("Profundo", "Leve", "REM", "Acordado")
    }
}
