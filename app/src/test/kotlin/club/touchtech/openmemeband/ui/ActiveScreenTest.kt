package club.touchtech.openmemeband.ui

import android.content.ContentValues
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Active minutes: the week's page, its tile on Hoje and its row in Histórico. */
class ActiveScreenTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()

    /** The first day of this week and of the one before, which is over whatever day the test runs on. */
    private val now = Period.WEEK.startOf(today, DayOfWeek.SUNDAY)
    private val last = now.minusWeeks(1)

    private fun put(table: String, vararg values: Pair<String, Any>) {
        val row = ContentValues()
        values.forEach { (k, v) -> row.put(k, (v as Number).toLong()) }
        app.features.health.store.writableDatabase.insertWithOnConflict(table, null, row, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds
    private fun minute(at: Long, vararg values: Pair<String, Any>) = put("minutes", "ts" to at, "tz" to offset(at), *values)

    /** The band on the wrist, with nothing done. */
    private fun worn(day: LocalDate, hours: IntRange = 0..23) = hours.forEach { minute(at(day, it), "hr" to 62, "intensity" to 7) }

    private fun wornUntilNow() = generateSequence(now) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }
        .forEach { worn(it, 0..if (it == today) LocalTime.now().hour else 23) }

    private fun active(from: Long, moderate: Int, vigorous: Int = 0) =
        repeat(moderate + vigorous) { minute(from + it * 60L, "steps" to 110, "hr" to 120, "intensity" to if (it < moderate) 3 else 4) }

    private fun workout(start: Long, minutes: Int, sport: Int) = put(
        "workouts", "start" to start, "end_ts" to start + minutes * 60L, "tz" to offset(start), "sport" to sport, "file_subtype" to 0,
        "duration_s" to minutes * 60, "avg_hr" to 130,
    )

    private fun says(text: String) = assertExactly(text)

    /** All of last week worn, with a walk of 60 minutes on Monday and 18 hard minutes of strength training on Wednesday. */
    private fun lastWeek() {
        for (i in 0L..6L) worn(last.plusDays(i))
        active(at(last.plusDays(1), 7, 1), moderate = 60)
        val strength = at(last.plusDays(3), 18)
        workout(strength, 18, sport = 308)
        // In a workout the band tells of a minute in the record after it.
        active(strength + 60, moderate = 0, vigorous = 18)
    }

    @Test
    fun `a week over is held against what is recommended`() {
        lastWeek()
        open()
        assertEquals("the week these tests count on", DayOfWeek.SUNDAY, Period.firstDayOfWeek())
        go(Route.ActiveMinutes(last.plusDays(2)))
        says("96 de 150 min")
        assertSees("Ficou 54 min abaixo do mínimo recomendado")
        says("Moderados 60 min")
        says("Intensos, valem 2× 18 min")
        assertSees("Bem medido")
        assertFalse("no day of it is left to do more", sees("por dia até"))
    }

    @Test
    fun `the chart says on which day there was strength training`() {
        lastWeek()
        open()
        go(Route.ActiveMinutes(last.plusDays(2)))
        assertSees("Moderados")
        val tips = tips("Minutos ativos de cada dia")
        assertEquals("$tips", listOf(3), tips.indices.filter { "Treino de força" in tips[it] })
    }

    @Test
    fun `this week says how much a day is still missing`() {
        wornUntilNow()
        active(at(today, 0, 1), moderate = 10)
        open()
        go(Route.ActiveMinutes())
        says("10 de 150 min")
        assertSees("Faltam 140 min para o mínimo recomendado")
        val left = 7 - (today.toEpochDay() - now.toEpochDay()).toInt()
        if (left == 1) assertSees("A semana termina hoje") else assertSees("${(140 + left - 1) / left} min por dia até sábado")
        assertSees("Esta semana")
    }

    @Test
    fun `within and above the range say so`() {
        for (i in 0L..6L) for (week in listOf(last, last.minusWeeks(1))) worn(week.plusDays(i))
        active(at(last, 7, 1), moderate = 150)
        active(at(last.minusWeeks(1), 7, 1), moderate = 1, vigorous = 150)
        open()
        go(Route.ActiveMinutes(last))
        says("150 de 150 min")
        assertSees("Ficou dentro do recomendado, de 150 a 300 min")
        tap("Semana anterior")
        says("301 de 150 min")
        assertSees("Passou de 300 min, o topo do recomendado")
    }

    @Test
    fun `days nobody measured make the week a minimum`() {
        for (i in 0L..4L) worn(last.plusDays(i))
        active(at(last, 7, 1), moderate = 20)
        open()
        go(Route.ActiveMinutes(last))
        says("20 de 150 min")
        assertSees("Sem leituras em 2 dias")
        assertSees("pelo menos isso")
    }

    @Test
    fun `too few readings give no number`() {
        worn(last, 8..9)
        active(at(last, 8, 1), moderate = 20)
        open()
        go(Route.ActiveMinutes(last))
        assertSees("Poucas leituras nesta semana")
        assertFalse(sees("de 150 min"))
        assertFalse(sees("abaixo do mínimo"))
    }

    @Test
    fun `a week with nothing says so`() {
        open()
        go(Route.ActiveMinutes(last))
        assertSees("Sem registros nesta semana")
        assertFalse(sees("de 150 min"))
    }

    @Test
    fun `the minutes are told apart by where they came from`() {
        lastWeek()
        open()
        go(Route.ActiveMinutes(last))
        assertSees("De onde vieram")
        // A row that opens is read as one: name, minutes, when and how hard.
        assertTrue(texts().toString(), await { texts().any { it.startsWith("Treino de força 36 min") && it.endsWith("18 intensos") } })
        assertSees("Fora dos treinos")
        assertSees("Treino de força em 1 dia")
        tap("Treino de força 36 min")
        assertSees("Exportar")
    }

    @Test
    fun `the table has every day`() {
        for (i in 0L..5L) worn(last.plusDays(i))
        active(at(last.plusDays(1), 7, 1), moderate = 30, vigorous = 1)
        open()
        go(Route.ActiveMinutes(last))
        tap("Ver em texto")
        assertSees("30 moderados, 1 intenso")
        assertSees("Nenhum minuto ativo")
        assertTrue(texts().toString(), await { texts().any { it.endsWith(" Sem leituras") } })
    }

    @Test
    fun `minutes worked out without the band's measure are counted apart`() {
        for (i in 0L..6L) worn(last.plusDays(i))
        repeat(12) { minute(at(last, 7, 1) + it * 60L, "steps" to 110) }
        open()
        go(Route.ActiveMinutes(last))
        says("12 de 150 min")
        assertSees("12 min foram estimados")
    }

    @Test
    fun `weeks before give the usual one and a bar each`() {
        for (week in 1L..4L) for (i in 0L..6L) worn(now.minusWeeks(week).plusDays(i))
        active(at(last.minusWeeks(1), 7, 1), moderate = 100)
        active(at(last.minusWeeks(2), 7, 1), moderate = 80)
        active(at(last, 7, 1), moderate = 40)
        open()
        go(Route.ActiveMinutes(last))
        assertSees("Sua média nas 3 semanas anteriores com leituras: 60 min")
        assertSees("Semana a semana")
    }

    @Test
    fun `Hoje has the day and the week, and opens the page`() {
        wornUntilNow()
        active(at(today, 0, 1), moderate = 4, vigorous = 3)
        open()
        says("Minutos ativos 10 min 10 min na semana · meta de 150")
        tap("Minutos ativos")
        says("10 de 150 min")
    }

    @Test
    fun `body energy only takes room when the band sends it`() {
        wornUntilNow()
        open()
        assertSees("Minutos ativos")
        assertFalse(sees("Energia do dia"))
        minute(at(today, 0, 2), "energy" to 71)
        app.features.health.store.notifyChanged()
        assertSees("Energia do dia")
    }

    @Test
    fun `the chooser of cards has the new one and says when energy shows`() {
        wornUntilNow()
        open()
        // Only the older Hoje opens it, and both follow what it says.
        runBlocking { app.features.update { it.copy(todayClassic = true) } }
        tap("Escolher cartões do resumo")
        assertUnder("Energia do dia", "Só quando há dados")
        assertTrue("not among them", inFront().any { words(it) == "Minutos ativos" })
        runBlocking { app.features.update { it.copy(todayClassic = false) } }
    }

    @Test
    fun `Historico has the week, and the average of a month's weeks`() {
        lastWeek()
        wornUntilNow()
        open()
        tap("Histórico")
        tap("Período anterior")
        assertSees("96 de 150 min")
        tap("Trimestre")
        assertSees("Média de 96 min por semana")
        tap("Minutos ativos")
        says("0 de 150 min")
    }

    private fun look(fontScale: Float, language: String = "pt-rBR") {
        lastWeek()
        wornUntilNow()
        open(language, height = 5200, fontScale = fontScale)
        go(Route.ActiveMinutes(last))
        settle(900)
        assertTrue("${texts()}", await { texts().any { it == "96 de 150 min" || it == "96 of 150 min" } })
        assertEquals(emptyList<String>(), cutTexts())
        assertEquals(emptyList<String>(), unnamed())
    }

    @Test
    fun `nothing is cut or without a name`() = look(1f)

    @Test
    fun `nothing is cut or without a name with large text`() = look(1.5f)

    @Test
    fun `nothing is cut or without a name in English`() = look(1.5f, "en-rUS")
}
