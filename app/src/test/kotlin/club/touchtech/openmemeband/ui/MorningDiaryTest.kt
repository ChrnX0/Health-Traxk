package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.SleepDiaryStore.Entry
import club.touchtech.openmemeband.health.putHrv
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The card that asks how one woke up and the longer diary behind it are two ways to say the same things of one morning. */
class MorningDiaryTest : InTheMorning() {
    private val today get() = LocalDate.now().toEpochDay()

    private fun said(back: Long = 0) = SleepDiaryStore.get(app, today - back)?.copy(updatedAt = 0)

    private fun assertSaid(entry: Entry?) = assertTrue("${said()}", await { said() == entry?.copy(updatedAt = 0) })

    /** The options that are on in the window in front. */
    private fun chosen() = inFront().filter { it.config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On }.map(::words)

    private fun assertChosen(vararg options: String) = assertTrue("${chosen()}", await { chosen() == options.toList() })

    /** The options there are for what the night had, in their order. */
    private fun tags() = inFront().filter { SemanticsProperties.ToggleableState in it.config }.map(::words).filterNot { it.endsWith("/5") || it in WAKING || it == "Marcar esta noite como atípica" }

    private fun look() {
        night(0, "23:00" to "07:00")
        open(height = 5000)
        go(Route.Sleep())
        assertSees("Como você se sentiu ao acordar?")
    }

    @Test
    fun `how one woke up is one tap, and one more takes it back`() {
        look()
        tap("Com disposição")
        assertChosen("Com disposição")
        assertSaid(Entry(energy = 4, asked = emptySet()))
        // Nothing else was asked: the card stays small, and says nothing twice.
        assertSees("Adicionar detalhes")
        assertExactly("Diário matinal")
        assertGone("Energia 4/5")
        assertGone("Contexto da noite")
        tap("Com cansaço")
        assertChosen("Com cansaço")
        assertSaid(Entry(energy = 2, asked = emptySet()))
        tap("Com cansaço")
        assertChosen()
        assertSaid(null)
    }

    @Test
    fun `the quick answer and the energy of the longer diary are one`() {
        look()
        tap("Mais ou menos")
        assertChosen("Mais ou menos")
        tap("Diário matinal")
        assertChosen("3/5")
        // The first of them is of the sleep.
        inFront().last { words(it) == "5/5" }.config[SemanticsActions.OnClick].action!!.invoke()
        tap("Salvar diário")
        assertSaid(Entry(energy = 5))
        assertSees("Energia 5/5")
        assertChosen("Com disposição")
        assertSees("Editar diário da manhã")
    }

    @Test
    fun `a word of one's own is in the longer diary too`() {
        look()
        SleepDiaryStore.save(app, today, Entry(energy = 3, factors = setOf("own:chá", "own:banho quente")))
        assertSees("banho quente")
        assertChosen("Mais ou menos", "banho quente", "chá")
        tap("Editar diário da manhã")
        assertChosen("3/5", "banho quente", "chá")
        inFront().last { words(it) == "banho quente" }.config[SemanticsActions.OnClick].action!!.invoke()
        type("Nota curta", "vizinho")
        tap("Salvar diário")
        assertSaid(Entry(energy = 3, factors = setOf("own:chá"), note = "vizinho", asked = EVERY + "own:chá"))
        assertChosen("Mais ou menos", "chá")
        tap("Editar diário da manhã")
        tap("Excluir registro")
        assertSaid(null)
        assertChosen()
        assertGone("chá")
    }

    @Test
    fun `a word that the diary has a name for is that, and one taken off is gone`() {
        look()
        tap("Adicionar detalhes")
        fun add(word: String) {
            tap("Adicionar etiqueta no diário")
            type("Nome da etiqueta", word)
            tap("Salvar")
        }
        add("álcool")
        assertChosen("Álcool")
        assertSaid(Entry(factors = setOf("alcohol"), asked = COMMON + "alcohol"))
        add(" chá ")
        assertChosen("Álcool", "chá")
        assertSaid(Entry(factors = setOf("alcohol", "own:chá"), asked = COMMON + "alcohol" + "own:chá"))
        tap("chá")
        assertChosen("Álcool")
        assertGone("chá")
        assertSaid(Entry(factors = setOf("alcohol"), asked = COMMON + "alcohol"))
    }

    /** Whoever grades the night has the list in sight, and marks what there was. */
    @Test
    fun `grading the night says that what the card asks for and isn't marked wasn't there`() {
        look()
        tap("Adicionar detalhes")
        tap("4/5")
        assertChosen("4/5")
        assertSaid(Entry(quality = 4, asked = COMMON))
        assertEquals(COMMON.associateWith { false }, said()?.told)
        tap("4/5")
        assertChosen()
        assertSaid(null)
    }

