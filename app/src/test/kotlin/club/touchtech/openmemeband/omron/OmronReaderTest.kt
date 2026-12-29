package club.touchtech.openmemeband.omron

import android.content.Context
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.bodyReadings
import club.touchtech.openmemeband.health.deleteOmron
import club.touchtech.openmemeband.health.pressureReadings
import club.touchtech.openmemeband.protocol.omron.OmronCall
import club.touchtech.openmemeband.protocol.omron.OmronModel
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Base64
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Pairing, the choice of the person and the readings, against a pretend scale and monitor: what is kept, and what never leaves the vault. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class OmronReaderTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore
    private lateinit var air: PretendAir
    private lateinit var reader: OmronReader

    /** 8:00 on Friday, 25 December 2026, in São Paulo. */
    private var clock = Instant.parse("2026-12-25T11:00:00Z")
    private val here get() = LocalDateTime.ofInstant(clock, ZoneId.systemDefault())
    private val theirs = ByteArray(16) { (it + 100).toByte() }
    private val scale = PretendOmron(OmronModel.SCALE).apply { key = theirs }
    private val monitor = PretendOmron(OmronModel.PRESSURE).apply { key = theirs }
    private val proofs = mutableListOf<String>()

    @Before
    fun open() {
        SoftwareKeyStore.install()
        SoftwareKeyStore.broken = false
        context.deleteDatabase("health.db")
        listOf("omron", "omron_vault").forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        store = HealthStore(context)
    }

    @After
    fun close() {
        SoftwareKeyStore.broken = false
        store.close()
    }

    /** The app opens, with whatever was kept from the last time. */
    private fun TestScope.start(model: OmronModel = OmronModel.SCALE, io: CoroutineDispatcher = UnconfinedTestDispatcher(testScheduler)) {
        air = PretendAir(backgroundScope)
        reader = OmronReader(model, context, store, air, backgroundScope, io) { clock }
        reader.onProof = { proofs += it }
    }

    private fun hold(device: PretendOmron = scale) {
        device.waitsForApp = true
        press(device)
    }

    private fun press(device: PretendOmron = scale) {
        if (device !in air.calling) air.calling += device
    }

    /** From the button that is held to the person who is picked, counted from zero. */
    private suspend fun pair(person: Int = 1, device: PretendOmron = scale) {
        hold(device)
        val who = reader.pair {} as OmronEntry.Who
        device.waitsForApp = false
        assertNull(reader.choose(who, person))
    }

    /** What the person's tap on "Ler agora" brings. */
    private suspend fun read(device: PretendOmron = scale): OmronTrouble? {
        press(device)
        reader.readNow()
        return reader.state.first { it.step == null }.trouble
    }

    private suspend fun refused(): OmronEntry.No = reader.pair {} as OmronEntry.No

    private fun weights() = store.bodyReadings(0, Long.MAX_VALUE).map { it.reading.kg }
    private fun pressures() = store.pressureReadings(0, Long.MAX_VALUE).map { it.reading.systolic }

    // --- pairing ---

    @Test
    fun `with nothing paired nothing is listened to`() = runTest {
        start()
        press()
        reader.readNow()
        runCurrent()
        assertEquals(0, air.listened)
        assertEquals(OmronReader.State(), reader.state.value)
    }

    @Test
    fun `a scale whose P blinks is read whole, and only what is of the person picked is kept`() = runTest {
        scale.weigh(0, here.minusDays(1), 61.0)
        scale.weigh(1, here.minusDays(2), 82.4)
        scale.weigh(1, here.minusHours(1), 82.1)
        start()
        hold()
        val steps = mutableListOf<OmronStep>()
        val who = reader.pair(steps::add) as OmronEntry.Who
        assertEquals(listOf(1, 2, 0, 0), (0..3).map { who.people.getValue(it).records.size })
        assertEquals(listOf(OmronStep.Looking, OmronStep.Connecting, OmronStep.Reading(0, 60)), steps.take(3))
        assertEquals(OmronStep.Reading(60, 60), steps.last())
        assertEquals("until somebody says who they are nothing is kept", emptyList<Double>(), weights())
        assertEquals(listOf(true, null, false), reader.state.value.let { listOf(it.paired, it.person, it.on) })
        assertTrue("the link stays open", air.links.none { it.up })

        assertNull(reader.choose(who, 1))
        assertEquals(listOf(82.1, 82.4), weights())
        assertEquals(
            OmronReader.State(paired = true, person = 1, name = "HBF-222T_LA", readAt = clock.epochSecond, brought = 2, battery = 80),
            reader.state.value,
        )
    }

    /** The question may be only a notification, and it waits half a minute: whoever isn't told to look for it loses it. */
    @Test
    fun `while Android asks the person whether to pair, that is what is told`() = runTest {
        start()
        air.asks = true
        scale.weigh(1, here.minusHours(1), 82.1)
        hold()
        val asked = listOf(OmronStep.Looking, OmronStep.Connecting, OmronStep.Asking, OmronStep.Connecting)
        val steps = mutableListOf<OmronStep>()
        assertTrue(reader.pair(steps::add) is OmronEntry.Who)
        assertEquals(asked + OmronStep.Reading(0, 30), steps.take(5))
        // The phone may lose its half of the pairing later, and then it asks in the middle of any reading.
        steps.clear()
        val who = reader.look(steps::add) as OmronEntry.Who
        assertEquals(asked + OmronStep.Reading(0, 30), steps.take(5))
        assertNull(reader.choose(who, 1))
        steps.clear()
        val watch = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { reader.state.collect { state -> state.step?.let(steps::add) } }
        assertNull(read())
        watch.cancel()
        assertEquals(asked, steps.take(4))
    }

    @Test
    fun `a pairing is told to the phone as one, and a reading isn't`() = runTest {
        scale.weigh(1, here.minusHours(1), 82.1)
        start()
        pair()
        assertNull(read())
        assertEquals("the phone brings Android's question to the front only where somebody waits for it", listOf(OmronErrand.PAIR, OmronErrand.READ), air.errands)
    }

    @Test
    fun `a monitor is paired the same way, and says how far its clock is off`() = runTest {
        monitor.press(0, here.minusDays(1), 121, 78, 61)
        monitor.press(1, here.minusDays(1), 140, 90, 70)
        monitor.clock = here.plusMinutes(14)
        start(OmronModel.PRESSURE)
        pair(person = 0, monitor)
        assertEquals(listOf(121), pressures())
        assertEquals(listOf("HEM-6232T_LA", 14), reader.state.value.let { listOf(it.name, it.clockAhead) })
    }

    @Test
    fun `the app opens again and reads what is new with the key that it sealed`() = runTest {
        scale.weigh(0, here.minusDays(1), 61.0)
        scale.weigh(1, here.minusDays(1), 82.1)
        start()
        pair()
        val before = reader.state.value
        clock += Duration.ofDays(1)
        scale.weigh(1, here.minusMinutes(3), 81.9)
        scale.asked.clear()
        start()
        assertEquals(before.copy(brought = null), reader.state.value)
        assertNull(read())
        assertEquals(listOf(81.9, 82.1), weights())
        assertEquals(1 to clock.epochSecond, reader.state.value.let { it.brought to it.readAt })
        assertTrue("only the person is asked about", scale.asked.none { it.startsWith("read 02") })
        assertNull(read())
        assertEquals(0, reader.state.value.brought)
        assertEquals(2, weights().size)
    }

    @Test
    fun `neither the key nor the address is written in the clear, and what was measured is only in the database`() = runTest {
        scale.weigh(1, here.minusDays(1), 82.15, bmr = 1717)
        start()
        pair()
        air.calling.clear()
        read()
        scale.key = theirs
        assertEquals(OmronTrouble.ANOTHER_KEY, read())
        hold()
        reader.pair {}
        val key = scale.key!!
        val files = context.dataDir.walk().filter(File::isFile).associate { it.name to it.readText(Charsets.ISO_8859_1) }
        assertTrue("the key is kept: ${files.keys}", "omron_vault.xml" in files)
        val told = mapOf("the log" to LogBook.tail.value.joinToString("\n"), "the diagnostic" to reader.report().joinToString("\n"))
        val secrets = listOf(key.toHexString(), key.toHexString().uppercase(), Base64.getEncoder().encodeToString(key), scale.mac, scale.mac.replace(":", ""))
        fun found(where: Map<String, String>, what: List<String>) = where.flatMap { (name, text) -> what.filter { it in text }.map { "$it in $name" } }
        assertEquals(emptyList<String>(), found(files + told, secrets))
        assertEquals(emptyList<String>(), found(told, listOf("82.1", "1717", "28.1", "31.9")))
    }

    @Test
    fun `a phone that can't seal the key leaves the device to the other app`() = runTest {
        start()
        hold()
        SoftwareKeyStore.broken = true
        assertEquals(OmronTrouble.NOT_KEPT, refused().trouble)
        assertArrayEquals(theirs, scale.key)
        assertEquals(OmronReader.State(), reader.state.value)
    }

    @Test
    fun `without a blinking P it says so after a minute, and the other app keeps the device`() = runTest {
        start()
        press()
        assertEquals(OmronTrouble.NOT_WAITING, refused().trouble)
        assertEquals(60, currentTime / 1000)
        assertEquals(emptyList<String>(), scale.asked)
        // One whose call has a form that nobody described may be waiting: only its lock tells.
        scale.plainCall = false
        assertEquals(OmronTrouble.NOT_WAITING, refused().trouble)
        assertArrayEquals(theirs, scale.key)
        scale.waitsForApp = true
        assertTrue(reader.pair {} is OmronEntry.Who)
    }

    @Test
    fun `with nobody calling it says so after a minute, and with no Bluetooth at once`() = runTest {
        start()
        assertEquals(OmronTrouble.NOT_FOUND, refused().trouble)
        assertEquals(60, currentTime / 1000)
        for (trouble in listOf(OmronTrouble.BLUETOOTH_OFF, OmronTrouble.NOT_ALLOWED)) {
            air.trouble = trouble
            assertEquals(trouble, refused().trouble)
        }
        assertEquals(60, currentTime / 1000)
    }

    @Test
    fun `another model is told by its name, and keeps its key`() = runTest {
        start()
        hold()
        scale.airName = "HBF-702T"
        assertEquals(listOf(OmronTrouble.OTHER_MODEL, "HBF-702T"), refused().let { listOf(it.trouble, it.name) })
        assertEquals("it wasn't even called", 0, air.links.size)
        // The number that it calls with is that of a scale, and only once asked it says which.
        scale.airName = "BLEsmart_00010001005FBF123456"
        scale.name = "HBF-702T"
        assertEquals(listOf(OmronTrouble.OTHER_MODEL, "HBF-702T"), refused().let { listOf(it.trouble, it.name) })
        assertArrayEquals(theirs, scale.key)

        air.calling.clear()
        hold(monitor)
        assertEquals("the monitor's button in place of the scale's, by a number that says nothing to people", listOf(OmronTrouble.OTHER_MODEL, null), refused().let { listOf(it.trouble, it.name) })
        assertArrayEquals(theirs, monitor.key)
        assertEquals(OmronReader.State(), reader.state.value)
    }

    @Test
    fun `a device with an unknown name whose memory can't be understood isn't taken for one of ours`() = runTest {
        repeat(3) { scale.weigh(0, here.minusDays(1L + it), 82.1) }
        // The month of each record.
        repeat(3) { place -> scale.address(0, place).let { at -> scale.memory[at + 11] = 0x0F } }
        scale.name = "Body Monitor"
        start()
        hold()
        assertEquals(listOf(OmronTrouble.OTHER_MODEL, "Body Monitor"), refused().let { listOf(it.trouble, it.name) })
        assertEquals(OmronReader.State(), reader.state.value)
        scale.name = "HBF-222T"
        assertEquals("the right model with spoiled records is still the right model", 3, (reader.pair {} as OmronEntry.Who).people.getValue(0).broken)
    }

    @Test
    fun `a device that says yes to the key and doesn't open to it hasn't taken it`() = runTest {
        start()
        hold()
        scale.lockSays = { word -> byteArrayOf(0x80.toByte(), 0).takeIf { word == "new key" } }
        assertEquals(OmronTrouble.NOT_WAITING, refused().trouble)
        assertEquals(OmronReader.State(), reader.state.value)
    }

    @Test
    fun `a pairing cut in the middle of the reading goes on later without a blinking P`() = runTest {
        repeat(3) { scale.weigh(1, here.minusDays(3L - it), 82.0 + it) }
        start()
        hold()
        scale.mishap = { word -> Mishap.GONE.takeIf { word == "read 0700 32" } }
        assertEquals(OmronTrouble.LOST, refused().trouble)
        assertEquals("it has the key, and wants no other", 1, air.links.size)
        assertEquals(listOf(true, null), reader.state.value.let { listOf(it.paired, it.person) })
        scale.mishap = { null }
        scale.waitsForApp = false
        val who = reader.look {} as OmronEntry.Who
        assertNull(reader.choose(who, 1))
        assertEquals(3, weights().size)
    }

    /** On the first of all visits the link may fall while Android pairs, and the device goes on blinking. */
    @Test
    fun `a device that goes away before it takes the key, and goes on calling, is met once more`() = runTest {
        scale.weigh(1, here.minusDays(1), 82.0)
        start()
        hold()
        var falls = 1
        scale.lockSays = { word -> null.also { if (word == "may I give a key" && falls-- > 0) scale.hangUp() } }
        val steps = mutableListOf<OmronStep>()
        assertTrue(reader.pair(steps::add) is OmronEntry.Who)
        assertEquals(2, air.links.size)
        assertEquals("the page doesn't send the person back to the button", listOf(OmronStep.Looking, OmronStep.Connecting), steps.filter { it !is OmronStep.Reading })
    }

    @Test
    fun `one that goes away twice, or stops blinking, is told as gone`() = runTest {
        start()
        hold()
        scale.lockSays = { word -> null.also { if (word == "may I give a key") scale.hangUp() } }
        assertEquals(OmronTrouble.LOST, refused().trouble)
        assertEquals(2, air.links.size)
        for (goes in listOf({ scale.waitsForApp = false }, { air.calling.clear() })) {
            hold()
            air.links.clear()
            scale.lockSays = { word -> null.also { if (word == "may I give a key") scale.hangUp().also { goes() } } }
            val began = currentTime
            assertEquals(OmronTrouble.LOST, refused().trouble)
            assertEquals(1, air.links.size)
            assertTrue("${currentTime - began}", currentTime - began in 15_000..30_000)
        }
        assertArrayEquals(theirs, scale.key)
    }

    @Test
    fun `whoever leaves the page in the middle leaves the scale well`() = runTest {
        scale.weigh(1, here, 82.0)
        start()
        hold()
        lateinit var page: Job
        page = launch { reader.pair { if (it == OmronStep.Reading(10, 30)) page.cancel() } }
        page.join()
        assertEquals("give up", scale.asked.last())
        assertTrue(air.links.none { it.up })
        assertFalse(reader.state.value.on)
    }

    @Test
    fun `whoever leaves the page while the scale takes the key can go on later`() = runTest {
        scale.weigh(1, here, 82.0)
        start()
        hold()
        lateinit var page: Job
        scale.lockSays = { word -> null.also { if (word == "new key") page.cancel() } }
        page = launch { reader.pair {} }
        page.join()
        assertFalse("the other app is out", scale.key.contentEquals(theirs))
        assertTrue(reader.state.value.paired)
        scale.lockSays = { null }
        scale.waitsForApp = false
        assertNull(reader.choose(reader.look {} as OmronEntry.Who, 1))
        assertEquals(listOf(82.0), weights())
    }

    @Test
    fun `whoever leaves the page before that leaves the scale to the other app`() = runTest {
        start()
        hold()
        lateinit var page: Job
        scale.lockSays = { word -> null.also { if (word == "may I give a key") page.cancel() } }
        page = launch { reader.pair {} }
        page.join()
        assertArrayEquals(theirs, scale.key)
        assertEquals(OmronReader.State(), reader.state.value)
    }

    @Test
    fun `a device with no name whose P blinks is asked what it is`() = runTest {
        scale.airName = null
        start()
        hold()
        assertTrue(reader.pair {} is OmronEntry.Who)
        assertEquals("HBF-222T_LA", reader.state.value.name)
    }

    // --- whose they are ---

    @Test
    fun `with another person picked the ones of before go, and one that was deleted stays out`() = runTest {
        repeat(2) { scale.weigh(0, here.minusDays(2L - it), 61.0 + it) }
        repeat(3) { scale.weigh(1, here.minusDays(3L - it), 82.0 + it) }
        start()
        pair(person = 0)
        store.deleteOmron(OmronModel.SCALE, store.bodyReadings(0, Long.MAX_VALUE).first().id)
        press()
        val who = reader.look {} as OmronEntry.Who
        assertEquals("nothing goes for picking the same one", 0, reader.ofOthers(who, 0))
        assertEquals(1, reader.ofOthers(who, 1))
        assertNull(reader.choose(who, 1))
        assertEquals(listOf(84.0, 83.0, 82.0), weights())
        assertEquals(1, reader.state.value.person)
        assertNull(reader.choose(who, 0))
        assertEquals(listOf(61.0), weights())
    }

    @Test
    fun `a new scale takes the place of the old one, and what the old one measured stays`() = runTest {
        scale.weigh(1, here.minusDays(1), 82.0)
        start()
        pair()
        val new = PretendOmron(OmronModel.SCALE, "00:5F:BF:AA:BB:CC")
        new.weigh(0, here, 81.5)
        air.calling.clear()
        hold(new)
        val who = reader.pair {} as OmronEntry.Who
        assertEquals("it doesn't know who the person is on the new one", null, reader.state.value.person)
        assertEquals(0, reader.ofOthers(who, 0))
        assertNull(reader.choose(who, 0))
        assertEquals(listOf(81.5, 82.0), weights())
        assertFalse("each device has a key of its own", new.key.contentEquals(scale.key))
        new.waitsForApp = false
        assertNull(read(new))
    }

    @Test
    fun `a pairing that fails leaves the device of before as it was`() = runTest {
        scale.weigh(1, here.minusDays(1), 82.0)
        start()
        pair()
        val before = reader.state.value
        assertEquals(OmronTrouble.NOT_WAITING, refused().trouble)
        assertEquals(before, reader.state.value)
        assertNull(read())
        val new = PretendOmron(OmronModel.SCALE, "00:5F:BF:AA:BB:CC")
        new.lockSays = { word -> byteArrayOf(0x80.toByte(), 0).takeIf { word == "new key" } }
        air.calling.clear()
        hold(new)
        assertEquals("another scale that said yes and didn't take the key", OmronTrouble.NOT_WAITING, refused().trouble)
        assertEquals(before.copy(brought = null), reader.state.value)
        assertNull(read())
    }

    // --- reading ---

    @Test
    fun `a device paired with the official app again says so, and pairing it here again asks nothing`() = runTest {
        scale.weigh(0, here.minusDays(1), 61.0)
        scale.weigh(1, here.minusDays(1), 82.0)
        start()
        pair()
        scale.key = theirs
        scale.weigh(1, here, 81.5)
        assertEquals(OmronTrouble.ANOTHER_KEY, read())
        start()
        assertEquals("the app still knows after it is closed", OmronTrouble.ANOTHER_KEY, reader.state.value.trouble)
        hold()
        scale.asked.clear()
        assertEquals(OmronEntry.In, reader.pair {})
        assertEquals(listOf(81.5, 82.0), weights())
        assertEquals(listOf(null, 1, 1), reader.state.value.let { listOf(it.trouble, it.person, it.brought) })
        assertTrue("nobody else is asked about", scale.asked.none { it.startsWith("read 02") })
    }

    @Test
    fun `somebody who wants to say again who they are finds that the device opens to another app by now`() = runTest {
        start()
        pair()
        air.calling.clear()
        assertEquals(OmronTrouble.NOT_FOUND, (reader.look {} as OmronEntry.No).trouble)
        assertNull("one that only didn't call is paired as before", reader.state.value.trouble)
        scale.key = theirs
        press()
        assertEquals(OmronTrouble.ANOTHER_KEY, (reader.look {} as OmronEntry.No).trouble)
        assertEquals("the page doesn't know that it has to be paired again", OmronTrouble.ANOTHER_KEY, reader.state.value.trouble)
    }

    @Test
    fun `a device that leaves in the middle leaves nothing half read`() = runTest {
        repeat(5) { scale.weigh(1, here.minusDays(5L - it), 82.0 + it) }
        start()
        pair()
        clock += Duration.ofDays(1)
        repeat(2) { scale.weigh(1, here.minusHours(2L - it), 80.0 + it) }
        scale.mishap = { word -> Mishap.GONE.takeIf { word == "read 0780 32" } }
        assertEquals(OmronTrouble.LOST, read())
        assertEquals(5, weights().size)
        assertEquals("the last time that it was read is still the one before", clock.minus(Duration.ofDays(1)).epochSecond, reader.state.value.readAt)
        scale.mishap = { null }
        assertNull(read())
        assertEquals(7, weights().size)
    }

    @Test
    fun `nobody presses the button, and after a minute it stops listening`() = runTest {
        start()
        pair()
        air.calling.clear()
        val began = currentTime
        reader.readNow()
        assertEquals(OmronStep.Looking, reader.state.value.step)
        assertEquals(OmronTrouble.NOT_FOUND, reader.state.first { it.step == null }.trouble)
        assertEquals(60, (currentTime - began) / 1000)
    }

    @Test
    fun `one reading at a time, and the person can stop it`() = runTest {
        repeat(30) { scale.weigh(1, here.minusDays(30L - it), 82.0) }
        start()
        pair()
        val links = air.links.size
        reader.readNow()
        reader.readNow()
        reader.state.first { it.step is OmronStep.Reading }
        reader.readNow()
        reader.state.first { (it.step as? OmronStep.Reading)?.done == 10 }
        reader.stop()
        assertNull(reader.state.value.step)
        assertNull("to stop isn't a trouble", reader.state.value.trouble)
        air.links.last().heard.receiveCatching()
        testScheduler.advanceTimeBy(20_000)
        assertEquals(links + 1, air.links.size)
        assertEquals("give up", scale.asked.last())
        assertNull(read())
    }

    @Test
    fun `whoever pairs during a reading ends it first`() = runTest {
        repeat(30) { scale.weigh(1, here.minusDays(30L - it), 82.0) }
        start()
        pair()
        press()
        reader.readNow()
        reader.state.first { (it.step as? OmronStep.Reading)?.done == 10 }
        hold()
        scale.asked.clear()
        assertEquals(OmronEntry.In, reader.pair {})
        assertEquals("the old link says goodbye before the new one says anything", "give up", scale.asked.first { it != "read 0820 32" })
        assertNull(reader.state.value.step)
        assertEquals(30, weights().size)
    }

    /** Every step that a page would show from now on. */
    private fun TestScope.steps() = mutableListOf<OmronStep?>().also { steps ->
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { reader.state.collect { steps += it.step } }
    }

    @Test
    fun `a reading asked for right after another was stopped waits for its goodbye, and the page shows a reading all along`() = runTest {
        repeat(30) { scale.weigh(1, here.minusDays(30L - it), 82.0) }
        start()
        pair()
        // The goodbye takes long: nobody answers it.
        scale.mishap = { word -> Mishap.SILENCE.takeIf { word == "give up" } }
        press()
        reader.readNow()
        reader.state.first { (it.step as? OmronStep.Reading)?.done == 10 }
        reader.stop()
        reader.readNow()
        val steps = steps()
        reader.state.first { it.step == null }
        assertEquals(OmronStep.Reading(30, 30), steps.dropLast(1).last())
        assertEquals(1, steps.count { it == null })
        assertNull(reader.state.value.trouble)
    }

    @Test
    fun `a reading asked for during a pairing waits for it, and the page shows a reading all along`() = runTest {
        scale.weigh(1, here.minusDays(1), 82.0)
        start()
        pair()
        hold()
        var steps = mutableListOf<OmronStep?>()
        assertEquals(OmronEntry.In, reader.pair { if (it == OmronStep.Connecting) { reader.readNow(); steps = steps() } })
        reader.state.first { it.step == null }
        assertEquals(1, steps.count { it == null })
        assertEquals(listOf(null, 0), reader.state.value.let { listOf(it.trouble, it.brought) })
    }

    @Test
    fun `a reading that was stopped while it waited says nothing over the one after it`() = runTest {
        start()
        pair()
        // As on a phone, what is stopped ends a moment later.
        start(io = StandardTestDispatcher(testScheduler))
        press()
        val page = launch { reader.look {} }
        runCurrent()
        reader.readNow()
        runCurrent()
        reader.stop()
        reader.readNow()
        runCurrent()
        assertEquals(OmronStep.Looking, reader.state.value.step)
        page.join()
        assertNull(reader.state.first { it.step == null }.trouble)
        assertEquals(clock.epochSecond, reader.state.value.readAt)
    }

    @Test
    fun `whoever pairs right after stopping a reading waits for its goodbye`() = runTest {
        repeat(30) { scale.weigh(1, here.minusDays(30L - it), 82.0) }
        start()
        pair()
        scale.mishap = { word -> Mishap.SILENCE.takeIf { word == "give up" } }
        press()
        reader.readNow()
        reader.state.first { (it.step as? OmronStep.Reading)?.done == 10 }
        hold()
        assertEquals("two links at once would mix their answers", OmronEntry.In, reader.pair {})
    }

    @Test
    fun `measurements dated in the future aren't kept, and it says how many`() = runTest {
        scale.weigh(1, here.minusDays(1), 82.0)
        scale.weigh(1, here.plusHours(23), 82.1)
        scale.weigh(1, here.plusDays(400), 82.2)
        start()
        pair()
        assertEquals("a day ahead can be the clock of another time zone", listOf(82.1, 82.0), weights())
        assertEquals(1, reader.state.value.future)
        assertEquals(1, reader.state.value.let { start(); reader.state.value.future })
    }

    @Test
    fun `a scale whose clock nobody set says so until somebody does`() = runTest {
        scale.clockSet = false
        start()
        pair()
        assertTrue(reader.state.value.clockUnset)
        scale.clockSet = true
        read()
        assertFalse(reader.state.value.clockUnset)
        scale.clockSet = false
        read()
        assertTrue("its batteries were changed", reader.state.value.clockUnset)
    }

    @Test
    fun `a phone that lost the key of its vault asks to pair again`() = runTest {
        start()
        pair()
        SoftwareKeyStore.broken = true
        assertEquals(OmronTrouble.NOT_KEPT, read())
        SoftwareKeyStore.broken = false
        hold()
        assertEquals(OmronEntry.In, reader.pair {})
        assertNull(read())
    }

    /** Whoever listens for the device finds out that it stays shut, and its page is where the person pairs it again. */
    @Test
    fun `a key that stays shut is told of until it opens, and hides nothing that the device refused`() = runTest {
        start()
        reader.keyLost()
        assertEquals("with nothing paired there is no key", OmronReader.State(), reader.state.value)
        pair()
        air.calling.clear()
        reader.readNow()
        reader.state.first { it.trouble == OmronTrouble.NOT_FOUND }
        reader.keyLost()
        assertEquals("nothing else gets past this one", OmronTrouble.NOT_KEPT, reader.state.value.trouble)
        start()
        assertEquals("after the app opens again", OmronTrouble.NOT_KEPT, reader.state.value.trouble)
        SoftwareKeyStore.broken = true
        assertNull(reader.address())
        assertEquals(OmronTrouble.NOT_KEPT, reader.state.value.trouble)
        SoftwareKeyStore.broken = false
        assertEquals(scale.mac, reader.address())
        assertNull(reader.state.value.trouble)

        scale.key = theirs
        assertEquals(OmronTrouble.ANOTHER_KEY, read())
        assertEquals(scale.mac, reader.address())
        reader.keyLost()
        assertEquals(OmronTrouble.ANOTHER_KEY, reader.state.value.trouble)
    }

    @Test
    fun `a database that fails says so, and the app stays open`() = runTest {
        scale.weigh(1, here.minusDays(1), 82.0)
        start()
        pair()
        store.writableDatabase.execSQL("DROP TABLE body_readings")
        assertEquals(OmronTrouble.NOT_STORED, read())
        assertEquals(OmronTrouble.NOT_STORED, reader.choose(reader.look {} as OmronEntry.Who, 0))
    }

    // --- leaving it ---

    @Test
    fun `a forgotten device leaves its measurements, and nothing that opens it`() = runTest {
        scale.weigh(1, here.minusDays(1), 82.0)
        start()
        pair()
        reader.forget()
        assertEquals(OmronReader.State(), reader.state.value)
        assertEquals(emptySet<String>(), listOf("omron", "omron_vault").flatMap { context.getSharedPreferences(it, Context.MODE_PRIVATE).all.keys }.toSet())
        assertEquals(listOf(82.0), weights())
        val listened = air.listened
        start()
        reader.readNow()
        runCurrent()
        assertEquals(0, air.listened)
        assertTrue(listened > 0)
    }

    @Test
    fun `what a reading brings after the device is forgotten is dropped`() = runTest {
        scale.weigh(1, here.minusDays(1), 82.0)
        start()
        pair()
        scale.weigh(1, here, 81.0)
        scale.mishap = { word -> null.also { if (word == "end") reader.drop() } }
        press()
        reader.readNow()
        testScheduler.advanceTimeBy(60_000)
        assertEquals(listOf(82.0), weights())
        assertEquals(OmronReader.State(), reader.state.value)

        scale.mishap = { null }
        pair()
        scale.weigh(1, here, 80.0)
        scale.left = { reader.drop() }
        press()
        reader.readNow()
        testScheduler.advanceTimeBy(60_000)
        assertEquals("nor when it was all read, and only had to be written", listOf(81.0, 82.0), weights())
        assertEquals(OmronReader.State(), reader.state.value)
    }

    @Test
    fun `the two devices have nothing to do with each other`() = runTest {
        scale.weigh(1, here.minusDays(1), 82.0)
        monitor.press(0, here.minusDays(1), 121, 78, 61)
        start()
        pair()
        start(OmronModel.PRESSURE)
        assertEquals(OmronReader.State(), reader.state.value)
        pair(person = 0, monitor)
        reader.forget()
        start()
        assertTrue(reader.state.value.on)
        assertNull(read())
        assertEquals(1 to 1, weights().size to pressures().size)
    }

    // --- what is told of it ---

    @Test
    fun `it has shown to work with the first measurement that came, and not before`() = runTest {
        start()
        pair()
        assertEquals("the scale had nothing", emptyList<String>(), proofs)
        scale.weigh(1, here, 82.0)
        read()
        assertEquals(listOf("omron_scale"), proofs)
    }

    /** They stand in what was kept, and in backups. */
    @Test
    fun `what each device has shown goes by the same name forever`() {
        assertEquals(listOf("omron_scale", "omron_monitor"), OmronModel.entries.map { it.proof })
        assertEquals(listOf("omron_scale_alone", "omron_monitor_alone"), OmronModel.entries.map { it.proofAlone })
    }

    // --- read by itself, because it called ---

    /** The call that the phone hears of a device just now. */
    private fun call(device: PretendOmron = scale) = OmronNear(device.mac, device.airName, OmronCall(device.waitsForApp, device.clockSet, 1))

    @Test
    fun `it reads by itself only once the person says so, and that goes with the device`() = runTest {
        start()
        pair()
        assertFalse(reader.state.value.alone)
        reader.readAlone(true)
        assertTrue(reader.state.value.alone)
        start()
        assertTrue("after the app opens again", reader.state.value.alone)
        assertNull(read())
        assertTrue("after a reading", reader.state.value.alone)
        hold()
        assertEquals(OmronEntry.In, reader.pair {})
        assertTrue("after the same device is paired once more", reader.state.value.alone)
        reader.readAlone(false)
        assertFalse(reader.state.value.alone)

        reader.readAlone(true)
        air.calling.clear()
        pair(device = PretendOmron(OmronModel.SCALE, "00:5F:BF:99:99:99"))
        assertFalse("another scale begins as every device does", reader.state.value.alone)
        reader.readAlone(true)
        reader.forget()
        reader.readAlone(true)
        assertEquals("with nothing paired there is nothing to turn on", OmronReader.State(), reader.state.value)
    }

    @Test
    fun `a device that called is read at once, without waiting for it to call again`() = runTest {
        start()
        pair()
        val listened = air.listened
        clock += Duration.ofDays(1)
        scale.weigh(0, here.minusMinutes(1), 61.0)
        scale.weigh(1, here.minusMinutes(1), 81.9)
        val steps = steps()
        assertEquals(1, reader.readCalled(call()))
        assertEquals(listOf(81.9), weights())
        assertEquals("nobody is told to press a button", listOf(null, OmronStep.Connecting, OmronStep.Reading(0, 30)), steps.take(3))
        assertNull(steps.last())
        assertEquals(listOf(clock.epochSecond, 1L), reader.state.value.let { listOf(it.readAt, it.brought?.toLong()) })
        assertEquals("nothing new", 0, reader.readCalled(call()))
        assertEquals(listened, air.listened)
        assertEquals(listOf(OmronErrand.PAIR, OmronErrand.CALLED, OmronErrand.CALLED), air.errands)
        assertEquals("a measurement came, and it came by itself", listOf("omron_scale", "omron_scale_alone"), proofs)
    }

    @Test
    fun `a scale whose clock nobody set says so in the call that it is read for`() = runTest {
        start()
        pair()
        scale.clockSet = false
        assertEquals(0, reader.readCalled(call()))
        assertTrue(reader.state.value.clockUnset)
        scale.clockSet = true
        assertEquals(0, reader.readCalled(call()))
        assertFalse(reader.state.value.clockUnset)
    }

    @Test
    fun `until somebody says who they are nothing is read for a call`() = runTest {
        start()
        assertNull("with nothing paired", reader.readCalled(call()))
        assertTrue(air.errands.isEmpty())
        hold()
        reader.pair {}
        assertNull(reader.readCalled(call()))
        assertEquals(listOf(OmronErrand.PAIR), air.errands)
    }

    @Test
    fun `what goes wrong with nobody looking is only noted, until it is read again`() = runTest {
        scale.weigh(1, here.minusHours(1), 82.0)
        start()
        pair()
        reader.readAlone(true)
        clock += Duration.ofDays(1)
        air.calling.clear()
        assertNull("it went back to sleep before the phone got there", reader.readCalled(call()))
        assertEquals(listOf(null, clock.epochSecond), reader.state.value.let { listOf(it.trouble, it.missedAt) })
        assertNull(reader.state.value.step)
        start()
        assertEquals("after the app opens again", clock.epochSecond, reader.state.value.missedAt)
        press()
        assertEquals(0, reader.readCalled(call()))
        assertEquals(listOf(null, null), reader.state.value.let { listOf(it.trouble, it.missedAt) })
    }

    /** The page would ask for a reading by hand and tell of another trouble at once, or of a call missed by what is turned off. */
    @Test
    fun `a newer trouble, or turning it off, takes the place of the call that was missed`() = runTest {
        start()
        pair()
        suspend fun misses() {
            reader.readAlone(true)
            air.calling.clear()
            assertNull(reader.readCalled(call()))
            assertNotNull(reader.state.value.missedAt)
        }
        fun now() = reader.state.value.let { it.trouble to it.missedAt }
        misses()
        reader.readNow()
        reader.state.first { it.step == null }
        assertEquals(OmronTrouble.NOT_FOUND to null, now())
        misses()
        reader.readAlone(false)
        assertNull(reader.state.value.missedAt)
        misses()
        reader.keyLost()
        assertEquals(OmronTrouble.NOT_KEPT to null, now())
    }

    @Test
    fun `Android may ask once the person wants the reading that began by itself`() = runTest {
        start()
        pair()
        scale.weigh(1, here.minusHours(1), 82.0)
        air.asks = true
        val steps = steps()
        val alone = backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) { reader.readCalled(call()) }
        reader.state.first { it.step != null }
        reader.readNow()
        assertEquals(1, alone.await())
        assertTrue(OmronStep.Asking in steps)
        assertNull(reader.state.value.trouble)
    }

    @Test
    fun `what only the person can mend is told also when nobody asked`() = runTest {
        start()
        pair()
        scale.key = theirs
        assertNull(reader.readCalled(call()))
        assertEquals(listOf(OmronTrouble.ANOTHER_KEY, null), reader.state.value.let { listOf(it.trouble, it.missedAt) })
        assertEquals("paired as before, and in need of it once more", listOf(true, 1), reader.state.value.let { listOf(it.paired, it.person) })
    }

    /** The question would wait half a minute where nobody looks, and end as a no. */
    @Test
    fun `Android isn't let to ask the person while nobody is looking`() = runTest {
        scale.weigh(1, here.minusHours(1), 82.0)
        start()
        pair()
        air.asks = true
        val steps = steps()
        assertNull(reader.readCalled(call()))
        assertFalse(OmronStep.Asking in steps)
        assertTrue(air.links.none { it.up })
        assertEquals(OmronTrouble.ASKS, reader.state.value.trouble)
        assertNull("by hand it asks, and all is well again", read())
        assertTrue(OmronStep.Asking in steps)
        air.asks = false
        assertEquals(0, reader.readCalled(call()))
        assertNull(reader.state.value.trouble)
    }

    @Test
    fun `a device that is being read, or paired, isn't read twice for its calls`() = runTest {
        repeat(30) { scale.weigh(1, here.minusDays(30L - it), 82.0) }
        start()
        pair()
        press()
        reader.readNow()
        reader.state.first { (it.step as? OmronStep.Reading)?.done == 10 }
        assertNull(reader.readCalled(call()))
        assertNull(reader.state.first { it.step == null }.trouble)
        assertEquals(2, air.links.size)
        hold()
        val step = MutableStateFlow<OmronStep?>(null)
        val again = backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) { reader.pair { step.value = it } }
        step.first { (it as? OmronStep.Reading)?.done == 10 }
        assertNull(reader.readCalled(call()))
        assertEquals(OmronEntry.In, again.await())
        assertEquals(3, air.links.size)
        assertNull("not being read isn't a trouble", reader.state.value.missedAt)
    }

    @Test
    fun `whoever asks for a reading while it is read by itself gets that one, and is told what goes wrong`() = runTest {
        repeat(30) { scale.weigh(1, here.minusDays(30L - it), 82.0) }
        start()
        pair()
        val alone = backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) { reader.readCalled(call()) }
        reader.state.first { (it.step as? OmronStep.Reading)?.done == 10 }
        reader.readNow()
        scale.mishap = { Mishap.GONE }
        assertEquals(OmronTrouble.LOST, reader.state.first { it.step == null }.trouble)
        assertNull(alone.await())
        assertNull(reader.state.value.missedAt)
        assertEquals(2, air.links.size)
        // The next one that nobody asks for keeps quiet again.
        scale.mishap = { null }
        assertNull(read())
        air.calling.clear()
        assertNull(reader.readCalled(call()))
        assertEquals(listOf(null, clock.epochSecond), reader.state.value.let { listOf(it.trouble, it.missedAt) })
    }

    @Test
    fun `the person can stop a reading that began by itself, and it isn't noted as missed`() = runTest {
        repeat(30) { scale.weigh(1, here.minusDays(30L - it), 82.0) }
        start()
        pair()
        val alone = backgroundScope.async(UnconfinedTestDispatcher(testScheduler)) { reader.readCalled(call()) }
        reader.state.first { (it.step as? OmronStep.Reading)?.done == 10 }
        reader.stop()
        assertEquals("nothing new, and nothing to try once more", 0, alone.await())
        assertEquals(listOf(null, null, null), reader.state.value.let { listOf(it.step, it.trouble, it.missedAt) })
        assertEquals("give up", scale.asked.last())
        assertTrue(air.links.none { it.up })
    }

    /** The phone lets nobody work for long with its screen off, and a link that is left open wears out the device. */
    @Test
    fun `a visit that nobody waits for ends after 45 seconds, with a goodbye, and one by hand goes on`() = runTest {
        repeat(30) { scale.weigh(1, here.minusDays(30L - it), 82.0) }
        start()
        pair()
        // Every place is told only at the third time of asking.
        val asked = mutableMapOf<String, Int>()
        scale.mishap = { word -> Mishap.SILENCE.takeIf { word.startsWith("read 0") && word != "read 01a0 8" && asked.merge(word, 1, Int::plus)!! % 3 != 0 } }
        var began = currentTime
        assertNull(reader.readCalled(call()))
        assertTrue("${currentTime - began}", currentTime - began in 45_000..51_000)
        assertEquals("give up", scale.asked.last())
        assertTrue(air.links.none { it.up })
        assertEquals(listOf(null, clock.epochSecond), reader.state.value.let { listOf(it.trouble, it.missedAt) })
        asked.clear()
        began = currentTime
        assertNull(read())
        assertTrue("${currentTime - began}", currentTime - began > 300_000)
    }

    @Test
    fun `the diagnostic tells how it goes`() = runTest {
        start()
        assertEquals(listOf("Omron scale: not paired"), reader.report())
        repeat(3) { scale.weigh(1, here.minusDays(3L - it), 82.0) }
        scale.weigh(1, here.plusDays(300), 82.0)
        scale.memory[scale.address(1, 0) + 11] = 0x0F
        scale.clockSet = false
        pair()
        clock += Duration.ofMinutes(12)
        assertEquals(
            listOf("Omron scale: HBF-222T_LA, read 12 min ago, no trouble, battery 80%, its clock isn't set; the last reading: 1 spoiled, 1 in the future; 2 kept"),
            reader.report(),
        )
        air.calling.clear()
        reader.readNow()
        reader.state.first { it.step == null }
        assertTrue(reader.report().single(), "trouble not_found" in reader.report().single())
        reader.readAlone(true)
        assertNull(reader.readCalled(call()))
        clock += Duration.ofMinutes(5)
        assertTrue(reader.report().single(), "reads by itself, missed 5 min ago" in reader.report().single())
        start(OmronModel.PRESSURE)
        monitor.clock = here.minusMinutes(14)
        pair(person = 0, monitor)
        assertEquals(listOf("Omron monitor: HEM-6232T_LA, read 0 min ago, no trouble, battery 80%, its clock is -14 min off; 0 kept"), reader.report())
    }
}
