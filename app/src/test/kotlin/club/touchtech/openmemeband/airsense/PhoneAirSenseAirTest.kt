package club.touchtech.openmemeband.airsense

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.location.LocationManager
import club.touchtech.openmemeband.omron.OmronInReach
import club.touchtech.openmemeband.omron.PretendOmron
import club.touchtech.openmemeband.protocol.omron.OmronModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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

/** The search for a machine, on a pretend phone. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class PhoneAirSenseAirTest {
    private val application: Application get() = RuntimeEnvironment.getApplication()
    private val adapter get() = AirSenseInReach.adapter
    private val air by lazy { PhoneAirSenseAir(application) }

    @Before
    fun allowed() {
        shadowOf(adapter).setEnabled(true)
        shadowOf(application).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION)
    }

    @After
    fun nobodySearches() {
        shadowOf(adapter).setEnabled(true)
        AirSenseInReach.near.clear()
        assertEquals("searches that nobody stopped", 0, searches().size)
    }

    private var others = 0

    private fun searches() = shadowOf(adapter.bluetoothLeScanner).activeScans

    private fun TestScope.near(serial: String = "23221535441", mac: String = "C0:DE:52:35:41:11") = AirSenseInReach(PretendAirSense(backgroundScope, serial, mac), backgroundScope).appear()

    /** What is heard while [calls] happens. */
    private suspend fun TestScope.heard(name: String? = null, calls: suspend () -> Unit): List<AirSenseNear> {
        val heard = mutableListOf<AirSenseNear>()
        val listener = launch { air.calls(name).collect { heard += it } }
        runCurrent()
        calls()
        runCurrent()
        listener.cancelAndJoin()
        return heard
    }

    private suspend fun TestScope.trouble(meanwhile: () -> Unit = {}): AirSenseTrouble? {
        var trouble: AirSenseTrouble? = null
        val listener = launch {
            try {
                air.calls().collect { }
            } catch (e: AirSenseError) {
                trouble = e.trouble
            }
        }
        runCurrent()
        meanwhile()
        delay(3_000)
        listener.cancelAndJoin()
        return trouble
    }

    // --- who is heard ---

    @Test
    fun `a machine is heard whenever it calls, by its name or by what it offers`() = runTest {
        val near = near()
        val heard = heard {
            near.call()
            near.call(service = false)
            near.call(name = null)
        }
        assertEquals(listOf("ResMed 535441", "ResMed 535441", null), heard.map { it.name })
        assertEquals(listOf(near.machine.mac), heard.map { it.address }.distinct())
    }

    @Test
    fun `what isn't one of these machines isn't heard`() = runTest {
        val near = near()
        val scale = OmronInReach(PretendOmron(OmronModel.SCALE), backgroundScope)
        val heard = heard {
            for (name in listOf("ResMed", "Xiaomi Smart Band 10 5441", "ResMed AirMini", null)) near.call(name, service = false)
            scale.call()
        }
        assertEquals(emptyList<String?>(), heard.map { it.name })
    }

    /** With the screen off Android gives nothing to a search that doesn't say what it is for. */
    @Test
    fun `a search for the machine that is known says so to Android`() = runTest {
        val near = near()
        val other = near("23221999999", "C0:DE:52:99:99:99")
        val heard = heard("ResMed 535441") {
            assertEquals(listOf(2), searches().map { it.scanFilters().size })
            near.call()
            near.call(service = false)
            near.call(name = null)
            other.call(service = false)
        }
        assertEquals(3, heard.size)
        assertEquals(emptyList<AirSenseNear>(), heard { assertEquals("nobody knows yet what it is called", listOf(0), searches().map { it.scanFilters().size }) })
    }

    @Test
    fun `it connects to the machine that was heard, and to no other`() = runTest {
        val near = near()
        assertEquals(AirSenseTrouble.NOT_FOUND, try {
            air.connect(near.machine.mac).close()
            null
        } catch (e: AirSenseError) {
            e.trouble
        })
        assertEquals(0, near.links.size)
        heard { near.call() }
        air.connect(near.machine.mac).close()
        assertEquals(1, near.links.size)
    }

    // --- what stands in the way ---

    /** The machine calls nobody while the app of ResMed has it, so without this it would only seem to be away. */
    @Test
    fun `a machine that another app of the phone has is known to be held`() {
        val manager = shadowOf(application.getSystemService(BluetoothManager::class.java))
        fun has(name: String, state: Int) {
            val device = adapter.getRemoteDevice("C0:DE:52:00:00:%02X".format(++others))
            shadowOf(device).setName(name)
            shadowOf(device).setShouldThrowSecurityExceptions(true)
            manager.addDevice(BluetoothProfile.GATT, state, device)
        }
        assertFalse(air.isHeld())
        has("Xiaomi Smart Band 10 5441", BluetoothProfile.STATE_CONNECTED)
        has("ResMed 535441", BluetoothProfile.STATE_DISCONNECTED)
        assertFalse(air.isHeld())
        has("ResMed 535441", BluetoothProfile.STATE_CONNECTED)
        assertTrue(air.isHeld())
        shadowOf(application).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        assertFalse("nobody knows", air.isHeld())
    }

    @Test
    fun `whatever keeps the phone from searching is told`() = runTest {
        for (denied in listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)) {
            shadowOf(application).denyPermissions(denied)
            assertEquals(denied, AirSenseTrouble.NOT_ALLOWED, trouble())
            shadowOf(application).grantPermissions(denied)
        }
        assertNull(trouble())
        assertEquals(AirSenseTrouble.NO_SEARCH, trouble { searches().toList().forEach { it.scanCallback()!!.onScanFailed(6) } })
        assertEquals(AirSenseTrouble.BLUETOOTH_OFF, trouble { shadowOf(adapter).setEnabled(false) })
        assertEquals(AirSenseTrouble.BLUETOOTH_OFF, trouble())
    }

    @Test
    @Config(sdk = [30])
    fun `on Android 11 the search needs the location to be on`() = runTest {
        shadowOf(application.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        assertEquals(AirSenseTrouble.LOCATION_OFF, trouble())
    }
}
