package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.FeltEffortStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.putSamples
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The weeks of training: their card on the Treinos tab, their page and what a workout gives them. The heart rate is in zone 1 from 90 on, in 3 from 126 and in 4 from 144. */
class TrainingWeeksScreenTest : RealApp() {
    private val store get() = app.features.health.store

    /** The first day of this week. */
    private val now = Period.WEEK.startOf(LocalDate.now())

    /** Early on a day of the week so many weeks [back], this one being 0. */
    private fun at(back: Int, day: Int = 0): Long = now.minusWeeks(back.toLong()).plusDays(day.toLong()).atTime(0, 5).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** A run of so many [minutes] in each of the last weeks before this one, the oldest first, in zone 4: four points a minute. */
    private fun before(vararg minutes: Int = USUAL) = minutes.forEachIndexed { i, m -> store.putBeats(at(minutes.size - i), m to 150) }

    /** Gives the workout of so many [minutes] begun [at] then this number, or takes it back. */
    private fun rate(at: Long, minutes: Int, rating: Int?) = FeltEffortStore.rate(app, Span(at, at + minutes * 60L), rating)

    /** The text that begins with [start], whole: what a row or a card says. */
    private fun row(start: String): String {
        assertTrue("nothing begins with '$start': ${texts().distinct().take(80)}", await { texts().any { it.startsWith(start) } })
        return texts().first { it.startsWith(start) }
    }

    private fun page(sport: String? = null) {
        open(height = 6000)
        go(Route.TrainingWeeks(sport))
    }

    @Test
    fun `the card holds the time of this week against the usual one, and opens the page`() {
        before()
        store.putBeats(at(0), 60 to 150)
        open(height = 6000)
        go(Tab.WORKOUTS)
        val card = row("Esta semana")
        assertTrue(card, card.startsWith("Esta semana 1h 00m 1 treino"))
        assertTrue(card, "Já acima do seu normal, de 20 a 55 min" in card)
        tap("Esta semana")
        assertExactly("Semanas de treino")
        assertExactly("Todos os treinos")
        assertExactly("240 pontos")
        assertExactly("Já acima do seu normal, de 79 a 218 pontos")
    }

    @Test
    fun `a week that isn't over is only told to be above`() {
        before()
        store.putBeats(at(0), 10 to 150)
        page()
        assertExactly("40 pontos")
        assertExactly("Seu normal é de 79 a 218 pontos por semana")
        tap("Duração")
        assertExactly("Seu normal é de 20 a 55 min por semana")
        tap("Zonas 4 e 5")
        assertExactly("10 min")
        assertExactly("Seu normal é de 20 a 55 min por semana")
    }

    @Test
    fun `a large sum has its thousands apart, in the figure and in the usual range`() {
        before(250, 260, 270, 250, 260, 270, 250)
        store.putBeats(at(0), 300 to 150)
        page()
        assertExactly("1.200 pontos")
        assertTrue("no range of large sums: ${texts().distinct().take(40)}", await { texts().any { Regex("Já acima do seu normal, de \\d{3} a 1\\.\\d{3} pontos").matches(it) } })
    }

    @Test
    fun `a week over is held against those before it`() {
        before(30, 40, 30, 50, 40, 30, 40, 50, 30, 10, 90)
        page()
        assertExactly("Nenhum treino ainda")
        tap("Semana anterior")
        assertExactly("360 pontos")
        assertExactly("Acima do seu normal, de 61 a 219 pontos")
        tap("Semana anterior")
        assertExactly("40 pontos")
        assertExactly("Abaixo do seu normal, de 69 a 228 pontos")
        tap("Semana anterior")
        assertExactly("120 pontos")
        assertSees("Dentro do seu normal, ")
        assertFalse("no week in this one's past is this week", sees("Esta semana"))
    }

    @Test
    fun `without seven weeks to go by it says how many are missing`() {
        before(30, 40, 30)
        store.putBeats(at(0), 10 to 150)
        open(height = 6000)
        go(Tab.WORKOUTS)
        assertTrue(row("Esta semana"), "Faltam 4 semanas para saber seu normal" in row("Esta semana"))
        go(Route.TrainingWeeks())
        assertExactly("Faltam 4 semanas para saber seu normal")
        tap("Semana anterior")
        assertExactly("Faltaram 5 semanas antes desta para saber seu normal")
    }

    @Test
    fun `a trip doesn't count for what is usual, as soon as it is told`() {
        before(30, 40, 30, 50, 40, 30, 40)
        page()
        assertExactly("Seu normal é de 83 a 205 pontos por semana")
        val first = now.minusWeeks(3).toEpochDay()
        LifeModeStore.save(app, LifeModes.Period("trip", LifeMode.TRAVEL, first, first + 6))
        assertExactly("Falta 1 semana para saber seu normal")
    }

