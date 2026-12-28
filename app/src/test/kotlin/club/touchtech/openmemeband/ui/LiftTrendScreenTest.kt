package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.dateRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How much more is lifted in an exercise than before: on its page, and for all of them on top of their list. What it comes to is up to LiftTrendTest. */
class LiftTrendScreenTest : RealApp() {
    private val today = LocalDate.now()

    /** A session of [exercise] alone. Two exercises of a day are two sessions, at another [hour] each. */
    private fun put(daysAgo: Int, exercise: String, sets: String, hour: Int = 12) =
        app.putSession(today.minusDays(daysAgo.toLong()).atTime(hour, 0).atZone(ZoneId.systemDefault()).toEpochSecond(), exercise to sets)

    /** One session of [exercise] a week, the last of them [last] days ago. */
    private fun weekly(exercise: String, vararg sets: String, last: Int = 2, hour: Int = 12) =
        sets.forEachIndexed { i, it -> put(last + 7 * (sets.size - 1 - i), exercise, it, hour) }

    private fun show(exercise: String) {
        open(height = 6000)
        go(Route.StrengthExercise(exercise))
        assertSees("Evolução")
    }

    /** From one day to another, as the app writes it. */
    private fun days(first: Int, last: Int) =
        app.resources.dateRange(today.minusDays(first.toLong()), today.minusDays(last.toLong()), today, PT).replace('\u00A0', ' ')

    private fun assertTold(label: String, vararg says: String) = assertExactly((listOf(label) + says).joinToString(" "))

    @Test
    fun `an exercise first says how much more is lifted than before, from when to when`() {
        weekly("Supino", *BETTER)
        show("Supino")
        assertSees("Comparado com antes")
        assertTold("Nas últimas 12 semanas", "3% a 18% a mais", "${days(79, 2)} · 12 sessões")
        val all = texts()
        assertTrue("$all", all.indexOf("Comparado com antes") in 0 until all.indexOf("Evolução"))
        assertSees("A melhor série de cada sessão, com a carga e as repetições juntas.")
        explain("Comparado com antes")
        listOf("Brzycki", "Epley", "32 estudos", "88%", "3 em cada 100").forEach(::assertSees)
    }

    @Test
    fun `less is told as less`() {
        weekly("Supino", *BETTER.reversedArray())
        show("Supino")
        assertTold("Nas últimas 12 semanas", "2% a 15% a menos", "${days(79, 2)} · 12 sessões")
    }

    @Test
    fun `what may be only one day and another is no clear change, and says how far it goes to each side`() {
        weekly("Supino", "10x60", "9x60", "11x60", "10x60", "8x60", "10x60", "9x60", "10x60")
        weekly("Remada", *Array(8) { "10x60" }, hour = 16)
        show("Supino")
        assertTold(
            "Nas últimas 12 semanas", "Sem mudança clara", "Entre 12% a menos e 11% a mais. Pode ser só a diferença de um dia para o outro.",
            "${days(51, 2)} · 8 sessões",
        )
        go(Route.StrengthExercise("Remada"))
        assertTold("Nas últimas 12 semanas", "O mesmo que antes", "${days(51, 2)} · 8 sessões")
    }

    @Test
    fun `with body weight alone it is told in repetitions`() {
        weekly("Barra fixa", "10", "10", "11", "12", "11", "12", "13", "13", "14", "13", "14", "15")
        show("Barra fixa")
        assertTold("Nas últimas 12 semanas", "3 a 6 repetições a mais", "${days(79, 2)} · 12 sessões")
        assertSees("A série com mais repetições de cada sessão.")
        explain("Comparado com antes")
        assertSees("menos de 1 em cada 100")
        assertTrue("there is no load to work out", !sees("Brzycki") && !sees("Epley"))
    }

    @Test
    fun `sessions far lighter than the others are said to be left out`() {
        weekly("Supino", *BETTER.copyOf().also { it[3] = "8x43.75"; it[7] = "9x45.5" })
        show("Supino")
        assertTold("Nas últimas 12 semanas", "1% a 18% a mais", "${days(79, 2)} · 10 sessões", "2 sessões bem mais leves ficaram de fora.")
    }

