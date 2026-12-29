package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** How an exercise of the strength log has gone, and its records: on its own page, in the session, among the records and on the workout's page. */
class ExerciseScreenTest : RealApp() {
    private fun noon(daysAgo: Long) = LocalDate.now().minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** Four sessions of the same exercise: the second and the third with a heavier load, and none with as much volume as the first. */
    private fun bench() {
        app.putSession(noon(30), "Supino" to "8x60 8x60")
        app.putSession(noon(20), "supino" to "3x70 10x55", "Barra fixa" to "8 6")
        app.putSession(noon(10), "Supino" to "5x72.5 8x60")
        app.putSession(noon(3), "Supino" to "8x60")
    }

    /** The rows and the cells that start with one of [names], without the days: "Maior carga … 5 × 72,5 kg · antes 70 kg 72,5 kg". */
    private fun told(names: List<String>) = texts().filter { t -> names.any { t.startsWith("$it ") } && t != "Maior carga por repetições" }.map { it.replace(DAY, " … ") }

    private fun awaitTold(names: List<String>, vararg records: String) {
        await { told(names) == records.toList() }
        assertEquals(records.toList(), told(names))
    }

    /** Whether each set of the session took a record. It is told with the set. */
    private fun tookOne() = texts().filter { SET.containsMatchIn(it) }.map { " Recorde: " in it }

    @Test
    fun `an exercise tells how it has gone, its records and its sessions`() {
        bench()
        open(height = 6000)
        go(Tab.WORKOUTS)
        tap("Força")
        tap("Exercícios")
        // The one done last comes first.
        awaitTold(listOf("Supino", "Barra fixa"), "Supino … antes 70 kg 72,5 kg", "Barra fixa … a marca a bater 8 repetições")
        tap("Supino")
        assertSees("4 sessões")
        awaitTold(
            KINDS,
            "Maior carga … 5 × 72,5 kg · antes 70 kg 72,5 kg",
            "1RM estimado … 5 × 72,5 kg · antes 74 kg 82 kg",
            "Volume em uma série … 10 × 55 kg · antes 480 kg 550 kg",
            "Volume na sessão … melhor de 4 sessões 960 kg",
        )
        assertSees("Última sessão: 60 kg")
        assertSees("A linha vai de 60 a 72,5 kg")
        assertEquals(listOf("8 × 60 kg", "3 × 70 kg", "5 × 72,5 kg", "8 × 60 kg"), tips("Maior carga").map { it.substringAfter(" · ") })
        // 3 × 70 is out: more than that was lifted five times.
        assertEquals(listOf("5 repetições 72,5 kg", "8 repetições 60 kg", "10 repetições 55 kg"), texts().mapNotNull { REPS.find(it)?.value })
        assertEquals("from the last to the first", listOf(false, true, true, false), texts().dropWhile { it != "Sessões" }.filter { " × " in it }.map { "Recorde" in it })
        tap("Volume na sessão")
        assertSees("A linha vai de 480 a 960 kg")
        assertEquals(listOf("960 kg", "760 kg", "842,5 kg", "480 kg"), tips("Volume na sessão").map { it.substringAfter(" · ") })
        explain("Maior carga por repetições")
        assertSees("conta de Brzycki")
        assertSees("não para escolher uma carga a tentar")
        assertFalse("nothing here was done with body weight alone", sees("peso do corpo"))
    }

    @Test
    fun `with body weight alone, repetitions are what counts`() {
        app.putSession(noon(9), "Barra fixa" to "8 6 5")
        app.putSession(noon(6), "Barra fixa" to "10 5")
        app.putSession(noon(3), "Barra fixa" to "9 8 7")
        open(height = 6000)
        go(Route.StrengthExercise("barra fixa"))
        awaitTold(KINDS, "Repetições em uma série … antes 8 repetições 10 repetições", "Repetições na sessão … antes 19 repetições 24 repetições")
        assertEquals(listOf("8 repetições", "10 repetições", "9 repetições"), tips("Repetições em uma série").map { it.substringAfter(" · ") })
        assertFalse(sees("Maior carga por repetições"))
        explain("Repetições na sessão ${texts().first { it.startsWith("Repetições na sessão ") }.removePrefix("Repetições na sessão ")}")
        assertSees("Séries só com o peso do corpo")
        assertFalse(sees("Brzycki"))
    }

    @Test
    fun `one session alone has records and no line`() {
        app.putSession(noon(3), "Supino" to "12x40")
        open(height = 6000)
        go(Route.StrengthExercise("Supino"))
        assertSees("1 sessão")
        awaitTold(
            KINDS, "Maior carga … 12 × 40 kg · a marca a bater 40 kg", "Volume em uma série … 12 × 40 kg · a marca a bater 480 kg",
            "Volume na sessão … a marca a bater 480 kg",
        )
        assertFalse("with twelve repetitions there is no estimate", sees("1RM"))
        assertFalse(sees("A linha vai de"))
        assertFalse("the first of all beat nothing", texts().any { "Recorde" in it && " × " in it })
    }

