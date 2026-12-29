package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.monthFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The months of training: the way there from the Treinos tab, their page, and the heart rate of the runs of each at the same pace. */
class TrainingMonthsScreenTest : RealApp() {
    private val store get() = app.features.health.store
    private val today = LocalDate.now()

    /** The month so many [back], this one being 0. */
    private fun month(back: Int): YearMonth = YearMonth.from(today).minusMonths(back.toLong())

    private fun at(day: LocalDate, hour: Int = 0): Long = day.atTime(hour, 5).atZone(ZoneId.systemDefault()).toEpochSecond()

    private fun first(back: Int, hour: Int = 0): Long = at(month(back).atDay(1), hour)

    /** That month as a sentence says it: "julho de 2026". */
    private fun inside(back: Int, short: Boolean = false): String = monthFormat(Locale.forLanguageTag("pt-BR"), short).format(month(back)).replace('\u00a0', ' ')

    /** As a text begins with it: "Julho de 2026". */
    private fun name(back: Int, short: Boolean = false): String = inside(back, short).replaceFirstChar(Char::titlecase)

    private fun run(at: Long, km: Int, minutes: Int = km * 6, bpm: Int = 150, sport: Int = RUN) = store.putDone(at, sport, seconds = minutes * 60, metres = km * 1_000, avgHr = bpm)

    /** Four runs of half an hour at 6:00 a kilometre on the first day of a month. */
    private fun four(back: Int, bpm: Int, sport: Int = RUN) = repeat(4) { run(first(back, hour = it * 2), km = 5, bpm = bpm, sport = sport) }

    private fun says(text: String) = assertExactly(text)

    /** The text that begins with [start], whole: what a row or a card says. */
    private fun row(start: String): String {
        assertTrue("nothing begins with '$start': ${texts().distinct().take(80)}", await { texts().any { it.startsWith(start) } })
        return texts().first { it.startsWith(start) }
    }

    private fun page(sport: String? = RUNS, back: Int = 0) {
        open(height = 6000)
        go(Route.TrainingMonths(sport, month(back).atDay(1)))
    }

    @Test
    fun `the name of a month on the tab opens it, with the type chosen there`() {
        run(first(1), km = 8)
        run(first(1, hour = 4), km = 20, minutes = 60, sport = RIDE)
        run(first(0), km = 10)
        open(height = 6000)
        go(Tab.WORKOUTS)
        val head = name(1)
        assertEquals("$head 2 treinos · 1h 48m · 28,0 km", row(head))
        tap(head)
        says("Mês a mês")
        says(name(1))
        says("Todos os treinos")
        says("1h 48m")
        back()
        tap("Todos os tipos")
        tap("Ciclismo ao ar livre")
        tap(head)
        says("20,0 km")
        assertFalse(sees("Todos os treinos"))
    }

    @Test
    fun `this month is held against the one before up to the same day`() {
        run(first(0), km = 10)
        run(first(1), km = 8)
        run(at(month(1).atEndOfMonth()), km = 5)
        page()
        says("Este mês · ${inside(0)}")
        says("Corrida ao ar livre 10,0 km 1 treino · 1h 00m · 300 kcal")
        val until = today.minusMonths(1)
        says(if (until == month(1).atEndOfMonth()) "No mês anterior inteiro: 13,0 km" else "Até o mesmo dia do mês anterior: 8,0 km")
        says("Nos 12 meses: 3 treinos · 2h 18m · 23,0 km")
    }

    @Test
    fun `a month that is over is held against the whole of the one before`() {
        run(first(1), km = 8)
        run(at(month(2).atEndOfMonth()), km = 5)
        page(back = 1)
        says(name(1))
        says("8,0 km")
        says("No mês anterior inteiro: 5,0 km")
        tap("Mês anterior")
        says(name(2))
        says("5,0 km")
        says("No mês anterior inteiro: nenhum treino")
    }

