package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSamples
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** How high the heart rate went with each set: on the page of its session, and on that of the workout recorded at the same time. What it comes to is up to SetHeartsTest. */
class SetHeartsScreenTest : RealApp() {
    private val store get() = app.features.health.store
    private val noon = LocalDate.now().minusDays(1).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** Five sets, the first a warm-up. Around the fourth the band read nothing. */
    private fun lifted() = store.putLifts(noon, 118, 128, 135, null, 142).also { app.putSession(it, "Supino" to "w12x20 8x60 8x60", "Remada" to "10x40 10x40") }

    private fun show(route: Route) {
        open(height = 6000)
        go(route)
    }

    @Test
    fun `each set tells how high the heart rate went, and one that wasn't read says nothing of it`() {
        show(Route.StrengthSession(lifted().first()))
        assertSees("até 142 bpm")
        assertEquals(
            listOf("12:03 · até 118 bpm", "12:06 · descanso 3:00 · até 128 bpm", "12:09 · descanso 3:00 · até 135 bpm", "12:12 · descanso 3:00", "12:15 · descanso 3:00 · até 142 bpm"),
            written().filter { it.startsWith("12:") && !it.endsWith("12:00") },
        )
        assertFalse("there is nothing to be missed", sees(HOW_TO_GET_IT) || sees(UNREAD))
        tap("O batimento de cada série")
        assertSees("de 1 minuto antes até 30 segundos depois")
        assertSees("menos de 20 segundos")
    }

    @Test
    fun `without a workout recorded at the same time the page tells where the heart rate would come from`() {
        app.putSession(noon, "Supino" to "8x60 8x60")
        store.putMinutes(0, List(10) { MinuteSample(noon + it * 60, heartRate = 128) })
        show(Route.StrengthSession(noon))
        assertSees("Toque em uma série para corrigir. $HOW_TO_GET_IT")
        assertFalse("the one reading of the minute isn't that of the set", sees("bpm"))
        assertFalse(sees("O batimento de cada série"))
    }

    @Test
    fun `a workout with no readings around the sets says so`() {
        app.putSession(noon, "Supino" to "8x60 8x60")
        store.putStrength(noon - 300, 1_800)
        store.putSamples(noon - 300, List(200) { HealthStore.Sample(noon - 300 + it, 120, null, null) })
        show(Route.StrengthSession(noon))
        assertSees("Toque em uma série para corrigir. $UNREAD")
        assertFalse(sees("até 120 bpm") || sees(HOW_TO_GET_IT))
        go(Route.Workout(noon - 300))
        assertSees("Supino 8 × 60 kg · 8 × 60 kg")
        assertFalse(sees("Batimento: "))
    }

    @Test
    fun `a set whose time is a guess tells no heart rate`() {
        val at = lifted()
        StrengthLogStore.change(app, at.first()) { s ->
            val (bench, row) = s.exercises
            s.copy(exercises = listOf(bench.copy(sets = bench.sets.map { it.copy(estimated = true) }), row))
        }
        show(Route.StrengthSession(at.first()))
        assertSees("até 142 bpm")
        assertEquals(3, written().count { "horário estimado" in it })
        assertFalse(written().any { "horário estimado" in it && "bpm" in it })
    }

    @Test
    fun `the workout tells how high the heart rate went in each exercise`() {
        lifted()
        show(Route.Workout(noon))
        assertSees("Batimento: até 142 bpm")
        assertEquals(listOf("Batimento: até 135 bpm", "Batimento: até 142 bpm"), written().filter { it.startsWith("Batimento: ") })
    }

    @Test
    fun `the workout opens the session that its sets were noted in`() {
        lifted()
        show(Route.Workout(noon))
        assertSees("Ver a sessão das 12:03")
        assertEquals("two exercises, one session", 1, written().count { it.startsWith("Ver a sessão das ") })
        tap("Ver a sessão das 12:03")
        assertSees("Sessão de força")
        assertSees("2. 8 × 60 kg")
    }

    private companion object {
        const val HOW_TO_GET_IT = "Com um treino registrado no mesmo horário, na pulseira ou pelo app, cada série mostra, no fim dele, até quanto o batimento subiu."
        const val UNREAD = "O treino registrado no mesmo horário não tem o batimento lido perto das séries."
    }
}
