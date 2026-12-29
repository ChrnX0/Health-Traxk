package club.touchtech.openmemeband.airsense

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.ParcelUuid
import club.touchtech.openmemeband.data.BluetoothSearch
import club.touchtech.openmemeband.data.NoSearch
import club.touchtech.openmemeband.data.NoSearchException
import club.touchtech.openmemeband.protocol.airsense.AirSenseName
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch

/** The phone's own Bluetooth. */
internal class PhoneAirSenseAir(private val context: Context) : AirSenseAir {
    /** The ones that were heard, by address. Android knows from them which of the two kinds of address each one has. */
    private val heard = ConcurrentHashMap<String, BluetoothDevice>()

    override fun calls(name: String?): Flow<AirSenseNear> {
        // It may leave out either of the two.
        val filters = name?.let { listOf(ScanFilter.Builder().setServiceUuid(OFFERS).build(), ScanFilter.Builder().setDeviceName(it).build()) }
        return BluetoothSearch.calls(context, filters.orEmpty(), ::near).catch { throw (it as? NoSearchException)?.let(::told) ?: it }
    }

    private fun near(result: ScanResult): AirSenseNear? {
        val record = result.scanRecord ?: return null
        val name = record.deviceName?.ifBlank { null }
        if (OFFERS !in record.serviceUuids.orEmpty() && AirSenseName.numbers(name) == null) return null
        heard[result.device.address] = result.device
        return AirSenseNear(result.device.address, name)
    }

    @SuppressLint("MissingPermission") // A refusal is caught.
    override fun isHeld(): Boolean = try {
        // Of all the apps: this one has none open while it looks for one.
        context.getSystemService(BluetoothManager::class.java)?.getConnectedDevices(BluetoothProfile.GATT).orEmpty().any { AirSenseName.numbers(it.name) != null }
    } catch (_: SecurityException) {
        false
    }

    override suspend fun connect(address: String): AirSenseLink =
        GattAirSenseLink.to(heard[address] ?: throw AirSenseError(AirSenseTrouble.NOT_FOUND, "nobody heard it"), context)

    private fun told(e: NoSearchException) = AirSenseError(
        when (e.why) {
            NoSearch.BLUETOOTH_OFF -> AirSenseTrouble.BLUETOOTH_OFF
            NoSearch.NOT_ALLOWED -> AirSenseTrouble.NOT_ALLOWED
            NoSearch.LOCATION_OFF -> AirSenseTrouble.LOCATION_OFF
            NoSearch.REFUSED -> AirSenseTrouble.NO_SEARCH
        },
        e.message!!,
    )

    private companion object {
        val OFFERS = ParcelUuid(GattAirSenseLink.AIRSENSE)
    }
}
