package club.touchtech.openmemeband.omron

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.ParcelUuid
import club.touchtech.openmemeband.data.PairedDevices
import club.touchtech.openmemeband.protocol.omron.OmronCall
import club.touchtech.openmemeband.protocol.omron.OmronModel
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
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

    override fun calls(): Flow<OmronNear> = callbackFlow {
        ready()
        // Android has none while Bluetooth is off.
        val scanner = adapter?.bluetoothLeScanner ?: throw off()
        val search = object : ScanCallback() {
            override fun onScanResult(type: Int, result: ScanResult) {
                near(result)?.let(::trySend)
            }

            override fun onScanFailed(code: Int) {
                close(if (PairedDevices.isBluetoothOn(context)) OmronError(OmronTrouble.NO_SEARCH, "Android doesn't search, code $code") else off())
            }
        }
        // With no filter: the devices don't all call out the same thing, and a filter would hide the ones that nobody has described.
        try {
            scanner.startScan(null, SETTINGS, search)
        } catch (_: SecurityException) {
            throw refused()
        } catch (_: IllegalStateException) {
            throw off()
        }
        // Android says nothing to a search that was going on when Bluetooth goes off.
        launch {
            while (PairedDevices.isBluetoothOn(context)) delay(LOOK_MS)
            close(off())
        }
        awaitClose {
            // Either error means that the search is over already.
            try {
                scanner.stopScan(search)
            } catch (_: SecurityException) {
            } catch (_: IllegalStateException) {
            }
        }
    }

    override suspend fun connect(address: String, errand: OmronErrand, asking: (Boolean) -> Unit): OmronLink {
        val device = heard[address] ?: adapter?.getRemoteDevice(address) ?: throw off()
        // Android asks nothing about a device that it knows, and the device waits for no more than a few seconds.
        if (errand == OmronErrand.PAIR || device.bondState != BluetoothDevice.BOND_BONDED) askInFront()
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

    override fun waitFor(model: OmronModel, address: String) = Unit

    override fun stopWaiting(model: OmronModel) = Unit

    override val radio: Flow<Boolean> = emptyFlow()

    private fun ready() {
        if (!isAllowed(context)) throw refused()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && context.getSystemService(LocationManager::class.java)?.isLocationEnabled != true) {
            throw OmronError(OmronTrouble.LOCATION_OFF, "this Android searches only with the location on")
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

    private fun refused() = OmronError(OmronTrouble.NOT_ALLOWED, "Android doesn't let the app search")

    companion object {
        /** What the person has to allow. Until Android 11 whoever searches for Bluetooth devices could also find out where the phone is. */
        val permissions: List<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else listOf(Manifest.permission.ACCESS_FINE_LOCATION)

        fun isAllowed(context: Context): Boolean = permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

        /** What scales and blood pressure monitors of any maker call themselves: the services of blood pressure, body composition and weight. */
        private val MEASURES = listOf("1810", "181b", "181d").map { ParcelUuid.fromString("0000$it-0000-1000-8000-00805f9b34fb") }.toSet()

        /** Somebody is standing there and waiting, and it lasts a minute at the most. */
        private val SETTINGS = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()

        private const val LOOK_MS = 1_000L

        /** How long Android gets to begin a search, and to end it. */
        private const val SOON_MS = 1_000L
        private const val TICK_MS = 50L
    }
}
