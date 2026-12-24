package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.BandRecordings
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The recording of the night in Controle: what its row says, where it leads and how the search finds it. */
class NightRecordingInControlTest : RealRecordings() {
    private fun measured() {
        tap("Controle")
        tap("O que ela mede")
    }

    private fun row() = texts().firstOrNull { it.startsWith("$NAME ") }.orEmpty()

    private fun assertRow(says: String) {
        val said = await { says in row() }
        assertTrue("no '$says' in '${row()}': ${texts().distinct().take(60)}", said)
    }

    @Test
    fun `it is off until somebody turns it on, on the page that says what it takes`() {
        open()
        band.connect()
        measured()
        assertRow("Desativado")
        assertTrue(row(), "em teste" in row())
        assertFalse("a switch here would turn it on unexplained", nodes().any { NAME in words(it) && it.config.contains(SemanticsProperties.ToggleableState) })
        tap(NAME)
        assertSees("Gasta mais bateria")
        flip(0)
        assertSees("Confirmado pela pulseira")
        back()
        assertRow("Ativado")
        assertRow("Confirmado pela pulseira")
    }

    @Test
    fun `on without what else the band needs, it says what is missing`() {
        band.recordings.study = BandRecordings.Study(number = 1, on = true, time = 0)
        band.heartRate.value = heart(advanced = false)
        band.spo2.value = Fields().bool(1, true).int(2, 0).encode()
        open()
        band.connect()
        measured()
        assertRow("Falta o monitoramento avançado do sono")
        assertFalse(row(), "Ativado" in row())
        band.heartRate.value = heart(advanced = true)
        band.disconnect()
        settle(600)
        band.connect()
        assertRow("Falta medir o oxigênio no sangue")
    }

    @Test
    fun `what the band has not said yet is not missing`() {
        band.recordings.study = BandRecordings.Study(number = 1, on = true, time = 0)
        band.deafTo += listOf("8/8", "8/10")
        open()
        band.connect()
        measured()
        assertRow("Ativado")
    }

    @Test
    fun `off, nothing is missing`() {
        band.heartRate.value = heart(advanced = false)
        open()
        band.connect()
        measured()
        assertRow("Desativado")
        settle(1200)
        assertFalse(row(), "Falta" in row())
    }

    @Test
    fun `the seal goes with the first night read from the band in use`() {
        open()
        band.connect()
        measured()
        assertRow("em teste")
        app.features.health.recordings.onRead("11:22:33:44:55:66")
        settle(1200)
        assertTrue("another band proved nothing about this one", "em teste" in row())
        app.features.health.recordings.onRead(SimulatedBand.ADDRESS)
        val gone = await { row().isNotEmpty() && "em teste" !in row() }
        assertTrue(row(), gone)
    }

    @Test
    fun `the search finds it by what people call it, and says so when the band has not offered it`() {
        band.reads = Answers.SILENCE
        open()
        band.connect()
        tap("Controle")
        for (word in listOf("apneia", "ronco", "gravar a noite")) {
            type("Buscar qualquer ajuste", word)
            val found = NAME to "Até agora, sua pulseira não ofereceu este ajuste."
            val shown = await { found in texts().zipWithNext() }
            assertTrue("not found by '$word': ${texts()}", shown)
            tap("Limpar")
        }
        tap("O que ela mede")
        assertFalse("listed, though the band never said that it has it", sees(NAME))
    }

    private fun heart(advanced: Boolean) = Fields().bool(1, false).int(2, 1).bool(3, false).int(4, 120).message(5, Fields().bool(1, advanced)).encode()

    private companion object {
        const val NAME = "Gravação da noite"
    }
}