    @Test
    fun `each measure has its own numbers`() {
        run(first(0), km = 10)
        run(first(1), km = 8)
        page()
        says("10,0 km")
        tap("Duração")
        says("1h 00m")
        says("1 treino · 10,0 km · 300 kcal")
        assertEquals("${name(1, short = true)} · 48 min ›", touched("Duração por mês", 10.5f / 12))
        tap("Treinos")
        says("1 treino")
        says("1h 00m · 10,0 km · 300 kcal")
        assertEquals("${name(0, short = true)} · 1 treino", touched("Treinos por mês", 11.5f / 12))
    }

    @Test
    fun `a bar tells its month, and a second tap opens it`() {
        run(first(0), km = 10)
        run(first(3), km = 8)
        page()
        val told = tips("Distância por mês")
        assertEquals("every month of the chart", 12, told.size)
        assertEquals("${name(3, short = true)} · 8,0 km ›", told[8])
        assertEquals("${name(2, short = true)} · Nenhum treino ›", told[9])
        assertEquals("this one is open", "${name(0, short = true)} · 10,0 km", told[11])
        touched("Distância por mês", 8.5f / 12)
        touched("Distância por mês", 8.5f / 12)
        says(name(3))
        says("8,0 km")
    }

    @Test
    fun `the page of all of them leads to each sport`() {
        run(first(0), km = 10)
        run(first(2), km = 40, minutes = 100, sport = RIDE)
        store.putStrength(first(1), seconds = 2_400)
        page(sport = null)
        says("Todos os treinos")
        assertFalse("kilometres of a run and of a ride are no one distance", sees("Distância"))
        says("Por esporte, nos 12 meses")
        assertEquals("Ciclismo ao ar livre 1 treino · 1h 40m 40,0 km", row("Ciclismo ao ar livre"))
        assertEquals("Treino de força 1 treino 40 min", row("Treino de força"))
        tap("Treino de força")
        says("Nenhum treino ainda")
        says("Nos 12 meses: 1 treino · 40 min")
        assertFalse(sees("Distância"))
        assertFalse(sees("Por esporte"))
    }

    @Test
    fun `whoever does one sport alone sees it at once`() {
        run(first(0), km = 10)
        page(sport = null)
        says("10,0 km")
        assertFalse(sees("Todos os treinos"))
        assertFalse(sees("Por esporte"))
    }

    @Test
    fun `without a workout in all those months it says so`() {
        run(first(13), km = 10)
        page()
        says("Nenhum treino nestes 12 meses")
        assertFalse(sees("Distância"))
    }

    @Test
    fun `the page of the weeks leads to the months`() {
        run(first(0), km = 10)
        open(height = 6000)
        go(Route.TrainingWeeks(RUNS))
        tap("Mês a mês")
        says("Este mês · ${inside(0)}")
        says("10,0 km")
    }

    @Test
    fun `the heart rate of a run at its pace leads to the months`() {
        store.putResting(54)
        four(1, bpm = 150)
        run(first(0), km = 5, bpm = 142)
        open(height = 8000)
        go(Route.Workout(first(0)))
        assertSees("Ritmo e batimento")
        tap("Mês a mês")
        says("Este mês · ${inside(0)}")
        says("Batimento no mesmo ritmo")
    }

    @Test
    fun `fewer beats at the same pace than three months before are told`() {
        store.putResting(54)
        four(3, bpm = 150)
        four(0, bpm = 142)
        page()
        says("Batimento no mesmo ritmo")
        says("8 bpm a menos que em ${inside(3)}")
        says("Para correr a 6:00 /km em ${inside(0)}")
        assertEquals("${name(3)} 150 bpm 4 corridas", row("${name(3)} 150"))
        assertEquals("${name(0)} 142 bpm 4 corridas", row("${name(0)} 142"))
        val told = tips("Corridas levadas a 6:00 /km")
        assertEquals("${name(3, short = true)} · média de 150 bpm em 4 corridas", told[8])
        assertEquals("${name(1, short = true)} · nenhuma corrida", told[10])
        explain("Batimento no mesmo ritmo")
        assertSees("45 corredores amadores")
        assertSees("não é um exame")
        assertFalse(sees("Na esteira"))
    }

