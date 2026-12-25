package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.workouts
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.workouts.WorkoutsViewModel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** The records of each sport: on their page, on the pages of the workouts that took them and in the list of workouts. */
class RecordsScreenTest : RealApp() {
    private val store get() = app.features.health.store

    private fun noon(daysAgo: Long) = LocalDate.now().minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** Three runs, each farther than the one before, and two strength workouts, of which the first is the longer one. */
    private fun history() {
        store.putDone(noon(20), RUN, seconds = 1_800, metres = 5_000, climbed = 40)
        store.putDone(noon(10), RUN, seconds = 2_880, metres = 8_240, climbed = 120)
        store.putDone(noon(3), RUN, seconds = 2_700, metres = 10_060, climbed = 60)
        store.putStrength(noon(15), 3_700)
        store.putStrength(noon(5), 3_000)
    }

    /** "21 dez.", with the year in the first days of another one. */
    private fun day(at: Long): String {
        val date = Instant.ofEpochSecond(at).atZone(ZoneId.systemDefault()).toLocalDate()
        return (if (date.year == LocalDate.now().year) ShortDate.DAY else ShortDate.YEAR).format(Locale.forLanguageTag("pt-BR")).format(date).replace('\u00a0', ' ')
    }

    /** What is told of each record, without the day it was set on: "Maior distância … antes 8,2 km 10,1 km". */
    private fun told(): List<String> = texts().filter { t -> KINDS.any { t.startsWith("$it ") } }.map { it.replace(DAY, " … ") }

    private fun awaitTold(vararg records: String) {
        await { told() == records.toList() }
        assertEquals(records.toList(), told())
    }

    @Test
    fun `each sport tells its records and what they beat`() {
        history()
        open(height = 6000)
        go(Tab.WORKOUTS)
        tap("Recordes")
        assertSees("Corrida ao ar livre")
        assertSees("Treino de força")
        awaitTold(
            // The last one to be set, on top of the page.
            "Maior distância 10,1 km antes 8,2 km",
            "Maior distância … antes 8,2 km 10,1 km",
            "Maior duração … antes 30 min 48 min",
            "Maior subida … antes 40 m 120 m",
            "Maior duração … melhor de 2 treinos 1h 01m",
        )
        explain("Treino de força")
        assertSees("Duas marcas que aparecem iguais")
        assertSees("O GPS também erra")
    }

    @Test
    fun `a record opens the workout that set it, which tells the same`() {
        history()
        open(height = 6000)
        go(Route.Records)
        tap("Maior subida")
        assertSees("Ganho de elevação")
        awaitTold("Maior distância 8,2 km antes 5,0 km · valeu até ${day(noon(3))}", "Maior duração 48 min antes 30 min", "Maior subida 120 m antes 40 m")
    }

    @Test
    fun `the first workout of a sport is the one to beat, unless it is left out`() {
        store.putDone(noon(3), RUN, seconds = 1_800, metres = 5_000)
        open(height = 6000)
        go(Route.Records)
        awaitTold("Maior distância … a marca a bater 5,0 km", "Maior duração … a marca a bater 30 min")
        assertFalse(sees("Último recorde"))
        tap("Maior distância")
        assertSees("Exportar")
        awaitTold("Maior distância 5,0 km a marca a bater", "Maior duração 30 min a marca a bater")
        tap("Não contar nos recordes")
        assertSees("Este treino não conta nos recordes")
        back()
        assertSees("Sem recordes ainda")
        assertSees("Fora dos recordes")
    }

    @Test
    fun `a workout that was left running is taken out, and put back`() {
        history()
        store.putStrength(noon(1), 80_000)
        open(height = 6000)
        go(Route.Workout(noon(1)))
        awaitTold("Maior duração 22h 13m antes 1h 01m")
        tap("Não contar nos recordes")
        assertSees("Este treino não conta nos recordes")
        assertEquals(emptyList<String>(), told())
        go(Route.Records)
        assertTrue("${told()}", await { "Maior duração … melhor de 2 treinos 1h 01m" in told() })
        tap("Fora dos recordes")
        tap("Contar de novo")
        assertTrue("${told()}", await { "Maior duração … antes 1h 01m 22h 13m" in told() })
        assertGone("Fora dos recordes")
        back()
        assertSees("Não contar nos recordes")
    }

