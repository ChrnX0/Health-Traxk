package club.touchtech.openmemeband.ui

import android.app.AlarmManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.RestAlert
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.TraxkNotes
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.nav.Route
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/** Whoever is done with the sets says so with one tap, and the session and its rest are over at once, not two hours after the last set. */
class EndSessionScreenTest : RealUse() {
    private val now = System.currentTimeMillis() / 1000

    private fun show(route: Route) {
        open(height = 6000)
        go(route)
    }

    /** Opens the page of a session that began half an hour ago. */
    private fun showOne() {
        app.putSession(now - 1_800, "Supino" to "8x60 8x60")
        show(Route.StrengthSession(now - 1_800, alone = true))
        assertSees("2. 8 × 60 kg")
    }

    private fun set(exercise: String) {
        type("Exercício", exercise)
        tap("Adicionar série")
    }

    private fun sessions(): List<StrengthLog.Session> = StrengthLogStore.sessions(app).sortedBy { it.start }

    /** The sets of each session, from the first one to the last. */
    private fun sets() = sessions().map { s -> s.exercises.flatMap { e -> e.sets.map { "${e.name} ${it.reps}x${it.kg}" } } }

    /** What wakes the phone up once the rest is over. */
    private fun alarm(): ShadowAlarmManager.ScheduledAlarm? = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
        .singleOrNull { shadowOf(it.operation).savedIntent.component?.className == RestAlert.Receiver::class.java.name }

    private fun assertRests() = assertTrue("nobody rests", await { alarm() != null })

    private fun assertNoRest() = assertTrue("something would still wake the phone up", await { alarm() == null })

    /** The page is that of a session under way, or of one that is over. */
    private fun assertGoesOn(goesOn: Boolean) {
        val (there, gone) = listOf(listOf(END, "Adicionar série"), listOf(MORE)).let { if (goesOn) it else it.reversed() }
        there.forEach { assertSees(it) }
        gone.forEach { assertFalse("$it: ${texts()}", sees(it)) }
    }

    @Test
    fun `one tap ends the session, and its rest with it`() {
        show(Route.StrengthSession(now))
        set("Supino")
        assertSees("Descanso: ")
        assertRests()
        assertGoesOn(true)
        tap(END)
        assertSees(ENDED)
        assertGoesOn(false)
        assertFalse(sees("Descanso: "))
        assertSees("1. 10 × peso do corpo")
        assertNoRest()
        assertEquals(listOf(true), sessions().map { it.ended })
    }

    @Test
    fun `an ended session opens with what it adds up to, beside the last time`() {
        app.putSession(now - 90_000, "Supino" to "8x50")
        showOne()
        assertFalse("still under way: ${texts()}", sees("Resumo da sessão"))
        tap(END)
        assertSees("Resumo da sessão")
        assertSees("2 séries · 960 kg no total")
        assertSees("Recorde em Supino: ")
        assertSees("400 kg da outra vez, 960 kg agora")
    }

    @Test
    fun `the next one is another session`() {
        app.putSession(now - 1_800, "Supino" to "8x60 8x60")
        show(Route.StrengthLog)
        tap("Continuar")
        tap(END)
        assertGoesOn(false)
        back()
        assertSees("2 séries · 960 kg no total Supino")
        assertFalse(sees(GOING))
        tap("Nova sessão")
        assertSees("Adicionar série")
        assertFalse("goes on with the one that was ended", sees("1. 8 × 60 kg"))
        set("Remada")
        assertSees("1. 10 × peso do corpo")
        assertEquals(listOf(listOf("Supino 8x60.0", "Supino 8x60.0"), listOf("Remada 10xnull")), sets())
        assertEquals(listOf(true, false), sessions().map { it.ended })
    }

    @Test
    fun `a tap by mistake is taken back, and the page is as it was`() {
        show(Route.StrengthSession(now))
        set("Supino")
        assertRests()
        type("Carga em kg", "62,5")
        tap(END)
        assertGoesOn(false)
        assertNoRest()
        tap(UNDO)
        assertGoesOn(true)
        assertSees("Descanso: ")
        assertRests()
        assertEquals(listOf("Supino", "62,5"), listOf(typed("Exercício"), typed("Carga em kg")))
        tap("Adicionar série")
        assertSees("2. 10 × 62,5 kg")
        assertEquals("its time is known", listOf(true, true), sessions().single().exercises.single().sets.map { it.timed })
    }

    @Test
    fun `it is taken back from another page too, and once the phone was turned`() {
        app.putSession(now - 1_800, "Supino" to "8x60 8x60")
        show(Route.StrengthLog)
        tap("Continuar")
        tap(END)
        assertSees(ENDED)
        back()
        assertSees("2 séries · 960 kg no total Supino")
        tap(UNDO)
        assertSees(GOING)
        tap("Continuar")
        assertGoesOn(true)
        tap(END)
        assertGoesOn(false)
        rotate()
        assertGoesOn(false)
        tap(UNDO)
        assertGoesOn(true)
    }

