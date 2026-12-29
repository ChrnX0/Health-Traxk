package club.touchtech.openmemeband.omron

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.ParcelUuid
import club.touchtech.openmemeband.data.BluetoothSearch
import club.touchtech.openmemeband.data.NoSearch
import club.touchtech.openmemeband.data.NoSearchException
import club.touchtech.openmemeband.protocol.omron.OmronCall
import club.touchtech.openmemeband.protocol.omron.OmronModel
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The phone's own Bluetooth. It searches only while a page waits for a device, and with the screen on: Android gives nothing to a search like
 * this one while the screen is off.
 */
@SuppressLint("MissingPermission") // Looked at before each search, and a refusal is caught.
internal class PhoneOmronAir(private val context: Context) : OmronAir {
    private val adapter: BluetoothAdapter? get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    /** The ones that were heard, by address. Android knows from them which of the two kinds of address each one has. */
    private val heard = ConcurrentHashMap<String, BluetoothDevice>()

    // With no filter: the devices don't all call out the same thing, and a filter would hide the ones that nobody has described.
    override fun calls(): Flow<OmronNear> = BluetoothSearch.calls(context, of = ::near).catch { throw (it as? NoSearchException)?.let(::told) ?: it }

    override suspend fun connect(address: String, pairs: Boolean, asking: (Boolean) -> Unit): OmronLink {
        val device = heard[address] ?: adapter?.getRemoteDevice(address) ?: throw off()
        // Android asks nothing about a device that it knows, and the device waits for no more than a few seconds.
        if (pairs || device.bondState != BluetoothDevice.BOND_BONDED) askInFront()
        return GattOmronLink.to(device, context, asking)
    }

    /**
     * Has Android open its question about the pairing in front of the app. It puts it among the notifications, where it ends after half a minute,
     * unless somebody looked for devices in the last one. So this begins to look for some, and stops: Android's documents want that search over
     * before anybody connects. Not left in the middle, or it would go on for twelve seconds.
     */
    private suspend fun askInFront() = withContext(NonCancellable) {
        val adapter = adapter ?: return@withContext
        try {
            if (!adapter.startDiscovery()) return@withContext
            withTimeoutOrNull(SOON_MS) { while (!adapter.isDiscovering) delay(TICK_MS) }
            adapter.cancelDiscovery()
            withTimeoutOrNull(SOON_MS) { while (adapter.isDiscovering) delay(TICK_MS) }
        } catch (_: SecurityException) {
            // The connection tells it, if it needs that too.
        }
    }

    /** Null for what isn't Omron's. */
    private fun near(result: ScanResult): OmronNear? {
        val record = result.scanRecord ?: return null
        val said = record.getManufacturerSpecificData(OmronCall.MAKER)
        val measures = said != null || record.serviceUuids.orEmpty().any { it in MEASURES }
        // Android may know a name that the device doesn't call out, but it isn't asked about everything that calls in the house.
        val name = (record.deviceName ?: if (measures) result.device.name else null)?.ifBlank { null }
        if (said == null && (name == null || OmronModel.named(name) == null && !OmronModel.isAnother(name))) return null
        heard[result.device.address] = result.device
        return OmronNear(result.device.address, name, said?.let(OmronCall::of))
    }

    private fun off() = OmronError(OmronTrouble.BLUETOOTH_OFF, "Bluetooth is off")

    private fun told(e: NoSearchException) = OmronError(
        when (e.why) {
            NoSearch.BLUETOOTH_OFF -> OmronTrouble.BLUETOOTH_OFF
            NoSearch.NOT_ALLOWED -> OmronTrouble.NOT_ALLOWED
            NoSearch.LOCATION_OFF -> OmronTrouble.LOCATION_OFF
            NoSearch.REFUSED -> OmronTrouble.NO_SEARCH
        },
        e.message!!,
    )

    private companion object {
        /** What scales and blood pressure monitors of any maker call themselves: the services of blood pressure, body composition and weight. */
        val MEASURES = listOf("1810", "181b", "181d").map { ParcelUuid.fromString("0000$it-0000-1000-8000-00805f9b34fb") }.toSet()

        /** How long Android gets to begin a search, and to end it. */
        const val SOON_MS = 1_000L
        const val TICK_MS = 50L
    }
}
