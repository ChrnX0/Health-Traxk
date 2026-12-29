package club.touchtech.openmemeband.ui

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.RestAlert
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.TraxkNotes
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

/** On the pages of the strength log a workout is one session: the one under way is gone on with, and two that were one can be joined. */
class OneSessionScreenTest : RealUse() {
    private val now = System.currentTimeMillis() / 1000
    private var notes = 0

    @After
    fun clock() {
        ScreenClock.millis = System::currentTimeMillis
    }

    private fun hour(at: Long) = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochSecond(at).atZone(ZoneId.systemDefault()))

    /** The sets of each session, from the first one to the last. */
    private fun sessions() = StrengthLogStore.sessions(app).sortedBy { it.start }
        .map { s -> s.exercises.flatMap { e -> e.sets.map { it.at to "${e.name} ${it.reps}x${it.kg}" } }.sortedBy { it.first }.map { it.second } }

    private fun assertSessions(vararg sets: List<String>) {
        await { sessions() == sets.toList() }
        assertEquals(sets.toList(), sessions())
    }

    private fun set(exercise: String) {
        type("Exercício", exercise)
        tap("Adicionar série")
    }

    /** What the wrist sends of a set done at [at], in the workout that it began at [start]. */
    private fun onTheWrist(start: Long, at: Long) =
        TraxkNotes.take(app, JSONArray("""[{"i":"${notes++}","k":"set","st":$start,"at":$at,"x":"Remada","r":8,"w":40}]"""), System.currentTimeMillis() / 1000)

    private fun pages() = ViewModelProvider(activity)[Navigator::class.java].stack.toList()

    /** The rest goes by with the app away and its alarm rings. Back in the app, what a tap on the notice asks for. */
    private fun restIsOver(): Intent {
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        fun alarm() = alarms.scheduledAlarms.singleOrNull { shadowOf(it.operation).savedIntent.component?.className == RestAlert.Receiver::class.java.name }
        assertTrue("nobody rests", await { alarm() != null })
        leave()
        ShadowSystemClock.simulateDeepSleep(Duration.ofMillis(alarm()!!.triggerAtMs - SystemClock.elapsedRealtime()))
        alarms.fireAlarm(alarm()!!)
        fun notice() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
            .firstOrNull { it.extras.getCharSequence(Notification.EXTRA_TITLE).toString() == "Fim do descanso" }
        assertTrue("${shade()}", await { notice() != null })
        return shadowOf(notice()!!.contentIntent).savedIntent.also { comeBack() }
    }

    @Test
    fun `the session under way stands over the others, and is gone on with`() {
        app.putSession(now - 7 * 86_400, "Terra" to "5x100")
        app.putSession(now - 1_800, "Supino" to "8x60 8x60", "Remada" to "10x40")
        open(height = 6000)
        go(Route.StrengthLog)
        assertSees("Sessão em andamento")
        assertSees("3 séries · 1.360 kg no total\nSupino, Remada")
        assertSees("Desde ${hour(now - 1_800)} · última série às ${hour(now - 1_680)}")
        assertEquals("it is one of the list too", 1, texts().count { "1.360 kg no total" in it })
        assertSees("1 série · 500 kg no total Terra")
        tap("Continuar")
        assertSees("1. 10 × 40 kg")
        set("Supino")
        assertSees("3. 8 × 60 kg")
        assertSessions(listOf("Terra 5x100.0"), listOf("Supino 8x60.0", "Supino 8x60.0", "Remada 10x40.0", "Supino 8x60.0"))
    }

    @Test
    fun `one that is over is only one of the list`() {
        app.putSession(now - 3 * 3_600, "Supino" to "8x60")
        open(height = 6000)
        go(Route.StrengthLog)
        assertSees("1 série · 480 kg no total Supino")
        assertFalse(sees("Sessão em andamento"))
        tap("Nova sessão")
        set("Remada")
        assertSees("1. 10 × peso do corpo")
        assertSessions(listOf("Supino 8x60.0"), listOf("Remada 10xnull"))
    }

    @Test
    fun `a new one can still be begun while another is under way, and joined with it later`() {
        app.putSession(now - 1_800, "Supino" to "8x60")
        open(height = 6000)
        go(Route.StrengthLog)
        assertSees("Sessão em andamento")
        tap("Nova sessão")
        assertSees("Adicionar série")
        assertFalse("it is the one under way", sees("1. 8 × 60 kg"))
        set("Remada")
        assertSees("1. 10 × peso do corpo")
        assertSessions(listOf("Supino 8x60.0"), listOf("Remada 10xnull"))

        tap("Juntar com a sessão das ${hour(now - 1_800)}")
        assertSees("Juntar as duas sessões?")
        assertSees("As séries da sessão das ${hour(now - 1_800)} passam para esta, cada uma no seu horário.")
        tap("Cancelar")
        assertGone("Juntar as duas sessões?")
        assertSessions(listOf("Supino 8x60.0"), listOf("Remada 10xnull"))
        tap("Juntar com a sessão das ${hour(now - 1_800)}")
        tap("Juntar")
        assertSees("1. 8 × 60 kg")
        assertSees("1. 10 × peso do corpo")
        assertSessions(listOf("Supino 8x60.0", "Remada 10xnull"))
        assertGone("Juntar com a sessão")
        set("Remada")
        assertSees("2. 10 × peso do corpo")
        assertSessions(listOf("Supino 8x60.0", "Remada 10xnull", "Remada 10xnull"))
    }

    @Test
    fun `sessions with hours between them aren't offered to be joined`() {
        app.putSession(now - 6 * 3_600, "Supino" to "8x60")
        app.putSession(now - 1_800, "Remada" to "8x40")
        open(height = 6000)
        go(Route.StrengthSession(now - 1_800))
        assertSees("Excluir sessão")
        assertFalse(sees("Juntar com"))
    }

    /** "Nova sessão" was pressed on the phone, and the first sets were noted on the wrist. */
    @Test
    fun `a page with no set yet goes on with the workout that the wrist begins`() {
        open(height = 6000)
        go(Route.StrengthLog)
        tap("Nova sessão")
        assertSees("Adicionar série")
        // In the same second the page would know the session by its start.
        pass(Duration.ofSeconds(20))
        val start = System.currentTimeMillis() / 1000
        onTheWrist(start, at = start)
        assertSees("1. 8 × 40 kg")
        set("Supino")
        assertSees("1. 8 × peso do corpo")
        onTheWrist(start, at = System.currentTimeMillis() / 1000 + 2)
        assertSees("2. 8 × 40 kg")
        assertSessions(listOf("Remada 8x40.0", "Supino 8xnull", "Remada 8x40.0"))
    }

    @Test
    fun `the note and the end of a session are those of the one that the page shows`() {
        val start = now - 600
        onTheWrist(start, at = start)
        open(height = 6000)
        go(Route.StrengthSession(now))
        assertSees("1. 8 × 40 kg")
        type("Anotação", "Ombro melhor")
        assertTrue("${StrengthLogStore.sessions(app)}", await { StrengthLogStore.sessions(app).single().run { note == "Ombro melhor" && this.start == start } })
        tap("Excluir sessão")
        tap("Excluir sessão")
        assertSessions()
    }

    @Test
    fun `joined, the page has the notes of both, and what is typed next goes on from them`() {
        app.putSession(now - 1_800, "Supino" to "8x60")
        StrengthLogStore.note(app, "${now - 1_800}", "Ombro melhor")
        open(height = 6000)
        go(Route.StrengthLog)
        tap("Nova sessão")
        set("Remada")
        type("Anotação", "Dormi pouco")
        tap("Juntar com a sessão")
        tap("Juntar")
        assertSees("1. 8 × 60 kg")
        fun note() = StrengthLogStore.sessions(app).single().note
        assertTrue(typed("Anotação"), await { typed("Anotação") == "Ombro melhor\nDormi pouco" })
        assertEquals("Ombro melhor\nDormi pouco", note())
        type("Anotação", typed("Anotação") + "\nTreino curto")
        assertTrue(note(), await { note() == "Ombro melhor\nDormi pouco\nTreino curto" })
        assertEquals("Ombro melhor\nDormi pouco\nTreino curto", typed("Anotação"))
    }

    /** The notice goes by the start of the session. The page that was left may know the same one by another, or as one asked for by itself. */
    @Test
    fun `a tap on the end of the rest comes back to the page that was left, with what was typed on it`() {
        val other = now - 7 * 86_400
        app.putSession(other, "Terra" to "5x100")
        app.putSession(now - 1_800, "Supino" to "8x60")
        open(height = 6000)
        go(Route.StrengthLog)
        val ways = mapOf<String, () -> Unit>("the one gone on with" to { tap("Continuar") }, "one opened later" to { go(Route.StrengthSession(System.currentTimeMillis() / 1000)) })
        for ((way, opens) in ways) {
            opens()
            assertSees("1. 8 × 60 kg")
            set("Supino")
            val left = pages()
            type("Exercício", "Remada curvada")
            val tap = restIsOver()
            openFrom(tap)
            assertEquals(way, "Remada curvada", typed("Exercício"))
            assertEquals(way, left, pages())
            back()
            assertSees("Sessão em andamento")
            go(Route.StrengthSession(other))
            assertSees("1. 5 × 100 kg")
            openFrom(tap)
            assertSees("1. 8 × 60 kg")
            back()
            assertSees("1. 5 × 100 kg")
            back()
        }
    }

    @Test
    fun `a strength workout under way leads to its sets`() {
        use()
        band.counters = SimulatedBand.Counters(4_000, 210, 112, 5)
        band.startWorkout(STRENGTH, SimulatedBand.Telling.NUMBERS)
        tap("Treinos")
        assertSees("AO VIVO")
        tap("Anotar séries")
        set("Supino")
        assertSees("1. 10 × peso do corpo")
        back()
        assertSees("AO VIVO")
        tap("Anotar séries")
        assertSees("1. 10 × peso do corpo")
        set("Supino")
        assertSees("2. 10 × peso do corpo")
        assertSessions(listOf("Supino 10xnull", "Supino 10xnull"))
    }

    @Test
    fun `one begun on the phone has its sets beside its pause`() {
        use()
        band.counters = SimulatedBand.Counters(4_000, 210, 112, 5)
        app.features.health.phone.begin(STRENGTH)
        tap("Treinos")
        assertSees("AO VIVO")
        assertSees("Anotar séries")
        tap("Pausar")
        assertSees("Encerrar")
        tap("Anotar séries")
        assertSees("Adicionar série")
    }

    @Test
    fun `a run has no sets to write down`() {
        use()
        band.counters = SimulatedBand.Counters(4_000, 210, 112, 5)
        band.startWorkout(RUN, SimulatedBand.Telling.NUMBERS)
        tap("Treinos")
        assertSees("AO VIVO")
        assertFalse(sees("Anotar séries"))
    }

    @Test
    fun `that the workout before has ended says nothing while another goes on`() {
        app.features.health.store.putStrength(now - 3_000, 1_200)
        app.putSession(now - 2_400, "Supino" to "8x60 8x60")
        use()
        band.counters = SimulatedBand.Counters(4_000, 210, 112, 5)
        band.startWorkout(STRENGTH, SimulatedBand.Telling.NUMBERS)
        tap("Treinos")
        assertSees("AO VIVO")
        tap("Anotar séries")
        assertSees("2. 8 × 60 kg")
        assertSees("Adicionar série")
        assertFalse(sees("entra no fim da sessão") || sees("Anotar mais séries"))
        set("Supino")
        assertSees("Descanso: ")
        assertTrue(StrengthLogStore.sessions(app).single().exercises.single().sets.last().timed)
        go(Route.StrengthLog)
        assertSees("Sessão em andamento")
    }

    /** The band sends what it recorded some seconds after the end, and a last set may be noted for two minutes. Then the page turns by itself. */
    @Test
    fun `the session ends with the workout that is ended on the wrist`() {
        use()
        band.counters = SimulatedBand.Counters(4_000, 210, 112, 5)
        band.startWorkout(STRENGTH, SimulatedBand.Telling.NUMBERS)
        tap("Treinos")
        assertSees("AO VIVO")
        tap("Anotar séries")
        set("Supino")
        assertSees("Descanso: ")
        await { band.exercise!!.pulse.size > 2 }
        band.finishWorkout()
        assertTrue("its record never comes", await { app.features.health.store.workoutsIn(now - 86_400, now + 86_400).isNotEmpty() })
        assertFalse(sees("entra no fim da sessão"))
        ScreenClock.millis = { System.currentTimeMillis() + 600_000 }
        pass(Duration.ofSeconds(60))
        assertSees("A série que você anotar agora entra no fim da sessão, sem horário.")
        assertFalse(sees("Descanso: ") || sees("Pronto: "))
        assertEquals("the fields stay where they were", "Adicionar série", texts().first { it == "Adicionar série" || it.startsWith("1. 10 × peso do corpo") })
        set("Supino")
        assertSees("2. 10 × peso do corpo Anotada depois")
        assertEquals(listOf(false, true), StrengthLogStore.sessions(app).single().exercises.single().sets.map { it.later })
        go(Route.StrengthLog)
        assertSees("2 séries Supino")
        assertFalse(sees("Sessão em andamento") || sees("sem séries anotadas"))
    }

    private companion object {
        const val STRENGTH = 308
        const val RUN = 1
    }
}