    /** An answer says that there was no wine only while the wine was there to be marked. */
    @Test
    fun `what was told of lately is one tap away, and what is out of sight is neither said nor denied`() {
        SleepDiaryStore.save(app, today - 1, Entry(quality = 4, factors = setOf("alcohol", "own:Vinho", "own:chá", "own:banho")))
        look()
        tap("Adicionar detalhes")
        val lately = listOf("Álcool", "banho", "chá", "Vinho")
        assertTrue("${tags()}", await { tags() == listOf("Cafeína tarde", "Treino tarde", "Viagem", "Mudança de turno") + lately })
        tap("chá")
        assertChosen("chá")
        val words = setOf("own:Vinho", "own:chá", "own:banho")
        assertSaid(Entry(factors = setOf("own:chá"), asked = COMMON + "alcohol" + words))
        assertEquals("nobody asked for noise", null, said()?.told?.get("noise"))
        tap("chá")
        assertChosen()
        assertEquals("a word of another morning can be marked again", lately, tags().takeLast(4))
        tap("chá")
        tap("Editar diário da manhã")
        val named = listOf("Cafeína tarde", "Treino tarde", "Estresse", "Tela à noite", "Viagem", "Doença", "Mudança de turno", "Noite atípica", "Álcool", "Barulho", "Cochilo")
        assertTrue("${tags()}", await { tags() == named + listOf("banho", "chá", "Vinho") })
        assertChosen("chá")
        tap("Barulho")
        tap("Salvar diário")
        assertSaid(Entry(factors = setOf("noise", "own:chá"), asked = EVERY + words))
    }

    @Test
    fun `there is room for eight words of one's own`() {
        SleepDiaryStore.save(app, today, Entry(factors = (1..8).map { "own:palavra $it" }.toSet()))
        look()
        fun full() = SemanticsProperties.Disabled in find("Adicionar etiqueta no diário") { SemanticsActions.OnClick in it.config }.config
        assertTrue(full())
        tap("palavra 8")
        assertTrue(await { !full() })
        assertGone("palavra 8")
    }

    /** Ten more nights had tea and noise, and their heart, its variability and their length are like this one's. One more had noise alone. */
    @Test
    fun `a word of one's own is told of wherever the other tags are`() {
        daysOff()
        for (back in 40L downTo 0) {
            val tea = back % 4 == 0L
            night(back, "23:00" to if (tea) "06:00" else "07:00")
            val bed = at("23:40", back)
            val offset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(bed)).totalSeconds
            store.putHrv(HealthStore.Hrv(bed, at("05:30", back), offset, if (tea) 40.0 else 50.0, 60, 60), "hrv$back")
            store.putSummary(DailySummary(at("00:00", back), offset, restingHr = if (tea) 62 else 55), at("23:00", back - 1))
        }
        open(height = 5000)
        go(Route.Discoveries)
        assertSees("São precisas 20 noites com o diário preenchido, e a mesma etiqueta em pelo menos 5 delas.")
        for (back in 40L downTo 0) {
            SleepDiaryStore.save(app, today - back, Entry(quality = 4, factors = setOfNotNull("own:chá".takeIf { back % 4 == 0L }, "noise".takeIf { back % 4 == 0L || back == 39L })))
        }
        go(Route.Sleep())
        assertSees("Parece suas noites com “chá”: 10 das 10 mais parecidas")
        tap("Comparar com outras noites")
        explain("Comparar noites com e sem", "chá")
        assertSees("11 noites com · 30 noites sem")
        said("Tempo de sono: 1h 00m a menos", "7h 00m com e 8h 00m sem.")
        assertSees("Barulho: 100% das noites com, 3% das noites sem")
        explain("Comparar noites com e sem")
        assertSees("Uma noite conta como sem quando a opção aparecia no diário daquela manhã e você não a marcou.")
        explain("Comparar noites com e sem", "Barulho")
        assertSees("Chá: 92% das noites com, 0% das noites sem")
        go(Route.Discoveries)
        assertUnder("Chá", "Em 100% das 10 noites mais parecidas, contra 25% de 40 noites no geral")
    }

    @Test
    fun `how long one slept is told by the energy, wherever it was answered`() {
        noHolidays()
        for (back in 0L..6) night(back, "23:00" to if (back % 2 == 0L) "07:00" else "05:00")
        for (back in 1L..6) SleepDiaryStore.update(app, today - back) { it.copy(energy = if (back % 2 == 0L) 5 else 1) }
        open(height = 5000)
        go(Route.Sleep())
        assertSees("você dormiu cerca de 8h 00m quando acordou com disposição (3 noites) e 6h 00m quando acordou com cansaço (3 noites)")
        val week = LocalDate.now().with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.SUNDAY))
        for (day in 0L..6) {
            SleepDiaryStore.update(app, week.minusDays(7 - day).toEpochDay()) { it.copy(energy = if (day < 3) 4 else 3) }
        }
        go(Route.Sleep(week.minusDays(4), Period.WEEK))
        assertSees("Com disposição em 3 de 7 manhãs avaliadas")
    }

    private companion object {
        val WAKING = listOf("Com cansaço", "Mais ou menos", "Com disposição")

        /** What the diary has a name for, and those of them that the card always asks for. */
        val EVERY = SleepDiaryStore.Factor.entries.map { it.key }.toSet()
        val COMMON = setOf("caffeine", "late_workout", "travel", "shift_work", "atypical")
    }
}