    @Test
    fun `with half a year or more, its first weeks are held against the last`() {
        weekly("Supino", "10x50", "9x50", "8x52.5", "9x52.5", "10x52.5", "10x50", "8x55", "8x55", last = 310)
        weekly("Supino", "9x62.5", "10x62.5", "8x65", "8x65", "9x65", "10x62.5", "9x65", "10x65")
        show("Supino")
        val since = DateTimeFormatter.ofPattern("MMMM 'de' yyyy", PT).format(today.minusDays(359))
        assertTold("Desde $since", "18% a 29% a mais", "As 8 primeiras semanas contra as últimas 8 · 16 sessões")
        explain("Comparado com antes")
        assertSees("ninguém melhora no mesmo ritmo o ano todo")
    }

    @Test
    fun `with too few sessions, the page says how many are missing and compares nothing`() {
        weekly("Supino", "10x60", "10x60")
        weekly("Remada", *Array(5) { "10x60" }, hour = 16)
        listOf(22, 18, 14, 10, 6, 2).forEach { put(it, "Rosca", "10x20", hour = 20) }
        weekly("Leg press", *BETTER, last = 90)
        show("Supino")
        assertSees("Faltam 4 sessões para comparar com o que você fazia antes.")
        assertEquals(emptyList<String>(), texts().filter { "Comparado" in it })
        go(Route.StrengthExercise("Remada"))
        assertSees("Falta 1 sessão para comparar com o que você fazia antes.")
        go(Route.StrengthExercise("Rosca"))
        assertSees("O app compara com o que você fazia antes quando as sessões cobrirem 4 semanas.")
        // Not done for three months: there is nothing to wait for.
        go(Route.StrengthExercise("Leg press"))
        assertSees("12 sessões")
        assertEquals(emptyList<String>(), texts().filter { "Comparado" in it || "fazia antes" in it })
    }

    @Test
    fun `the list of exercises begins with the ones that went up, the ones that went down and the ones with no clear change`() {
        weekly("Remada", *Array(8) { "10x60" }, hour = 7)
        weekly("Rosca", "10x20", "9x20", "11x20", "10x20", "8x20", "10x20", "9x20", "10x20", hour = 8)
        weekly("Terra", *BETTER.copyOf().also { it[0] = "8x57.5"; it[1] = "9x57.5"; it[2] = "8x57.5" }, hour = 9)
        weekly("Agachamento", *BETTER.reversedArray(), hour = 10)
        weekly("Supino", *BETTER, hour = 11)
        weekly("Barra fixa", "10", "10", "11", "12", "11", "12", "13", "13", "14", "13", "14", "15", hour = 12)
        weekly("Leg press", "10x100", "10x100", hour = 13)
        weekly("Crucifixo", *BETTER, last = 90)
        open(height = 6000)
        go(Route.StrengthExercises)
        assertSees("Comparado com antes")
        assertSees("A melhor série de cada sessão, nas últimas 12 semanas.")
        val all = texts()
        val how = all.indexOf("Como é calculado")
        // The greatest change comes first, whichever was done last, and repetitions come after loads.
        assertEquals(
            listOf(
                "A mais", "Terra 10% a 33%", "Supino 3% a 18%", "Barra fixa 3 a 6 repetições", "A menos", "Agachamento 2% a 15%",
                "Sem mudança clara", "Rosca e Remada", "Ainda faltam sessões em 1 exercício.",
            ),
            all.subList(all.indexOf("A mais"), how),
        )
        // The list comes after it, whole and in its own order, also with what was done long ago.
        assertEquals(
            NAMES,
            all.drop(how + 1).filter { " · " in it }.map { row -> NAMES.first { row.startsWith(it) } },
        )
        explain("Comparado com antes")
        listOf("na página de cada exercício", "3 em cada 100").forEach(::assertSees)
        go(Route.StrengthExercise("Terra"))
        assertTold("Nas últimas 12 semanas", "10% a 33% a mais", "${days(79, 2)} · 12 sessões")
    }

    @Test
    fun `with nothing to compare, the list of exercises has only them`() {
        weekly("Supino", *Array(5) { "10x60" })
        open()
        go(Route.StrengthExercises)
        assertSees("Supino")
        assertEquals(emptyList<String>(), texts().filter { "Comparado" in it || "altam sessões" in it })
    }

    private companion object {
        val PT: Locale = Locale.forLanguageTag("pt-BR")

        /** From the one done last to the one done longest ago. */
        val NAMES = listOf("Leg press", "Barra fixa", "Supino", "Agachamento", "Terra", "Rosca", "Remada", "Crucifixo")

        /** Sets that get better, by fits and starts. */
        val BETTER = arrayOf("10x60", "9x60", "10x60", "8x62.5", "9x62.5", "10x62.5", "8x65", "9x65", "8x65", "10x65", "8x67.5", "9x67.5")
    }
}
