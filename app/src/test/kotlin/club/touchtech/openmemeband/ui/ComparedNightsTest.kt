package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** Two groups of nights side by side on the page Sono, told in words that need no legend. */
class ComparedNightsTest : InTheMorning() {
    private val today get() = LocalDate.now().toEpochDay()

    private fun rate(back: Int, quality: Int, vararg factors: SleepDiaryStore.Factor) =
        SleepDiaryStore.save(app, today - back, SleepDiaryStore.Entry(quality = quality, factors = factors.map { it.key }.toSet()))

    private fun look() {
        open()
        go(Route.Sleep())
        tap("Comparar com outras noites")
    }

    @Test
    fun `four weeks are held against the four before in whole words`() {
        for (back in 0L..27) night(back, "23:00" to "06:30")
        for (back in 28L..55) night(back, "23:30" to "06:35")
        repeat(4) { rate(it, 4) }
        repeat(4) { rate(30 + it, 3) }
        look()
        assertSees("Últimos 28 dias: 7h 30m numa noite típica (28 noites)")
        assertSees("28 dias antes: 7h 05m numa noite típica (28 noites)")
        assertSees("Tempo de sono: 25 min a mais")
        assertSees("Nota que você deu ao sono: 1,0 a mais")
    }

    @Test
    fun `what did not change is told as the same and not as a zero`() {
        for (back in 0L..55) night(back, "23:00" to "06:30")
        // One better morning in twenty-eight moves the average by less than the one decimal that is shown.
        repeat(28) { rate(it, if (it == 20) 5 else 4) }
        repeat(4) { rate(30 + it, 4) }
        look()
        assertSees("Tempo de sono: igual")
        assertSees("Nota que você deu ao sono: igual")
        val zeros = texts().filter { it.endsWith(": 0m") || it.endsWith(": 0 min") || "0,0" in it }
        assertEquals("a difference of nothing in", emptyList<String>(), zeros)
    }

    /** The card is there for the choice about the unusual nights, with no night to tell of before them. */
    @Test
    fun `weeks with too few nights are told so and not with a dash`() {
        for (back in 0L..9) night(back, "23:00" to "06:30")
        rate(3, 2, SleepDiaryStore.Factor.ATYPICAL)
        look()
        assertSees("Últimos 28 dias: 7h 30m numa noite típica (10 noites)")
        assertSees("28 dias antes: 0 noites, ainda não dá para comparar")
        assertSees("Ainda faltam noites para comparar os dois períodos.")
        assertEquals("a dash for a number in", emptyList<String>(), texts().filter { "—" in it && it.any { c -> c.isDigit() } })
        tap("Deixar de fora as noites atípicas")
        assertSees("Últimos 28 dias: 7h 30m numa noite típica (9 noites)")
        tap("Contar também as noites atípicas")
        assertSees("Últimos 28 dias: 7h 30m numa noite típica (10 noites)")
    }

    /** With seven nights in the week, "fewer than three nights with a length" read as if five of them hadn't been measured. */
    @Test
    fun `a week that lacks nights says which ones it leaves out`() {
        for (back in 0L..6) night(back, "23:00" to "06:30")
        for (back in 0..6) rate(back, 2, SleepDiaryStore.Factor.ATYPICAL)
        open(height = 8000)
        go(Route.Sleep(period = Period.WEEK))
        assertSees("Comparar períodos de sono")
        assertSees("Faltam noites: são precisas 3 com a duração medida, sem contar as atípicas.")
        assertSees("de cada período, sem as noites atípicas.")
    }

    @Test
    fun `nights with something are held against those without it in one sentence`() {
        for (back in 0L..9) night(back, "23:00" to if (back < 4) "06:00" else "06:35")
        repeat(4) { rate(it, 2, SleepDiaryStore.Factor.CAFFEINE) }
        for (back in 4..9) rate(back, 4)
        look()
        assertSees("Comparar noites com e sem")
        assertSees("4 noites com · 6 noites sem · ainda são poucas")
        assertSees("Numa noite típica, você dormiu 7h 00m com e 7h 35m sem: 35 min a menos.")
        assertSees("Nota que você deu ao sono: 2,0 a menos nas noites com")
        assertSees("As noites também variam entre si")
        tap("Estresse")
        assertSees("0 noites com · 10 noites sem · faltam noites")
        assertSees("Para comparar, são precisas pelo menos 3 noites com e 3 sem.")
        assertGone("Numa noite típica, você dormiu")
    }

    @Test
    fun `the page tells the night as the morning notice does`() {
        for (back in 0L..7) night(back, "23:00" to "06:30")
        look()
        assertSees("Você dormiu 7h 30m, dentro do seu normal (7h 09m a 7h 51m).")
        assertSees("A pulseira registrou 100% da noite.")
        assertGone("Trechos sem registro: 0")
    }

    @Test
    fun `a night that nothing broke says so, and one with no stages says nothing of it`() {
        night(0, "23:00" to "06:00")
        open()
        go(Route.Sleep())
        tap("Leituras da noite")
        assertSees("Estágios do sono: registrados em 100% da noite.")
        assertSees("Interrupções da noite")
        assertSees("Nenhuma interrupção registrada nesta noite.")
        assertGone("Vezes que você acordou")
    }

    @Test
    fun `nights that are alike with and without it are told so`() {
        for (back in 0L..9) night(back, "23:00" to "06:00")
        repeat(4) { rate(it, 4, SleepDiaryStore.Factor.CAFFEINE) }
        for (back in 4..9) rate(back, 4)
        look()
        assertSees("Numa noite típica, você dormiu 7h 00m com e 7h 00m sem: igual.")
        assertSees("Nota que você deu ao sono: igual com e sem")
    }
}
