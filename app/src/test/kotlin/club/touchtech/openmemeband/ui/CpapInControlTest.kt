package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsProperties
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The CPAP in Controle: what its row says, where it leads and how the search finds it. */
class CpapInControlTest : RealCpap() {
    private fun connection() {
        tap("Controle")
        tap("Conexão e dados")
    }

    private fun row() = texts().firstOrNull { it.startsWith("$NAME ") }.orEmpty()

    private fun assertRow(says: String) {
        val said = await { says in row() }
        assertTrue("no '$says' in '${row()}': ${texts().distinct().take(60)}", said)
    }

    @Test
    fun `it is off until somebody signs in, on the page that says what that risks`() {
        open()
        connection()
        assertRow("Desativado")
        assertTrue(row(), "em teste" in row())
        assertFalse("a switch here would turn it on unexplained", nodes().any { NAME in words(it) && it.config.contains(SemanticsProperties.ToggleableState) })
        tap(NAME)
        assertSees("O caminho não é oficial")
        assertEquals("nobody signed in, and myAir was asked", emptyList<String>(), myAir.asked)
    }

    @Test
    fun `with somebody signed in it is on`() {
        open()
        connection()
        assertRow("Desativado")
        signedIn()
        assertRow("Ativado")
    }

    @Test
    fun `once myAir turns the account down, the row asks for another sign-in`() {
        signedIn()
        myAir.password = "outra"
        readAgain()
        open()
        connection()
        assertRow("Entre de novo para continuar")
        assertFalse(row(), "Ativado" in row())
    }

    @Test
    fun `with no internet for now, there is nothing to do about it here`() {
        signedIn()
        myAir.offline = true
        readAgain()
        open()
        connection()
        assertRow("Ativado")
    }

    @Test
    fun `the seal goes with the first night that goes with one of the band's`() {
        slept(ago = 1)
        open()
        connection()
        signedIn()
        assertRow("Ativado")
        settle(1200)
        assertTrue("a sign-in alone proves nothing", "em teste" in row())
        used(ago = 1)
        readAgain()
        val gone = await { row().isNotEmpty() && "em teste" !in row() }
        assertTrue(row(), gone)
    }

    @Test
    fun `the search finds it by what people call it`() {
        open()
        tap("Controle")
        for (word in listOf("cpap", "apneia", "airsense", "resmed", "myair", "máscara")) {
            type("Buscar qualquer ajuste", word)
            val shown = await { row().isNotEmpty() }
            assertTrue("not found by '$word': ${texts()}", shown)
            tap("Limpar")
        }
    }

    private companion object {
        const val NAME = "CPAP pelo myAir"
    }
}
