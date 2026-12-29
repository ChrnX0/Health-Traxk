package club.touchtech.openmemeband.ui

import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HomeTestStore
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes.CLOSED
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes.OPEN
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg
import club.touchtech.openmemeband.protocol.hometest.OneLegTry
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.today.dayName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The page of the balance on one leg: how the last test stands, what changed since the one before it, and every try there is. */
class BalanceTestScreenTest : RealApp() {
    private val today = LocalDate.now()
    private val zone = ZoneId.systemDefault()

    /** So many [minute]s after noon. */
    private fun at(daysAgo: Long, minute: Int = 0): Long = today.minusDays(daysAgo).atTime(12, minute).atZone(zone).toEpochSecond()

    private fun stood(at: Long, seconds: Double, eyes: Eyes = OPEN, leg: Leg = Leg.RIGHT, sway: Double? = null) = HomeTestStore.save(app, OneLegTry(at, eyes, leg, seconds, sway))

    /** A man, if nothing else is said. No birthday is near. */
    private fun person(age: Long, sex: Int = 1) =
        app.features.update { it.copy(profile = UserProfile(178, 78f, today.minusYears(age).minusDays(100), sex, 8_000, 400)) }

    private fun show() {
        open(height = 5000)
        go(Route.BalanceTest)
    }

    private fun pages() = ViewModelProvider(activity)[Navigator::class.java].stack.toList()

    /** "ontem", "seg. 21 dez.", as inside a sentence, or as it [begins] a text. */
    private fun day(daysAgo: Long, begins: Boolean = false) =
        activity.resources.dayName(today.minusDays(daysAgo), !begins, today, Locale.forLanguageTag("pt-BR")).replace('\u00a0', ' ')

    /** The text that begins with [start], whole: what a row or a part of a card says. */
    private fun row(start: String): String {
        assertTrue("nothing begins with '$start': ${texts().distinct().take(80)}", await { texts().any { it.startsWith(start) } })
        return texts().first { it.startsWith(start) }
    }

    /** What the sheet in front says of each try. */
    private fun tries() = inFront().map(::words).filter { Regex("\\d+(,\\d)? s Perna .*").matches(it) }

    @Test
    fun `the last test says how long the person stood, and how that is for the age`() {
        person(age = 56)
        stood(at(1), 30.2, leg = Leg.LEFT)
        stood(at(1, 3), 45.0)
        stood(at(1, 9), 6.1, CLOSED)
        show()
        assertEquals("Ontem", under("Último teste"))
        assertEquals(
            "Olhos abertos 45,0 s Mais tempo que cerca de 25 em cada 100 homens da sua idade " +
                "Chegou aos 10 segundos, o que 8 em cada 100 pessoas da sua idade não conseguem",
            row("Olhos abertos"),
        )
        assertEquals("Olhos fechados 6,1 s Média de 50 a 59 anos: 8,3 s", row("Olhos fechados"))
        assertFalse("there is nothing to hold it against", sees("teste anterior"))
    }

    @Test
    fun `a time that nobody measured closer is told by a range, and the whole minute as what it is`() {
        person(age = 56)
        stood(at(1), 50.0)
        show()
        assertEquals("Olhos abertos 50,0 s Mais tempo que 25 a 50 em cada 100 homens da sua idade Chegou aos 10 segundos, o que 8 em cada 100 pessoas da sua idade não conseguem", row("Olhos abertos"))
        stood(at(1), 60.0)
        assertSees("O tempo inteiro, o que 25 a 50 em cada 100 homens da sua idade não conseguem")
        assertEquals("of ten seconds there is nothing left to say", "Olhos abertos 60 s O tempo inteiro, o que 25 a 50 em cada 100 homens da sua idade não conseguem", row("Olhos abertos"))
        assertFalse("nobody tried it", texts().any { it.startsWith("Olhos fechados") })
    }

    @Test
    fun `whoever cannot hold ten seconds is told to speak to a doctor`() {
        person(age = 56)
        stood(at(1), 5.0)
        show()
        assertEquals(
            "Olhos abertos 5,0 s Mais de 95 em cada 100 homens da sua idade seguram por mais tempo " +
                "Menos de 10 segundos, como 8 em cada 100 pessoas da sua idade. Vale contar a um médico.",
            row("Olhos abertos"),
        )
    }