    @Test
    fun `more beats are told, and what chance may give is no change`() {
        store.putResting(54)
        four(3, bpm = 150)
        four(1, bpm = 157)
        repeat(3) { run(first(0, hour = it * 2), km = 5, bpm = 140 + it) }
        page()
        says("7 bpm a mais que em ${inside(3)}")
        says("Para correr a 6:00 /km em ${inside(1)}")
        assertEquals("${name(0, short = true)} · 3 corridas, de 140 a 142 bpm", tips("Corridas levadas a 6:00 /km")[11])
        repeat(4) { run(first(0, hour = 6 + it * 2), km = 5, bpm = 151) }
        store.notifyChanged()
        says("Sem mudança clara desde ${inside(3)}")
    }

    @Test
    fun `a past month isn't told by what came after it`() {
        store.putResting(54, from = 200)
        four(4, bpm = 150)
        four(1, bpm = 142)
        four(0, bpm = 120)
        page(back = 1)
        says("8 bpm a menos que em ${inside(4)}")
        assertEquals("${name(1, short = true)} · média de 142 bpm em 4 corridas", tips("Corridas levadas a 6:00 /km").last())
    }

    @Test
    fun `with too few runs it says how many it takes`() {
        store.putResting(54)
        run(first(0), km = 5, bpm = 150)
        page()
        says("Faltam corridas para comparar os meses")
        assertSees("Um mês precisa de 4 corridas de 15 minutos ou mais, em ritmo parecido com 6:00 /km")
        assertEquals("${name(0, short = true)} · 1 corrida, 150 bpm", tips("Corridas levadas a 6:00 /km")[11])
        repeat(3) { run(first(0, hour = 2 + it * 2), km = 5, bpm = 150) }
        store.notifyChanged()
        says("Batimento no mesmo ritmo 150 bpm Para correr a 6:00 /km em ${inside(0)} Com outro mês de 4 corridas, o app compara os dois.")
    }

    @Test
    fun `without a resting heart rate it says what is missing`() {
        four(0, bpm = 150)
        page()
        says("Falta a sua frequência em repouso, que vem de uma noite com a pulseira.")
        store.putResting(54)
        store.notifyChanged()
        says("150 bpm")
        assertFalse(sees("Falta a sua frequência em repouso"))
    }

    @Test
    fun `only runs on level ground are held at one pace, and the treadmill says how it knows it`() {
        store.putResting(54)
        four(0, bpm = 150, sport = TRAIL)
        four(1, bpm = 150, sport = WALK)
        four(2, bpm = 150, sport = TREADMILL)
        page(sport = "Trail run")
        says("20,0 km")
        assertFalse(sees("Batimento no mesmo ritmo"))
        go(Route.TrainingMonths("Outdoor walk", month(1).atDay(1)))
        says("20,0 km")
        assertFalse(sees("Batimento no mesmo ritmo"))
        go(Route.TrainingMonths("Treadmill"))
        says("150 bpm")
        explain("Batimento no mesmo ritmo")
        assertSees("Na esteira a distância é uma estimativa da pulseira")
    }

    @Test
    fun `a thousand kilometres has the mark that a thousand calories has`() {
        repeat(12) { run(first(it), km = 100, minutes = 240, sport = RIDE) }
        page(sport = "Outdoor cycling")
        says("Nos 12 meses: 12 treinos · 48h 00m · 1.200,0 km")
    }

    @Test
    fun `how the months are added up is told`() {
        run(first(0), km = 10)
        page()
        explain("Corrida ao ar livre")
        assertSees("Um mês em andamento é comparado com o anterior até o mesmo dia.")
    }

    private companion object {
        const val RUNS = "Outdoor run"
        const val RUN = 1
        const val WALK = 2
        const val TREADMILL = 3
        const val TRAIL = 5
        const val RIDE = 6
    }
}
