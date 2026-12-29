package club.touchtech.openmemeband.tv

import android.content.Context
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.protocol.tv.SimulatedTv
import club.touchtech.openmemeband.protocol.tv.TvDial
import java.io.File
import java.net.ConnectException
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** From a TV found on the network to one that is kept, over real sockets and with real encryption. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class TvPairerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sala = SimulatedTv("TV da sala", "AA:BB:CC:DD:EE:01")
    private val quarto = SimulatedTv("TV do quarto", "AA:BB:CC:DD:EE:02")
    private val house = mapOf("192.168.0.20" to sala, "192.168.0.21" to quarto)
    private val here = FoundTv("Sala de estar", "192.168.0.20", sala.mac)
    private var barred: TvTrouble? = null
    private var paired = 0
    private val store by lazy { TvStore(context) }
    private val pairer by lazy {
        TvPairer(store, scope, barred = { barred }, onPaired = { paired++ }) { host ->
            TvDial { port ->
                if (host == here.host) answers.await()
                (house[host] ?: throw ConnectException("nobody at $host")).dial.connect(port)
            }
        }
    }

    /** The TV of the living room answers once this is down to zero. */
    private var answers = CountDownLatch(0)

    @Before
    fun clean() {
        SoftwareKeyStore.install()
        SoftwareKeyStore.broken = false
        File(context.filesDir, "tvs.json").delete()
    }

    @After
    fun off() {
        SoftwareKeyStore.broken = false
        scope.cancel()
        sala.close()
        quarto.close()
    }

    private inline fun <reified T : Pairing> reached(crossinline there: (T) -> Boolean = { true }): T =
        runBlocking { withTimeout(10_000) { pairer.state.first { it is T && there(it) } as T } }

    private fun until(there: () -> Boolean) = runBlocking { withTimeout(10_000) { while (!there()) delay(5) } }

    @Test
    fun `the code on the TV makes it ours`() {
        pairer.begin(here)
        assertEquals(here, reached<Pairing.Code>().tv)
        assertEquals("the TV shows who asks", listOf("Health Traxk"), sala.callers)
        pairer.code(sala.code!!)
        val tv = reached<Pairing.Done>().tv
        assertEquals("by the name it has on the network", listOf("Sala de estar", "192.168.0.20", "Sala de estar", sala.mac), listOf(tv.name, tv.host, tv.service, tv.mac))
        assertEquals(tv, store.read().current)
        assertEquals(1, paired)
    }

    @Test
    fun `a TV whose address was typed in goes by the name it gives itself`() {
        pairer.begin(FoundTv(null, "192.168.0.20"))
        reached<Pairing.Code>()
        pairer.code(sala.code!!.lowercase().chunked(3).joinToString(" "))
        val tv = reached<Pairing.Done>().tv
        assertEquals(listOf("TV da sala", null, sala.mac), listOf(tv.name, tv.service, tv.mac))
    }

    @Test
    fun `a wrong code may be tried again while the TV still shows it`() {
        pairer.begin(here)
        reached<Pairing.Code>()
        val code = sala.code!!
        // The first letters say whether the rest was typed right.
        pairer.code((if (code[0] == '0') "1" else "0") + code.drop(1))
        reached<Pairing.Code> { it.wrong && !it.checking }
        assertEquals("the TV wasn't bothered with it", code, sala.code)
        assertEquals(emptyList<SavedTv>(), store.read().list)
        pairer.code(code)
        reached<Pairing.Done>()
    }

    /** Or whoever shows it would for a moment say of the new one that it is wrong too. */
    @Test
    fun `from the moment a code is typed it is being checked, and the one before it is past`() {
        // A code that can't be right is refused in no time, before a test could look: here it is checked only when the test says so.
        val checks = StandardTestDispatcher()
        val pairer = TvPairer(store, scope, barred = { null }, onPaired = {}, io = checks) { sala.dial }
        pairer.begin(here)
        checks.scheduler.runCurrent()
        assertEquals(Pairing.Code(here), pairer.state.value)
        val code = sala.code!!
        val wrong = (if (code[0] == '0') "1" else "0") + code.drop(1)
        repeat(2) {
            pairer.code(wrong)
            assertEquals(Pairing.Code(here, checking = true), pairer.state.value)
            checks.scheduler.runCurrent()
            assertEquals(Pairing.Code(here, wrong = true), pairer.state.value)
        }
        pairer.stop()
        checks.scheduler.runCurrent()
    }

    @Test
    fun `a code that the TV took away asks for a new one`() {
        pairer.begin(here)
        reached<Pairing.Code>()
        val code = sala.code!!
        sala.hangUp()
        pairer.code(code)
        assertEquals(PairingTrouble.CODE_GONE, reached<Pairing.Failed>().why)
        pairer.begin(here)
        reached<Pairing.Code>()
        pairer.code(sala.code!!)
        reached<Pairing.Done>()
    }

    @Test
    fun `each trouble is told by what it is`() {
        pairer.begin(FoundTv("Cozinha", "192.168.0.50"))
        assertEquals(PairingTrouble.AWAY, reached<Pairing.Failed>().why)
        barred = TvTrouble.NO_NETWORK
        pairer.begin(here)
        assertEquals(PairingTrouble.NO_NETWORK, reached<Pairing.Failed> { it.tv == here }.why)
        barred = TvTrouble.PERMISSION
        pairer.begin(here)
        assertEquals(PairingTrouble.PERMISSION, reached<Pairing.Failed> { it.why != PairingTrouble.NO_NETWORK }.why)
        barred = null
        assertEquals("nothing was shown on a TV", emptyList<String>(), sala.callers)
    }

    @Test
    fun `a phone that can't keep the secret asks for no code`() {
        SoftwareKeyStore.broken = true
        pairer.begin(here)
        assertEquals(PairingTrouble.PHONE, reached<Pairing.Failed>().why)
        assertEquals(emptyList<String>(), sala.callers)
    }

    @Test
    fun `leaving takes the code off the TV`() {
        pairer.begin(here)
        reached<Pairing.Code>()
        pairer.stop()
        assertEquals(Pairing.None, pairer.state.value)
        until { sala.code == null }
        assertNull(store.read().current)
    }

    @Test
    fun `leaving while the TV is still being asked leaves no code behind`() {
        repeat(5) {
            pairer.begin(here)
            runBlocking { delay(it * 15L) }
            pairer.stop()
        }
        runBlocking { delay(300) }
        until { sala.code == null }
        assertEquals(Pairing.None, pairer.state.value)
    }

    @Test
    fun `another TV picked in the middle takes the place of the first`() {
        pairer.begin(here)
        reached<Pairing.Code>()
        pairer.begin(FoundTv("Quarto", "192.168.0.21", quarto.mac))
        reached<Pairing.Code> { it.tv.name == "Quarto" }
        until { sala.code == null }
        pairer.code(quarto.code!!)
        assertEquals("Quarto", reached<Pairing.Done>().tv.name)
        assertEquals(listOf("Quarto"), store.read().list.map { it.name })
    }

    @Test
    fun `a TV that answers after another was picked doesn't take its place`() {
        answers = CountDownLatch(1)
        pairer.begin(here)
        pairer.begin(FoundTv("Quarto", "192.168.0.21", quarto.mac))
        val now = reached<Pairing.Code>()
        answers.countDown()
        runBlocking { delay(300) }
        assertEquals("Quarto" to now, now.tv.name to pairer.state.value)
        assertNull("and shows no code for nothing", sala.code)
    }

    @Test
    fun `what was typed before the TV shows its code is no answer to it`() {
        answers = CountDownLatch(1)
        pairer.begin(here)
        pairer.code("ABCDEF")
        answers.countDown()
        reached<Pairing.Code>()
        runBlocking { delay(200) }
        assertEquals(Pairing.Code(here), pairer.state.value)
    }

    @Test
    fun `a code left waiting is given up after a while`() {
        val quick = TvPairer(store, scope, barred = { null }, onPaired = {}, patienceMs = 300) { sala.dial }
        quick.begin(here)
        runBlocking { withTimeout(10_000) { quick.state.first { it is Pairing.Code } } }
        val end = runBlocking { withTimeout(10_000) { quick.state.first { it is Pairing.Failed } as Pairing.Failed } }
        assertEquals(PairingTrouble.CODE_GONE, end.why)
        until { sala.code == null }
    }
}
