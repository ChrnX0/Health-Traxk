package club.touchtech.openmemeband.omron

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.location.LocationManager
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
        air.connect(monitor.mac).close()
        assertSame(near.heardAs, near.links.single().of)
    }

    // --- Android's question ---

    private suspend fun pairing(near: OmronInReach) = air.connect(near.device.mac, pairs = true).use { it.listen(OmronEar.FIRST, true) }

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
        air.connect(scale.mac).use { it.listen(OmronEar.FIRST, true) }
        assertEquals(listOf(0, null), listOf(near.looked, near.askedInFront))
        // In the phone's settings anybody can take a device out.
        near.bond = BluetoothDevice.BOND_NONE
        air.connect(scale.mac).use { it.listen(OmronEar.FIRST, true) }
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
