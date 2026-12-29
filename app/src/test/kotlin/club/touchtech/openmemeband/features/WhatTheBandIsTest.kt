package club.touchtech.openmemeband.features

import android.bluetooth.BluetoothClass
import android.content.Context
import club.touchtech.openmemeband.data.PairedDevices
import java.io.IOException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What can be told about a band from its name, before it says anything itself. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class WhatTheBandIsTest {
    @Test
    fun `a Band 10 is known by its name`() {
        assertEquals("M2459", BandSupport.modelFromName("Xiaomi Smart Band 10 1A2B", noBand = false))
        assertEquals("M2459", BandSupport.modelFromName(null, noBand = true))
        assertNull(BandSupport.modelFromName("Xiaomi Smart Band 10 Pro", noBand = false))
        assertNull(BandSupport.modelFromName(null, noBand = false))
    }

    @Test
    fun `headphones aren't offered as a band`() {
        assertFalse(PairedDevices.mayBeBand("Fone da sala", BluetoothClass.Device.Major.AUDIO_VIDEO))
        assertTrue(PairedDevices.mayBeBand("Xiaomi Smart Band 10 1A2B", BluetoothClass.Device.Major.AUDIO_VIDEO))
        assertTrue(PairedDevices.mayBeBand("Relógio", BluetoothClass.Device.Major.WEARABLE))
        assertTrue(PairedDevices.mayBeBand(null, null))
    }

    @Test
    fun `a scale, a blood pressure monitor and a CPAP aren't offered as a band`() {
        for (name in listOf("BLEsmart_0001013AA0B1C2D3E4F5", "BLEsmart_00000116A0B1C2D3E4F5", "HEM-6232T", "VIVA", "HBF-702T", "ResMed 535441")) assertFalse(name, PairedDevices.mayBeBand(name, null))
    }

    @Test
    fun `another band doesn't inherit what a Band 10 never offers, nor what only it is known to have`() {
        val context: Context = RuntimeEnvironment.getApplication()
        val address = MutableStateFlow<String?>("AA:BB:CC:DD:EE:01")
        val model = MutableStateFlow<String?>("M2459B1")
        val support = BandSupport(context, CoroutineScope(Dispatchers.Unconfined), address, model)
        assertEquals(false, support.known.value[BandSupport.SOS])
        assertEquals(true, support.known.value[BandSupport.OWN_MENU])
        assertEquals(true, support.known.value[BandSupport.PIN])
        assertEquals(true, support.known.value[BandSupport.LIVE_NOTICES])
        address.value = "AA:BB:CC:DD:EE:02"
        model.value = "M9999"
        assertNull(support.known.value[BandSupport.SOS])
        assertNull(support.known.value[BandSupport.OWN_MENU])
        assertNull(support.known.value[BandSupport.PIN])
        assertNull(support.known.value[BandSupport.LIVE_NOTICES])
    }

    /** Before that it says the same as of a band that never answered, and what it has would be taken off it. */
    @Test
    fun `who has to know which band it is waits for the settings to be read`() = runTest {
        val address = MutableSharedFlow<String?>()
        val support = BandSupport(RuntimeEnvironment.getApplication(), backgroundScope, address, flowOf("M2459B1"))
        val known = async { support.bandRead(); support.known.value }
        runCurrent()
        assertFalse(known.isCompleted)
        address.emit("AA:BB:CC:DD:EE:01")
        assertEquals(true, known.await()[BandSupport.LIVE_NOTICES])
    }

    @Test
    fun `nor does it wait forever for a phone without a band`() = runTest {
        BandSupport(RuntimeEnvironment.getApplication(), backgroundScope, MutableStateFlow(null), MutableStateFlow(null)).bandRead()
    }

    /** What waits for it has notifications to bring to the wrist. */
    @Test
    fun `nor for settings that can't be read`() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob() + CoroutineExceptionHandler { _, _ -> })
        BandSupport(RuntimeEnvironment.getApplication(), scope, flow { throw IOException() }, flowOf(null)).bandRead()
    }
}
