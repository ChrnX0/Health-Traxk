package club.touchtech.openmemeband.ui

import android.bluetooth.BluetoothDevice
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.omron.PretendOmron
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scale and the blood pressure monitor in Controle: what the row of each says, where it leads and how the search finds it. */
class OmronInControlTest : RealOmron() {
    private val PretendOmron.title get() = if (model == OmronModel.SCALE) "Balança Omron" else "Medidor de pressão Omron"

    private fun connection() {
        tap("Controle")
        tap("Conexão e dados")
    }

    private fun row(of: PretendOmron) = texts().firstOrNull { it.startsWith("${of.title} ") }.orEmpty()

    private fun assertRow(of: PretendOmron, says: String) {
        val said = await { says in row(of) }
        assertTrue("no '$says' in '${row(of)}': ${texts().distinct().take(60)}", said)
    }

    @Test
    fun `both are off until they are paired, each on its own page, which says what that changes`() {
        for (device in listOf(scale, monitor)) {
            open()
            connection()
            assertRow(device, "Desativado")
            assertTrue(row(device), "em teste" in row(device))
            assertFalse("a switch here would turn it on unexplained", nodes().any { device.title in words(it) && it.config.contains(SemanticsProperties.ToggleableState) })
            tap(device.title)
            assertEquals(Route.Omron(device.model), pages().last())
            assertSees("O OMRON connect deixa de ler este aparelho")
        }
        assertEquals("nobody paired them, and they were asked something", emptyList<String>(), scale.asked + monitor.asked)
    }

    @Test
    fun `the one that is paired is on, and the other one stays off`() {
        open()
        connection()
        paired(scale)
        assertRow(scale, "Ativado")
        assertRow(monitor, "Desativado")
    }

    @Test
    fun `before anybody says whose the measurements are, the row asks for it`() {
        paired(monitor, person = null)
        open()
        connection()
        assertRow(monitor, "Falta dizer quem é você")
    }

    @Test
    fun `once the device opens to another app, the row asks to pair it again`() {
        paired(monitor)
        monitor.key = ByteArray(16)
        assertEquals(OmronTrouble.ANOTHER_KEY, read(monitor))
        open()
        connection()
        assertRow(monitor, "Pareie de novo para continuar")
        assertFalse(row(monitor), "Ativado" in row(monitor))
    }

    /** With the app closed nobody sees a question of Android's, so there it isn't asked, and it goes on only once somebody has read it by hand. */
    @Test
    fun `one that was to be read by itself and needs an answer of the person's says so`() {
        alone(monitor)
        inReach(monitor).bond = BluetoothDevice.BOND_NONE
        press(monitor)
        assertTrue(await { reader(monitor).state.value.trouble == OmronTrouble.ASKS })
        open()
        connection()
        assertRow(monitor, "Leia uma vez para continuar")
        assertFalse(row(monitor), "Ativado" in row(monitor))
    }

    @Test
    fun `when it only wasn't found there is nothing to do about it here`() {
        paired(scale)
        reader(scale).readNow()
        assertTrue(await { reader(scale).state.value.trouble == OmronTrouble.NOT_FOUND })
        open()
        connection()
        assertRow(scale, "Ativado")
    }

    @Test
    fun `the seal of each one goes with the first measurement that comes from it`() {
        open()
        connection()
        paired(monitor)
        paired(scale)
        assertRow(monitor, "Ativado")
        settle(1200)
        assertTrue("a pairing alone proves nothing", "em teste" in row(monitor))
        monitor.press(0, today("00:01"), 128, 82, 66)
        read(monitor)
        val gone = await { row(monitor).isNotEmpty() && "em teste" !in row(monitor) }
        assertTrue(row(monitor), gone)
        assertTrue("the scale measured nothing", "em teste" in row(scale))
    }

    @Test
    fun `the search finds each one by what people call it`() {
        open()
        tap("Controle")
        val words = mapOf(
            scale to listOf("balança", "peso", "gordura corporal", "imc", "hbf-222t", "bioimpedância", "leitura automática", "ler sozinho"),
            monitor to listOf("pressão", "pressão arterial", "hipertensão", "hem-6232t", "omron", "aparelho de pressão", "leitura automática", "ler sozinho"),
        )
        words.forEach { (device, all) ->
            for (word in all) {
                type("Buscar qualquer ajuste", word)
                val shown = await { row(device).isNotEmpty() }
                assertTrue("not found by '$word': ${texts()}", shown)
                tap("Limpar")
            }
        }
    }
}
