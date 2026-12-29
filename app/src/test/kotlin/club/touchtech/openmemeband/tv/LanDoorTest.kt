package club.touchtech.openmemeband.tv

import android.content.Context
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.protocol.tv.SimulatedTv
import club.touchtech.openmemeband.protocol.tv.TvDial
import club.touchtech.openmemeband.protocol.tv.TvException
import club.touchtech.openmemeband.protocol.tv.TvFault
import club.touchtech.openmemeband.protocol.tv.TvKey
import club.touchtech.openmemeband.protocol.tv.TvPairing
import club.touchtech.openmemeband.protocol.tv.TvPress
import club.touchtech.openmemeband.protocol.tv.TvSession
import java.io.File
import java.net.ConnectException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A paired TV opened wherever it is now, over real sockets and with real encryption. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class LanDoorTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val sala = SimulatedTv("TV da sala", "AA:BB:CC:DD:EE:01")
    private val quarto = SimulatedTv("TV do quarto", "AA:BB:CC:DD:EE:02")

    /** Which TV answers at each address, and what is announced on the network. */
    private val house = HashMap<String, SimulatedTv>()
    private var announced = emptyList<FoundTv>()
    private var searches = 0
    private val tried = ArrayList<String>()
    private lateinit var store: TvStore

    private val search = object : TvSearch {
        override fun around(): Flow<List<FoundTv>> = flow {
            searches++
            // They appear one by one, and a search never ends by itself.
            for (n in 0..announced.size) emit(announced.take(n))
            awaitCancellation()
        }
    }

    private val door by lazy {
        LanDoor(store, search, searchMs = 300) { host ->
            TvDial { port ->
                if (port == TvSession.PORT) tried += host
                (house[host] ?: throw ConnectException("nobody at $host")).dial.connect(port)
            }
        }
    }

    @Before
    fun clean() {
        SoftwareKeyStore.install()
        SoftwareKeyStore.broken = false
        File(context.filesDir, "tvs.json").delete()
        store = TvStore(context)
    }

    @After
    fun off() {
        sala.close()
        quarto.close()
    }

    private fun pair(tv: SimulatedTv, host: String, service: String? = null, mac: String? = tv.mac): SavedTv {
        house[host] = tv
        val paired = TvPairing.start(tv.dial, store.identityForPairing(), TvStore.NAME).use { it.finish(tv.code!!) }
        store.keep(SavedTv(host, tv.name, host, service, mac, listOf(paired.key.toHexString())))
        return store.read().current!!
    }

    /** Opens the TV in use and presses a key on it. */
    private fun use(key: TvKey) = runBlocking {
        val open = door.open(store.read().current!!)
        open.press(key, TvPress.TAP)
        sala.until { sala.keys.size + quarto.keys.size > 0 }
        open.close()
    }

    private fun fault(): TvFault = runBlocking {
        try {
            door.open(store.read().current!!).close()
            fail("it opened")
            error("")
        } catch (e: TvException) {
            e.fault
        }
    }

    private fun SimulatedTv.until(there: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!there()) {
            if (System.nanoTime() > end) throw AssertionError("$name got $keys")
            Thread.sleep(5)
        }
    }

    @Test
    fun `a TV opens where it was, without a search`() {
        pair(sala, "192.168.0.20")
        use(TvKey.OK)
        assertEquals(listOf(23 to 3), sala.keys)
        assertEquals(0, searches)
    }

    @Test
    fun `a TV that got another address is found by its Bluetooth address and kept there`() {
        pair(sala, "192.168.0.20")
        house.clear()
        house["192.168.0.77"] = sala
        announced = listOf(FoundTv("Quarto", "192.168.0.21", quarto.mac), FoundTv("Sala", "192.168.0.77", sala.mac))
        use(TvKey.UP)
        assertEquals("192.168.0.77", store.read().current!!.host)
        assertEquals(1, searches)
        use(TvKey.UP)
        assertEquals("looked for once", 1, searches)
    }

    @Test
    fun `a TV that doesn't tell its Bluetooth address is found by its name on the network`() {
        pair(sala, "192.168.0.20", service = "Sala", mac = null)
        house.clear()
        house["192.168.0.77"] = sala
        announced = listOf(FoundTv("Sala", "192.168.0.77", null))
        use(TvKey.UP)
        assertEquals("192.168.0.77", store.read().current!!.host)
    }

    @Test
    fun `another TV that got the old address isn't commanded`() {
        pair(sala, "192.168.0.20")
        use(TvKey.HOME)
        sala.keys.clear()
        house["192.168.0.20"] = quarto
        assertEquals(TvFault.ANOTHER_TV, fault())
        house["192.168.0.77"] = sala
        announced = listOf(FoundTv("Sala", "192.168.0.77", sala.mac))
        use(TvKey.OK)
        assertEquals(listOf(23 to 3), sala.keys)
        assertEquals(emptyList<Pair<Int, Int>>(), quarto.keys)
    }

    @Test
    fun `a TV that was reset is not looked for elsewhere`() {
        pair(sala, "192.168.0.20")
        use(TvKey.HOME)
        sala.forgetPhones()
        assertEquals(TvFault.UNKNOWN_PHONE, fault())
        assertEquals(0, searches)
    }

    @Test
    fun `a TV that is nowhere to be found is away`() {
        pair(sala, "192.168.0.20")
        house.clear()
        announced = listOf(FoundTv("Quarto", "192.168.0.21", quarto.mac))
        assertEquals(TvFault.AWAY, fault())
        // Announced where it doesn't answer: some routers remember a TV that was unplugged.
        announced = listOf(FoundTv("Sala", "192.168.0.20", sala.mac))
        tried.clear()
        assertEquals(TvFault.AWAY, fault())
        assertEquals("nobody waits twice for the same address", listOf("192.168.0.20"), tried)
    }

    @Test
    fun `a phone that lost its secret has to pair again`() {
        pair(sala, "192.168.0.20")
        File(context.filesDir, "tvs.json").writeText(File(context.filesDir, "tvs.json").readText().replace("\"me\"", "\"lost\""))
        store = TvStore(context)
        assertEquals(TvFault.UNKNOWN_PHONE, fault())
    }

    @Test
    fun `the first use learns the key the TV shows there, and from then on no other will do`() {
        val fresh = pair(sala, "192.168.0.20")
        assertEquals(1, fresh.keys.size)
        use(TvKey.HOME)
        assertEquals("the pretend TV shows the same one at both doors", listOf(fresh.keys.single(), fresh.keys.single()), store.read().current!!.keys)
        house["192.168.0.20"] = quarto
        assertEquals(TvFault.ANOTHER_TV, fault())
    }
}
