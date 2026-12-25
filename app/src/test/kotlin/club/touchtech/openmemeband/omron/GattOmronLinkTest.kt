package club.touchtech.openmemeband.omron

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.omron.OmronAsk
import club.touchtech.openmemeband.protocol.omron.OmronBlock
import club.touchtech.openmemeband.protocol.omron.OmronModel
import java.time.LocalDateTime
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The link over Android's Bluetooth: the pairing, the refusals and the losses, on a pretend phone with a pretend scale or monitor. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class GattOmronLinkTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val adapter: BluetoothAdapter get() = context.getSystemService(BluetoothManager::class.java).adapter
    private val key = ByteArray(16) { (it * 7 + 1).toByte() }
    private val now = LocalDateTime.of(2026, 12, 25, 8, 0)

    @Before
    fun bluetoothOn() {
        shadowOf(adapter).setEnabled(true)
    }

    @After
    fun nothingStaysOpen() {
        val left = OmronInReach.near.values.flatMap { it.links }.count { !it.closed }
        OmronInReach.near.clear()
        assertEquals("links that nobody closed", 0, left)
    }

    private fun device(model: OmronModel = OmronModel.PRESSURE) = PretendOmron(model).apply {
        waitsForApp = true
        if (model == OmronModel.SCALE) weigh(1, now.minusDays(1), 82.4) else press(1, now.minusDays(1), 128, 82, 66)
    }

    private fun TestScope.reach(device: PretendOmron = device(), fill: OmronInReach.() -> Unit = {}) = OmronInReach(device, backgroundScope).apply(fill).appear()

    private suspend fun link(reach: OmronInReach) = GattOmronLink.to(reach.android, context)

    /** From the first word to the last, as the first visit of all goes. */
    private suspend fun visit(device: PretendOmron, link: OmronLink): List<Any> = link.use {
        val session = OmronSession(it, device.model) { now }
        val name = session.model()
        session.pair(key) {}
        val read = session.read(key, (0 until device.model.people).toList()) { _, _ -> }
        read.people.values.flatMap { found -> found.records }.map { record -> record.reading } + listOfNotNull(name, read.battery)
    }

    private suspend fun visit(reach: OmronInReach): List<Any> = visit(reach.device, link(reach))

    private suspend fun trouble(block: suspend () -> Unit): OmronTrouble? = try {
        block()
        null
    } catch (e: OmronError) {
        e.trouble
    }

    /** Already paired, by both. */
    private fun OmronInReach.know() {
        bond = BluetoothDevice.BOND_BONDED
        knowsThePhone = true
        // Whoever asks the person again gets a no.
        person = false
    }

    // --- a whole visit ---

    @Test
    @Config(sdk = [30, 35, 37])
    fun `the first visit goes through Android as it goes without it`() = runTest {
        for (model in OmronModel.entries) {
            val plain = device(model)
            val expected = visit(plain, PretendOmronLink(plain, backgroundScope))
            val reach = reach(device(model))
            assertEquals(expected, visit(reach))
            assertEquals(3, expected.size)
            assertEquals(plain.asked, reach.device.asked)
            assertEquals("OK", reach.device.shows)
            assertEquals(BluetoothDevice.BOND_BONDED, reach.bond)
            assertEquals(1, reach.links.size)
        }
    }

    @Test
    fun `a device that is paired already asks nothing of the person`() = runTest {
        val reach = reach { know() }
        assertEquals(3, visit(reach).size)
    }

    @Test
    fun `a device that speaks by indications, and takes no question that wants an answer, is read too`() = runTest {
        val reach = reach {
            indicates = true
            takesUnanswered = true
        }
        assertEquals(3, visit(reach).size)
    }

    @Test
    fun `one that says neither its model nor its battery is read all the same`() = runTest {
        val silent = device().apply {
            name = null
            battery = null
        }
        assertEquals(1, visit(reach(silent)).size)
        val refusing = reach { refuses = { if (it == "model" || it == "battery") 2 else null } }
        assertEquals(1, visit(refusing).size)
    }

    @Test
    fun `a battery beyond full is nobody's battery`() = runTest {
        val reach = reach(device().apply { battery = 255 }) { know() }
        assertNull(link(reach).use { it.battery() })
    }

    /** Everything above runs on one thread. On a phone Android answers from its own. */
    @Test
    fun `answers that come from another thread are all heard, in their order`() = runBlocking {
        val binder = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val reach = OmronInReach(device().apply { key = this@GattOmronLinkTest.key }, CoroutineScope(binder)).apply { know() }.appear()
        withContext(Dispatchers.IO) {
            withTimeout(30_000) {
                link(reach).use { link ->
                    OmronEar.entries.forEach { link.listen(it) }
                    reach.device.openAnyway()
                    link.ask(OmronAsk.begin())
                    assertEquals(OmronEar.entries.take(2), List(2) { link.heard.receive().ear })
                    repeat(60) {
                        link.ask(OmronAsk.read(OmronBlock(0x0260 + it, 0x30)))
                        assertEquals(OmronEar.entries.take(4), List(4) { link.heard.receive().ear })
                    }
                }
            }
        }
        binder.close()
    }

    // --- connecting ---

    @Test
    fun `nothing is asked of a device in its first moments`() = runTest {
        var searched = 0L
        val reach = reach {
            shows = {
                searched = currentTime
                services()
            }
        }
        link(reach).close()
        // It is connected 400 ms after it was called, and takes 300 to show its services.
        assertTrue("$searched", searched - 700 in 1_500..2_500)
    }

    @Test
    fun `a try to connect that fails is made again, three times at most`() = runTest {
        val second = reach { connects = { if (it < 3) 133 else 0 } }
        assertEquals(3, visit(second).size)
        assertEquals(3, second.links.size)
        val never = reach { connects = { 133 } }
        assertEquals(OmronTrouble.LOST, trouble { link(never) })
        assertEquals(3, never.links.size)
    }

    @Test
    fun `a try to connect that nothing answers ends`() = runTest {
        val reach = reach { connects = { if (it == 1) null else 0 } }
        link(reach).close()
        assertTrue("$currentTime", currentTime in 10_000..15_000)
        val never = reach { connects = { null } }
        assertEquals(OmronTrouble.LOST, trouble { link(never) })
    }

    @Test
    fun `a device that leaves in its first moments is called again`() = runTest {
        val reach = reach()
        backgroundScope.launch {
            delay(1_000)
            reach.links.single().ended(19)
        }
        link(reach).close()
        assertEquals(2, reach.links.size)
    }

    @Test
    fun `services that don't show at first are looked for once more`() = runTest {
        val reach = reach { shows = { if (it == 1) services().drop(1) else services() } }
        assertEquals(3, visit(reach).size)
        assertEquals(1, reach.links.size)
        val other = reach { shows = { services().drop(1) } }
        assertEquals(OmronTrouble.OTHER_MODEL, trouble { link(other) })
        assertEquals("it is no use to call it again", 1, other.links.size)
    }

    @Test
    fun `with Bluetooth off nothing is tried`() = runTest {
        val reach = reach()
        shadowOf(adapter).setEnabled(false)
        assertEquals(OmronTrouble.BLUETOOTH_OFF, trouble { link(reach) })
        assertEquals(0, reach.links.size)
    }

    @Test
    fun `without the permission it says so`() = runTest {
        val reach = reach()
        shadowOf(reach.android).setShouldThrowSecurityExceptions(true)
        assertEquals(OmronTrouble.NOT_ALLOWED, trouble { link(reach) })
    }

    @Test
    fun `whoever leaves leaves nothing open`() = runTest {
        // While it connects, while it is let be, while its services are looked for, and while the person thinks about the pairing.
        for (after in listOf(200L, 1_000L, 2_000L, 4_000L)) {
            val reach = reach()
            val visit = launch { visit(reach) }
            delay(after)
            visit.cancelAndJoin()
            assertEquals("after $after ms", listOf(true), reach.links.map { it.closed })
        }
    }

    // --- pairing ---

    @Test
    fun `the person has time to answer Android`() = runTest {
        val reach = reach { thinks = 29_000 }
        assertEquals(3, visit(reach).size)
    }

    @Test
    fun `whoever waits is told when Android asks the person, and when that is over`() = runTest {
        val reach = reach { thinks = 12_000 }
        val told = mutableListOf<Pair<Boolean, Long>>()
        assertEquals(3, visit(reach.device, GattOmronLink.to(reach.android, context) { told += it to currentTime }).size)
        assertEquals("one word when it begins and one when it ends", listOf(true, false), told.map { it.first })
        assertTrue("$told", told.last().second - told.first().second in 11_000..13_000)
        // Paired, nobody is asked anything any more.
        told.clear()
        assertEquals(3, visit(reach.device, GattOmronLink.to(reach.android, context) { told += it to currentTime }).size)
        assertEquals(emptyList<Pair<Boolean, Long>>(), told)
    }

    @Test
    fun `a no to Android's question is told, and so is no answer`() = runTest {
        for (says in listOf(false, null)) for (leaves in listOf(false, true)) for (beside in listOf(false, true)) {
            val reach = reach {
                person = says
                leavesUnpaired = leaves
                pairsBeside = beside
            }
            assertEquals("says $says, leaves $leaves, beside $beside", OmronTrouble.NOT_PAIRED, trouble { visit(reach) })
        }
    }

    /** The pretend phone fails the test when something is asked of the device in the middle of it, or while the two still hand each other their keys. */
    @Test
    fun `nothing is asked while Android pairs beside what it was asked for`() = runTest {
        val reach = reach {
            pairsBeside = true
            thinks = 12_000
        }
        assertEquals(3, visit(reach).size)
        assertEquals("OK", reach.device.shows)
    }

    @Test
    fun `a refusal from before the pairing is no refusal`() = runTest {
        var refused = 0
        val reach = reach {
            know()
            refuses = { if (it == "listen first" && refused++ < 2) 15 else null }
        }
        link(reach).use { it.listen(OmronEar.FIRST) }
        assertEquals(3, refused)
    }

    @Test
    @Config(sdk = [30, 35, 37])
    fun `a device that forgot its half of the pairing is told as that`() = runTest {
        val reach = reach { bond = BluetoothDevice.BOND_BONDED }
        assertEquals(OmronTrouble.BOND_LOST, trouble { visit(reach) })
        // Some phones keep the link and their half too.
        val stubborn = reach {
            bond = BluetoothDevice.BOND_BONDED
            refuses = { if (it.startsWith("listen")) 5 else null }
        }
        assertEquals(OmronTrouble.BOND_LOST, trouble { visit(stubborn) })
    }

    /** Some phones keep their half and tell nobody: the only sign is what they ended the link for. */
    @Test
    fun `a link that ended for want of a key they share is told as that`() = runTest {
        for (status in listOf(5, 6, 61)) {
            val reach = reach { know() }
            link(reach).use { link ->
                backgroundScope.launch {
                    delay(5)
                    reach.links.single().ended(status)
                }
                assertEquals("$status", OmronTrouble.BOND_LOST, trouble { link.listen(OmronEar.FIRST) })
            }
        }
    }

    @Test
    @Config(sdk = [37])
    fun `a phone that mends the pairing by itself goes on`() = runTest {
        val reach = reach {
            bond = BluetoothDevice.BOND_BONDED
            mends = true
            thinks = 12_000
        }
        assertEquals(3, visit(reach).size)
        assertEquals("it began again", 1, reach.links.size)
    }

    /** Android keeps what it has then, and only the person can take that away. */
    @Test
    @Config(sdk = [37])
    fun `a pairing that nobody lets the phone mend is an old one`() = runTest {
        for (says in listOf(false, null)) {
            val reach = reach {
                bond = BluetoothDevice.BOND_BONDED
                mends = true
                person = says
            }
            assertEquals("the person says $says", OmronTrouble.BOND_LOST, trouble { visit(reach) })
        }
    }

    @Test
    @Config(sdk = [37])
    fun `a pairing that another device lost says nothing of this one`() = runTest {
        val reach = reach { know() }
        assertEquals(OmronTrouble.LOST, trouble {
            link(reach).use { link ->
                reach.tellThatTheKeyIsMissing(of = adapter.getRemoteDevice("AA:BB:CC:DD:EE:FF"))
                reach.links.single().ended(8)
                link.listen(OmronEar.FIRST)
            }
        })
    }

    @Test
    @Config(sdk = [30, 35, 37])
    fun `nobody is left listening for lost pairings`() = runTest {
        val before = shadowOf(RuntimeEnvironment.getApplication()).registeredReceivers.size
        link(reach { know() }).close()
        assertEquals(before, shadowOf(RuntimeEnvironment.getApplication()).registeredReceivers.size)
    }

    /** Android's Bluetooth is another app to this one, and only tells whoever takes word from other apps. */
    @Test
    @Config(sdk = [37])
    fun `Android's Bluetooth can tell of a lost pairing`() = runTest {
        val app = shadowOf(RuntimeEnvironment.getApplication())
        val before = app.registeredReceivers.toSet()
        link(reach { know() }).use {
            assertEquals(listOf(Context.RECEIVER_EXPORTED), (app.registeredReceivers - before).map { it.flags and (Context.RECEIVER_EXPORTED or Context.RECEIVER_NOT_EXPORTED) })
        }
    }

    // --- a link that fails later ---

    @Test
    fun `a device that goes away is told to who listens and to who asks`() = runTest {
        val reach = reach { know() }
        link(reach).use { link ->
            assertTrue(link.up)
            link.listen(OmronEar.FIRST)
            val listener = launch { link.heard.consumeEach { } }
            runCurrent()
            assertTrue(listener.isActive)
            reach.links.single().ended(8)
            runCurrent()
            assertFalse(listener.isActive)
            assertFalse(link.up)
            assertEquals(OmronTrouble.LOST, trouble { link.ask(OmronAsk.begin()) })
        }
    }

    @Test
    fun `one that goes away in the middle of a question is told at once`() = runTest {
        val reach = reach { know() }
        link(reach).use { link ->
            backgroundScope.launch {
                delay(5)
                reach.links.single().ended(8)
            }
            val began = currentTime
            assertEquals(OmronTrouble.LOST, trouble { link.listen(OmronEar.FIRST) })
            assertTrue("${currentTime - began}", currentTime - began < 2_000)
        }
    }

    @Test
    fun `Bluetooth that goes off in the middle is told as that`() = runTest {
        val reach = reach { know() }
        link(reach).use { link ->
            shadowOf(adapter).setEnabled(false)
            reach.links.single().ended(22)
            assertEquals(OmronTrouble.BLUETOOTH_OFF, trouble { link.listen(OmronEar.FIRST) })
        }
    }

    @Test
    fun `a question that Android never answers ends`() = runTest {
        val reach = reach {
            know()
            swallows = { it == "listen lock" }
        }
        link(reach).use { link ->
            link.listen(OmronEar.FIRST)
            val began = currentTime
            assertEquals(OmronTrouble.LOST, trouble { link.listen(OmronEar.LOCK) })
            assertTrue("${currentTime - began}", currentTime - began in 7_500..10_000)
        }
    }

    @Test
    fun `a busy Android is asked again`() = runTest {
        val reach = reach { know() }
        link(reach).use { link ->
            reach.busyFor = 5
            link.listen(OmronEar.FIRST)
            reach.busyFor = 1_000
            assertEquals(OmronTrouble.LOST, trouble { link.listen(OmronEar.LOCK) })
        }
    }

    @Test
    fun `what comes after a question whose asker left gets its own answer`() = runTest {
        val reach = reach {
            know()
            refuses = { if (it == "listen second") 3 else null }
        }
        link(reach).use { link ->
            link.listen(OmronEar.FIRST)
            val left = launch { link.listen(OmronEar.SECOND) }
            delay(5)
            left.cancelAndJoin()
            // The refusal that comes now is of the one who left.
            link.listen(OmronEar.THIRD)
        }
        assertEquals(listOf("listen first", "listen third"), reach.device.asked)
    }

    /** The answer has no name on it, only the place that was asked. */
    @Test
    fun `nor does the same place mix up the two`() = runTest {
        var asked = 0
        val reach = reach {
            know()
            refuses = { if (it == "ask" && asked++ == 0) 3 else null }
        }
        link(reach).use { link ->
            val left = launch { link.ask(OmronAsk.begin()) }
            delay(5)
            left.cancelAndJoin()
            link.ask(OmronAsk.giveUp())
        }
        assertEquals(listOf("give up"), reach.device.asked)
    }

    @Test
    fun `some who ask at once each get their own answer`() = runTest {
        val reach = reach { know() }
        link(reach).use { link ->
            val model = async { link.model() }
            val battery = async { link.battery() }
            val again = async { link.model() }
            assertEquals(Triple("HEM-6232T_LA", 80, "HEM-6232T_LA"), Triple(model.await(), battery.await(), again.await()))
        }
    }

    @Test
    @Config(sdk = [30, 35])
    fun `a letter to the lock goes the way that it was asked to go`() = runTest {
        val reach = reach { know() }
        link(reach).use { link ->
            link.knock(byteArrayOf(1) + key, confirmed = false)
            link.knock(byteArrayOf(1) + key)
        }
        assertEquals(listOf("open, unconfirmed", "open"), reach.device.asked)
    }

    @Test
    fun `a refusal that no pairing explains is told as it is`() = runTest {
        val reach = reach {
            know()
            refuses = { if (it == "knock") 3 else null }
        }
        link(reach).use { link -> assertEquals(OmronTrouble.SILENT, trouble { link.knock(byteArrayOf(1) + key) }) }
    }

    @Test
    fun `the log says what happened, and not with whom`() = runTest {
        // The log keeps its last lines only: once the tests before filled it, counting them would leave out all that comes.
        val mark = "here begins what is told of the ones below"
        LogBook.i(mark)
        trouble { link(reach { connects = { 133 } }) }
        trouble { visit(reach { bond = BluetoothDevice.BOND_BONDED }) }
        val told = LogBook.tail.value.takeLastWhile { mark !in it }.joinToString("\n")
        assertTrue(told, "133" in told)
        for (address in listOf(device().mac, device().mac.replace(":", ""), device().mac.takeLast(8))) assertFalse(told, address in told)
    }
}
