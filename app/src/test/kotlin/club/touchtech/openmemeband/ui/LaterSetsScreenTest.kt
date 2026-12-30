package club.touchtech.openmemeband.ui

import android.app.AlarmManager
import androidx.compose.ui.semantics.SemanticsActions
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.RestAlert
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.nav.Route
import java.time.LocalDate
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The sets of a strength workout can be written down once it is over, and one that was forgotten doesn't bring an old session back to life. */
class LaterSetsScreenTest : RealApp() {
    private val store get() = app.features.health.store
    private val now = System.currentTimeMillis() / 1000
    private val noon = noon(1)

    private fun noon(daysAgo: Long) = LocalDate.now().minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    private fun show(route: Route) {
        open(height = 6000)
        go(route)
    }

    @After
    fun clock() {
        ScreenClock.millis = System::currentTimeMillis
    }

    private fun sessions() = StrengthLogStore.sessions(app).sortedBy { it.start }

    private fun StrengthLog.Session.entries() = exercises.flatMap { it.sets }.sortedBy { it.at }

    /** "Supino 8x60.0" of each set, in the order of their times; a warm-up has a "w". */
    private fun sets(session: StrengthLog.Session = sessions().last()) =
        session.exercises.flatMap { e -> e.sets.map { it.at to "${e.name} ${if (it.warmUp) "w" else ""}${it.reps}x${it.kg}" } }.sortedBy { it.first }.map { it.second }

    /** The rows of the sets, as they are read out. */
    private fun rows() = texts().filter { Regex("^\\d+\\. ").containsMatchIn(it) }.map { it.removeSuffix(" Corrigir série") }.distinct()

    private fun assertRows(vararg rows: String) {
        await { rows() == rows.toList() }
        assertEquals(rows.toList(), rows())
    }

    private fun nobodyRests() {
        assertFalse("${texts()}", written().any { it.startsWith("Descanso: ") || it.startsWith("Pronto: ") })
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
        assertTrue(alarms.none { shadowOf(it.operation).savedIntent.component?.className == RestAlert.Receiver::class.java.name })
    }

    // --- a workout whose sets nobody wrote down ---

    @Test
    fun `a strength workout with no sets asks for them, and what is written then is of it`() {
        store.putStrength(noon, 3_000)
        show(Route.Workout(noon))
        assertSees("Você não anotou nenhuma série neste treino.")
        tap("Anotar as séries")
        assertSees(OVER)
        assertFalse("it was opened for that workout, and there is nothing to be mistaken about", sees(STILL))
        type("Exercício", "Supino reto")
        type("Carga em kg", "60")
        tap("Mais, 1 série")
        tap("Mais, 2 séries")
        tap("Adicionar 3 séries")
        assertRows("1. 10 × 60 kg", "2. 10 × 60 kg", "3. 10 × 60 kg")
        nobodyRests()
        assertSees("Registrado no mesmo horário")
        assertSees("Toque em uma série para corrigir. $NO_TIME")
        assertFalse("nothing could tell how high the heart rate went", sees("Com um treino registrado no mesmo horário") || sees("não tem o batimento lido"))
        val session = sessions().single()
        assertTrue("$session", session.isOf(noon) && session.entries().all { it.later && it.at in noon..noon + 3_000 })
        back()
        assertSees("Supino reto 10 × 60 kg · 10 × 60 kg · 10 × 60 kg")
        assertSees("Ver a sessão das 12:00 Corrigir ou acrescentar séries")
        assertFalse(sees("Você não anotou"))
    }

    @Test
    fun `nobody is asked for the sets of a run or a climb`() {
        store.putDone(noon, sport = RUN, seconds = 1_800, metres = 5_000)
        store.putDone(noon - 7_200, sport = CLIMB, seconds = 1_800)
        open(height = 6000)
        for (start in listOf(noon, noon - 7_200)) {
            go(Route.Workout(start))
            assertSees("Ainda não há com o que comparar")
            assertFalse(sees("Você não anotou nenhuma série") || sees("Anotar as séries"))
            back()
        }
        go(Route.StrengthLog)
        assertSees("Anote aqui exercícios, séries e cargas.")
        assertFalse(sees("sem séries anotadas"))
    }

