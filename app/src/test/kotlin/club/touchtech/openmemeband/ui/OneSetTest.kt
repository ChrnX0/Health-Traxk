package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** A warm-up is told apart from the sets that count, and a set written down wrong is put right where it is. */
class OneSetTest : RealApp() {
    private fun noon(daysAgo: Long) = LocalDate.now().minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** The session under way is of now, whatever the hour is: one of noon would be over by the evening, and not begun yet at midnight. */
    private val now = System.currentTimeMillis() / 1000

    private fun session() {
        open()
        go(Route.StrengthSession(now))
    }

    private fun entries(): List<Entry> = StrengthLogStore.sessions(app).maxBy { it.start }.exercises.flatMap { it.sets }

    private fun sets() = entries().map { (if (it.warmUp) "w" else "") + "${it.reps}x${it.kg}" }

    /** What the next set starts from: whether it is a warm-up, its repetitions and its load. */
    private fun assertNext(warmUp: Boolean, reps: Int, load: String) {
        fun next() = "${sees(OUT)} ${texts().first { it.startsWith("Repetições") }} ${typed("Carga em kg")}"
        val expected = "$warmUp Repetições $reps $load"
        await { next() == expected }
        assertEquals(expected, next())
    }

    @Test
    fun `a warm-up is told apart and is in none of the numbers`() {
        session()
        tap("Supino reto")
        type("Carga em kg", "20")
        tap("Aquecimento")
        assertNext(true, 10, "20")
        tap("Adicionar série")
        assertExactly("Aquecimento: 10 × 20 kg")
        assertNext(false, 10, "20")
        go(Route.StrengthLog)
        assertSees("1 série de aquecimento\nSupino reto")
        assertFalse("there is nothing to add up yet", sees("Séries por músculo"))
        back()
        type("Exercício", "Supino reto")
        type("Carga em kg", "60")
        tap("Adicionar série")
        assertExactly("1. 10 × 60 kg")
        assertExactly("Supino reto · 600 kg no total")
        assertEquals(listOf("w10x20.0", "10x60.0"), sets())
        go(Route.StrengthLog)
        assertSees("1 série · 1 série de aquecimento · 600 kg no total\nSupino reto")
        go(Route.MuscleSets)
        assertExactly("1 série")
        go(Route.StrengthExercise("Supino reto"))
        assertSees("1 sessão")
        assertFalse(sees("20 kg"))
    }

    @Test
    fun `the warm-ups of the last time come back by themselves, and one can be left out`() {
        app.putSession(noon(7), "Supino reto" to "w12x20 w8x40 8x60 6x60")
        session()
        tap("Supino reto")
        assertSees("Da última vez: 8 × 60 kg · 6 × 60 kg")
        assertNext(true, 12, "20")
        tap("Adicionar série")
        assertNext(true, 8, "40")
        tap("Aquecimento")
        assertNext(false, 8, "60")
        tap("Aquecimento")
        assertNext(true, 8, "40")
        tap("Adicionar série")
        assertNext(false, 8, "60")
        tap("Adicionar série")
        assertNext(false, 6, "60")
        assertEquals(listOf("w12x20.0", "w8x40.0", "8x60.0"), sets())
    }

    @Test
    fun `a set written down wrong is put right where it is, and so are the numbers made of it`() {
        app.putSession(now - 600, "Supino reto" to "8x60 8x600 7x60", "Barra fixa" to "10")
        val before = entries()
        session()
        assertExactly("Supino reto · 5.700 kg no total")
        tap("2. 8 × 600 kg")
        assertSees("Série 2 de Supino reto")
        assertEquals("600", typed("Carga em kg"))
        type("Carga em kg", "60")
        tap("Mais, 8")
        tap("Salvar")
        assertGone("Série 2 de Supino reto")
        assertExactly("2. 9 × 60 kg")
        assertExactly("Supino reto · 1.440 kg no total")
        assertEquals("the others, and when it was done, are as they were", before.mapIndexed { i, set -> if (i == 1) set.copy(reps = 9, kg = 60.0) else set }, entries())
        tap("1. 10 × peso do corpo")
        type("Carga em kg", "0")
        tap("Mais, 10")
        assertEquals("no load is written as nothing at all", before.last(), entries().last())
        type("Carga em kg", "5")
        tap("Salvar")
        assertExactly("1. 11 × 5 kg")
    }

    @Test
    fun `a set turns into a warm-up and the ones after it are numbered again`() {
        app.putSession(now - 600, "Supino reto" to "10x20 8x60 7x60")
        session()
        tap("1. 10 × 20 kg")
        tap("Aquecimento")
        assertSees(OUT)
        tap("Salvar")
        assertExactly("Aquecimento: 10 × 20 kg")
        assertExactly("1. 8 × 60 kg")
        assertExactly("2. 7 × 60 kg")
        assertExactly("Supino reto · 900 kg no total")
        assertEquals(listOf("w10x20.0", "8x60.0", "7x60.0"), sets())
        tap("Aquecimento: 10 × 20 kg")
        assertSees("Aquecimento de Supino reto")
        tap("Aquecimento")
        tap("Salvar")
        assertExactly("1. 10 × 20 kg")
        assertEquals(listOf("10x20.0", "8x60.0", "7x60.0"), sets())
    }

    @Test
    fun `a workout says how many of its sets were warm-ups`() {
        app.putSession(noon(7), "Supino" to "w12x20 8x60", "Rosca" to "w12x5")
        app.putSession(noon(3), "Supino" to "w12x20 w10x40 8x62.5 6x62.5", "Rosca" to "w12x5")
        app.features.health.store.putStrength(noon(3) - 300, 2_400)
        open(height = 6000)
        go(Route.Workout(noon(3) - 300))
        val lifts = { texts().filter { it.startsWith("Supino ") || it.startsWith("Rosca ") } }
        val records = "Recorde: maior carga, 1RM estimado, volume em uma série, volume na sessão"
        val expected = listOf("Supino 8 × 62,5 kg · 6 × 62,5 kg 2 séries de aquecimento $records Da vez anterior: 8 × 60 kg", "Rosca 1 série de aquecimento")
        await { lifts() == expected }
        assertEquals(expected, lifts())
    }

    private companion object {
        const val OUT = "Fica fora dos recordes, do volume e das séries por músculo"
    }
}