    @Test
    fun `the log ends the session under way too`() {
        // One before it, of the same day, isn't gone on with either.
        app.putSession(now - 3_600, "Remada" to "10x40")
        app.putSession(now - 1_800, "Supino" to "8x60 8x60")
        show(Route.StrengthLog)
        assertSees(GOING)
        tap(END)
        assertSees(ENDED)
        assertSees("2 séries · 960 kg no total Supino")
        assertFalse(sees(GOING) || sees("Continuar"))
        assertEquals(listOf(false, true), sessions().map { it.ended })
        tap(UNDO)
        assertSees(GOING)
        assertEquals(listOf(false, false), sessions().map { it.ended })
        tap("Continuar")
        assertGoesOn(true)
    }

    @Test
    fun `two taps end it once`() {
        showOne()
        val end = able(END) { find(END, ::inFront) { SemanticsActions.OnClick in it.config } }.config[SemanticsActions.OnClick].action!!
        repeat(2) { end() }
        assertSees(ENDED)
        tap(UNDO)
        assertGoesOn(true)
        assertFalse("says it once more", sees(ENDED))
    }

    @Test
    fun `a session that was deleted meanwhile doesn't come back`() {
        showOne()
        tap(END)
        assertSees(ENDED)
        tap("Excluir sessão")
        tap("Excluir sessão")
        assertTrue(await { sessions().isEmpty() })
        tap(UNDO)
        settle(600)
        assertEquals(emptyList<StrengthLog.Session>(), sessions())
    }

    @Test
    fun `who goes on after all says so, also on the page opened again`() {
        showOne()
        tap(END)
        assertGoesOn(false)
        back()
        go(Route.StrengthSession(now - 1_800, alone = true))
        assertGoesOn(false)
        tap(MORE)
        tap("Ainda estou treinando")
        assertGoesOn(true)
        tap("Adicionar série")
        assertSees("3. 8 × 60 kg")
        assertSees("Descanso: ")
        assertRests()
        assertTrue("its time is known", sessions().single().exercises.single().sets.all { it.timed })
        go(Route.StrengthLog)
        assertSees(GOING)
    }

    /** The page still had the exercise that was done last. */
    @Test
    fun `what was forgotten is written down in it, beginning with the exercise that it lacks`() {
        app.putSession(now - 7 * 86_400, "Supino" to "8x60", "Remada" to "10x40 10x40")
        show(Route.StrengthSession(now))
        set("Supino")
        assertSees("1. 8 × 60 kg")
        tap(END)
        tap(MORE)
        assertEquals("Remada", typed("Exercício"))
        tap("Adicionar 2 séries")
        assertSees("2. 10 × 40 kg Anotada depois")
        assertFalse(sees(END) || sees("Descanso: "))
        assertTrue(sessions().last().closed)
    }

    /** As a tap on the field and then on the keyboard. */
    private fun write(field: String, text: String) {
        find(field) { SemanticsActions.SetText in it.config }.config[SemanticsActions.OnClick].action?.invoke()
        type(field, text)
        assertTrue(writing())
    }

    private fun writing() = nodes().any { it.config.getOrNull(SemanticsProperties.Focused) == true }

    /** Whether the fields of the next set stand over the ones that were done, or under them. */
    private fun assertFieldsFirst(first: Boolean) {
        fun top(words: String) = nodes().firstOrNull { words(it) == words }?.positionInWindow?.y
        val told = await {
            val (button, title) = listOf("Adicionar série", "Supino · 960 kg no total").map(::top)
            button != null && title != null && button < title == first
        }
        assertTrue("fields first: ${!first}, or not there: ${texts()}", told)
    }

    @Test
    fun `whoever goes on after all goes on typing too`() {
        showOne()
        tap(END)
        tap(MORE)
        assertFieldsFirst(false)
        write("Exercício", "Rema")
        tap("Ainda estou treinando")
        assertGoesOn(true)
        assertFieldsFirst(true)
        assertTrue("the field was taken away meanwhile", writing())
        assertEquals("Rema", typed("Exercício"))
    }

    @Test
    fun `fields that were opened under the sets are over them again when the end is taken back`() {
        showOne()
        tap(END)
        tap(MORE)
        assertFieldsFirst(false)
        tap(UNDO)
        assertGoesOn(true)
        assertFieldsFirst(true)
    }

    @Test
    fun `a note that is being typed is kept, and the keyboard goes away`() {
        showOne()
        write("Anotação", "Ombro melhor")
        tap(END)
        assertGoesOn(false)
        assertFalse("it still covers what was done", writing())
        assertEquals("Ombro melhor", typed("Anotação"))
        assertTrue(await { sessions().single().run { ended && note == "Ombro melhor" } })
    }