    @Test
    fun `the log offers the strength workouts of two weeks that have no sets, each in its place by date`() {
        store.putStrength(noon, 3_000)
        store.putDone(noon - 7_200, sport = RUN, seconds = 1_800, metres = 5_000)
        app.putSession(noon(2) + 300, "Supino" to "8x60 8x60")
        store.putStrength(noon(2), 1_800)
        store.putStrength(noon(3), 3_000)
        store.putStrength(noon(20), 3_000)
        show(Route.StrengthLog)
        assertSees("Ontem, 12:00 Treino de força sem séries anotadas")
        val listed = texts().filter { "sem séries anotadas" in it || "960 kg no total" in it }
        assertEquals("$listed", listOf(true, false, true), listed.map { "sem séries anotadas" in it })
        tap("Ontem, 12:00")
        assertSees(OVER)
        tap("Supino")
        tap("Adicionar 2 séries")
        assertRows("1. 8 × 60 kg", "2. 8 × 60 kg")
        back()
        assertSees("Ontem, 12:00 2 séries · 960 kg no total Supino")
        assertEquals("only that of three days ago is left", 1, texts().count { "sem séries anotadas" in it })
        assertEquals(listOf(noon(2) + 300, noon), sessions().map { it.start })
    }

    @Test
    fun `a session that has only a note is the one that its workout's sets go into`() {
        store.putStrength(noon, 3_000)
        app.putSession(noon + 120, "Supino" to "8x60")
        StrengthLogStore.note(app, sessions().single().id, "Ombro doeu")
        StrengthLogStore.change(app, noon + 120) { it.copy(exercises = emptyList()) }
        show(Route.StrengthLog)
        assertSees("Ontem, 12:02")
        assertFalse("it is listed already", sees("sem séries anotadas"))
        go(Route.Workout(noon))
        tap("Anotar as séries")
        assertSees("Ombro doeu")
        type("Exercício", "Supino")
        tap("Adicionar série")
        assertRows("1. 10 × peso do corpo")
        assertEquals(listOf("Ombro doeu" to 1), sessions().map { it.note to it.setCount })
    }

    @Test
    fun `one tap writes down as many sets as came in a row the last time, and goes on to what comes next`() {
        app.putSession(noon(8), "Supino" to "w15x30 8x60 8x60 8x60", "Remada" to "10x40 10x40")
        store.putStrength(noon, 3_000)
        show(Route.Workout(noon))
        tap("Anotar as séries")
        assertEquals("which exercise came first is not for the app to say", "", typed("Exercício"))
        tap("Supino")
        assertSees("Da última vez: 8 × 60 kg · 8 × 60 kg · 8 × 60 kg")
        assertFalse("there is nothing to go for any more", sees("Recorde: "))
        tap("Adicionar série")
        assertSees("Aquecimento: 15 × 30 kg")
        assertEquals("Supino", typed("Exercício"))
        tap("Adicionar 3 séries")
        assertSees("3. 8 × 60 kg")
        assertEquals("Remada", typed("Exercício"))
        tap("Adicionar 2 séries")
        assertSees("2. 10 × 40 kg")
        assertSees("Adicionar série")
        assertEquals(listOf("Supino w15x30.0", "Supino 8x60.0", "Supino 8x60.0", "Supino 8x60.0", "Remada 10x40.0", "Remada 10x40.0"), sets())
        nobodyRests()
    }

    @Test
    fun `a finger that taps twice writes them down once`() {
        store.putStrength(noon, 3_000)
        show(Route.StrengthSession(noon, alone = true))
        type("Exercício", "Supino")
        tap("Mais, 1 série")
        // Before the page is told of what the first tap wrote down.
        val add = able("Adicionar 2 séries") { find("Adicionar 2 séries", ::inFront) { SemanticsActions.OnClick in it.config } }.config[SemanticsActions.OnClick].action!!
        repeat(2) { add() }
        assertRows("1. 10 × peso do corpo", "2. 10 × peso do corpo")
        assertEquals(2, sessions().single().setCount)
        assertSees("2 séries de Supino anotadas")
    }