    @Test
    fun `women are compared with women, and whoever is younger than the study with an average`() {
        person(age = 56, sex = 2)
        stood(at(1), 40.0)
        show()
        assertSees("Mais tempo que cerca de 25 em cada 100 mulheres da sua idade")
        person(age = 41)
        assertSees("Média de 40 a 49 anos: 41,9 s, em testes que paravam aos 45 s")
        assertFalse(sees("em cada 100"))
    }

    @Test
    fun `what changed since the test before is told with its day, and that chance alone may have done it`() {
        person(age = 41)
        stood(at(30), 20.4)
        stood(at(8), 5.0, CLOSED)
        stood(at(1), 23.1)
        stood(at(1, 3), 4.4, CLOSED)
        show()
        assertSees("2,7 s a mais que no teste anterior (${day(30)})")
        assertSees("0,6 s a menos que no teste anterior (${day(8)})")
        assertEquals("once for both", 1, written().count { it == "Uma diferença de até 24 segundos pode vir do acaso" })
    }

    @Test
    fun `chance is not named where it cannot have done it, nor where nothing changed`() {
        stood(at(8), 20.0)
        stood(at(8, 2), 5.0, CLOSED)
        stood(at(1), 44.2)
        stood(at(1, 2), 5.0, CLOSED)
        show()
        assertSees("24,2 s a mais que no teste anterior (${day(8)})")
        assertSees("Igual ao teste anterior (${day(8)})")
        assertFalse(sees("acaso"))
    }

    @Test
    fun `without a profile there is the time alone, and the way to the profile`() {
        stood(at(1), 45.0)
        show()
        app.features.update { it.copy(profile = null) }
        assertExactly("Olhos abertos 45,0 s")
        assertSees("Com o seu perfil, o app diz como o seu tempo fica entre as pessoas da sua idade.")
        tap("Preencher o perfil")
        assertEquals(Route.SettingsSub(SettingsPage.PROFILE), pages().last())
    }

    @Test
    fun `before the first test the page says what it takes`() {
        show()
        assertNull(emptyCard("Nenhum teste ainda"))
        assertSees("Fazer o teste")
        assertFalse(sees("Todos os testes"))
        tap("Fazer o teste")
        assertEquals(Route.BalanceTry, pages().last())
    }

    @Test
    fun `whoever stopped halfway goes on with the test`() {
        stood(System.currentTimeMillis() / 1000 - 120, 20.0)
        show()
        assertSees("Continuar o teste")
        assertFalse(sees("Fazer o teste"))
        tap("Continuar o teste")
        assertEquals(Route.BalanceTry, pages().last())
    }

    @Test
    fun `whoever has just done all of it is told when the next one can be`() {
        val last = System.currentTimeMillis() / 1000 - 60
        repeat(3) {
            stood(last - 600 + 60 * it, 20.0)
            stood(last - 60 * it, 5.0, CLOSED)
        }
        show()
        val free = DateTimeFormatter.ofPattern("HH:mm").withZone(zone).format(Instant.ofEpochSecond((last + 1800) / 60 * 60 + 60))
        assertSees("Teste completo. Dá para fazer outro a partir de $free.")
        assertFalse(sees("Fazer o teste"))
        assertFalse(sees("Continuar o teste"))
    }

    @Test
    fun `how much the body swayed stands beside the last time that it was told`() {
        stood(at(9), 40.0, sway = 0.051)
        stood(at(4), 41.0)
        stood(at(1), 42.0, sway = 0.042)
        stood(at(1, 5), 6.0, CLOSED, sway = 0.118)
        show()
        assertSees("Balanço do corpo")
        assertExactly("Olhos abertos Antes: 5,1 cm/s² (${day(9)}) 4,2 cm/s²")
        assertExactly("Olhos fechados 11,8 cm/s²")
        assertSees("Medido pelo celular contra o peito. Quanto menos, mais firme.")
    }

