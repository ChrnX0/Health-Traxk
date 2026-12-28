package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/** A month of sleep beside an earlier one on the page Sono, told in words that need no legend. */
class ComparedMonthsTest : InTheMorning() {
    /** The last month that is over, whatever the date is: the one under way may have a single night. */
    private val last: YearMonth get() = YearMonth.now().minusMonths(1)
    private val before: YearMonth get() = last.minusMonths(1)

    /** A night for each of the [days] of [month], the ones it ended on. */
    private fun nights(month: YearMonth, from: String, to: String, days: IntRange = 1..month.lengthOfMonth()) =
        days.forEach { night(ChronoUnit.DAYS.between(month.atDay(it), LocalDate.now()), from to to) }

    /** With the year where it isn't this one. */
    private fun name(month: YearMonth, language: String = "pt-BR"): String {
        val year = if (month.year == LocalDate.now().year) "" else if (language == "pt-BR") " 'de' yyyy" else " yyyy"
        return month.format(DateTimeFormatter.ofPattern("MMMM$year", Locale.forLanguageTag(language)))
    }

    private fun look(month: YearMonth, language: String = "pt-rBR") {
        open(language, height = 8000)
        go(Route.Sleep(month.atDay(10), Period.MONTH))
    }

    private fun nap(day: LocalDate) {
        val start = day.atTime(14, 0).atZone(ZoneId.systemDefault())
        val at = start.toEpochSecond()
        store.putSleep(HealthStore.Sleep(at, at + 2_400, start.offset.totalSeconds, 0, 40, 0, 0, null, 55, 96, nap = true), listOf(HealthStore.Stage(at, at + 2_400, SleepStage.LIGHT)), "nap$at")
    }

    private fun months() = nodes().dropWhile { words(it) != TITLE }.filter { SemanticsProperties.Selected in it.config }
    private fun chosen() = months().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map(::words)

    @Test
    fun `a month is held against the one before it in whole words`() {
        noHolidays()
        nights(last, "23:00", "06:30")
        nights(before, "23:30", "06:35")
        look(last)
        assertSees(TITLE)
        assertSees("${last.lengthOfMonth()} noites em ${name(last)} · ${before.lengthOfMonth()} noites em ${name(before)}")
        said("Tempo de sono: 25 min a mais", "7h 30m em ${name(last)} e 7h 05m em ${name(before)}.", "A diferença deve ser de")
        said("Início do sono: 30 min mais cedo", "23:00 em ${name(last)} e 23:30 em ${name(before)}.")
        assertEquals("the only other month there is needs no choice", emptyList<String>(), months().map(::words))
        // When they began is told above, and is no other thing that changed.
        assertGone("Isto também mudou entre os dois períodos")
        explain(TITLE)
        assertSees("Cada noite é comparada só com noites do outro mês que terminaram no mesmo tipo de dia (trabalho ou folga). Os dias que você marcou como atípicos ficam de fora.")
        assertSees("cerca de 1 em cada 20 das que aparecem pode ser acaso")
    }

    @Test
    fun `it is told in English too, with the names of the months in capitals`() {
        noHolidays()
        nights(last, "23:00", "06:30")
        nights(before, "23:30", "06:35")
        look(last, "en-rUS")
        val (now, then) = name(last, "en-US") to name(before, "en-US")
        assertSees("${last.lengthOfMonth()} nights in $now · ${before.lengthOfMonth()} nights in $then")
        said("Time asleep: up 25 min", "7h 30m in $now and 7h 05m in $then.")
    }

    @Test
    fun `months that are alike say so`() {
        noHolidays()
        nights(last, "23:00", "06:30")
        nights(before, "23:00", "06:30")
        look(last)
        assertSees("Nenhuma diferença clara entre os dois meses.")
        said("Sem diferença que dê para notar:", "tempo de sono", "início do sono", "variação do horário de dormir")
    }