    @Test
    fun `sets written down by mistake are taken back, and what was typed for them is there again`() {
        store.putStrength(noon, 3_000)
        show(Route.StrengthSession(noon, alone = true))
        assertSees(OVER)
        type("Exercício", "Supino")
        type("Carga em kg", "62,5")
        tap("Mais, 1 série")
        tap("Mais, 2 séries")
        tap("Adicionar 3 séries")
        assertSees("3 séries de Supino anotadas")
        tap("Desfazer")
        assertGone("1. 10 × 62,5 kg")
        assertFalse(sees("anotadas") || sees("Desfazer"))
        assertEquals("nothing is left of it", emptyList<Any>(), sessions())
        assertEquals(listOf("Supino", "62,5"), listOf(typed("Exercício"), typed("Carga em kg")))
        tap("Menos, 3 séries")
        tap("Adicionar 2 séries")
        assertRows("1. 10 × 62,5 kg", "2. 10 × 62,5 kg")
        assertSees("2 séries de Supino anotadas")
        tap("2. 10 × 62,5 kg")
        tap("Mais, 10")
        tap("Salvar")
        assertRows("1. 10 × 62,5 kg", "2. 11 × 62,5 kg")
        assertFalse("what was put right by hand since isn't thrown away with one tap", sees("Desfazer"))
    }

    // --- a session that is over ---

    /** Yesterday's, with one set less of the row than the week before. */
    private fun forgotten() {
        app.putSession(noon(8), "Supino" to "8x60 8x60", "Remada" to "10x40 10x40")
        app.putSession(noon, "Supino" to "8x60 8x60", "Remada" to "10x40")
    }

    @Test
    fun `a set that was forgotten leaves its session over`() {
        forgotten()
        show(Route.StrengthSession(noon, alone = true))
        assertSees("1. 10 × 40 kg")
        assertFalse("what was done comes first", sees("Adicionar série"))
        tap("Anotar mais séries")
        assertSees(AT_THE_END)
        assertFalse("yesterday's", sees(STILL))
        assertEquals("the one that is missing", "Remada", typed("Exercício"))
        tap("Adicionar série")
        assertRows("1. 8 × 60 kg 12:00", "2. 8 × 60 kg 12:01 · descanso 1:00", "1. 10 × 40 kg 12:02 · descanso 1:00", "2. 10 × 40 kg Anotada depois")
        nobodyRests()
        tap("2. 10 × 40 kg")
        tap("Menos, 10")
        tap("Salvar")
        assertSees("2. 9 × 40 kg Anotada depois")
        go(Route.StrengthLog)
        assertSees("4 séries · 1.720 kg no total")
        assertFalse(sees("Sessão em andamento"))
        assertEquals(listOf(false, false, false, true), sessions().last().entries().map { it.later })
    }

    @Test
    fun `whoever goes on after the recorded workout says so, and the next set has its time`() {
        store.putStrength(now - 3_700, 700)
        app.putSession(now - 3_600, "Supino" to "8x60 8x60")
        show(Route.StrengthSession(now - 3_600, alone = true))
        tap("Anotar mais séries")
        assertSees(AT_THE_END)
        nobodyRests()
        tap(STILL)
        assertGone(AT_THE_END)
        assertFalse(sees(STILL))
        assertEquals("Supino", typed("Exercício"))
        tap("Adicionar série")
        assertSees("Descanso: ")
        val added = sessions().single().entries().last()
        assertTrue("$added", added.timed && added.at >= now)
    }

    @Test
    fun `a page opened during a run has the same way out`() {
        store.putDone(now - 1_800, sport = RUN, seconds = 1_500, metres = 4_000)
        show(Route.StrengthSession(now - 600))
        assertSees(OVER)
        tap(STILL)
        assertGone(OVER)
        type("Exercício", "Supino")
        tap("Adicionar série")
        assertSees("Descanso: ")
        val added = sessions().single().entries().single()
        assertTrue("$added", added.timed && added.at >= now)
    }

