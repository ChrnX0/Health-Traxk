package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.FeltEffortStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putBandWorkout
import club.touchtech.openmemeband.health.putPhoneWorkout
import club.touchtech.openmemeband.protocol.activity.FeltEffort
import club.touchtech.openmemeband.protocol.activity.FeltEffort.Given
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Treinos tab asks how hard the last workout was, for whoever wouldn't look for the question on its page. */
class FeltEffortQuestionTest : RealUse() {
    private val store get() = app.features.health.store
    private val now = System.currentTimeMillis() / 1000

    /** A workout of 45 minutes that ended so many [hours] and ten minutes ago. */
    private fun done(hours: Int = 0, sport: Int = RUN): Span {
        val end = now - hours * 3_600L - 600
        store.putDone(end - LASTS, sport, seconds = LASTS)
        return Span(end - LASTS, end)
    }

    private fun tab() {
        open()
        tap("Treinos")
        assertSees("Começar um treino")
    }

    /** What stands under the question, which tells of which workout it is. */
    private fun asked(): String? = texts().let { all -> all.indexOf(ASK).takeIf { it >= 0 }?.let { all[it + 1] } }

    private fun assertAsks(sport: String) = assertTrue("asked about '${asked()}', not about '$sport'", await { asked()?.startsWith("$sport · ") == true })

    private fun answers() = FeltEffortStore.answers(app).map { it.workout to it.rating }

    @Test
    fun `the last workout is asked about on the tab, and one tap answers`() {
        val mine = done()
        tab()
        assertAsks("Corrida ao ar livre")
        assertTrue(asked(), asked()!!.endsWith(" · 45 min"))
        tap("Dar uma nota")
        assertExactly("Pense no treino inteiro, não só no fim.")
        tap("7 Muito difícil")
        assertSees("Nota guardada: 7 de 10. Ela fica na página do treino.")
        assertGone(ASK)
        assertEquals(listOf(Given(mine, 7)), FeltEffortStore.given(app))
    }

    /** Squeezed beside the button, the question took three lines and the workout four. */
    @Test
    fun `the question has the whole card for itself, and the button stands under it`() {
        done()
        open(width = 384)
        tap("Treinos")
        assertAsks("Corrida ao ar livre")
        fun place(words: String) = parts().first { words(it) == words }.boundsInRoot
        val (question, workout, button) = listOf(ASK, asked()!!, "Dar uma nota").map(::place)
        assertEquals("${lines(ASK)}", 2, lines(ASK).size)
        assertTrue("the button stands beside the texts", button.top >= workout.bottom)
        assertTrue("what closes the card isn't at its top", place("Agora não").center.y < question.bottom)
    }

    @Test
    fun `left for later it isn't asked about here again, and its page still asks`() {
        val mine = done()
        tab()
        assertAsks("Corrida ao ar livre")
        tap("Agora não")
        assertGone(ASK)
        assertFalse(sees("O app não pergunta mais"))
        assertEquals(listOf(mine to null), answers())
        go(Route.Workout(mine.start))
        assertExactly(ASK)
        tap("Dar uma nota")
        tap("4 Um pouco difícil")
        assertExactly("Sua nota 4 de 10 Um pouco difícil")
    }

    @Test
    fun `once the last has an answer the one before it is asked about, if it isn't too old`() {
        done()
        done(hours = 30, sport = STRENGTH)
        done(hours = 72, sport = RIDE)
        tab()
        assertAsks("Corrida ao ar livre")
        tap("Agora não")
        assertAsks("Treino de força")
        tap("Dar uma nota")
        assertTrue("the sheet says of which workout: ${texts()}", inFront().any { words(it).startsWith("Treino de força · ") })
        tap("0 Repouso")
        assertGone(ASK)
    }

    @Test
    fun `after three left without a number it says that it stops, until one is given`() {
        // No two of one sport: a question goes a moment after its answer is kept, and that of another run from the same day would read just like it.
        val sports = listOf(RUN to "Corrida ao ar livre", STRENGTH to "Treino de força", RIDE to "Ciclismo ao ar livre", WALK to "Caminhada ao ar livre")
        val mine = sports.mapIndexed { i, (sport, _) -> done(hours = i * 10, sport = sport) }
        tab()
        sports.take(3).forEachIndexed { i, (_, name) ->
            assertAsks(name)
            assertFalse("after $i", sees("O app não pergunta mais"))
            tap("Agora não")
            assertTrue("$name: ${answers()}", await { answers().size == i + 1 })
        }
        assertSees("O app não pergunta mais por aqui. Para dar uma nota, abra a página do treino.")
        assertGone(ASK)
        assertEquals(mine.take(3).toSet(), answers().map { it.first }.toSet())
        FeltEffortStore.rate(app, mine.first(), 6)
        assertAsks("Caminhada ao ar livre")
    }

    @Test
    fun `with one type of workout chosen only those are asked about`() {
        done()
        done(hours = 5, sport = STRENGTH)
        tab()
        assertAsks("Corrida ao ar livre")
        tap("Todos os tipos")
        tap("Treino de força")
        assertAsks("Treino de força")
    }

    @Test
    fun `the sheet stays when the phone is turned, and so does the workout it is about`() {
        val mine = done()
        done(hours = 5, sport = STRENGTH)
        tab()
        tap("Dar uma nota")
        assertSees("Pense no treino inteiro")
        rotate()
        assertSees("Pense no treino inteiro")
        tap("9 Entre muito difícil e máximo")
        assertAsks("Treino de força")
        assertEquals(listOf(mine to 9), answers())
    }

    @Test
    fun `the band's own record can arrive while the numbers are open`() {
        val mine = Span(now - LASTS - 600, now - 600)
        store.putPhoneWorkout(made(mine))
        tab()
        tap("Dar uma nota")
        assertSees("Pense no treino inteiro")
        val own = Span(mine.start + 12, mine.end - 5)
        store.putBandWorkout(made(own), "test")
        store.notifyChanged()
        waitForReaders()
        assertSees("Pense no treino inteiro")
        tap("7 Muito difícil")
        assertGone(ASK)
        assertEquals(mapOf(own.start to 7), FeltEffort.of(listOf(own), FeltEffortStore.given(app)))
    }

    @Test
    fun `nobody is asked while a workout is going on`() {
        done()
        use()
        band.counters = SimulatedBand.Counters(4_000, 210, 112, 5)
        tap("Treinos")
        assertExactly(ASK)
        band.startWorkout(STRENGTH, SimulatedBand.Telling.NUMBERS)
        assertSees("AO VIVO")
        assertGone(ASK)
        assertTrue("it counts no second", await { band.exercise!!.pulse.size > 2 })
        band.finishWorkout()
        assertGone("AO VIVO")
        assertExactly(ASK)
    }

    private fun made(of: Span) = HealthStore.Workout(
        start = of.start, end = of.end, tz = -10_800, sport = RUN, fileSubtype = 0, durationS = LASTS, distanceM = null, kcal = 300, avgHr = 130, maxHr = 155,
        minHr = 90, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null,
    )

    private companion object {
        const val ASK = "Quanto este treino exigiu de você?"
        const val RUN = 1
        const val WALK = 2
        const val RIDE = 6
        const val STRENGTH = 308
        const val LASTS = 2_700
    }
}
