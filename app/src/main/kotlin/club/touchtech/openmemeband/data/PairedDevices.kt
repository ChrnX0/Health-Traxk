package club.touchtech.openmemeband.data

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RequiresPermission
import club.touchtech.openmemeband.protocol.airsense.AirSenseName
import club.touchtech.openmemeband.protocol.omron.OmronModel

data class PairedDevice(val address: String, val name: String?) {
    /** The band advertises as "Xiaomi Smart Band 10 XXXX". */
    val isMiBand10: Boolean get() = name?.startsWith(MI_BAND_10_PREFIX) == true

    private companion object {
        const val MI_BAND_10_PREFIX = "Xiaomi Smart Band 10"
    }
}

/** Reads the phone's bonded Bluetooth devices, which is how we find a band paired by another app. */
object PairedDevices {

    fun hasPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun isBluetoothOn(context: Context): Boolean =
        context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

    /** Headphones, phones, computers and car kits say what they are, and none of them is the band. A scale or a CPAP only has its name to tell it. */
    internal fun mayBeBand(name: String?, majorClass: Int?): Boolean =
        PairedDevice("", name).isMiBand10 || majorClass !in NOT_BANDS && !isOmron(name) && AirSenseName.numbers(name) == null

    private fun isOmron(name: String?): Boolean = name != null && (OmronModel.named(name) != null || OmronModel.isAnother(name))

    private val NOT_BANDS = setOf(
        BluetoothClass.Device.Major.AUDIO_VIDEO,
        BluetoothClass.Device.Major.PHONE,
        BluetoothClass.Device.Major.COMPUTER,
        BluetoothClass.Device.Major.NETWORKING,
        BluetoothClass.Device.Major.IMAGING,
        BluetoothClass.Device.Major.TOY,
    )

    /** Mi Band 10s first, then what else could be a band, by name. Empty if Bluetooth is off. */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun list(context: Context): List<PairedDevice> {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        return adapter.bondedDevices.orEmpty()
            .filter { mayBeBand(it.name, it.bluetoothClass?.majorDeviceClass) }
            .map { PairedDevice(it.address, it.name) }
            .sortedWith(compareByDescending<PairedDevice> { it.isMiBand10 }.thenBy { it.name ?: "" })
    }
}
