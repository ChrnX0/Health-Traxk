package club.touchtech.openmemeband.omron

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import club.touchtech.openmemeband.data.PairedDevices
import club.touchtech.openmemeband.protocol.omron.OmronCall
import club.touchtech.openmemeband.protocol.omron.OmronModel
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The phone's own Bluetooth. It searches for whatever calls only while a page waits for a device, and with the screen on: Android gives nothing to a
 * search like that one while the screen is off. For one device that it knows, Android goes on listening with the app closed and the phone asleep.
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
        val known = try {
            device.bondState == BluetoothDevice.BOND_BONDED
        } catch (_: SecurityException) {
            throw refused()
        }
        // Android would ask whoever isn't there, and the device would wait for the answer. With Bluetooth off it says that it knows nobody.
        if (errand == OmronErrand.CALLED && !known) {
            throw if (PairedDevices.isBluetoothOn(context)) OmronError(OmronTrouble.ASKS, "the phone isn't paired with it any more") else off()
        }
        // Android asks nothing about a device that it knows, and the device waits for no more than a few seconds.
        if (errand == OmronErrand.PAIR || !known) askInFront()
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

    /** It is asked for by its address alone: whoever were left out later for what it says would wake the phone at each call, for nothing. */
    override fun waitFor(model: OmronModel, address: String) {
        // Android passes over a second search for one that it thinks is going on.
        stopWaiting(model)
        // It would say nothing about a search that isn't allowed, and hear nobody.
        ready()
        // Some phones go on searching with Bluetooth off, to know where they are, but nobody can connect to what they hear.
        val scanner = adapter?.bluetoothLeScanner?.takeIf { PairedDevices.isBluetoothOn(context) } ?: throw off()
        val code = try {
            scanner.startScan(listOf(ScanFilter.Builder().setDeviceAddress(address).build()), ALL_DAY, OmronWake.call(context, model))
        } catch (_: SecurityException) {
            throw refused()
        } catch (_: IllegalStateException) {
            throw off()
        } catch (e: RuntimeException) {
            throw OmronError(OmronTrouble.NO_SEARCH, "Android doesn't search, ${e.javaClass.simpleName}")
        }
        if (code != 0) throw OmronError(OmronTrouble.NO_SEARCH, "Android doesn't search, code $code")
    }

    override fun stopWaiting(model: OmronModel) {
        val call = OmronWake.lastCall(context, model) ?: return
        // With Bluetooth off, or not allowed any more, the search is over already.
        runCatching { adapter?.bluetoothLeScanner?.stopScan(call) }
        // Android begins a search a moment after it was asked to, and until then it has none to end. One that has nobody to tell it gives up by itself.
        call.cancel()
    }

    /** Who called, by the [news] that Android woke the app with. Null when nobody did. Throws an [OmronError] when Android gave the search up. */
    fun called(news: Intent): OmronNear? {
        val code = news.getIntExtra(BluetoothLeScanner.EXTRA_ERROR_CODE, 0)
        if (code != 0) throw OmronError(OmronTrouble.NO_SEARCH, "Android gave the search up, code $code")
        val result = IntentCompat.getParcelableArrayListExtra(news, BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT, ScanResult::class.java)?.lastOrNull() ?: return null
        val device = result.device
        heard[device.address] = device
        val record = result.scanRecord
        return OmronNear(device.address, record?.deviceName?.ifBlank { null }, record?.getManufacturerSpecificData(OmronCall.MAKER)?.let(OmronCall::of))
    }

    override val radio: Flow<Boolean> = callbackFlow {
        val changes = object : BroadcastReceiver() {
            // By what it tells, and not by how things stand: off and on again at once, and yet Android has forgotten what it listened for.
            override fun onReceive(context: Context, intent: Intent) {
                trySend(intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) == BluetoothAdapter.STATE_ON)
            }
        }
        send(PairedDevices.isBluetoothOn(context))
        // Bluetooth is a process of its own, and its news come from outside.
        ContextCompat.registerReceiver(context, changes, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        // It may have changed before anybody listened.
        send(PairedDevices.isBluetoothOn(context))
        awaitClose { context.unregisterReceiver(changes) }
    }.distinctUntilChanged()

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

        /** Whether a device can be listened for with the app closed. Until Android 11 that takes the phone's place at all times: too much for a scale. */
        val canWait: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        /** What scales and blood pressure monitors of any maker call themselves: the services of blood pressure, body composition and weight. */
        private val MEASURES = listOf("1810", "181b", "181d").map { ParcelUuid.fromString("0000$it-0000-1000-8000-00805f9b34fb") }.toSet()

        /** Somebody is standing there and waiting, and it lasts a minute at the most. */
        private val SETTINGS = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()

        /** Nobody waits, and it never ends: with the screen off Android then listens for half a second in each ten. */
        private val ALL_DAY = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()

        private const val LOOK_MS = 1_000L

        /** How long Android gets to begin a search, and to end it. */
        private const val SOON_MS = 1_000L
        private const val TICK_MS = 50L
    }
}
