package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.health.ExerciseMusclesStore
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** How many sets each muscle had in a week, and what the person says that an exercise trains. */
class MuscleSetsScreenTest : RealApp() {
    private val today = LocalDate.now()

    /** The first day of the last whole week. */
    private val last = Period.WEEK.startOf(today).minusWeeks(1)

    private fun at(day: LocalDate, hour: Int = 10) = day.atTime(hour, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** The rows of the muscles, as they are read out. */
    private fun muscles() = texts().filter { t -> NAMES.any { t.startsWith("$it ") } }

    private fun awaitMuscles(vararg rows: String) {
        await { muscles() == rows.toList() }
        assertEquals(rows.toList(), muscles())
    }

    /** The chips called [name] in the sheet: the first says that the muscle does the work, the second that it helps. */
    private fun chips(name: String) = inFront().filter { words(it) == name && it.config.getOrNull(SemanticsActions.OnClick) != null }

    private fun press(name: String, helps: Boolean) {
        assertTrue("$name isn't there twice", await { chips(name).size == 2 })
        chips(name)[if (helps) 1 else 0].config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
    }

    /** What is chosen in the sheet: the muscles that do the work, and those that help. */
    private fun chosen(): Pair<List<String>, List<String>> {
        val of = NAMES.associateWith { chips(it).map { chip -> chip.config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On } }
        return of.filterValues { it.firstOrNull() == true }.keys.toList() to of.filterValues { it.getOrNull(1) == true }.keys.toList()
    }

    private fun awaitChosen(main: List<String>, help: List<String>) {
        await { chosen() == main to help }
        assertEquals(main to help, chosen())
    }

    private fun closeSheet() = tap("Alça do painel")

    @Test
    fun `each muscle has the sets of its exercises, and half of those where it helps`() {
        app.putSession(at(last.plusDays(1)), "Supino" to "8x60 8x60 8x60")
        app.putSession(at(last.plusDays(3)), "supino" to "8x60 8x60", "Puxada frontal" to "10x50 10x50 10x50", "Prancha" to "60")
        open(height = 6000)
        go(Route.MuscleSets)
        assertSees("Esta semana")
        assertSees("Nenhuma série anotada")
        assertFalse("a week with nothing in it has no list of what is missing", sees("em séries"))
        tap("Semana anterior")
        assertExactly("9 séries 2 sessões")
        assertSees("Sem séries: glúteos, quadríceps, posterior da coxa e panturrilhas.")
        awaitMuscles(
            "Peito em 2 dias 5 séries", "Costas em 1 dia 3 séries", "Ombros só como ajuda 2,5 séries", "Bíceps só como ajuda 1,5 série",
            "Tríceps só como ajuda 2,5 séries", "Abdômen em 1 dia 1 série", "Glúteos Sem séries", "Quadríceps Sem séries", "Posterior da coxa Sem séries", "Panturrilhas Sem séries",
        )
        assertSees("O traço marca 10 séries")
        tap("Próxima semana")
        assertSees("Nenhuma série anotada")
    }

    @Test
    fun `this week may still get the rest`() {
        app.putSession(at(today), "Agachamento" to "8x80 8x80", "Supino" to "8x60")
        open(height = 6000)
        go(Route.MuscleSets)
        assertExactly("3 séries 1 sessão")
        assertTrue(await { texts().any { it.startsWith("Ainda sem séries: costas, bíceps, ") && it.endsWith(" e panturrilhas.") } })
        tap("Semana anterior")
        assertSees("Nenhuma série anotada")
    }

    @Test
    fun `an exercise that the app doesn't know is asked about, and its sets count once somebody says`() {
        app.putSession(at(today), "Coisa nova" to "8 8 8", "Supino" to "8x60")
        open(height = 6000)
        go(Route.MuscleSets)
        assertSees("4 séries")
        assertSees("O que estes exercícios trabalham?")
        // Whose the other three sets are nobody knows yet, so nobody can say who had none.
        awaitMuscles("Peito em 1 dia 1 série", "Ombros só como ajuda 0,5 série", "Tríceps só como ajuda 0,5 série")
        assertFalse(sees("em séries"))
        tap("Coisa nova")
        assertSees("O app não reconheceu este exercício pelo nome.")
        awaitChosen(emptyList(), emptyList())
        press("Panturrilhas", helps = false)
        press("Ombros", helps = true)
        press("Abdômen", helps = false)
        press("Abdômen", helps = false)
        awaitChosen(listOf("Panturrilhas"), listOf("Ombros"))
        // A muscle that helps doesn't do the work too.
        press("Ombros", helps = false)
        awaitChosen(listOf("Ombros", "Panturrilhas"), emptyList())
        press("Ombros", helps = true)
        awaitChosen(listOf("Panturrilhas"), listOf("Ombros"))
        closeSheet()
        assertSees("Ainda sem séries: costas, bíceps, abdômen, glúteos, quadríceps e posterior da coxa.")
        assertEquals(listOf("Ombros só como ajuda 2 séries", "Panturrilhas em 1 dia 3 séries"), muscles().filter { it.startsWith("Ombros") || it.startsWith("Panturrilhas") })
        assertFalse(sees("O que estes exercícios trabalham?"))
    }

    @Test
    fun `an exercise may train none of the muscles`() {
        app.putSession(at(today), "Coisa nova" to "8 8 8", "Supino" to "8x60")
        open(height = 6000)
        go(Route.MuscleSets)
        tap("Coisa nova")
        tap("Nenhum destes músculos")
        assertSees("As séries deste exercício não contam para nenhum músculo.")
        closeSheet()
        assertTrue(await { !sees("Coisa nova") })
        assertSees("4 séries")
        assertSees("Ainda sem séries: ")
        go(Route.StrengthExercise("Coisa nova"))
        assertSees("Músculos Nenhum")
        tap("Músculos")
        tap("Desfazer a escolha")
        assertSees("O app não reconheceu este exercício pelo nome.")
    }

    @Test
    fun `what the app takes an exercise to train can be changed, and the change undone`() {
        app.putSession(at(today), "Supino" to "8x60 8x60")
        open(height = 6000)
        go(Route.StrengthExercise("Supino"))
        assertSees("Músculos Peito, com ajuda de ombros e tríceps")
        tap("Músculos")
        awaitChosen(listOf("Peito"), listOf("Ombros", "Tríceps"))
        assertFalse("there is nothing to undo", sees("Desfazer a escolha"))
        press("Tríceps", helps = false)
        awaitChosen(listOf("Peito", "Tríceps"), listOf("Ombros"))
        assertSees("Pelo nome, o app diria: peito, com ajuda de ombros e tríceps.")
        closeSheet()
        assertSees("Músculos Peito e tríceps, com ajuda de ombros")
        go(Route.MuscleSets)
        awaitMusclesStart("Peito em 1 dia 2 séries", "Ombros só como ajuda 1 série", "Tríceps em 1 dia 2 séries")
        back()
        tap("Músculos")
        tap("Desfazer a escolha")
        awaitChosen(listOf("Peito"), listOf("Ombros", "Tríceps"))
        assertFalse(sees("Desfazer a escolha"))
        assertEquals(emptyMap<String, Any>(), ExerciseMusclesStore.chosen(app))
    }

    /** As [awaitMuscles], for those that had sets. */
    private fun awaitMusclesStart(vararg rows: String) {
        fun had() = muscles().filter { !it.endsWith("Sem séries") }
        await { had() == rows.toList() }
        assertEquals(rows.toList(), had())
    }

    @Test
    fun `a muscle tells its weeks and what gave it the sets`() {
        app.putSession(at(last.minusWeeks(2)), "Supino" to "8x60 8x60 8x60 8x60")
        app.putSession(at(last), "Supino" to "8x60 8x60 8x60", "Desenvolvimento" to "8x30 8x30", "Elevação lateral" to "12x10 12x10 12x10 12x10")
        open(height = 6000)
        go(Route.MuscleSets)
        tap("Semana anterior")
        tap("Ombros")
        assertTrue("the week and its sets are said with the muscle: ${texts()}", await { texts().any { it.startsWith("Ombros ") && it.endsWith(" 7,5 séries") } })
        // The six whole ones first, then those where it only helped.
        assertTrue(await { sees("Supino conta metade 3 séries") })
        assertEquals(listOf("Elevação lateral 4 séries", "Desenvolvimento 2 séries", "Supino conta metade 3 séries"), texts().filter { t -> EXERCISES.any { t.startsWith(it) } })
        val weeks = tips("Ombros: séries por semana").map { it.substringAfter(" · ") }
        assertEquals("from the week of the first session on", listOf("2 séries", "Sem séries", "7,5 séries"), weeks)
        assertSees("A linha marca 10 séries")
        tap("Supino")
        assertSees("Maior carga")
        back()
        assertSees("Sem séries: ")
        assertFalse("the sheet doesn't come back over the page", sees("A linha marca 10 séries"))
    }

    @Test
    fun `one week alone has no line of weeks`() {
        app.putSession(at(today), "Supino" to "8x60 8x60 8x60")
        open(height = 6000)
        go(Route.MuscleSets)
        tap("Peito")
        assertSees("Supino 3 séries")
        assertFalse(sees("A linha marca 10 séries"))
        closeSheet()
        // One that had nothing says so.
        tap("Costas")
        assertSees("Sem séries nesta semana")
    }

    @Test
    fun `the strength log leads to it once a set is written down`() {
        open(height = 6000)
        go(Route.StrengthLog)
        assertSees("Nova sessão")
        waitForReaders()
        assertFalse("there is nothing to add up yet", sees("Séries por músculo"))
        app.putSession(at(last.plusDays(1)), "Supino" to "8x60 8x60")
        assertSees("O que cada músculo teve na semana")
        tap("Séries por músculo")
        assertSees("Esta semana")
        tap("Semana anterior")
        assertSees("2 séries")
    }

    @Test
    fun `with nothing written down the page says where it comes from`() {
        open(height = 6000)
        go(Route.MuscleSets)
        assertSees("Depois da primeira série anotada no registro de força, as de cada músculo aparecem aqui.")
        assertFalse(sees("Nenhuma série anotada"))
    }

    @Test
    fun `the page explains the count and what it doesn't know`() {
        app.putSession(at(today), "Supino" to "8x60")
        open(height = 6000)
        go(Route.MuscleSets)
        tap("Como é calculado")
        assertSees("Cada série conta 1 para os músculos que fazem o trabalho do exercício e meia para os que só ajudam.")
        assertSees("67 estudos com 2.058 pessoas")
        assertSees("10 séries ou mais por semana")
        assertSees("A conta não sabe o quanto cada série exigiu")
    }

    private companion object {
        val NAMES = listOf(
            "Peito", "Costas", "Ombros", "Bíceps", "Tríceps", "Abdômen", "Glúteos", "Quadríceps", "Posterior da coxa", "Panturrilhas", "Antebraços", "Lombar", "Adutores", "Trapézio",
        )
        val EXERCISES = listOf("Supino", "Desenvolvimento", "Elevação lateral")
    }
}
