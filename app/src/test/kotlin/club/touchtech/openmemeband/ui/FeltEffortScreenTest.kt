package club.touchtech.openmemeband.ui

import android.content.Context
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.FeltEffortStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.addConfirmedWorkout
import club.touchtech.openmemeband.health.putBandWorkout
import club.touchtech.openmemeband.health.putPhoneWorkout
import club.touchtech.openmemeband.health.workout
import club.touchtech.openmemeband.protocol.activity.FeltEffort.Given
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How hard a workout was, from 0 to 10, as its page asks for it and tells it. */
class FeltEffortScreenTest : RealApp() {
    private val store get() = app.features.health.store
    private val now = System.currentTimeMillis() / 1000

    /** A workout of 45 minutes that ended ten minutes ago, or so many [days] and ten minutes. Returns when it began. */
    private fun done(days: Int = 0, sport: Int = RUN): Long = (now - days * 86_400L - LASTS - 600).also { store.putDone(it, sport, seconds = LASTS) }

    private fun rate(start: Long, rating: Int?) = FeltEffortStore.rate(app, Span(start, start + LASTS), rating)

    private fun rated() = FeltEffortStore.given(app).associate { it.workout.start to it.rating }

    private fun page(start: Long) {
        open(height = 6000)
        go(Route.Workout(start))
        assertSees("Corrida ao ar livre")
    }

    @Test
    fun `a workout that is over is asked about, and one tap answers`() {
        val start = done()
        page(start)
        assertExactly("Quanto este treino exigiu de você?")
        tap("Dar uma nota")
        assertExactly("Pense no treino inteiro, não só no fim.")
        assertExactly("0 Repouso")
        assertExactly("8 Entre muito difícil e máximo")
        tap("7 Muito difícil")
        assertExactly("Sua nota 7 de 10 Muito difícil")
        assertGone("Pense no treino inteiro")
        assertExactly("315 pontos pela nota: 7 × 45 minutos de treino")
        assertEquals(listOf(Given(Span(start, start + LASTS), 7)), FeltEffortStore.given(app))
    }

    @Test
    fun `a number can be changed and taken back`() {
        val start = done()
        rate(start, 4)
        page(start)
        assertExactly("Sua nota 4 de 10 Um pouco difícil")
        tap("Mudar a nota")
        tap("5 Difícil")
        assertExactly("Sua nota 5 de 10 Difícil")
        tap("Mudar a nota")
        tap("Excluir a nota")
        assertExactly("Quanto este treino exigiu de você?")
        assertEquals(emptyMap<Long, Int>(), rated())
    }

    @Test
    fun `a number given, changed or taken back goes to Health Connect on its own`() {
        val start = done()
        open()
        val news = app.getSharedPreferences("health_connect_sync", Context.MODE_PRIVATE)
        // Each of them, for one may be the workout itself, which the app noticed only then.
        listOf(7, 4, null).forEach { rating ->
            val before = news.getLong("generation", 0)
            rate(start, rating)
            assertTrue("nothing was to be sent after $rating", await { news.getLong("generation", 0) > before })
        }
    }

    @Test
    fun `after two weeks nobody is asked any more, and a number that was given stays`() {
        val old = done(days = 15)
        page(old)
        assertSees("Duração")
        assertFalse(sees("Quanto este treino exigiu de você?"))
        rate(old, 6)
        assertExactly("Sua nota 6 de 10 Entre difícil e muito difícil")
        tap("Mudar a nota")
        tap("7 Muito difícil")
        assertExactly("Sua nota 7 de 10 Muito difícil")
    }

    @Test
    fun `it is held against the workouts of its sport before it`() {
        listOf(5, 7, 3, 7, 9).forEachIndexed { i, rating -> rate(done(days = 10 - i), rating) }
        rate(done(days = 4, sport = RIDE), 10)
        done(days = 3)
        val mine = done(days = 2)
        rate(mine, 7)
        rate(done(days = 1), 1)
        page(mine)
        assertExactly("Dos 5 treinos anteriores deste esporte que têm nota, 2 têm nota menor, 2 têm a mesma e 1 tem nota maior.")
        val told = tips("Nota dos treinos deste esporte")
        assertEquals(listOf("5 de 10 ›", "7 de 10 ›", "3 de 10 ›", "7 de 10 ›", "9 de 10 ›", "7 de 10"), told.map { it.substringAfter(" · ") })
    }

    @Test
    fun `with all of them on one side it says so in fewer words`() {
        val before = listOf(done(days = 5), done(days = 4))
        val mine = done()
        page(mine)
        for ((ratings, says) in listOf(
            listOf(5, 4, 8) to "Exigiu mais que os 2 treinos anteriores deste esporte que têm nota.",
            listOf(10, 9, 8) to "Exigiu menos que os 2 treinos anteriores deste esporte que têm nota.",
            listOf(8, 8, 8) to "A mesma nota dos 2 treinos anteriores deste esporte que têm nota.",
            listOf(9, 8, 8) to "Dos 2 treinos anteriores deste esporte que têm nota, 1 tem a mesma e 1 tem nota maior.",
            listOf(null, 6, 8) to "Antes deste, só um treino deste esporte tem nota: 6 de 10.",
        )) {
            (before + mine).zip(ratings).forEach { (start, rating) -> rate(start, rating) }
            assertExactly(says)
        }
        rate(before[1], null)
        assertGone("Antes deste")
        assertFalse("nothing to hold it against", sees("Nota dos treinos deste esporte"))
    }

    @Test
    fun `the number stays when the band's own record takes the place of the phone's`() {
        val start = now - LASTS - 600
        store.putPhoneWorkout(made(start))
        page(start)
        tap("Dar uma nota")
        tap("7 Muito difícil")
        assertExactly("Sua nota 7 de 10 Muito difícil")
        val own = start + 12
        store.putBandWorkout(made(own).copy(end = start + LASTS - 5), "test")
        store.notifyChanged()
        assertEquals("the phone's gave way", null, store.workout(start))
        go(Route.Workout(own))
        assertExactly("Sua nota 7 de 10 Muito difícil")
        tap("Mudar a nota")
        tap("5 Difícil")
        assertExactly("Sua nota 5 de 10 Difícil")
        assertEquals(mapOf(own to 5), rated())
    }

    @Test
    fun `a workout that wasn't one takes its number with it`() {
        val start = now - LASTS - 600
        store.addConfirmedWorkout(made(start))
        rate(start, 7)
        page(start)
        assertExactly("Sua nota 7 de 10 Muito difícil")
        tap("Remover este treino")
        assertTrue("${rated()}", await { rated().isEmpty() })
    }

    @Test
    fun `it tells what the number is and what it isn't`() {
        val start = done()
        rate(start, 7)
        page(start)
        explain("Sua nota")
        assertSees("o maior esforço que você já fez")
        assertSees("Não usam o batimento")
        assertSees("nos últimos 14 dias")
        assertSees("ele pergunta por 2 dias, e para depois de 3 perguntas seguidas sem nota")
        assertSees("É a sua opinião")
    }

    private fun made(start: Long) = HealthStore.Workout(
        start = start, end = start + LASTS, tz = -10_800, sport = RUN, fileSubtype = 0, durationS = LASTS, distanceM = null, kcal = 300, avgHr = 130, maxHr = 155,
        minHr = 90, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null,
    )

    private companion object {
        const val RUN = 1
        const val RIDE = 6
        const val LASTS = 2_700
    }
}
