package club.touchtech.openmemeband.omron

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import club.touchtech.openmemeband.data.BluetoothSearch
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.bodyReadings
import club.touchtech.openmemeband.health.pressureReadings
import club.touchtech.openmemeband.protocol.omron.OmronCall
import club.touchtech.openmemeband.protocol.omron.OmronModel
import java.time.Instant
import java.time.LocalDateTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The search for a device, and then everything from the search to the measurement, on a pretend phone. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class PhoneOmronAirTest {
    private val application: Application get() = RuntimeEnvironment.getApplication()
    private val adapter: BluetoothAdapter get() = application.getSystemService(BluetoothManager::class.java).adapter
    private val air by lazy { PhoneOmronAir(application) }
    private val monitor = PretendOmron(OmronModel.PRESSURE)
    private val scale = PretendOmron(OmronModel.SCALE)

    @Before
    fun allowed() {
        shadowOf(adapter).setEnabled(true)
        shadowOf(application).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION)
    }

    @After
    fun nobodySearches() {
        shadowOf(adapter).setEnabled(true)
        OmronInReach.near.clear()
        assertEquals("searches that nobody stopped", emptySet<ScanCallback>(), OmronInReach.searches())
    }

    /** What is heard while [calls] happens. */
    private suspend fun TestScope.heard(calls: suspend () -> Unit): List<OmronNear> {
        val heard = mutableListOf<OmronNear>()
        val listener = launch { air.calls().collect { heard += it } }
        runCurrent()
        calls()
        runCurrent()
        listener.cancelAndJoin()
        return heard
    }

    private suspend fun trouble(meanwhile: suspend () -> Unit = {}, test: TestScope): OmronTrouble? {
        var trouble: OmronTrouble? = null
        val listener = test.launch {
            try {
                air.calls().collect { }
            } catch (e: OmronError) {
                trouble = e.trouble
            }
        }
        test.runCurrent()
        meanwhile()
        delay(3_000)
        listener.cancelAndJoin()
        return trouble
    }

    // --- who is heard ---

    @Test
    fun `a device of Omron's is heard whenever it calls, with its name and what it says`() = runTest {
        val near = OmronInReach(monitor.apply { waitsForApp = true; clockSet = false }, backgroundScope)
        val heard = heard {
            near.call()
            near.call()
        }
        assertEquals(2, heard.size)
        assertEquals(monitor.mac, heard.first().address)
        assertEquals(monitor.airName, heard.first().name)
        assertEquals(OmronCall(waitsForApp = true, clockSet = false, people = 1), heard.first().call)
    }

    @Test
    fun `one that calls in an unknown form is heard, and so is one that only its name tells`() = runTest {
        val near = OmronInReach(scale, backgroundScope)
        val heard = heard {
            near.call(says = byteArrayOf(0x55, 1))
            near.call(maker = 0x004C)
            near.call(maker = 0x004C, name = "HBF-228T")
        }
        assertEquals(listOf(scale.airName, scale.airName, "HBF-228T"), heard.map { it.name })
        assertEquals(listOf(null, null, null), heard.map { it.call })
    }

    @Test
    fun `what isn't Omron's is not heard`() = runTest {
        val near = OmronInReach(scale, backgroundScope)
        val heard = heard {
            near.call(maker = 0x004C, name = "Xiaomi Smart Band 10 1234")
            near.call(maker = 0x004C, name = null)
            near.call(emptyList())
        }
        assertEquals(emptyList<String?>(), heard.map { it.name })
    }

    /** Once the phone knows a device, Android may have a name for it that the device no longer says in its call. */
    @Test
    fun `a name that only Android knows counts for what calls as a scale or a monitor does`() = runTest {
        val near = OmronInReach(monitor, backgroundScope)
        shadowOf(near.android).setName("HEM-6232T_LA")
        val pressure = byteArrayOf(3, 0x10, 0x18)
        val heartRate = byteArrayOf(3, 0x0D, 0x18)
        assertEquals(listOf("HEM-6232T_LA"), heard { near.call(listOf(pressure)) }.map { it.name })
        assertEquals("nobody asks Android about each thing that calls in the house", 0, heard { near.call(listOf(heartRate)) }.size)
        assertEquals(listOf("HEM-6232T_LA"), heard { near.call(name = null) }.map { it.name })
        shadowOf(near.android).setName("BM 85")
        assertEquals("another maker's monitor", 0, heard { near.call(listOf(pressure)) }.size)
    }

    /** By the address alone Android would have to guess which of the two kinds of address it is. */
    @Test
    fun `it connects to the device as it was heard`() = runTest {
        val near = OmronInReach(monitor, backgroundScope).appear()
        near.heardAs = Parcel.obtain().run {
            near.android.writeToParcel(this, 0)
            setDataPosition(0)
            BluetoothDevice.CREATOR.createFromParcel(this)
        }
        heard { near.call() }
        air.connect(monitor.mac, OmronErrand.READ).close()
        assertSame(near.heardAs, near.links.single().of)
    }

    // --- Android's question ---

    private suspend fun pairing(near: OmronInReach) = air.connect(near.device.mac, OmronErrand.PAIR).use { it.listen(OmronEar.FIRST, true) }

    /** Among the notifications it ends after half a minute, and whoever has the device in the hand and the app in front may not see it. */
    @Test
    fun `Android asks about the pairing in front of the app`() = runTest {
        val near = OmronInReach(scale, backgroundScope).appear()
        pairing(near)
        assertEquals(true, near.askedInFront)
        assertEquals("once is enough", 1, near.looked)
        // The phone may still know a device that forgot it, and then Android asks too.
        near.knowsThePhone = false
        near.mends = true
        near.askedInFront = null
        delay(120_000)
        pairing(near)
        assertEquals(true, near.askedInFront)
    }

    /** The device waits a few seconds only for whoever it knows. */
    @Test
    fun `where nothing will be asked nobody waits for that`() = runTest {
        val near = OmronInReach(scale, backgroundScope).appear()
        near.bond = BluetoothDevice.BOND_BONDED
        near.knowsThePhone = true
        air.connect(scale.mac, OmronErrand.READ).use { it.listen(OmronEar.FIRST, true) }
        assertEquals(listOf(0, null), listOf(near.looked, near.askedInFront))
        // In the phone's settings anybody can take a device out.
        near.bond = BluetoothDevice.BOND_NONE
        air.connect(scale.mac, OmronErrand.READ).use { it.listen(OmronEar.FIRST, true) }
        assertEquals(true, near.askedInFront)
    }

    @Test
    fun `a phone that won't look for devices pairs all the same`() = runTest {
        for (after in listOf(null, 5_000L)) {
            val near = OmronInReach(scale, backgroundScope).appear()
            near.looksAfter = after
            pairing(near)
            assertEquals("$after", BluetoothDevice.BOND_BONDED, near.bond)
            assertEquals("$after", false, near.askedInFront)
        }
        // The one that began too late ends by itself.
        delay(20_000)
        shadowOf(application).denyPermissions(Manifest.permission.BLUETOOTH_SCAN)
        val near = OmronInReach(scale, backgroundScope).appear()
        pairing(near)
        assertEquals(BluetoothDevice.BOND_BONDED, near.bond)
    }

    @Test
    fun `whoever leaves in that moment leaves no search behind`() = runTest {
        for (after in listOf(50L, 150L, 250L)) {
            val near = OmronInReach(scale, backgroundScope).appear()
            val leaves = launch { pairing(near) }
            delay(after)
            leaves.cancelAndJoin()
            delay(1_000)
            assertEquals("$after", false, adapter.isDiscovering)
        }
    }

    // --- what stands in the way ---

    @Test
    fun `the search needs both permissions`() = runTest {
        for (denied in listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)) {
            shadowOf(application).denyPermissions(denied)
            assertEquals(denied, OmronTrouble.NOT_ALLOWED, trouble(test = this))
            shadowOf(application).grantPermissions(denied)
        }
        shadowOf(application).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(application.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        assertNull("where the phone is doesn't matter", trouble(test = this))
        assertEquals(setOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT), BluetoothSearch.permissions.toSet())
        assertTrue(BluetoothSearch.isAllowed(application))
    }

    /** There a search for Bluetooth devices counts as asking where the phone is. */
    @Test
    @Config(sdk = [30])
    fun `on Android 11 the search needs the location, allowed and on`() = runTest {
        shadowOf(application).denyPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        val location = shadowOf(application.getSystemService(LocationManager::class.java))
        location.setLocationEnabled(true)
        assertNull(trouble(test = this))
        location.setLocationEnabled(false)
        assertEquals(OmronTrouble.LOCATION_OFF, trouble(test = this))
        location.setLocationEnabled(true)
        shadowOf(application).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertEquals(OmronTrouble.NOT_ALLOWED, trouble(test = this))
        assertEquals(listOf(Manifest.permission.ACCESS_FINE_LOCATION), BluetoothSearch.permissions.toList())
    }

    @Test
    fun `Bluetooth that is off, or goes off, is told`() = runTest {
        shadowOf(adapter).setEnabled(false)
        assertEquals(OmronTrouble.BLUETOOTH_OFF, trouble(test = this))
        shadowOf(adapter).setEnabled(true)
        assertEquals(OmronTrouble.BLUETOOTH_OFF, trouble({ shadowOf(adapter).setEnabled(false) }, this))
    }

    @Test
    fun `an Android that refuses to search is told`() = runTest {
        assertEquals(OmronTrouble.NO_SEARCH, trouble({ OmronInReach.searches().forEach { it.onScanFailed(ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY) } }, this))
        assertEquals(OmronTrouble.BLUETOOTH_OFF, trouble({
            val searches = OmronInReach.searches()
            shadowOf(adapter).setEnabled(false)
            searches.forEach { it.onScanFailed(ScanCallback.SCAN_FAILED_INTERNAL_ERROR) }
        }, this))
    }

    // --- listening while the app is closed ---

    private val phone: ShadowPhoneListening get() = OmronInReach.listener!!

    /** Whom Android listens for. */
    private val listening: List<String> get() = OmronInReach.listener?.searches.orEmpty().map { it.filters.single().deviceAddress!! }

    /** What Android woke the app with. */
    private fun told(): List<Intent> = shadowOf(application).broadcastIntents.filter { it.component?.className == OmronWake::class.java.name }

    private fun troubleWaiting(): OmronTrouble? = try {
        air.waitFor(OmronModel.SCALE, scale.mac)
        null
    } catch (e: OmronError) {
        e.trouble
    }

    /** It goes on all day, and every call that fits wakes the phone. */
    @Test
    fun `Android listens for that one device, in the way that costs least`() {
        air.waitFor(OmronModel.SCALE, scale.mac)
        assertEquals(listOf(scale.mac), listening)
        assertEquals(ScanSettings.SCAN_MODE_LOW_POWER, phone.searches.single().settings.scanMode)
        assertEquals("no search that ends with the app", emptySet<ScanCallback>(), OmronInReach.searches())
        assertEquals(emptyList<Intent>(), told())
        assertTrue("Android can't write into it who called", shadowOf(phone.searches.single().tell).flags and PendingIntent.FLAG_MUTABLE != 0)
    }

    @Test
    fun `whoever calls wakes the app, with its name and what it says`() = runTest {
        val near = OmronInReach(scale.apply { waitsForApp = true; clockSet = false }, backgroundScope)
        air.waitFor(OmronModel.SCALE, scale.mac)
        OmronInReach(monitor, backgroundScope).call()
        assertEquals("another device", 0, told().size)
        near.call()
        near.call()
        assertEquals(2, told().size)
        val who = air.called(told().first())!!
        assertEquals(listOf(scale.mac, scale.airName), listOf(who.address, who.name))
        assertEquals(OmronCall(waitsForApp = true, clockSet = false, people = 1), who.call)
    }

    /** Whoever were left out here would wake the phone at each call, and never be read. */
    @Test
    fun `it is known by its address alone, whatever it says of itself`() = runTest {
        val near = OmronInReach(scale, backgroundScope)
        air.waitFor(OmronModel.SCALE, scale.mac)
        near.call(emptyList())
        near.call(maker = 0x004C, name = "BM 85")
        near.call(says = byteArrayOf(0x55, 1), name = " ")
        val who = told().map { air.called(it)!! }
        assertEquals(List(3) { scale.mac }, who.map { it.address })
        assertEquals(listOf(null, "BM 85", null), who.map { it.name })
        assertEquals(List(3) { null }, who.map { it.call })
    }

    @Test
    fun `the scale and the monitor are listened for apart`() = runTest {
        air.waitFor(OmronModel.SCALE, scale.mac)
        air.waitFor(OmronModel.PRESSURE, monitor.mac)
        assertEquals(listOf(scale.mac, monitor.mac), listening)
        OmronInReach(monitor, backgroundScope).call()
        OmronInReach(scale, backgroundScope).call()
        assertEquals("the app is told which", listOf(OmronModel.PRESSURE, OmronModel.SCALE), told().map { OmronWake.model(it) })
        assertEquals(listOf(monitor.mac, scale.mac), told().map { air.called(it)!!.address })
        air.stopWaiting(OmronModel.SCALE)
        assertEquals(listOf(monitor.mac), listening)
        air.stopWaiting(OmronModel.PRESSURE)
        assertEquals(emptyList<String>(), listening)
    }

    @Test
    fun `another device takes the place of the one before, and the same one begins anew`() = runTest {
        air.waitFor(OmronModel.SCALE, scale.mac)
        val first = phone.searches.single()
        air.waitFor(OmronModel.SCALE, scale.mac)
        assertEquals(listOf(scale.mac), listening)
        assertTrue("Android may have ended the old one without a word", first !in phone.searches)
        air.waitFor(OmronModel.SCALE, monitor.mac)
        assertEquals(listOf(monitor.mac), listening)
    }

    /** Android finds a search only a moment after it began. Until then nobody can end it. */
    @Test
    fun `a search that Android was too slow to end tells nothing, and doesn't stand in the way of the next`() = runTest {
        air.waitFor(OmronModel.SCALE, scale.mac)
        phone.stops = false
        air.waitFor(OmronModel.SCALE, monitor.mac)
        OmronInReach(scale, backgroundScope).call()
        assertEquals(0, told().size)
        OmronInReach(monitor, backgroundScope).call()
        assertEquals(listOf(monitor.mac), told().map { air.called(it)!!.address })
        air.stopWaiting(OmronModel.SCALE)
        OmronInReach(monitor, backgroundScope).call()
        assertEquals("nobody wants it any more", 1, told().size)
        assertEquals("and Android gives both up", emptyList<String>(), listening)
    }

    @Test
    fun `what keeps Android from listening is told, and never passed over`() {
        for (denied in listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)) {
            shadowOf(application).denyPermissions(denied)
            assertEquals(denied, OmronTrouble.NOT_ALLOWED, troubleWaiting())
            shadowOf(application).grantPermissions(denied)
        }
        OmronInReach.radio(on = false)
        assertEquals(OmronTrouble.BLUETOOTH_OFF, troubleWaiting())
        OmronInReach.radio(on = true)
        phone.answers = { ScanCallback.SCAN_FAILED_INTERNAL_ERROR }
        assertEquals(OmronTrouble.NO_SEARCH, troubleWaiting())
        phone.answers = { throw SecurityException("Need android.permission.BLUETOOTH_SCAN permission") }
        assertEquals(OmronTrouble.NOT_ALLOWED, troubleWaiting())
        phone.answers = { throw IllegalStateException("BT Adapter is not turned ON") }
        assertEquals(OmronTrouble.BLUETOOTH_OFF, troubleWaiting())
        // Whoever waits for it would wait for ever if this one went up instead.
        phone.answers = { throw NullPointerException("some phone's own") }
        assertEquals(OmronTrouble.NO_SEARCH, troubleWaiting())
        assertEquals(emptyList<String>(), listening)
        phone.answers = { 0 }
        assertNull(troubleWaiting())
    }

    @Test
    fun `to stop listening never fails, and nothing is told after it`() = runTest {
        val near = OmronInReach(scale, backgroundScope)
        air.stopWaiting(OmronModel.SCALE)
        val hindrances = listOf(
            { shadowOf(adapter).setEnabled(false) } to { shadowOf(adapter).setEnabled(true) },
            { shadowOf(application).denyPermissions(Manifest.permission.BLUETOOTH_SCAN) } to { shadowOf(application).grantPermissions(Manifest.permission.BLUETOOTH_SCAN) },
            { phone.answers = { throw SecurityException("Need android.permission.BLUETOOTH_SCAN permission") } } to { phone.answers = { 0 } },
            { phone.answers = { throw IllegalStateException("BT Adapter is not turned ON") } } to { phone.answers = { 0 } },
            { phone.answers = { throw NullPointerException("some phone's own") } } to { phone.answers = { 0 } },
        )
        hindrances.forEachIndexed { i, (begins, ends) ->
            air.waitFor(OmronModel.SCALE, scale.mac)
            begins()
            air.stopWaiting(OmronModel.SCALE)
            ends()
            near.call()
            assertEquals("$i", 0, told().size)
        }
    }

    @Test
    fun `an Android that gives the search up says so`() = runTest {
        air.waitFor(OmronModel.SCALE, scale.mac)
        phone.fails(ScanCallback.SCAN_FAILED_INTERNAL_ERROR)
        val trouble = try {
            air.called(told().single())
            null
        } catch (e: OmronError) {
            e.trouble
        }
        assertEquals(OmronTrouble.NO_SEARCH, trouble)
        assertNull("nobody called", air.called(Intent()))
        assertNull(air.called(Intent().putParcelableArrayListExtra(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT, arrayListOf())))
        assertNull("an error that is none", air.called(Intent().putExtra(BluetoothLeScanner.EXTRA_ERROR_CODE, 0)))
    }

    /** By the address alone Android would have to guess which of the two kinds of address it is, and the app may have just been started. */
    @Test
    fun `it connects to the device as it called`() = runTest {
        val near = OmronInReach(monitor, backgroundScope).appear()
        near.heardAs = Parcel.obtain().run {
            near.android.writeToParcel(this, 0)
            setDataPosition(0)
            BluetoothDevice.CREATOR.createFromParcel(this)
        }
        near.bond = BluetoothDevice.BOND_BONDED
        air.waitFor(OmronModel.PRESSURE, monitor.mac)
        near.call()
        air.connect(air.called(told().single())!!.address, OmronErrand.CALLED).close()
        assertSame(near.heardAs, near.links.single().of)
    }

    /** Android would ask whoever isn't there, and the device would wait for an answer. */
    @Test
    fun `one that calls after the phone forgot it isn't connected to`() = runTest {
        val near = OmronInReach(scale, backgroundScope).appear()
        var trouble: OmronTrouble? = null
        try {
            air.connect(scale.mac, OmronErrand.CALLED).close()
        } catch (e: OmronError) {
            trouble = e.trouble
        }
        assertEquals(OmronTrouble.ASKS, trouble)
        assertEquals(listOf(0, 0, null), listOf(near.links.size, near.looked, near.askedInFront))
        near.bond = BluetoothDevice.BOND_BONDED
        air.connect(scale.mac, OmronErrand.CALLED).close()
        assertEquals(listOf(1, 0), listOf(near.links.size, near.looked))
    }

    /** With Bluetooth off Android says of every device that it isn't paired. Whoever believed it would send the person to pair again for nothing. */
    @Test
    fun `Bluetooth that goes off as the device calls isn't taken for a phone that forgot it`() = runTest {
        val near = OmronInReach(scale, backgroundScope).appear()
        val who = air.called(Intent().putParcelableArrayListExtra(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT, arrayListOf(near.result())))!!
        OmronInReach.radio(on = false)
        var trouble: OmronTrouble? = null
        try {
            air.connect(who.address, OmronErrand.CALLED).close()
        } catch (e: OmronError) {
            trouble = e.trouble
        }
        assertEquals(OmronTrouble.BLUETOOTH_OFF, trouble)
        assertEquals(0, near.links.size)
    }

    // --- whether Bluetooth is on ---

    private val lookers get() = shadowOf(application).registeredReceivers.count { it.intentFilter.hasAction(BluetoothAdapter.ACTION_STATE_CHANGED) }

    @Test
    fun `whether Bluetooth is on is said at once, and each time that it changes`() = runTest {
        val said = mutableListOf<Boolean>()
        val listener = launch(UnconfinedTestDispatcher(testScheduler)) { air.radio.collect { said += it } }
        assertEquals(listOf(true), said)
        OmronInReach.radio(on = false)
        assertEquals(listOf(true, false), said)
        OmronInReach.radio(on = true)
        assertEquals(listOf(true, false, true), said)
        // It is on again before the app gets to hear that it went off. What Android listened for is gone all the same.
        OmronInReach.tellRadio(on = false)
        OmronInReach.tellRadio(on = true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(true, false, true, false, true), said)
        assertEquals(1, lookers)
        listener.cancelAndJoin()
        assertEquals(0, lookers)
        shadowOf(adapter).setEnabled(false)
        val later = mutableListOf<Boolean>()
        launch(UnconfinedTestDispatcher(testScheduler)) { air.radio.collect { later += it } }.cancelAndJoin()
        assertEquals(listOf(false), later)
    }

    @Test
    fun `Bluetooth that goes off as the app begins to look isn't missed`() = runTest {
        val slow = object : ContextWrapper(application) {
            override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?, permission: String?, thread: Handler?, flags: Int): Intent? {
                OmronInReach.radio(on = false)
                return super.registerReceiver(receiver, filter, permission, thread, flags)
            }
        }
        val said = mutableListOf<Boolean>()
        val listener = launch(UnconfinedTestDispatcher(testScheduler)) { PhoneOmronAir(slow).radio.collect { said += it } }
        assertEquals(false, said.last())
        OmronInReach.radio(on = true)
        assertEquals(true, said.last())
        listener.cancelAndJoin()
    }

    // --- from the search to the measurement ---

    @Test
    @Config(sdk = [30, 35, 37])
    fun `both devices are paired, asked whose the measurements are, and read again later`() = runTest {
        SoftwareKeyStore.install()
        val clock = Instant.parse("2026-12-25T11:00:00Z")
        val store = HealthStore(application)
        shadowOf(application.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        for (device in listOf(scale, monitor)) {
            val at = LocalDateTime.of(2026, 12, 24, 7, 0)
            if (device === scale) scale.weigh(2, at, 82.4) else monitor.press(1, at, 128, 82, 66)
            device.waitsForApp = true
            val reach = OmronInReach(device, backgroundScope).appear().callOut()
            val scope = TestScope(testScheduler)
            val reader = OmronReader(device.model, application, store, air, scope, UnconfinedTestDispatcher(testScheduler)) { clock }
            val person = if (device === scale) 2 else 1
            val entry = reader.pair { }
            assertTrue("$entry", entry is OmronEntry.Who)
            assertEquals(true, reach.askedInFront)
            assertNull(reader.choose(entry as OmronEntry.Who, person))
            assertEquals(1, reader.state.value.brought)

            // Another day: it calls when its button is pressed, and the person of the phone isn't asked anything.
            device.waitsForApp = false
            reach.person = false
            if (device === scale) scale.weigh(2, at.plusHours(2), 82.1) else monitor.press(1, at.plusHours(2), 121, 79, 61)
            reach.callOut()
            reader.readNow()
            while (reader.state.value.step != null) delay(100)
            assertNull("${reader.state.value}", reader.state.value.trouble)
            assertEquals(1, reader.state.value.brought)
            assertEquals(listOf(true, true), reach.links.map { it.closed })
            scope.coroutineContext[Job]?.cancel()
        }
        assertEquals(listOf(82.1, 82.4), store.bodyReadings(0, Long.MAX_VALUE).map { it.reading.kg }.sorted())
        assertEquals(listOf(121, 128), store.pressureReadings(0, Long.MAX_VALUE).map { it.reading.systolic }.sorted())
        store.close()
        assertTrue("$currentTime", currentTime > 0)
    }
}