    @Test
    fun `the list shows which workouts hold a record`() {
        history()
        open(height = 6000)
        go(Tab.WORKOUTS)
        fun holders() = texts().filter { it.startsWith("Corrida ao ar livre ") || it.startsWith("Treino de força ") }.map { "Recorde" in it }
        // From the newest to the oldest: the furthest run, a strength workout, the longest run, the longest strength workout, the first run.
        await { holders() == listOf(true, false, true, true, false) }
        assertEquals(listOf(true, false, true, true, false), holders())
    }

    /** A run of 5 km at an even pace, and a slower one of 3.2 km with a fast kilometre in it. */
    private fun runs() {
        store.putRoute(noon(20), 1_670 to 3.0)
        store.putRoute(noon(3), 400 to 2.5, 250 to 4.0, 480 to 2.5)
    }

    @Test
    fun `the fastest over each distance is a record, wherever in a workout it was`() {
        runs()
        open(height = 6000)
        go(Route.Records)
        awaitTold(
            "1 km mais rápido 4:10 antes 5:33",
            "Maior distância … melhor de 2 treinos 5,0 km",
            "Maior duração … melhor de 2 treinos 27 min",
            "1 km mais rápido … antes 5:33 4:10",
            "3 km mais rápidos … melhor de 2 treinos 16:40",
            "5 km mais rápidos … a marca a bater 27:47",
        )
        tap("Como")
        assertSees("O melhor tempo de uma distância é o do trecho mais rápido")
        tap("1 km mais rápido")
        assertSees("Melhores tempos")
        awaitTold("1 km mais rápido 4:10 antes 5:33")
        // The page of the workout has all of its times, records or not, and where each began.
        assertSees("1 km 4:10 a partir do km 1,0")
        assertSees("3 km 17:30 desde o começo")
        assertSees("Parciais")
    }

    @Test
    fun `a workout that is left out takes its times with it`() {
        runs()
        open(height = 6000)
        go(Route.Workout(noon(20)))
        awaitTold(
            "Maior distância 5,0 km melhor de 2 treinos", "Maior duração 27 min melhor de 2 treinos", "3 km mais rápidos 16:40 melhor de 2 treinos",
            "5 km mais rápidos 27:47 a marca a bater",
        )
        tap("Não contar nos recordes")
        assertSees("Este treino não conta nos recordes")
        assertSees("1 km 5:33 desde o começo")
        go(Route.Records)
        awaitTold(
            "Maior distância … a marca a bater 3,2 km", "Maior duração … a marca a bater 18 min", "1 km mais rápido … a marca a bater 4:10",
            "3 km mais rápidos … a marca a bater 17:30",
        )
    }

    @Test
    fun `a time that a way down helped says so`() {
        store.putRoute(noon(20), 700 to 3.0)
        store.putRoute(noon(3), 400 to 4.0, down = 0.04)
        open(height = 6000)
        go(Route.Records)
        awaitTold(
            "1 km mais rápido 4:10 antes 5:33 · desceu 39 m",
            "Maior distância … melhor de 2 treinos 2,1 km",
            "Maior duração … melhor de 2 treinos 11 min",
            "1 km mais rápido … antes 5:33 · desceu 39 m 4:10",
        )
        tap("1 km mais rápido")
        assertSees("1 km 4:10 desde o começo · desceu 39 m")
    }

    @Test
    fun `no best time is told before all the routes are read`() {
        repeat(12) { store.putRoute(noon(30L - it), 300 to 3.0 + it / 10.0, 100 to 2.0) }
        val said = runBlocking { WorkoutsViewModel(app).records(store.workouts()).transformWhile { emit(it); it.unread > 0 }.toList() }
        assertEquals(12, said.first().unread)
        assertTrue(said.dropLast(1).all { r -> r.sports.single().times.isEmpty() && r.sports.single().of.records.isNotEmpty() })
        // A kilometre at 4.1 m/s.
        assertEquals(244, said.last().sports.single().times.single().standing.value)
        assertEquals(noon(19), said.last().sports.single().times.single().standing.start)
    }

    @Test
    fun `with no workout yet the page says what it is for`() {
        open()
        go(Route.Records)
        assertSees("Sem recordes ainda")
        assertSees("Depois do primeiro treino")
    }

    private companion object {
        const val RUN = 1
        val KINDS = listOf("Maior distância", "Maior duração", "Maior subida", "1 km mais rápido", "3 km mais rápidos", "5 km mais rápidos")

        /** " ter., 21 de dez. · " */
        val DAY = Regex(" (Hoje|Ontem|\\p{L}{3}\\., \\d+ de \\p{L}{3,4}\\.( de \\d{4})?) · ")
    }
}
