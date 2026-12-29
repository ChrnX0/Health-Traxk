package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import club.touchtech.openmemeband.protocol.tv.TvDial
import club.touchtech.openmemeband.tv.FoundTv
import club.touchtech.openmemeband.tv.Pairing
import club.touchtech.openmemeband.tv.TvPairer
import club.touchtech.openmemeband.tv.TvSearch
import club.touchtech.openmemeband.tv.TvStore
import java.net.ConnectException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The list of TVs under a finger that is about to choose one, and the address of one that isn't on it. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class TvPairingWayTest {
    private val sala = FoundTv("Sala", "192.168.0.20", "01")
    private val quarto = FoundTv("Quarto", "192.168.0.21", "02")
    private val pais = FoundTv("Pais", "192.168.0.22", "03")

    /** What Android tells of, until it gives up. */
    private val told = MutableStateFlow<List<FoundTv>?>(emptyList())
    private var looks = 0
    private val network = object : TvSearch {
        override fun around(): Flow<List<FoundTv>> = flow {
            looks++
            told.takeWhile { it != null }.collect { emit(it!!) }
        }
    }

    private var pairer: TvPairer? = null

    private fun TestScope.way() = TvPairingWay(TvPairer(TvStore(RuntimeEnvironment.getApplication()), backgroundScope, { null }, {}) { TvDial { throw ConnectException() } }.also { pairer = it })

    @Test
    fun `a TV stays in its row, and new ones come after it`() = runTest {
        val way = way()
        backgroundScope.launch { way.search(network) }
        runCurrent()
        told.value = listOf(sala)
        runCurrent()
        told.value = listOf(quarto, sala.copy(host = "192.168.0.60"))
        runCurrent()
        assertEquals(listOf(sala.copy(host = "192.168.0.60"), quarto), way.found)
        told.value = listOf(pais, quarto)
        runCurrent()
        assertEquals("one that says goodbye right at the start may be back in a moment", listOf("Sala", "Quarto", "Pais"), way.found.map { it.name })
        advanceTimeBy(3_100)
        assertEquals(listOf(quarto, pais), way.found)
        told.value = listOf(pais)
        runCurrent()
        assertEquals(listOf(pais), way.found)
    }

    /** As when a TV was asked and didn't answer, or the phone was turned. */
    @Test
    fun `looking again moves none of those that are still there`() = runTest {
        val way = way()
        val first = launch { way.search(network) }
        told.value = listOf(sala, quarto, pais)
        advanceTimeBy(5_000)
        first.cancel()
        told.value = emptyList()
        backgroundScope.launch { way.search(network) }
        runCurrent()
        assertEquals(listOf(sala, quarto, pais), way.found)
        told.value = listOf(pais)
        runCurrent()
        assertEquals(listOf(sala, quarto, pais), way.found)
        told.value = listOf(pais, sala)
        advanceTimeBy(3_100)
        assertEquals(listOf(sala, pais), way.found)
    }

    @Test
    fun `Android giving up looking isn't the end of it`() = runTest {
        val way = way()
        backgroundScope.launch { way.search(network) }
        told.value = listOf(sala)
        advanceTimeBy(4_000)
        told.value = null
        runCurrent()
        assertEquals(1, looks)
        told.value = listOf(sala, quarto)
        advanceTimeBy(2_100)
        assertEquals(2, looks)
        assertEquals(listOf(sala, quarto), way.found)
    }

    @Test
    fun `whoever opens it again begins anew`() = runTest {
        val way = way()
        way.open()
        val look = launch { way.search(network) }
        told.value = listOf(sala)
        runCurrent()
        look.cancel()
        way.choose(byHand = true)
        way.address.setTextAndPlaceCursorAtEnd("192.168.0.20")
        way.ask(sala)
        way.code.setTextAndPlaceCursorAtEnd("A1B2C3")
        way.tryCode()
        assertEquals("A1B2C3", way.tried)
        way.close()
        assertEquals(listOf(false, false, emptyList<FoundTv>()), listOf(way.open, way.byHand, way.found))
        assertEquals(listOf("", "", null), listOf(way.address.text.toString(), way.code.text.toString(), way.tried))
        assertEquals(Pairing.None, pairer!!.state.value)
    }

    @Test
    fun `a TV that is asked again may show the same code again`() = runTest {
        val way = way()
        way.ask(sala)
        way.code.setTextAndPlaceCursorAtEnd("A1B2C3")
        way.tryCode()
        way.ask(sala)
        assertEquals("", way.code.text.toString())
        assertNull("it would never be tried", way.tried)
    }

    @Test
    fun `an address is four numbers up to 255`() {
        assertEquals("192.168.0.20", ipv4("192.168.0.20"))
        assertEquals("as some settings show it", "192.168.0.20", ipv4("192.168.000.020"))
        for (typed in listOf("", "192.168.0", "192.168.0.", "192.168.0.256", "192.168..20", "1.2.3.4.5", "192.168.0.0020", "192.168.0.-1", "192.168.0.+1", "a.b.c.d")) assertNull(typed, ipv4(typed))
    }
}
