package club.touchtech.openmemeband.omron

import android.content.Context
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.bodyReadings
import club.touchtech.openmemeband.health.pressureReadings
import club.touchtech.openmemeband.protocol.omron.OmronCall
import club.touchtech.openmemeband.protocol.omron.OmronModel
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A device that is read by itself, against a pretend scale and monitor, over hours of a clock that only goes on in the test: when the phone listens, when
 * it leaves the device alone, and that it never stops listening for good while somebody counts on it. JUnit 4, for Robolectric.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class OmronWatchTest {
    /** The alarm that the phone keeps, also while the app is closed: when it rings, how long after it was set, and whether it wakes the phone for it. */
    private class Ring(val at: Long, val after: Long, val wakes: Boolean)

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore
    private lateinit var air: PretendAir
    private lateinit var reader: OmronReader
    private lateinit var watch: OmronWatch

    /** What ends when Android closes the app. */
    private var app: CoroutineScope? = null

    /** Whether what Android starts the app for gets there before the app has begun by itself. */
    private var hasty = false
    private var ring: Ring? = null
    private var ringing: Job? = null

    /** The notice that is on the phone. */
    private var told: OmronTrouble? = null

    /** How many times one was put there. */
    private var tellings = 0
    private var scale = PretendOmron(OmronModel.SCALE)
    private val monitor = PretendOmron(OmronModel.PRESSURE)

    /** 8:00 on Friday, 25 December 2026, in São Paulo, and however long the test has gone on. */
    private val TestScope.clock: Instant get() = Instant.parse("2026-12-25T11:00:00Z").plusMillis(currentTime)
    private val TestScope.here: LocalDateTime get() = LocalDateTime.ofInstant(clock, ZoneId.systemDefault())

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

    /** Android starts the app, with whatever was kept, and hands it [what] it was started for. Its alarm and what it listens for outlive the app. */
    private fun TestScope.appStarts(model: OmronModel, what: (suspend OmronWatch.() -> Unit)? = null) {
        app?.cancel()
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext.job)).also { app = it }
        val io = UnconfinedTestDispatcher(testScheduler)
        reader = OmronReader(model, context, store, air, scope, io) { clock }
        watch = OmronWatch(reader, air, scope, { ms, wakes -> alarm(ms, wakes) }, ::tell, io, elapsed = { currentTime }, now = { clock.toEpochMilli() })
        val watch = watch
        if (hasty) what?.let { scope.launch { watch.it() } }
        watch.start()
        if (!hasty) what?.let { scope.launch { watch.it() } }
    }

    /** Android closes the app, and says nothing to it. */
    private fun appDies() {
        app?.cancel()
        app = null
    }

    private fun TestScope.alarm(inMs: Long?, wakes: Boolean) {
        ringing?.cancel()
        ring = inMs?.let { Ring(currentTime + it, it, wakes) }
        ringing = inMs?.let {
            backgroundScope.launch {
                delay(inMs)
                ring = null
                inApp { rested(inMs, wakes) }
            }
        }
    }

    /** The phone remembers what it told, also while the app is closed, and doesn't tell the same twice. */
    private fun tell(trouble: OmronTrouble?) {
        if (trouble != null && trouble != told) tellings++
        told = trouble
    }

    /** What Android wakes the app for, which it starts if it was closed. */
    private fun TestScope.inApp(what: suspend OmronWatch.() -> Unit) {
        if (app == null) return appStarts(reader.model, what)
        val watch = watch
        app!!.launch { watch.what() }
    }

    /** From an app that has never seen a device to one that reads [device] by itself. */
    private suspend fun TestScope.begin(device: PretendOmron = scale, alone: Boolean = true) {
        air = PretendAir(backgroundScope)
        appStarts(device.model)
        device.waitsForApp = true
        air.calling += device
        assertNull(reader.choose(reader.pair {} as OmronEntry.Who, 1))
        device.waitsForApp = false
        air.calling -= device
        air.links.clear()
        air.errands.clear()
        if (alone) reader.readAlone(true)
        runCurrent()
    }

    private fun near(device: PretendOmron) = OmronNear(device.mac, device.airName, OmronCall(device.waitsForApp, device.clockSet, 1).takeIf { device.plainCall })

    /** [device] calls for this long, and Android tells the app each time that it hears it while it was told to listen. Then it goes to sleep. */
    private suspend fun TestScope.calls(device: PretendOmron, ms: Long) {
        air.calling += device
        val until = currentTime + ms
        while (currentTime < until) {
            if (device.mac in air.waits.values) near(device).let { inApp { heard(it) } }
            delay(1_400)
        }
        air.calling -= device
    }

    /** [device] calls for a few seconds, as after a measurement, and there is time for a visit to come to its end. */
    private suspend fun TestScope.callsOnce(device: PretendOmron = scale) {
        calls(device, 5_000)
        delay(10_000)
    }

    private fun TestScope.weigh(kg: Double) = scale.weigh(1, here, kg)

    /** Each visit, by what it was for. */
    private val visits get() = air.errands.size
    private val listens get() = air.waits.isNotEmpty()

    private fun weights() = store.bodyReadings(0, Long.MAX_VALUE).map { it.reading.kg }
    private fun pressures() = store.pressureReadings(0, Long.MAX_VALUE).map { it.reading.systolic }

    // --- when it listens ---

    @Test
    fun `whoever has no device pays nothing for it`() = runTest {
        air = PretendAir(backgroundScope)
        appStarts(OmronModel.SCALE)
        delay(3 * OmronWatch.BEAT_MS)
        assertEquals(listOf(0, 0), listOf(air.waited, air.waits.size))
        assertNull(ring)
        assertEquals(0L, air.radio.subscriptionCount.value.toLong())
    }

    @Test
    fun `nothing is listened for until the person says so, and then only that device`() = runTest {
        begin(alone = false)
        weigh(82.1)
        calls(scale, 60_000)
        assertEquals(OmronWatch.State(), watch.state.value)
        assertEquals(listOf(0, 0), listOf(air.waited, visits))
        assertNull(ring)
        reader.readAlone(true)
        runCurrent()
        assertEquals(mapOf(OmronModel.SCALE to scale.mac), air.waits.toMap())
        assertEquals(OmronWatch.State(listening = true), watch.state.value)
    }

    @Test
    fun `a weighing is read as the scale calls, and the phone listens to nothing meanwhile`() = runTest {
        begin()
        weigh(82.1)
        val meanwhile = mutableListOf<Boolean>()
        scale.mishap = { meanwhile += listens; null }
        callsOnce()
        assertEquals(listOf(82.1), weights())
        assertEquals(listOf(OmronErrand.CALLED), air.errands.toList())
        assertTrue(meanwhile.isNotEmpty() && meanwhile.none { it })
        assertNull(told)
    }

    /** It calls on for a while, and one visit is enough. */
    @Test
    fun `once read it is left alone for a minute, and listened for again`() = runTest {
        begin()
        weigh(82.1)
        calls(scale, 30_000)
        assertEquals(1, visits)
        assertEquals(false, watch.state.value.listening)
        val again = watch.state.value.again!!
        assertTrue("${again - clock.toEpochMilli()}", again - clock.toEpochMilli() in 30_000..40_000)
        assertTrue("the phone wakes for it", ring!!.wakes)
        delay(45_000)
        assertEquals(OmronWatch.State(listening = true), watch.state.value)
        weigh(82.0)
        callsOnce()
        assertEquals(listOf(82.0, 82.1), weights())
    }

    @Test
    fun `one that never stops calling is visited less and less, and every half an hour at the least`() = runTest {
        begin()
        val began = currentTime
        val at = mutableListOf<Long>()
        val job = backgroundScope.launch { calls(scale, 6 * 3_600_000L) }
        while (job.isActive) {
            val before = visits
            delay(1_000)
            if (visits > before) at += (currentTime - began) / 1_000
        }
        val between = at.zipWithNext { a, b -> b - a }
        listOf(1, 2, 4, 8, 16, 30, 30, 30).forEachIndexed { i, minutes -> assertTrue("$between", between[i] in minutes * 60L..minutes * 60L + 20) }
        assertTrue("$between", between.drop(5).all { it in 1_800..1_820 })
        // What it measures in the middle of that gets here all the same.
        weigh(82.1)
        calls(scale, 31 * 60_000L)
        assertEquals(listOf(82.1), weights())
    }

    /** Without a band to look after, Android closes the app soon after each visit. */
    @Test
    fun `it is left alone for longer each time also when Android closes the app in between`() = runTest {
        begin()
        val waits = mutableListOf<Long>()
        repeat(7) {
            calls(scale, 10_000)
            waits += ring!!.at - currentTime
            appDies()
            delay(ring!!.at - currentTime + 1)
        }
        listOf(1, 2, 4, 8, 16, 30, 30).forEachIndexed { i, minutes -> assertTrue("$waits", waits[i] in minutes * 60_000L - 10_000..minutes * 60_000L) }
        // After a silence it counts from the beginning again.
        delay(10 * 60_000)
        calls(scale, 10_000)
        assertTrue(ring!!.at - currentTime <= OmronWatch.SHORT_MS)
    }

    /** The app begins by itself as it starts, and what it was started for asks for the same. */
    @Test
    fun `an app that is started to listen again begins one search, and not two`() = runTest {
        begin()
        for (it in listOf(false, true)) {
            hasty = it
            weigh(82.1)
            callsOnce()
            assertEquals(false, listens)
            appDies()
            val before = air.waited
            delay(ring!!.at - currentTime + 1)
            assertEquals("hasty: $it", before + 1, air.waited)
            assertTrue(listens)
            assertTrue("hasty: $it, ${ring!!.at - currentTime}", ring!!.at - currentTime > OmronWatch.HURRY_MS)
            delay(10 * 60_000)
        }
    }

    @Test
    fun `one that calls again after a silence is left alone for a minute only, even with nothing new`() = runTest {
        begin()
        repeat(4) {
            callsOnce()
            assertTrue(watch.state.value.again!! - clock.toEpochMilli() <= OmronWatch.SHORT_MS)
            delay(10 * 60_000)
            assertTrue(watch.state.value.listening)
        }
        assertEquals(4, visits)
    }

    /** The guided week: three measurements, two minutes from one to the next, with the phone lying there. */
    @Test
    fun `three measurements two minutes apart are each read as they end`() = runTest {
        begin(monitor)
        listOf(131, 127, 124).forEachIndexed { i, systolic ->
            monitor.press(1, here, systolic, 82, 64)
            calls(monitor, 40_000)
            assertEquals(i + 1, pressures().size)
            assertEquals(systolic, pressures().first())
            delay(120_000)
        }
        assertEquals(3, visits)
    }

    // --- what isn't answered ---

    /** Somebody holds its button to pair it with an app, this one or another. */
    @Test
    fun `while its P blinks it is let be`() = runTest {
        begin()
        scale.waitsForApp = true
        calls(scale, 4 * 60_000)
        assertEquals(0, visits)
        assertTrue("it isn't left alone for longer because of that", watch.state.value.listening || watch.state.value.again!! - clock.toEpochMilli() <= OmronWatch.SHORT_MS)
        scale.waitsForApp = false
        weigh(82.1)
        delay(60_000)
        callsOnce()
        assertEquals(listOf(82.1), weights())
    }

    /** Android tells of every call that it hears until the search is over, and some come after that. */
    @Test
    fun `a call that was on its way changes nothing`() = runTest {
        begin()
        weigh(82.1)
        air.calling += scale
        repeat(5) { near(scale).let { call -> inApp { heard(call) } } }
        delay(10_000)
        assertEquals(1, visits)
        val rests = ring!!.at
        inApp { heard(near(scale)) }
        delay(1_000)
        assertEquals(listOf(1L, rests), listOf(visits.toLong(), ring!!.at))
        delay(60_000)
        assertTrue(watch.state.value.listening)

        val another = PretendOmron(OmronModel.SCALE, "00:5F:BF:99:99:99").also { air.calling += it }
        inApp { heard(near(another)) }
        delay(1_000)
        assertEquals("of one that isn't the one that is paired", 1, visits)
        assertTrue(watch.state.value.listening)

        reader.readAlone(false)
        runCurrent()
        inApp { heard(near(scale)) }
        delay(1_000)
        assertEquals("of one that is no longer read by itself", 1, visits)
        assertNull(ring)
    }

    /** Each look would wake a device that goes on calling, and wear out its batteries. */
    @Test
    fun `opening the page while it rests changes nothing`() = runTest {
        begin()
        weigh(82.1)
        callsOnce()
        val before = Triple(ring!!.at, ring!!.wakes, watch.state.value)
        assertNotNull(before.third.again)
        delay(10_000)
        watch.look()
        assertEquals(before, Triple(ring!!.at, ring!!.wakes, watch.state.value))
        assertEquals(false, listens)
    }

    @Test
    fun `one turned off in the middle of a visit tells nobody what went wrong in it`() = runTest {
        begin()
        scale.key = ByteArray(16) { 7 }
        air.calling += scale
        inApp { heard(near(scale)) }
        reader.state.first { it.step != null }
        reader.readAlone(false)
        delay(60_000)
        assertEquals("it did go wrong", OmronTrouble.ANOTHER_KEY, reader.state.value.trouble)
        assertEquals(listOf(null, 0), listOf(told, tellings))
        assertNull(ring)
    }

    @Test
    fun `whoever reads it by hand at that moment is let to`() = runTest {
        begin()
        repeat(30) { scale.weigh(1, here.minusDays(30L - it), 82.0) }
        backgroundScope.launch { calls(scale, 20_000) }
        reader.readNow()
        assertNull(reader.state.first { it.readAt != null && it.brought == 30 }.trouble)
        assertEquals(listOf(OmronErrand.READ), air.errands.toList())
        delay(90_000)
        assertTrue(watch.state.value.listening)
    }

    // --- what goes wrong ---

    /** It is awake for a few seconds only, and nobody may measure again before tomorrow. */
    @Test
    fun `one that couldn't be read is tried once more as long as it calls`() = runTest {
        begin()
        weigh(82.1)
        var gone = 1
        scale.mishap = { if (it.startsWith("read") && gone-- > 0) Mishap.GONE else null }
        calls(scale, 20_000)
        assertEquals(listOf(82.1), weights())
        assertEquals(2, visits)
        assertNull(reader.state.value.missedAt)

        delay(10 * 60_000)
        weigh(82.0)
        scale.mishap = { if (it.startsWith("read")) Mishap.GONE else null }
        calls(scale, 50_000)
        assertEquals("and then it is left alone as usual", 4, visits)
        assertTrue(watch.state.value.again!! - clock.toEpochMilli() <= OmronWatch.SHORT_MS)
        assertNull(told)
    }

    /** Some phones fail to for a moment, and this may be the one in which the device calls. */
    @Test
    fun `a phone that can't open the key as it calls gives nothing up`() = runTest {
        begin()
        weigh(82.1)
        SoftwareKeyStore.broken = true
        callsOnce()
        assertEquals(listOf(emptyList<Double>(), 0), listOf(weights(), tellings))
        assertNull("its page doesn't ask to pair it again for that", reader.state.value.trouble)
        assertNotNull(reader.state.value.missedAt)
        SoftwareKeyStore.broken = false
        delay(3 * 60_000)
        assertTrue(watch.state.value.listening)
        callsOnce()
        assertEquals(listOf(82.1), weights())
    }

    @Test
    fun `one that went back to sleep is listened for again, and nobody is told`() = runTest {
        begin()
        weigh(82.1)
        inApp { heard(near(scale)) }
        delay(20_000)
        assertNotNull(reader.state.value.missedAt)
        assertNull(told)
        delay(60_000)
        assertTrue(watch.state.value.listening)
        callsOnce()
        assertEquals(listOf(82.1), weights())
        assertNull(reader.state.value.missedAt)
    }

    @Test
    fun `what only the person can mend ends it and tells them, once, until they did`() = runTest {
        begin()
        scale.key = ByteArray(16) { 7 }
        calls(scale, 5 * 60_000)
        assertEquals(OmronTrouble.ANOTHER_KEY, reader.state.value.trouble)
        assertEquals(listOf(OmronTrouble.ANOTHER_KEY, 1), listOf(told, tellings))
        assertEquals("the phone listens no longer", listOf(false, 1), listOf(listens, visits))
        assertNull(ring)
        assertEquals(OmronWatch.State(), watch.state.value)
        appDies()
        appStarts(OmronModel.SCALE)
        delay(3 * OmronWatch.BEAT_MS)
        assertEquals("not told again whenever the app starts, and not taken back either", listOf(OmronTrouble.ANOTHER_KEY, 1), listOf(told, tellings))

        scale.waitsForApp = true
        air.calling += scale
        assertEquals(OmronEntry.In, reader.pair {})
        scale.waitsForApp = false
        runCurrent()
        assertNull("paired again", told)
        assertTrue(watch.state.value.listening)
    }

    @Test
    fun `Android isn't let to ask with nobody there, and one reading by hand brings it back`() = runTest {
        begin()
        air.asks = true
        calls(scale, 10_000)
        assertEquals(listOf(OmronTrouble.ASKS, 1), listOf(told, tellings))
        assertEquals(false, listens)
        air.calling += scale
        reader.readNow()
        reader.state.first { it.step == null && it.trouble == null }
        runCurrent()
        assertNull(told)
        assertTrue(watch.state.value.listening)
    }

    @Test
    fun `what goes wrong by hand is on its page, and in no notice`() = runTest {
        begin()
        scale.key = ByteArray(16) { 7 }
        air.calling += scale
        reader.readNow()
        reader.state.first { it.trouble == OmronTrouble.ANOTHER_KEY }
        delay(1_000)
        assertEquals(0, tellings)
        assertEquals(OmronWatch.State(), watch.state.value)
    }

    /** Some phones fail to for a moment. Whoever is told at once would pair it again for nothing. */
    @Test
    fun `a phone that can't open the key tries again, and only then asks the person for help`() = runTest {
        begin()
        appDies()
        SoftwareKeyStore.broken = true
        appStarts(OmronModel.SCALE)
        runCurrent()
        assertEquals(OmronWatch.State(trouble = OmronTrouble.NOT_KEPT), watch.state.value)
        delay(10_000)
        SoftwareKeyStore.broken = false
        delay(60_000)
        assertEquals(OmronWatch.State(listening = true), watch.state.value)
        assertEquals(0, tellings)

        SoftwareKeyStore.broken = true
        delay(OmronWatch.BEAT_MS + 20 * 60_000)
        assertEquals("a quarter of an hour isn't enough to say so", listOf(0, null), listOf(tellings, reader.state.value.trouble))
        delay(3 * OmronWatch.BEAT_MS)
        assertEquals(listOf(OmronTrouble.NOT_KEPT, 1), listOf(told, tellings))
        assertEquals("its page says so too", OmronTrouble.NOT_KEPT, reader.state.value.trouble)
        assertEquals(false, listens)
        SoftwareKeyStore.broken = false
        delay(31 * 60_000)
        assertEquals(listOf(null, null), listOf(told, reader.state.value.trouble))
        assertTrue(watch.state.value.listening)
    }

    /** Whoever goes to its page and back all the time says nothing of how long the phone has failed. */
    @Test
    fun `to look again and again makes no wait longer, and nobody is told sooner for it`() = runTest {
        for (why in listOf(OmronTrouble.NO_SEARCH, OmronTrouble.NOT_KEPT)) {
            begin(alone = false)
            if (why == OmronTrouble.NOT_KEPT) SoftwareKeyStore.broken = true else air.trouble = why
            reader.readAlone(true)
            repeat(12) {
                delay(3_000)
                watch.look()
            }
            assertEquals("$why", listOf(OmronWatch.State(trouble = why), 60_000L), listOf(watch.state.value, ring?.after))
            assertEquals("$why", listOf(0, null), listOf(tellings, reader.state.value.trouble))
            delay(60_001)
            assertEquals("$why, a minute later", 120_000L, ring?.after)
            SoftwareKeyStore.broken = false
            air.trouble = null
            watch.look()
            assertEquals("$why no longer", OmronWatch.State(listening = true), watch.state.value)
            reader.forget()
            runCurrent()
        }
    }

    @Test
    fun `how long one thing has stood in the way says nothing of the next`() = runTest {
        begin()
        air.trouble = OmronTrouble.NO_SEARCH
        delay(3 * OmronWatch.BEAT_MS)
        assertEquals(OmronWatch.LONG_MS, ring?.after)
        air.trouble = null
        SoftwareKeyStore.broken = true
        delay(ring!!.at - currentTime + 1)
        assertEquals(listOf(OmronWatch.State(trouble = OmronTrouble.NOT_KEPT), 60_000L, 0), listOf(watch.state.value, ring?.after, tellings))
    }

    /** Nobody has to pair it again then. That Bluetooth is off is another matter, which passes with nobody told. */
    @Test
    fun `a key that opens again takes the notice back, also with Bluetooth off`() = runTest {
        begin()
        SoftwareKeyStore.broken = true
        delay(2 * OmronWatch.BEAT_MS)
        assertEquals(OmronTrouble.NOT_KEPT, told)
        air.turn(on = false)
        SoftwareKeyStore.broken = false
        watch.look()
        assertEquals(OmronWatch.State(trouble = OmronTrouble.BLUETOOTH_OFF), watch.state.value)
        assertEquals(listOf(null, null), listOf(told, reader.state.value.trouble))
    }

    @Test
    fun `one that is paired again after the phone lost its key is listened for at once`() = runTest {
        begin()
        OmronVault.keep(context, OmronModel.SCALE, "nothing that opens")
        delay(2 * OmronWatch.BEAT_MS)
        assertEquals(listOf(OmronTrouble.NOT_KEPT, OmronTrouble.NOT_KEPT), listOf(told, reader.state.value.trouble))
        scale.waitsForApp = true
        air.calling += scale
        assertEquals(OmronEntry.In, reader.pair {})
        scale.waitsForApp = false
        runCurrent()
        assertEquals(OmronWatch.State(listening = true), watch.state.value)
        assertNull(told)
    }

    /** Read by hand it fails at once and is told. That is no reason to pair the device again once the key opens. */
    @Test
    fun `a key that didn't open for a moment stops nothing, and isn't told of any longer than that`() = runTest {
        for (alone in listOf(false, true)) {
            begin(alone = alone)
            SoftwareKeyStore.broken = true
            reader.readNow()
            reader.state.first { it.trouble == OmronTrouble.NOT_KEPT }
            watch.look()
            assertEquals("by itself: $alone", listOf(OmronTrouble.NOT_KEPT, alone, alone), listOf(reader.state.value.trouble, listens, ring != null))
            SoftwareKeyStore.broken = false
            watch.look()
            assertEquals("by itself: $alone", listOf(null, alone, 0), listOf(reader.state.value.trouble, listens, tellings))

            SoftwareKeyStore.broken = true
            reader.readNow()
            reader.state.first { it.trouble == OmronTrouble.NOT_KEPT }
            appDies()
            SoftwareKeyStore.broken = false
            appStarts(OmronModel.SCALE)
            runCurrent()
            assertEquals("the app opens again, by itself: $alone", listOf(null, alone, 0), listOf(reader.state.value.trouble, listens, tellings))
            reader.forget()
            runCurrent()
        }
    }

    @Test
    fun `with Bluetooth off it says so, and begins again as soon as it is back`() = runTest {
        begin()
        air.turn(on = false)
        runCurrent()
        assertEquals(OmronWatch.State(trouble = OmronTrouble.BLUETOOTH_OFF), watch.state.value)
        assertNotNull(ring)
        delay(5_000)
        air.turn(on = true)
        runCurrent()
        assertEquals(OmronWatch.State(listening = true), watch.state.value)
        weigh(82.1)
        callsOnce()
        assertEquals(listOf(82.1), weights())
    }

    /** Android tells a closed app nothing of it. */
    @Test
    fun `Bluetooth that went off and on with the app closed costs an hour at the most`() = runTest {
        begin()
        delay(20 * 60_000)
        appDies()
        air.turn(on = false)
        delay(1_000)
        air.turn(on = true)
        assertEquals(false, listens)
        delay(OmronWatch.BEAT_MS)
        assertTrue(listens)
        weigh(82.1)
        callsOnce()
        assertEquals(listOf(82.1), weights())
    }

    @Test
    fun `a phone that takes no search is asked again, by and by, and when somebody looks`() = runTest {
        begin(alone = false)
        air.trouble = OmronTrouble.NO_SEARCH
        reader.readAlone(true)
        runCurrent()
        assertEquals(OmronWatch.State(trouble = OmronTrouble.NO_SEARCH), watch.state.value)
        val waits = mutableListOf<Long>()
        repeat(7) {
            waits += ring!!.after
            delay(ring!!.at - currentTime + 1)
        }
        assertEquals(listOf(1, 2, 4, 8, 16, 30, 30).map { it * 60_000L }, waits)
        air.trouble = null
        delay(31 * 60_000)
        assertEquals(OmronWatch.State(listening = true), watch.state.value)

        air.trouble = OmronTrouble.NOT_ALLOWED
        delay(OmronWatch.BEAT_MS)
        assertEquals(OmronWatch.State(trouble = OmronTrouble.NOT_ALLOWED), watch.state.value)
        air.trouble = null
        watch.look()
        assertEquals("the person allowed it and came back", OmronWatch.State(listening = true), watch.state.value)
    }

    @Test
    fun `a phone that takes no search is asked less and less also when Android closes the app in between`() = runTest {
        for (it in listOf(false, true)) {
            hasty = it
            begin(alone = false)
            air.trouble = OmronTrouble.NO_SEARCH
            reader.readAlone(true)
            runCurrent()
            val waits = mutableListOf<Long>()
            repeat(7) {
                waits += ring!!.after
                appDies()
                delay(ring!!.at - currentTime + 1)
            }
            assertEquals("hasty: $it", listOf(1, 2, 4, 8, 16, 30, 30).map { minutes -> minutes * 60_000L }, waits)
            reader.forget()
            runCurrent()
            assertNull(ring)
        }
    }

    // --- it never ends in silence ---

    /** Android says yes to a search and gives it up later, or at once, and then nobody listens any more. */
    private fun TestScope.androidGivesUp() {
        air.waits.clear()
        inApp { failed(OmronError(OmronTrouble.NO_SEARCH, "Android gives the search up")) }
        runCurrent()
    }

    @Test
    fun `a search that Android gives up begins again, and later each time that it does so at once`() = runTest {
        begin()
        val waits = mutableListOf<Long>()
        repeat(7) {
            androidGivesUp()
            assertEquals(OmronWatch.State(trouble = OmronTrouble.NO_SEARCH), watch.state.value)
            assertEquals(false, ring!!.wakes)
            waits += ring!!.after
            delay(ring!!.at - currentTime + 1)
            assertEquals(OmronWatch.State(listening = true), watch.state.value)
        }
        assertEquals(listOf(1, 2, 4, 8, 16, 30, 30).map { it * 60_000L }, waits)
        assertNull("the person can do nothing about it", told)

        // Half an hour of listening, and the next time counts from the beginning.
        delay(31 * 60_000)
        androidGivesUp()
        assertEquals(60_000L, ring!!.after)
        delay(60_001)
        androidGivesUp()
        assertEquals(120_000L, ring!!.after)
        delay(120_001)
        weigh(82.1)
        callsOnce()
        assertEquals("a device that is heard proves that the search works", listOf(82.1), weights())
        delay(OmronWatch.SHORT_MS)
        androidGivesUp()
        assertEquals(60_000L, ring!!.after)
    }

    /** How long a search is waited for has nothing to do with how long a device is left alone. */
    @Test
    fun `after a search that Android gave up a device that calls is left alone for a minute as always`() = runTest {
        begin()
        repeat(5) {
            androidGivesUp()
            delay(ring!!.at - currentTime + 1)
        }
        callsOnce()
        assertEquals(1, visits)
        assertEquals(60_000L, ring!!.after)
    }

    @Test
    fun `the end of a search that nobody counts on any more is no news`() = runTest {
        begin()
        callsOnce()
        val rests = watch.state.value
        val alarm = ring
        assertNotNull(rests.again)
        androidGivesUp()
        assertEquals(rests, watch.state.value)
        assertEquals("the phone still wakes to listen again", alarm, ring)
        reader.readAlone(false)
        androidGivesUp()
        assertEquals(OmronWatch.State(), watch.state.value)
        assertNull(ring)
    }

    /** Android starts the app to say that it gave up what the app listened for before it was closed. */
    @Test
    fun `an app that is started by the end of a search listens again at once or in a minute`() = runTest {
        for (it in listOf(false, true)) {
            hasty = it
            begin()
            delay(3 * 60 * 60_000)
            appDies()
            androidGivesUp()
            delay(60_001)
            assertEquals("hasty: $it", OmronWatch.State(listening = true), watch.state.value)
            weigh(82.1)
            callsOnce()
            assertEquals("hasty: $it", 1, visits)
            reader.forget()
            runCurrent()
        }
    }

    /** Some phones close an app as soon as it is done, and each start of it costs. */
    @Test
    fun `an Android that gives every search up is asked less and less often, also when it closes the app each time`() = runTest {
        for (it in listOf(false, true)) {
            hasty = it
            begin()
            androidGivesUp()
            val waits = mutableListOf(ring!!.after)
            air.trouble = OmronTrouble.NO_SEARCH
            repeat(6) {
                appDies()
                delay(ring!!.at - currentTime + 1)
                waits += ring!!.after
            }
            assertEquals("hasty: $it", listOf(1, 2, 4, 8, 16, 30, 30).map { it * 60_000L }, waits)
            // That has nothing to do with how long the device is left alone.
            air.trouble = null
            appDies()
            delay(ring!!.at - currentTime + 1)
            callsOnce()
            assertEquals("hasty: $it", 60_000L, ring!!.after)
            reader.forget()
            runCurrent()
        }
    }

    @Test
    fun `every hour the search begins anew, without waking the phone`() = runTest {
        begin()
        delay(OmronWatch.HURRY_MS)
        val before = air.waited
        repeat(5) {
            assertEquals(false, ring!!.wakes)
            delay(OmronWatch.BEAT_MS)
        }
        assertEquals(before + 5, air.waited)
        // Whoever looks at the page changes nothing about it.
        repeat(5) { watch.look() }
        assertEquals(before + 5, air.waited)
        assertTrue(watch.state.value.listening)
    }

    /** The sixth in half a minute hears nothing, and Android doesn't say so. */
    @Test
    fun `after many searches in a row one more begins once Android takes it`() = runTest {
        begin()
        repeat(5) {
            air.turn(on = false)
            delay(1_000)
            air.turn(on = true)
            delay(1_000)
        }
        assertTrue(watch.state.value.listening)
        val before = air.waited
        delay(OmronWatch.HURRY_MS)
        assertEquals(before + 1, air.waited)
        delay(OmronWatch.HURRY_MS)
        assertEquals("and then no more than every hour", before + 1, air.waited)
        assertTrue(ring!!.at - currentTime in OmronWatch.BEAT_MS - 2 * OmronWatch.HURRY_MS..OmronWatch.BEAT_MS - OmronWatch.HURRY_MS)
    }

    @Test
    fun `an app that Android closed is started by the call, and reads`() = runTest {
        begin()
        delay(600_000)
        appDies()
        weigh(82.1)
        callsOnce()
        assertEquals(listOf(82.1), weights())
        assertEquals(1, visits)
        appDies()
        delay(120_000)
        assertTrue("the alarm starts it again too", listens)
    }

    @Test
    fun `an app that Android closes in the middle of a visit listens again two minutes later`() = runTest {
        begin()
        repeat(30) { scale.weigh(1, here.minusDays(30L - it), 82.0) }
        air.calling += scale
        inApp { heard(near(scale)) }
        reader.state.first { (it.step as? OmronStep.Reading)?.done == 10 }
        appDies()
        assertEquals(listOf(false, emptyList<Double>()), listOf(listens, weights()))
        assertTrue(ring!!.wakes)
        delay(OmronWatch.LOST_MS)
        assertTrue(listens)
        calls(scale, 10_000)
        assertEquals(30, weights().size)
    }

    // --- the end of it ---

    @Test
    fun `switched off, or with the device forgotten, nothing goes on`() = runTest {
        begin()
        reader.readAlone(false)
        runCurrent()
        assertEquals(OmronWatch.State(), watch.state.value)
        assertEquals(false, listens)
        assertNull(ring)
        assertEquals("nor does anybody look at Bluetooth", 0, air.radio.subscriptionCount.value)

        reader.readAlone(true)
        runCurrent()
        callsOnce()
        assertTrue(ring!!.wakes)
        reader.forget()
        runCurrent()
        assertEquals(OmronWatch.State(), watch.state.value)
        assertEquals(false, listens)
        assertNull(ring)
    }

    @Test
    fun `switched off in the middle of a visit it ends that one and begins no other`() = runTest {
        begin()
        repeat(30) { scale.weigh(1, here.minusDays(30L - it), 82.0) }
        air.calling += scale
        inApp { heard(near(scale)) }
        reader.state.first { (it.step as? OmronStep.Reading)?.done == 10 }
        reader.readAlone(false)
        delay(20_000)
        assertEquals(30, weights().size)
        assertEquals(false, listens)
        assertNull(ring)
        assertEquals(OmronWatch.State(), watch.state.value)
    }

    /** Its page shows how far the reading is, with a way out. */
    @Test
    fun `a reading that the person stops doesn't begin again at once`() = runTest {
        begin()
        repeat(30) { scale.weigh(1, here.minusDays(30L - it), 82.0) }
        backgroundScope.launch { calls(scale, 30_000) }
        reader.state.first { (it.step as? OmronStep.Reading)?.done == 10 }
        reader.stop()
        delay(30_000)
        assertEquals(listOf(1, emptyList<Double>()), listOf(visits, weights()))
        assertNull(reader.state.value.step)
        delay(60_000)
        assertTrue(watch.state.value.listening)
        calls(scale, 15_000)
        assertEquals(30, weights().size)
    }

    @Test
    fun `one that is turned off while it needs the person takes back what it told`() = runTest {
        begin()
        scale.key = ByteArray(16) { 7 }
        callsOnce()
        assertEquals(OmronTrouble.ANOTHER_KEY, told)
        reader.readAlone(false)
        runCurrent()
        assertNull(told)
    }

    @Test
    fun `the diagnostic tells what it does`() = runTest {
        begin()
        assertEquals("listens for its call", watch.report())
        callsOnce()
        assertEquals("leaves it alone for 1 min more", watch.report())
        delay(120_000)
        air.turn(on = false)
        runCurrent()
        assertEquals("can't listen: bluetooth_off", watch.report())
        reader.readAlone(false)
        runCurrent()
        assertNull(watch.report())
    }

    // --- whatever comes ---

    /**
     * Days of a phone and a scale, drawn: weighings, calls that end too soon or don't end, readings that fail, Bluetooth off and on, an Android that
     * takes no search or gives one up, the app closed at any moment, the switch turned off and on. While it is on something always comes to set it
     * going again, and once all is well the next time that the scale calls for long enough brings all that it measured.
     */
    @Test
    fun `whatever comes, it goes on listening, and nothing that was measured is lost`() {
        for (seed in 1..60) runTest {
            val draw = Random(seed)
            open()
            hasty = seed % 2 == 0
            scale = PretendOmron(OmronModel.SCALE)
            begin()
            var kg = 80.0
            val measured = mutableListOf<Double>()
            repeat(40) { act ->
                val what = draw.nextInt(15)
                when (what) {
                    0, 1, 2, 3 -> {
                        if (measured.size < 30) {
                            kg += 0.1
                            weigh(kg)
                            measured += Math.round(kg * 10) / 10.0
                        }
                        calls(scale, draw.nextLong(1_000, 90_000))
                    }
                    4 -> calls(scale, draw.nextLong(60_000, 40 * 60_000))
                    5 -> scale.mishap = Mishap.entries.random(draw).let { mishap -> { if (draw.nextInt(20) == 0) mishap else null } }
                    6 -> scale.mishap = { null }
                    7 -> air.turn(!air.radio.value)
                    8 -> air.trouble = listOf(null, OmronTrouble.NO_SEARCH, OmronTrouble.NOT_ALLOWED).random(draw)
                    9 -> appDies()
                    10 -> if (app != null) reader.readAlone(draw.nextInt(3) > 0)
                    11 -> if (app != null) watch.look()
                    12 -> SoftwareKeyStore.broken = draw.nextInt(3) == 0
                    13 -> if (app != null && air.radio.value && air.trouble == null) reader.readNow()
                    14 -> androidGivesUp()
                }
                delay(draw.nextLong(0, 20 * 60_000))
                if (app != null && reader.state.value.step == null) {
                    val wanted = reader.state.value.run { alone && trouble?.mendsItself != false }
                    assertEquals("seed $seed, act $act ($what): an alarm while it is wanted, and none otherwise", wanted, ring != null)
                    if (!wanted) assertEquals("seed $seed, act $act ($what)", false, listens)
                }
            }
            scale.mishap = { null }
            air.trouble = null
            SoftwareKeyStore.broken = false
            if (!air.radio.value) air.turn(on = true)
            if (app == null) appStarts(OmronModel.SCALE)
            reader.readAlone(true)
            if (reader.state.value.trouble?.mendsItself == false) {
                scale.waitsForApp = true
                air.calling += scale
                reader.pair {}
                scale.waitsForApp = false
                air.calling -= scale
            }
            delay(OmronWatch.BEAT_MS)
            calls(scale, 60 * 60_000)
            assertEquals("seed $seed", measured.sortedDescending(), weights().map { Math.round(it * 10) / 10.0 })
            app?.cancel()
            close()
        }
    }
}
