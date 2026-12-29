package club.touchtech.openmemeband.features

import android.bluetooth.BluetoothClass
import android.content.Context
import club.touchtech.openmemeband.data.PairedDevices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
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
        address.value = "AA:BB:CC:DD:EE:02"
        model.value = "M9999"
        assertNull(support.known.value[BandSupport.SOS])
        assertNull(support.known.value[BandSupport.OWN_MENU])
        assertNull(support.known.value[BandSupport.PIN])
    }
}