    @Test
    fun `a session tells what there is to beat and the set that beat it`() {
        bench()
        open(height = 6000)
        go(Route.StrengthSession(System.currentTimeMillis() / 1000))
        type("Exercício", "SUPINO")
        assertSees("Da última vez: 8 × 60 kg")
        assertSees("Recorde: 5 × 72,5 kg")
        type("Carga em kg", "80")
        tap("Adicionar série")
        assertSees("Recorde: 8 × 80 kg")
        assertTrue(await { tookOne() == listOf(true) })
        assertSees("Recorde: maior carga, 1RM estimado, volume em uma série")
        tap("Evolução e recordes")
        assertTrue(await { "Maior carga … 8 × 80 kg · antes 72,5 kg 80 kg" in told(KINDS) })
    }

    @Test
    fun `a set that was written down later is as good a record as any`() {
        bench()
        open(height = 6000)
        go(Route.StrengthSession(noon(10)))
        assertSees("1. 5 × 72,5 kg")
        assertSees("Recorde: maior carga, 1RM estimado")
        assertEquals(listOf(true, false), tookOne())
        tap("Anotar mais séries")
        type("Exercício", "SUPINO")
        assertSees("Da última vez: 3 × 70 kg")
        type("Carga em kg", "80")
        tap("Adicionar série")
        assertTrue(await { tookOne() == listOf(false, false, true) })
        assertSees("3. 8 × 80 kg Recorde: maior carga, 1RM estimado, volume em uma série · anotada depois")
        tap("Evolução e recordes")
        assertTrue(await { "Volume na sessão … antes 960 kg 1.482,5 kg" in told(KINDS) })
    }

    @Test
    fun `the page of the records has the exercises, and the last record may be of one`() {
        app.features.health.store.putDone(noon(15), sport = 1, seconds = 1_800, metres = 5_000)
        app.features.health.store.putDone(noon(12), sport = 1, seconds = 1_900, metres = 6_000)
        bench()
        open(height = 6000)
        go(Route.Records)
        assertSees("Exercícios de força")
        assertSees("Último recorde")
        val latest = { texts().dropWhile { !it.startsWith("Último recorde") }.takeWhile { !it.startsWith("Corrida") } }
        assertTrue("${latest()}", await { latest().any { it == "Maior carga 72,5 kg antes 70 kg" } })
        assertTrue("${latest()}", latest().any { "Supino" in it })
        awaitTold(listOf("Supino", "Barra fixa"), "Supino … antes 70 kg 72,5 kg", "Barra fixa … a marca a bater 8 repetições")
        tap("Barra fixa")
        assertSees("Repetições em uma série")
    }

    @Test
    fun `strength records alone are records too`() {
        bench()
        open(height = 6000)
        go(Route.Records)
        assertSees("Último recorde")
        assertSees("Exercícios de força")
        assertFalse(sees("Sem recordes ainda"))
        // What the page says of how distances are measured is about workouts, and there is none.
        assertFalse(sees("Como é calculado"))
    }

    @Test
    fun `the workout of the same hour tells the records of its sets`() {
        bench()
        app.features.health.store.putStrength(noon(10) - 300, 2_400)
        app.features.health.store.putStrength(noon(3) - 300, 2_400)
        open(height = 6000)
        go(Route.Workout(noon(3) - 300))
        assertSees("Da vez anterior: 5 × 72,5 kg")
        assertFalse(sees("Recorde: "))
        go(Route.Workout(noon(10) - 300))
        assertSees("Recorde: maior carga, 1RM estimado")
        tap("Supino")
        assertSees("4 sessões")
    }

    @Test
    fun `an exercise whose sets are all gone says so, and a log with none says what will be there`() {
        app.putSession(noon(3), "Supino" to "8x60")
        open(height = 6000)
        go(Route.StrengthExercise("Supino"))
        assertSees("1 sessão")
        StrengthLogStore.delete(app, noon(3).toString())
        assertSees("Este exercício não tem mais séries anotadas")
        go(Route.StrengthExercises)
        assertSees("Depois da primeira série anotada")
        go(Route.StrengthLog)
        assertSees("Nova sessão")
        assertFalse(sees("Exercícios"))
    }

    private companion object {
        val KINDS = listOf("Maior carga", "1RM estimado", "Volume em uma série", "Volume na sessão", "Repetições em uma série", "Repetições na sessão")
        val REPS = Regex("^\\d+ repetiç(ão|ões) [\\d,]+ kg")

        /** "1. 8 × 60 kg" */
        val SET = Regex("^\\d+\\. \\d+ × ")

        /** " Ter. 21 dez. · " */
        val DAY = Regex(" (Hoje|Ontem|\\p{Lu}\\p{L}{2}\\. \\d+ \\p{L}{3,4}\\.( \\d{4})?) · ")
    }
}
