package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/** "Sua rotina", in Histórico: two averages always differ a little, and only what goes beyond how the days differ by themselves is a change. */
class RoutineChangesTest : InTheMorning() {
    private val today get() = LocalDate.now()
    private val offset get() = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds

    /** The month before this one, which is over. */
    private val month: LocalDate get() = Period.MONTH.startOf(today).minusMonths(1)
    private val monthBefore: LocalDate get() = month.minusMonths(1)

    /** A night for each of the [days] from [first] on: up at 7, after as many minutes as [asleep] gives. */
    private fun nights(first: LocalDate, days: Int = first.lengthOfMonth(), asleep: (Int) -> Int) = repeat(days) { i ->
        val back = ChronoUnit.DAYS.between(first.plusDays(i.toLong()), today)
        val end = at("07:00", back)
        val minutes = asleep(i)
        val start = end - minutes * 60
        store.putSleep(HealthStore.Sleep(start, end, offset, 0, minutes, 0, 0, null, null, null, false), listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "night$back")
    }

    /** [asleep] minutes, give or take up to [apart] from one night to the next. */
    private fun around(asleep: Int, apart: Int) = { i: Int -> asleep + listOf(-60, 45, -20, 70, 10, -50, 5)[i % 7] * apart / 70 }

    private fun openLastMonth() {
        open()
        go(Tab.TRENDS)
        tap("Mês")
        nodes().first { inWindow(it) && words(it) == "Período anterior" }.config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
    }

    /** What is written on the page in front, line by line. */
    private fun onPage(): List<String> = parts().filter(::inWindow).flatMap { words(it).lines() }.filter(String::isNotEmpty)

    private fun routine(): List<String> = onPage().dropWhile { it != "Sua rotina" }

    private fun told(line: String) = assertTrue("'$line' is not told: ${routine()}", await { routine().any { it.startsWith(line) } })

    @Test
    fun `an average that moves as such nights always make it move is no change`() {
        nights(monthBefore, asleep = around(400, apart = 70))
        nights(month, asleep = around(422, apart = 70))
        openLastMonth()
        told("Sem mudança clara em relação aos ${monthBefore.lengthOfMonth()} dias anteriores.")
        assertTrue("${routine()}", routine().none { "a mais" in it || "mais cedo" in it })
    }

    @Test
    fun `the same difference is one for whoever sleeps the same every night`() {
        nights(monthBefore, asleep = around(400, apart = 7))
        nights(month, asleep = around(422, apart = 7))
        openLastMonth()
        told("Em comparação com os ${monthBefore.lengthOfMonth()} dias anteriores")
        told("Sono: 22 min a mais")
        told("de 6h 40m para 7h 02m")
        told("Início do sono: 22 min mais cedo")
        assertTrue("${routine()}", routine().none { it.startsWith("Despertar: ") })
    }

    @Test
    fun `and a larger one is a change for anybody`() {
        nights(monthBefore, asleep = around(400, apart = 70))
        nights(month, asleep = around(470, apart = 70))
        openLastMonth()
        told("Sono: 1h ")
        told("Início do sono: 1h ")
    }

    /** The average of the same nights leads the page, so without the last one the card would give another number for one thing. */
    @Test
    fun `the last night counts as it does in the average above, and the steps of today wait for the day to end`() {
        val first = Period.WEEK.startOf(today).minusWeeks(12)
        val days = ChronoUnit.DAYS.between(first, today).toInt() + 1
        nights(first.minusWeeks(13), 91) { 300 }
        nights(first, days) { if (it == days - 1) 700 else 400 }
        repeat(days) { back -> store.putSummary(DailySummary(at("00:00", back.toLong()), offset, steps = if (back == 0) 40 else 8_000), Instant.now().epochSecond) }
        open()
        go(Tab.TRENDS)
        tap("Trimestre")
        val average = "6h %02dm".format((40 + 300f / days).roundToInt())
        told("de 5h 00m para $average")
        assertEquals(average, onPage().dropWhile { it != "Sono · média por noite" }[1])
        told("Passos: ${days - 1} de ${days - 1} dias")
        told("Sono: $days de $days dias")
    }

    @Test
    fun `days marked as unusual say nothing of how it was before`() {
        nights(monthBefore) { if (it < 14) 200 else 400 }
        repeat(14) { SleepDiaryStore.save(app, monthBefore.plusDays(it.toLong()).toEpochDay(), SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key))) }
        nights(month) { 400 }
        openLastMonth()
        told("Sem mudança clara em relação aos ${monthBefore.lengthOfMonth()} dias anteriores.")
    }

    @Test
    fun `how a change is told from chance is said to whoever asks`() {
        nights(monthBefore) { 400 }
        nights(month) { 400 }
        openLastMonth()
        told("Médias dos dias com dados. Uma mudança aqui não diz o que a causou.")
        assertTrue("${routine()}", routine().none { "variação comum" in it })
        nodes().filter(::inWindow).dropWhile { words(it) != "Sua rotina" }.first { "Como é calculado" in words(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
            .config[SemanticsActions.OnClick].action?.invoke()
        told("Uma mudança só aparece quando passa da variação comum entre os seus dias.")
        told("Uma folga é comparada só com as outras folgas")
    }
}