    @Test
    fun `a bar tells its week, and a second tap opens it`() {
        before()
        page()
        val told = tips("Esforço por semana")
        assertEquals("every week of the chart", 12, told.size)
        assertTrue("$told", told[10].endsWith(" · 160 pontos ›"))
        assertTrue("this one is open: $told", told[11].endsWith(" · Nenhum treino"))
        val first = 0.5f / 12
        assertTrue(touched("Esforço por semana", first).orEmpty().endsWith(" · 120 pontos ›"))
        touched("Esforço por semana", first)
        assertExactly("120 pontos")
        assertFalse(sees("Esta semana"))
    }

    @Test
    fun `the time in each zone is held against that of all the weeks`() {
        before()
        store.putBeats(at(0), 10 to 80, 10 to 100, 20 to 130)
        page()
        assertExactly("Tempo em cada zona")
        assertEquals("Abaixo da zona 1 10 min · 2% nas 12 semanas 25%", row("Abaixo da zona 1"))
        assertEquals("Zona 1 10 min · 2% nas 12 semanas 25%", row("Zona 1"))
        assertEquals("Zona 3 20 min · 5% nas 12 semanas 50%", row("Zona 3"))
        assertEquals("Zona 4 0 min · 91% nas 12 semanas 0%", row("Zona 4 "))
        assertFalse("nobody was in it", sees("Zona 5"))
        assertFalse(sees("Zona 2"))
        assertFalse("the names of the two bars say nothing without the bars: ${heard()}", "Esta semana" in heard())
    }

    @Test
    fun `a week without training has the zones of all the weeks to tell, and says so`() {
        before()
        page()
        assertExactly("Nenhum treino ainda")
        assertEquals("Zona 4 7h 00m 100%", row("Zona 4 "))
        assertTrue("nobody knows of when the lines are: ${heard()}", "As 12 semanas" in heard())
    }

    @Test
    fun `a zone that comes to nothing in a hundred isn't told`() {
        before()
        store.putBeats(at(5, day = 1), 1 to 80)
        store.putDone(at(0), RUN, seconds = 3_600)
        store.putSamples(at(0), List(361) { HealthStore.Sample(at(0) + it * 10, if (it < 3) 130 else 150, null, null) })
        page()
        assertEquals("Zona 3 menos de 1 min · 0% nas 12 semanas 1%", row("Zona 3"))
        assertFalse("a minute of eight hours", sees("Abaixo da zona 1"))
    }

    @Test
    fun `each workout of the week tells its share, as its own page does`() {
        store.putBeats(at(0), 30 to 150)
        store.putBeats(at(0) + 7_200, 40 to 100, sport = RIDE)
        store.putBeats(at(1), 50 to 150)
        page()
        assertExactly("160 pontos")
        assertExactly("Treinos da semana")
        assertTrue(row("Corrida ao ar livre").endsWith("120 pontos"))
        tap("Duração")
        assertTrue(row("Ciclismo ao ar livre").endsWith("40 min"))
        tap("Esforço")
        assertTrue(row("Ciclismo ao ar livre").endsWith("40 pontos"))
        tap("Ciclismo ao ar livre")
        assertExactly("Esforço 40 pontos 1 ponto por minuto na zona 1, até 5 na zona 5")
        // Which one that is stands beside its name.
        assertExactly("1 · Leve")
        assertExactly("5 · VO₂ máximo")
    }

    @Test
    fun `the type chosen on the tab is the one of the page`() {
        store.putBeats(at(0), 30 to 150)
        store.putBeats(at(0) + 7_200, 40 to 100, sport = RIDE)
        open(height = 6000)
        go(Tab.WORKOUTS)
        tap("Todos os tipos")
        tap("Ciclismo ao ar livre")
        assertTrue(row("Esta semana"), row("Esta semana").startsWith("Esta semana 40 min 1 treino"))
        tap("Esta semana")
        assertExactly("40 pontos")
        assertFalse(sees("Todos os treinos"))
        assertFalse(sees("Corrida ao ar livre"))
    }

    @Test
    fun `without a heart rate only the time is added up`() {
        store.putDone(at(0), RUN, seconds = 1_800)
        page()
        assertExactly("30 min")
        assertSees("Nenhum treino destas semanas tem batimento")
        for (gone in listOf("pontos", "Zonas 4 e 5", "Tempo em cada zona")) assertFalse(gone, sees(gone))
    }

    @Test
    fun `without zones to go by it asks for the profile`() {
        store.putBeats(at(0), 30 to 150)
        open(height = 6000)
        runBlocking { app.features.update { it.copy(profile = null) } }
        go(Route.TrainingWeeks())
        assertExactly("30 min")
        assertSees("o app precisa das suas zonas de frequência cardíaca")
        tap("Preencher o perfil")
        assertSees("Definir perfil e metas")
    }

