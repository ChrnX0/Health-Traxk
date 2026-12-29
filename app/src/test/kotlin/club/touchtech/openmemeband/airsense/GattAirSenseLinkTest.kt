package club.touchtech.openmemeband.airsense

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattService
import android.content.Context
import club.touchtech.openmemeband.protocol.airsense.AirSenseKey
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The link over Android's Bluetooth: how much fits in one piece, the refusals and the losses, on a pretend phone with a pretend machine. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class GattAirSenseLinkTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val key = AirSenseKey("0123456789ABCDEF0123456789ABCDEF", ByteArray(32) { (it * 5 + 3).toByte() })
    private val from = Instant.parse("2026-12-28T15:00:00Z")
    private val page = Random(4).nextBytes(7_000)

    @Before
    fun bluetoothOn() {
        shadowOf(AirSenseInReach.adapter).setEnabled(true)
    }

    @After
    fun nothingStaysOpen() {
        val left = AirSenseInReach.near.values.flatMap { it.links }.count { !it.closed }
        AirSenseInReach.near.clear()
        assertEquals("links that nobody closed", 0, left)
    }

    private fun machine(scope: CoroutineScope) = PretendAirSense(scope).apply {
        knows = key.client to key.key
        logs["Summary"] = listOf(from.toEpochMilli() to page)
    }

    private fun TestScope.reach(fill: AirSenseInReach.() -> Unit = {}) = AirSenseInReach(machine(backgroundScope), backgroundScope).apply(fill).appear()

    private suspend fun link(reach: AirSenseInReach) = GattAirSenseLink.to(reach.android, context)

    /** From the code to the last page. */
    private suspend fun visit(link: AirSenseLink): List<ByteArray> = link.use {
        val session = AirSenseSession(it) { from }
        session.pair(session.askForCode(), "4071")
        session.state()
        session.about()
        buildList {
            session.read("Summary", from) { page ->
                this += page
                true
            }
        }
    }

    private suspend fun assertVisit(reach: AirSenseInReach) = assertArrayEquals(page, visit(link(reach)).single())

    private suspend fun trouble(block: suspend () -> Unit): AirSenseTrouble? = try {
        block()
        null
    } catch (e: AirSenseError) {
        e.trouble
    }

    // --- a whole visit ---

    @Test
    @Config(sdk = [30, 35, 37])
    fun `a visit goes through Android as it goes without it`() = runTest {
        val plain = machine(backgroundScope)
        assertArrayEquals(page, visit(PretendAirSenseLink(plain)).single())
        val reach = reach()
        assertVisit(reach)
        assertEquals(plain.asked, reach.machine.asked)
        assertEquals(1, reach.links.size)
        assertEquals("a night is long, and the phone sleeps between packets if nobody asks it not to", BluetoothGatt.CONNECTION_PRIORITY_HIGH, reach.links.single().connectionPriority)
    }

    /** The pretend machine refuses a piece that doesn't fit, as the real one does. */
    @Test
    @Config(sdk = [30, 35])
    fun `no piece is longer than what fits`() = runTest {
        for (packet in listOf(23, 24, 100, 247, 517)) for (says in listOf(false, true)) {
            assertVisit(reach {
                this.packet = packet
                saysPacket = says
            })
        }
    }

    @Test
    fun `a phone that gets no longer packets goes on with the ones it has`() = runTest {
        for (status in listOf(null, 133)) for (says in listOf(false, true)) {
            assertVisit(reach {
                agrees = status
                saysPacket = says
            })
        }
    }

    /** Everything above runs on one thread. On a phone Android answers from its own. */
    @Test
    fun `what comes from another thread is all heard, in its order`() = runBlocking {
        val binder = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(binder)
        val reach = AirSenseInReach(machine(scope).apply { takes = 1 }, scope).appear()
        withContext(Dispatchers.IO) { withTimeout(30_000) { repeat(3) { round -> assertVisit(reach.apply { machine.codes.addFirst("4071") }).also { assertEquals(round + 1, reach.links.size) } } } }
        binder.close()
    }

    // --- connecting ---

    @Test
    fun `a try to connect that fails is made again, three times at most`() = runTest {
        val second = reach { connects = { if (it < 3) 133 else 0 } }
        assertVisit(second)
        assertEquals(3, second.links.size)
        val never = reach { connects = { 133 } }
        assertEquals(AirSenseTrouble.LOST, trouble { link(never) })
        assertEquals(3, never.links.size)
    }

    @Test
    fun `a try to connect that nothing answers ends`() = runTest {
        val reach = reach { connects = { if (it == 1) null else 0 } }
        link(reach).close()
        assertTrue("$currentTime", currentTime in 10_000..20_000)
        val never = reach { connects = { null } }
        assertEquals(AirSenseTrouble.LOST, trouble { link(never) })
    }

    @Test
    fun `a machine that leaves in its first moments is called again`() = runTest {
        val reach = reach()
        backgroundScope.launch {
            delay(600)
            reach.links.single().ended(19)
        }
        link(reach).close()
        assertEquals(2, reach.links.size)
    }

    @Test
    fun `a service that doesn't show at first is looked for once more`() = runTest {
        val battery = BluetoothGattService(UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb"), BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val reach = reach { shows = { if (it == 1) listOf(battery) else services() } }
        assertVisit(reach)
        assertEquals(1, reach.links.size)
        val other = reach { shows = { listOf(battery) } }
        assertEquals(AirSenseTrouble.OTHER_MODEL, trouble { link(other) })
        assertEquals("it is no use to call it again", 1, other.links.size)
    }

    @Test
    fun `with Bluetooth off nothing is tried`() = runTest {
        val reach = reach()
        shadowOf(AirSenseInReach.adapter).setEnabled(false)
        assertEquals(AirSenseTrouble.BLUETOOTH_OFF, trouble { link(reach) })
        assertEquals(0, reach.links.size)
    }

    @Test
    fun `without the permission it says so`() = runTest {
        val reach = reach()
        shadowOf(reach.android).setShouldThrowSecurityExceptions(true)
        try {
            assertEquals(AirSenseTrouble.NOT_ALLOWED, trouble { link(reach) })
        } finally {
            // Android keeps one object for each address, and the next test has a machine with this one.
            shadowOf(reach.android).setShouldThrowSecurityExceptions(false)
        }
    }

    @Test
    fun `whoever leaves leaves nothing open`() = runTest {
        // While it connects, while the two agree on the packets, while its services are looked for, and in the middle of the visit.
        for (after in listOf(200L, 500L, 1_100L, 1_800L, 4_000L)) {
            val reach = reach()
            val visit = launch { visit(link(reach)) }
            delay(after)
            visit.cancelAndJoin()
            assertEquals("after $after ms", listOf(true), reach.links.map { it.closed })
        }
    }

    // --- a link that fails later ---

    @Test
    fun `a machine that goes away is told to who listens and to who speaks`() = runTest {
        val reach = reach()
        link(reach).use { link ->
            assertTrue(link.up)
            val listener = launch { link.heard.consumeEach { } }
            runCurrent()
            assertTrue(listener.isActive)
            reach.links.single().ended(8)
            runCurrent()
            assertFalse(listener.isActive)
            assertFalse(link.up)
            assertEquals(AirSenseTrouble.LOST, trouble { link.say(ByteArray(10)) })
        }
    }

    @Test
    fun `one that goes away in the middle of a message is told at once`() = runTest {
        val reach = reach { packet = 23 }
        link(reach).use { link ->
            backgroundScope.launch {
                delay(100)
                reach.links.single().ended(8)
            }
            val began = currentTime
            assertEquals(AirSenseTrouble.LOST, trouble { AirSenseSession(link) { from }.askForCode() })
            assertTrue("${currentTime - began}", currentTime - began < 1_000)
        }
    }

    @Test
    fun `Bluetooth that goes off in the middle is told as that`() = runTest {
        val reach = reach()
        link(reach).use { link ->
            shadowOf(AirSenseInReach.adapter).setEnabled(false)
            reach.links.single().ended(22)
            assertEquals(AirSenseTrouble.BLUETOOTH_OFF, trouble { link.say(ByteArray(10)) })
        }
    }

    @Test
    fun `a machine that refuses to listen or to speak is told as one that can't be understood`() = runTest {
        for (word in listOf("say", "listen")) {
            val reach = reach { refuses = { if (it == word) 3 else null } }
            assertEquals(word, AirSenseTrouble.SILENT, trouble { visit(link(reach)) })
            assertEquals("it is no use to call it again", 1, reach.links.size)
        }
    }

    @Test
    fun `a piece that Android never answers ends the visit`() = runTest {
        val reach = reach { swallows = { it == "say" } }
        link(reach).use { link ->
            val began = currentTime
            assertEquals(AirSenseTrouble.LOST, trouble { link.say(ByteArray(10)) })
            assertTrue("${currentTime - began}", currentTime - began in 7_500..10_000)
        }
    }

    @Test
    fun `a busy Android is asked again`() = runTest {
        val reach = reach()
        link(reach).use { link ->
            reach.busyFor = 5
            assertEquals("4071", AirSenseSession(link) { from }.askForCode().let { reach.machine.shows })
            reach.busyFor = 1_000
            assertEquals(AirSenseTrouble.LOST, trouble { link.say(ByteArray(10)) })
        }
    }
}