    @Test
    fun `where somebody else held the phone nothing is said of the swaying`() {
        stood(at(1), 42.0)
        show()
        assertSees("42,0 s")
        assertFalse(sees("Balanço do corpo"))
    }

    @Test
    fun `from two tests on there is a chart with the best of each`() {
        stood(at(40), 30.0)
        stood(at(40, 2), 5.2, CLOSED)
        stood(at(12), 35.5)
        stood(at(1), 41.2)
        stood(at(1, 1), 22.0)
        stood(at(1, 4), 6.1, CLOSED)
        show()
        assertEquals(
            listOf("${day(40, begins = true)} · olhos abertos 30,0 s · fechados 5,2 s", "${day(12, begins = true)} · olhos abertos 35,5 s", "Ontem · olhos abertos 41,2 s · fechados 6,1 s"),
            tips("Equilíbrio em cada teste"),
        )
    }

    @Test
    fun `two tests of one day are told apart by the hour`() {
        stood(at(8), 30.0)
        stood(at(1), 35.5)
        stood(at(1, 45), 41.2)
        show()
        assertEquals(
            listOf("${day(8, begins = true)} · olhos abertos 30,0 s", "Ontem, 12:00 · olhos abertos 35,5 s", "Ontem, 12:45 · olhos abertos 41,2 s"),
            tips("Equilíbrio em cada teste"),
        )
    }

    @Test
    fun `one test alone has no chart`() {
        stood(at(1), 41.2)
        show()
        assertSees("Todos os testes")
        assertFalse(sees("Equilíbrio em cada teste"))
        assertFalse(sees("Seus resultados"))
    }

    @Test
    fun `each test opens with all its tries, and one of them can be deleted`() {
        stood(at(1), 30.2, leg = Leg.LEFT)
        stood(at(1, 3), 45.0, sway = 0.042)
        stood(at(1, 9), 6.1, CLOSED)
        show()
        assertExactly("Ontem, 12:00 Olhos abertos 45,0 s · fechados 6,1 s")
        tap("Ontem, 12:00")
        assertEquals(listOf("30,2 s Perna esquerda", "45,0 s Perna direita · balanço 4,2 cm/s²", "6,1 s Perna direita"), tries())
        tap("Excluir a tentativa de 45,0 s")
        assertSees("Excluir a tentativa de 45,0 s?")
        tap("Excluir")
        assertTrue(await { HomeTestStore.tries(app).map { it.seconds } == listOf(30.2, 6.1) })
        assertTrue("the others stay in sight: ${tries()}", await { tries() == listOf("30,2 s Perna esquerda", "6,1 s Perna direita") })
        assertTrue("the page is told by what is left", await { texts().any { it.startsWith("Olhos abertos 30,2 s") } })
    }

    @Test
    fun `the sheet stays when its first try is deleted, and goes with the last one`() {
        stood(at(1), 30.2)
        stood(at(1, 3), 45.0)
        show()
        tap("Ontem, 12:00")
        tap("Excluir a tentativa de 30,2 s")
        tap("Excluir")
        assertTrue(await { HomeTestStore.tries(app).size == 1 })
        assertSees("Excluir o teste")
        tap("Excluir a tentativa de 45,0 s")
        tap("Excluir")
        assertNull(emptyCard("Nenhum teste ainda"))
        assertFalse(sees("Excluir o teste"))
    }

    @Test
    fun `a whole test is deleted with all its tries, and only after a question`() {
        stood(at(9), 20.0)
        stood(at(1), 30.2)
        stood(at(1, 3), 45.0)
        show()
        tap("Ontem, 12:00")
        tap("Excluir o teste")
        assertSees("Excluir este teste, com todas as tentativas?")
        tap("Cancelar")
        assertEquals(3, HomeTestStore.tries(app).size)
        tap("Excluir o teste")
        tap("Excluir")
        assertTrue(await { HomeTestStore.tries(app).map { it.seconds } == listOf(20.0) })
        assertTrue(await { texts().any { it.startsWith("Olhos abertos 20,0 s") } })
        assertFalse(sees("Excluir o teste"))
    }
}