    @Test
    fun `whoever comes from the workout with nothing noted isn't asked whether they train still`() {
        store.putStrength(now - 1_800, 1_200)
        show(Route.Workout(now - 1_800))
        tap("Anotar as séries")
        assertSees(OVER)
        assertFalse(sees(STILL))
        type("Exercício", "Supino")
        tap("Adicionar série")
        assertSees(AT_THE_END)
        assertFalse(sees(STILL))
    }

    @Test
    fun `whoever noted sets in the workout is asked, also in a session that began with it`() {
        // As that of the wrist does.
        store.putStrength(now - 3_600, 600)
        app.putSession(now - 3_600, "Supino" to "8x60 8x60")
        show(Route.StrengthSession(now - 3_600, alone = true))
        tap("Anotar mais séries")
        assertSees(AT_THE_END)
        assertSees(STILL)
    }

    @Test
    fun `the page turns by itself once the workout of its sets was recorded`() {
        app.putSession(now - 600, "Supino" to "8x60 8x60")
        show(Route.StrengthSession(now - 600, alone = true))
        assertSees("Pronto: ")
        assertFalse(sees(AT_THE_END))
        store.putStrength(now - 700, 400)
        store.notifyChanged()
        assertSees(AT_THE_END)
        assertSees(STILL)
        assertFalse(sees("Pronto: "))
        assertSees("Quantas séries")
    }

    @Test
    fun `whether a set is of what goes on is settled as it is added, not when the page looked at the clock`() {
        // The two minutes in which the last set may still be noted have gone by, and the page doesn't know it yet.
        ScreenClock.millis = { (now - 100) * 1000 }
        store.putStrength(now - 700, 550)
        app.putSession(now - 400, "Supino" to "8x60 8x60")
        show(Route.StrengthSession(now - 400, alone = true))
        assertSees("Pronto: ")
        type("Exercício", "Supino")
        tap("Adicionar série")
        assertSees("3. 8 × 60 kg Anotada depois")
        assertTrue(sessions().single().closed)
    }

    @Test
    fun `the session is no more under way once its workout has ended`() {
        store.putStrength(now - 3_600, 3_000)
        app.putSession(now - 3_000, "Supino" to "8x60 8x60")
        show(Route.StrengthLog)
        assertSees("2 séries · 960 kg no total")
        assertFalse(sees("Sessão em andamento") || sees("sem séries anotadas"))
        tap("Nova sessão")
        type("Exercício", "Remada")
        tap("Adicionar série")
        assertSees("1. 10 × peso do corpo")
        assertEquals("another one", listOf(listOf("Supino 8x60.0", "Supino 8x60.0"), listOf("Remada 10xnull")), sessions().map(::sets))
        assertTrue(sessions().last().entries().single().timed)
    }

    @Test
    fun `with its last set taken out a session that is over can still be written down`() {
        app.putSession(noon, "Supino" to "8x60")
        show(Route.StrengthSession(noon, alone = true))
        tap("1. 8 × 60 kg")
        tap("Remover série")
        assertSees(OVER)
        assertFalse(sees("Anotar mais séries"))
        type("Exercício", "Remada")
        tap("Adicionar série")
        assertRows("1. 10 × peso do corpo")
        assertTrue(sessions().single().closed)
    }

    @Test
    fun `with the phone turned the fields are where they were, with what was typed`() {
        forgotten()
        show(Route.StrengthSession(noon, alone = true))
        tap("Anotar mais séries")
        type("Exercício", "Rosca")
        type("Carga em kg", "12")
        tap("Mais, 1 série")
        rotate()
        assertSees(AT_THE_END)
        assertEquals(listOf("Rosca", "12"), listOf(typed("Exercício"), typed("Carga em kg")))
        assertSees("Adicionar 2 séries")
        assertFalse(sees("Anotar mais séries"))
    }