    /** Ten nights are what a month needs to be held against. The one of the year before is there for what goes by the season. */
    @Test
    fun `the other month is one of the three nearest with enough nights, or the same one of the year before`() {
        noHolidays()
        nights(last, "23:00", "07:00")
        nights(before, "23:00", "07:00", 5..13)
        nights(last.minusMonths(2), "23:00", "07:00", 5..14)
        // Ten as well, one of them on a trip, and a day with nothing but a nap.
        nights(last.minusMonths(3), "23:00", "07:00", 5..14)
        SleepDiaryStore.save(app, last.minusMonths(3).atDay(9).toEpochDay(), SleepDiaryStore.Entry(quality = 2, factors = setOf(SleepDiaryStore.Factor.TRAVEL.key)))
        nap(last.minusMonths(3).atDay(20))
        for (more in listOf(4L, 5, 6, 11)) nights(last.minusMonths(more), "23:00", "06:30")
        nights(last.minusMonths(12), "23:00", "06:00")
        look(last)
        assertSees(TITLE)
        await { months().size == 4 }
        assertEquals(listOf(2L, 4, 5, 12).map { name(last.minusMonths(it)).replaceFirstChar(Char::titlecase) }, months().map(::words))
        assertEquals("the nearest one, until another is chosen", months().take(1).map(::words), chosen())
        said("Sem diferença que dê para notar:", "tempo de sono")
        val yearBefore = name(last.minusMonths(12))
        explain(TITLE, yearBefore.replaceFirstChar(Char::titlecase))
        said("Tempo de sono: 1h 00m a mais", "8h 00m em ${name(last)} e 7h 00m em $yearBefore.")
        rotate()
        said("Tempo de sono: 1h 00m a mais", "8h 00m em ${name(last)} e 7h 00m em $yearBefore.")
        assertEquals("a turned phone keeps the choice", listOf(yearBefore.replaceFirstChar(Char::titlecase)), chosen())
    }

    /** After months with the band in a drawer it is one of the three nearest too, and there once. */
    @Test
    fun `the same month of the year before can be the only one there is`() {
        noHolidays()
        nights(last, "23:00", "07:00")
        nights(last.minusMonths(12), "23:00", "06:00")
        look(last)
        said("Tempo de sono: 1h 00m a mais", "8h 00m em ${name(last)} e 7h 00m em ${name(last.minusMonths(12))}.")
        assertEquals("the only other month there is needs no choice", emptyList<String>(), months().map(::words))
    }

    @Test
    fun `a chosen month that loses its tenth night gives its place to the nearest one that has it`() {
        noHolidays()
        val chosen = last.minusMonths(2)
        nights(last, "23:00", "07:00")
        nights(before, "23:00", "07:00")
        nights(chosen, "23:00", "06:00", 5..14)
        nights(last.minusMonths(3), "23:00", "07:00")
        look(last)
        explain(TITLE, name(chosen).replaceFirstChar(Char::titlecase))
        said("Tempo de sono: 1h 00m a mais", "8h 00m em ${name(last)} e 7h 00m em ${name(chosen)}.")
        SleepDiaryStore.save(app, chosen.atDay(9).toEpochDay(), SleepDiaryStore.Entry(quality = 2, factors = setOf(SleepDiaryStore.Factor.TRAVEL.key)))
        assertSees("${before.lengthOfMonth()} noites em ${name(before)}")
        assertEquals(listOf(name(before).replaceFirstChar(Char::titlecase)), chosen())
        assertEquals(listOf(1L, 3).map { name(last.minusMonths(it)).replaceFirstChar(Char::titlecase) }, months().map(::words))
    }

    @Test
    fun `a month with few nights says how many it takes`() {
        noHolidays()
        nights(last, "23:00", "06:30", 5..13)
        nights(before, "23:00", "06:30")
        look(last)
        assertSees("9 noites em ${name(last)} · ${before.lengthOfMonth()} noites em ${name(before)}")
        assertSees("Para comparar, cada período precisa de pelo menos 10 noites.")
        assertGone("Nenhuma diferença clara")
    }