    @Test
    fun `a heart rate with holes leaves the points as the least they were`() {
        before()
        store.putDone(at(0), RUN, seconds = 3_600)
        store.putSamples(at(0), List(181) { HealthStore.Sample(at(0) + it * 10, 150, null, null) })
        page()
        assertExactly("120 pontos")
        assertExactly("Só 50% do tempo de treino tem batimento, então o número real pode ser maior.")
        assertTrue(tips("Esforço por semana").last(), tips("Esforço por semana").last().endsWith(" · pelo menos 120 pontos"))
        assertEquals("Sem batimento 30 min · 6% nas 12 semanas 50%", row("Sem batimento"))
        tap("Duração")
        assertExactly("1h 00m")
        assertFalse("nothing is missing of the time", sees("o número real pode ser maior"))
        tap("Corrida ao ar livre")
        assertExactly("Esforço 120 pontos Só 50% do treino tem batimento, então foi pelo menos isso")
    }

    @Test
    fun `the numbers that the user gave add up too, against their own usual`() {
        before()
        USUAL.forEachIndexed { i, m -> rate(at(USUAL.size - i), m, 5) }
        store.putBeats(at(0), 60 to 150)
        rate(at(0), 60, 7)
        page()
        assertExactly("240 pontos")
        tap("Sua nota")
        assertExactly("420 pontos")
        assertExactly("Já acima do seu normal, de 99 a 273 pontos")
        assertTrue(row("Corrida ao ar livre"), row("Corrida ao ar livre").endsWith(" · 1h 00m · nota 7 420 pontos"))
        val told = tips("Sua nota por semana")
        assertTrue("$told", told[10].endsWith(" · 200 pontos ›"))
        assertFalse("nothing is missing", sees("o número real pode ser maior"))
        tap("Semana anterior")
        assertExactly("200 pontos")
        assertSees("Dentro do seu normal, ")
    }

    @Test
    fun `a workout without a number leaves its week's points as the least they were`() {
        store.putBeats(at(0), 30 to 150)
        store.putBeats(at(0) + 7_200, 40 to 100, sport = RIDE)
        rate(at(0), 30, 6)
        page()
        tap("Sua nota")
        assertExactly("180 pontos")
        assertExactly("Só 1 de 2 treinos tem nota, então o número real pode ser maior.")
        assertTrue(tips("Sua nota por semana").last(), tips("Sua nota por semana").last().endsWith(" · pelo menos 180 pontos"))
        assertTrue(row("Ciclismo ao ar livre"), row("Ciclismo ao ar livre").endsWith(" · 40 min Sem nota"))
        tap("Esforço")
        assertExactly("160 pontos")
        assertFalse("the heart rate is all there", sees("o número real pode ser maior"))
    }

    @Test
    fun `without a heart rate the numbers still tell how hard it was`() {
        store.putDone(at(0), STRENGTH, seconds = 2_700)
        page()
        assertExactly("45 min")
        assertFalse("nobody gave one yet", sees("Sua nota"))
        rate(at(0), 45, 8)
        tap("Sua nota")
        assertExactly("360 pontos")
        assertExactly("Nenhum treino destas semanas tem batimento, então não dá para somar o esforço nem as zonas.")
        for (gone in listOf("Esforço", "Zonas 4 e 5", "Tempo em cada zona")) assertFalse(gone, sees(gone))
        rate(at(0), 45, null)
        assertExactly("45 min")
        assertGone("Sua nota")
    }

    @Test
    fun `a week that nobody gave a number to says so, and one before them all isn't asked for any`() {
        before(30, 40, 30, 50, 40, 30, 40, 50, 30, 40, 40, 20)
        rate(at(1), 20, 5)
        store.putBeats(at(0), 10 to 150)
        page()
        tap("Sua nota")
        assertExactly("Sem nota")
        assertExactly("Faltam 6 semanas para saber seu normal")
        tap("Semana anterior")
        assertExactly("100 pontos")
        assertExactly("Faltaram 7 semanas antes desta para saber seu normal")
        tap("Semana anterior")
        assertExactly("160 pontos")
        assertFalse("no week up to this one has a number", sees("Sua nota"))
        tap("Próxima semana")
        assertExactly("100 pontos")
    }

    @Test
    fun `how it is worked out is told for what is shown`() {
        before()
        page()
        explain("Todos os treinos")
        assertSees("É o método de Edwards (1993)")
        assertSees("nove em cada dez das semanas anteriores")
        assertSees("não prevê lesão")
        tap("Duração")
        assertFalse(sees("Edwards"))
        assertSees("nove em cada dez das semanas anteriores")
        rate(at(1), 40, 5)
        tap("Sua nota")
        assertSees("Os pontos são a nota vezes os minutos do treino")
        assertSees("antes da primeira nota")
        assertSees("não prevê lesão")
        assertFalse(sees("Edwards"))
    }

    private companion object {
        /** Eleven weeks: with four points a minute, 79 to 218 points or 20 to 55 minutes are usual after them. */
        val USUAL = intArrayOf(30, 40, 30, 50, 40, 30, 40, 50, 30, 40, 40)
        const val RUN = 1
        const val RIDE = 6
        const val STRENGTH = 308
    }
}