    @Test
    fun `the fields stay where they are while the sets grow above them`() {
        app.putSession(noon, "Supino" to "8x60 8x60 8x60", "Remada" to "10x40 10x40 10x40")
        open(width = 411, height = 800)
        go(Route.StrengthSession(noon, alone = true))
        assertSees("1. 8 × 60 kg")
        fun place(text: String) = nodes().firstOrNull { words(it) == text }?.takeIf { it.boundsInWindow.height > 0 }?.positionInWindow?.y
        repeat(4) {
            if (place("Anotar mais séries") == null) scroll(400f)
        }
        tap("Anotar mais séries")
        settle(1_200)
        val head = place(AT_THE_END)
        assertTrue("the fields begin on the screen, at $head", head != null && head > 0)
        val button = place("Adicionar série")
        assertTrue("${texts()}", button != null)
        for (set in 4..5) {
            tap("Adicionar série")
            assertTrue(await { sessions().single().setCount == set + 3 })
            settle(600)
            assertEquals("after set $set", button, place("Adicionar série"))
        }
        tap("Desfazer")
        assertTrue(await { sessions().single().setCount == 7 })
        settle(600)
        assertEquals("with one taken back", button, place("Adicionar série"))
    }

    private fun scroll(by: Float) {
        nodes().first { SemanticsActions.ScrollBy in it.config }.config[SemanticsActions.ScrollBy].action?.invoke(0f, by)
        settle(300)
    }

    // --- the page of its workout ---

    @Test
    fun `a set noted within two minutes of the end is of that workout, on both pages`() {
        store.putStrength(noon, 1_800)
        app.putSession(noon + 1_860, "Supino" to "8x60")
        show(Route.Workout(noon))
        assertSees("Supino 8 × 60 kg")
        assertSees("Ver a sessão das 12:31 O descanso e o batimento de cada série")
        tap("Ver a sessão das 12:31")
        assertSees("Registrado no mesmo horário")
    }

    @Test
    fun `those written down after it are of that workout too, however many they are`() {
        store.putStrength(noon, 1_800)
        app.putSession(noon + 1_919, "Supino" to "8x60")
        StrengthLogStore.change(app, noon + 1_919) { StrengthLog.addLater(it, "Remada", StrengthLog.Entry(10, 40.0, 0), count = 4) }
        show(Route.Workout(noon))
        assertSees("Supino 8 × 60 kg")
        assertSees("Remada 10 × 40 kg · 10 × 40 kg · 10 × 40 kg · 10 × 40 kg")
    }

    @Test
    fun `one noted right after a run isn't of the run`() {
        store.putDone(noon, sport = RUN, seconds = 1_800, metres = 5_000)
        app.putSession(noon + 1_860, "Supino" to "8x60 8x60")
        show(Route.Workout(noon))
        assertSees("Ainda não há com o que comparar")
        assertFalse(sees("Supino"))
        go(Route.StrengthSession(noon + 1_860, alone = true))
        assertSees("2. 8 × 60 kg")
        assertFalse(sees("Registrado no mesmo horário"))
    }

    @Test
    fun `a set that comes while the workout's page is open takes the place of the question`() {
        store.putStrength(noon, 3_000)
        show(Route.Workout(noon))
        assertSees("Você não anotou nenhuma série neste treino.")
        app.putSession(noon + 600, "Supino" to "8x60")
        assertSees("Supino 8 × 60 kg")
        assertGone("Você não anotou nenhuma série neste treino.")
    }

    @Test
    fun `only a set with a time has its knot on the ribbon`() {
        store.putLifts(noon, 118, 128)
        StrengthLogStore.change(app, noon) { StrengthLog.addLater(it, "Supino", StrengthLog.Entry(8, 60.0, 0), around = noon + 200, count = 2) }
        app.putSession(store.putLifts(noon(2), 118, 128), "Remada" to "10x40 10x40")
        open(height = 6000)
        go(Route.Workout(noon(2)))
        assertSees("Cada nó é uma série que você anotou.")
        go(Route.Workout(noon))
        assertSees("Supino 8 × 60 kg · 8 × 60 kg")
        assertSees("O treino em fita")
        assertFalse(sees("Cada nó é uma série"))
    }

    private companion object {
        const val RUN = 1
        const val CLIMB = 1000
        const val OVER = "Este treino já acabou. Anote as séries na ordem em que você fez."
        const val AT_THE_END = "A série que você anotar agora entra no fim da sessão, sem horário."
        const val STILL = "Ainda estou treinando"
        const val NO_TIME = "Séries anotadas depois do treino ficam sem horário, e por isso sem descanso e sem batimento."
    }
}