    @Test
    fun `a page with no set has nothing to end, nor has a session that is over`() {
        app.putSession(now - 3 * 3_600, "Supino" to "8x60")
        show(Route.StrengthSession(now))
        assertSees("Adicionar série")
        assertFalse(sees(END))
        go(Route.StrengthSession(now - 3 * 3_600))
        assertGoesOn(false)
    }

    /** One opened for what goes on goes by a start of its own. */
    @Test
    fun `the page goes on showing the session that it ended`() {
        app.putSession(now - 1_800, "Supino" to "8x60 8x60")
        show(Route.StrengthSession(now))
        assertSees("2. 8 × 60 kg")
        tap(END)
        assertGoesOn(false)
        assertSees("2. 8 × 60 kg")
        assertEquals(listOf(now - 1_800), sessions().map { it.start })
    }

    /** The wrist began it with that page open, so it goes by another start. */
    @Test
    fun `a page stays with its session when the log over it ends that`() {
        show(Route.StrengthSession(now - 60))
        TraxkNotes.take(app, JSONArray("""[{"i":"1","k":"set","st":$now,"at":$now,"x":"Remada","r":8,"w":40}]"""))
        assertSees("1. 8 × 40 kg")
        go(Route.StrengthLog)
        tap(END)
        assertSees(ENDED)
        back()
        assertSees("1. 8 × 40 kg")
        assertGoesOn(false)
        tap(MORE)
        set("Remada")
        assertSees("2. 8 × 40 kg")
        assertEquals("what was forgotten is of it too", listOf(listOf("Remada 8x40.0", "Remada 8x40.0")), sets())
    }

    @Test
    fun `the next one is another session also when the clock of the wrist is ahead`() {
        app.putSession(now + 300, "Supino" to "8x60 8x60")
        show(Route.StrengthLog)
        tap(END)
        assertSees(ENDED)
        assertGone(GOING)
        tap("Nova sessão")
        set("Remada")
        assertSees("1. 10 × peso do corpo")
        assertFalse("goes on with the one that was ended", sees("1. 8 × 60 kg"))
        assertEquals(listOf(listOf("Remada 10xnull"), listOf("Supino 8x60.0", "Supino 8x60.0")), sets())
    }

    /** It may have been noted out of reach, or the wrist goes on. */
    @Test
    fun `a set that the wrist does afterwards goes on with it`() {
        show(Route.StrengthSession(now))
        set("Supino")
        tap(END)
        assertGoesOn(false)
        val done = sessions().single().doneAt!!
        assertTrue(await { System.currentTimeMillis() / 1000 > done })
        TraxkNotes.take(app, JSONArray("""[{"i":"1","k":"set","st":$now,"at":${System.currentTimeMillis() / 1000},"x":"Remada","r":8,"w":40}]"""), System.currentTimeMillis() / 1000)
        assertSees("1. 8 × 40 kg")
        assertGoesOn(true)
        assertEquals(listOf(listOf("Supino 10xnull", "Remada 8x40.0")), sets())
    }

    private fun training(sport: Int) {
        use()
        band.counters = SimulatedBand.Counters(4_000, 210, 112, 5)
        band.startWorkout(sport, SimulatedBand.Telling.NUMBERS)
        tap("Treinos")
        assertSees("AO VIVO")
    }

    private fun walkAway() {
        band.carryAway()
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
    }

    @Test
    fun `a strength workout that is being recorded ends its session by itself, so nobody has to`() {
        training(STRENGTH)
        tap("Anotar séries")
        set("Supino")
        assertSees("Descanso: ")
        assertFalse("on its page", sees(END))
        go(Route.StrengthLog)
        assertSees(GOING)
        assertFalse("in the log", sees(END))
        // Out of reach nobody knows whether it still goes on.
        walkAway()
        assertSees(END)
        back()
        assertGoesOn(true)
        band.turnOn()
        connected()
        assertGone(END)
    }

    @Test
    fun `a run that is being recorded says nothing of the sets`() {
        training(RUN)
        go(Route.StrengthSession(now))
        set("Supino")
        assertGoesOn(true)
        tap(END)
        assertGoesOn(false)
    }

    /** Out of the band's reach it goes on here, and is ended on its card. */
    @Test
    fun `one begun on the phone ends its session too, in reach of the band or not`() {
        use()
        band.counters = SimulatedBand.Counters(4_000, 210, 112, 5)
        app.features.health.phone.begin(STRENGTH)
        assertTrue("it never began", await { app.features.health.workout.value.run { byPhone && running } })
        go(Route.StrengthSession(now))
        set("Supino")
        assertSees("Descanso: ")
        assertFalse(sees(END))
        walkAway()
        assertTrue("it never told", await { app.features.health.workout.value.run { byPhone && lostAt != null } })
        settle(600)
        assertFalse(sees(END))
    }

    private companion object {
        const val STRENGTH = 308
        const val RUN = 1
        const val END = "Encerrar"
        const val ENDED = "Sessão encerrada"
        const val UNDO = "Desfazer"
        const val MORE = "Anotar mais séries"
        const val GOING = "Sessão em andamento"
    }
}
