package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.RepGoalsStore
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** With a goal of repetitions, an exercise tells when its load can go up: on its own page, and in a session until the first set that counts. */
class HeavierLoadScreenTest : RealApp() {
    private fun noon(daysAgo: Long) = LocalDate.now().minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    private fun choose(goal: String) {
        tap("Meta de repetições")
        assertSees(ASK)
        tap(goal)
        tap("Alça do painel")
        assertGone(ASK)
    }

    /** What the page of an [exercise] says with a [goal] of so many repetitions. */
    private fun assertSays(exercise: String, goal: Int, text: String) {
        RepGoalsStore.choose(app, exercise, goal)
        assertSees(text)
    }

    @Test
    fun `a goal chosen on the exercise's page tells when the load can go up`() {
        app.putSession(noon(10), "Supino" to "10x60 9x60")
        app.putSession(noon(3), "Supino" to "w15x30 12x60 11x60")
        open(height = 6000)
        go(Route.StrengthExercise("supino"))
        assertSees("Com uma meta, o app diz quando dá para subir a carga")
        assertFalse(sees("Da última vez"))
        choose("10")
        assertSees("10 repetições por série")
        assertSees("Da última vez, as 2 séries com 60 kg passaram de 10 repetições. Dá para subir a carga: 61,2 a 66 kg.")
        choose("12")
        assertSees("12 repetições por série")
        assertSees("Da última vez, nenhuma das 2 séries com 60 kg passou de 12 repetições. Quando todas passarem, dá para subir a carga.")
        choose("Sem meta")
        assertGone("Da última vez")
        assertSees("Com uma meta, o app diz quando dá para subir a carga")
    }

    @Test
    fun `it says how many of the sets went past the goal`() {
        app.putSession(noon(3), "Supino" to "12x60 11x60 10x60 15x40", "Elevação lateral" to "6x1")
        open(height = 6000)
        go(Route.StrengthExercise("Supino"))
        assertSays("Supino", 9, "Da última vez, as 3 séries com 60 kg passaram de 9 repetições. Dá para subir a carga: 61,2 a 66 kg.")
        assertSays("Supino", 10, "Da última vez, 2 das 3 séries com 60 kg passaram de 10 repetições. Quando todas passarem, dá para subir a carga.")
        assertSays("Supino", 11, "Da última vez, 1 das 3 séries com 60 kg passou de 11 repetições. Quando todas passarem, dá para subir a carga.")
        assertSays("Supino", 12, "Da última vez, nenhuma das 3 séries com 60 kg passou de 12 repetições. Quando todas passarem, dá para subir a carga.")
        go(Route.StrengthExercise("Elevação lateral"))
        assertSays("Elevação lateral", 5, "Da última vez, a série com 1 kg passou de 5 repetições. Dá para subir a carga: 1,1 kg.")
        assertSays("Elevação lateral", 6, "Da última vez, a série com 1 kg não passou de 6 repetições. Quando passar, dá para subir a carga.")
    }

    @Test
    fun `after a lighter day it tells the load that the goal was already reached with`() {
        app.putSession(noon(10), "Supino" to "10x65 8x65")
        app.putSession(noon(3), "Supino" to "15x40 15x40")
        RepGoalsStore.choose(app, "Supino", 10)
        open(height = 6000)
        go(Route.StrengthExercise("Supino"))
        assertSees("Da última vez, a carga foi menor que os 65 kg com que você já chegou a 10 repetições.")
        go(Route.StrengthSession(System.currentTimeMillis() / 1000))
        tap("Supino")
        assertSees("Da última vez: 15 × 40 kg")
        assertFalse(sees("subir a carga"))
    }

    @Test
    fun `a session tells it until the first set that counts, and leaves the load to the person`() {
        app.putSession(noon(3), "Supino" to "12x60 11x60")
        RepGoalsStore.choose(app, "Supino", 10)
        open(height = 6000)
        go(Route.StrengthSession(System.currentTimeMillis() / 1000))
        tap("Supino")
        assertSees(UP)
        assertEquals("60", typed("Carga em kg"))
        tap("Aquecimento")
        type("Carga em kg", "40")
        tap("Adicionar série")
        assertExactly("Aquecimento: 10 × 40 kg")
        assertSees(UP)
        assertEquals("the load is the person's to raise", "60", typed("Carga em kg"))
        tap("Adicionar série")
        assertExactly("1. 12 × 60 kg")
        assertGone(UP)
    }

    @Test
    fun `a session says nothing while the load can't go up yet`() {
        app.putSession(noon(3), "Supino" to "12x60 10x60")
        RepGoalsStore.choose(app, "Supino", 10)
        open(height = 6000)
        go(Route.StrengthSession(System.currentTimeMillis() / 1000))
        tap("Supino")
        assertSees("Recorde: 12 × 60 kg")
        assertFalse("the page of the exercise tells it", sees("subir a carga"))
    }

    @Test
    fun `without a load, or after a long time, there is nothing to tell`() {
        app.putSession(noon(3), "Barra fixa" to "12 11")
        app.putSession(noon(57), "Supino" to "12x60")
        RepGoalsStore.choose(app, "Barra fixa", 10)
        RepGoalsStore.choose(app, "Supino", 10)
        open(height = 6000)
        go(Route.StrengthExercise("Barra fixa"))
        assertSees("Repetições em uma série")
        assertFalse("a goal is of no use without a load to go up", sees("Meta de repetições"))
        go(Route.StrengthExercise("Supino"))
        assertSees("10 repetições por série")
        assertFalse(sees("Da última vez"))
    }

    private companion object {
        const val ASK = "Quantas repetições você busca em cada série?"
        const val UP = "Da última vez, as 2 séries com 60 kg passaram de 10 repetições. Dá para subir a carga: 61,2 a 66 kg."
    }
}