    /** Of a week against another luck tells nearly all. */
    @Test
    fun `the first month with nights has none to be held against, and a week never has`() {
        noHolidays()
        nights(last, "23:00", "06:30")
        nights(before, "23:00", "06:30")
        look(before)
        assertSees("Compartilhar PDF do sono")
        waitForReaders()
        assertGone("Comparar")
        back()
        go(Route.Sleep(last.atDay(20), Period.WEEK))
        assertSees("Compartilhar PDF do sono")
        waitForReaders()
        assertGone("Comparar")
        assertGone("A partir de")
    }

    /** The late coffees came with the shorter nights, and yet they don't have to be the reason. */
    @Test
    fun `what else changed between the months is told beside the difference`() {
        noHolidays()
        nights(last, "23:00", "05:50")
        nights(before, "23:00", "06:30")
        for (month in listOf(last, before)) for (day in 1..month.lengthOfMonth()) {
            val coffee = month == last && day % 2 == 0
            SleepDiaryStore.save(app, month.atDay(day).toEpochDay(), SleepDiaryStore.Entry(quality = 4, factors = if (coffee) setOf(SleepDiaryStore.Factor.CAFFEINE.key) else emptySet()))
        }
        look(last)
        said("Tempo de sono: 40 min a menos", "6h 50m em ${name(last)} e 7h 30m em ${name(before)}.")
        assertSees("Isto também mudou entre os dois períodos e pode explicar a diferença:")
        val half = (last.lengthOfMonth() / 2 * 100.0 / last.lengthOfMonth()).roundToInt()
        assertSees("Cafeína tarde: $half% das noites em ${name(last)}, 0% em ${name(before)}")
    }

    /** Two months are many nights to read. Until they are, no month stands beside the numbers of another. */
    @Test
    fun `until the chosen month is read, the numbers stay with the names of those they are of`() {
        noHolidays()
        val chosen = last.minusMonths(2)
        nights(last, "23:00", "07:00")
        nights(before, "23:00", "07:00")
        nights(chosen, "23:00", "06:00")
        look(last)
        assertSees("${before.lengthOfMonth()} noites em ${name(before)}")
        // Who reads the nights asks the diary which ones are marked, and waits for as long as an answer is being changed.
        SleepDiaryStore.update(app, 0) { answer ->
            explain(TITLE, name(chosen).replaceFirstChar(Char::titlecase))
            assertEquals(listOf(name(chosen).replaceFirstChar(Char::titlecase)), chosen())
            assertSees("${before.lengthOfMonth()} noites em ${name(before)}")
            said("Sem diferença que dê para notar:", "tempo de sono")
            answer
        }
        said("Tempo de sono: 1h 00m a mais", "8h 00m em ${name(last)} e 7h 00m em ${name(chosen)}.")
    }

    /** The diary of the morning is a page away, and the band can bring a night of before while it is read. */
    @Test
    fun `a night that arrives meanwhile counts at once, and one marked as unusual is left out`() {
        noHolidays()
        nights(last, "23:00", "06:30", 2..last.lengthOfMonth())
        nights(before, "23:00", "06:30")
        look(last)
        assertSees("${last.lengthOfMonth() - 1} noites em ${name(last)}")
        nights(last, "23:00", "06:30", 1..1)
        store.notifyChanged()
        assertSees("${last.lengthOfMonth()} noites em ${name(last)}")
        SleepDiaryStore.save(app, last.atDay(4).toEpochDay(), SleepDiaryStore.Entry(quality = 2, factors = setOf(SleepDiaryStore.Factor.TRAVEL.key)))
        assertSees("${last.lengthOfMonth() - 1} noites em ${name(last)}")
    }

    private companion object {
        const val TITLE = "Comparar com outro mês"
    }
}
