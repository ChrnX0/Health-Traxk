package club.touchtech.openmemeband.data

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

/** What stands in the way of a search. */
internal enum class NoSearch {
    BLUETOOTH_OFF,

    /** The person didn't let the app use Bluetooth. */
    NOT_ALLOWED,

    /** Until Android 11 a search for Bluetooth devices needs the phone's location to be on. */
    LOCATION_OFF,

    /** Android doesn't search now: too many searches in a short time, or its Bluetooth is in trouble. */
    REFUSED,
}

internal class NoSearchException(val why: NoSearch, message: String) : Exception(message)

/** The phone's search for Bluetooth devices that call out near it. */
@SuppressLint("MissingPermission") // Looked at before each search, and a refusal is caught.
internal object BluetoothSearch {
    /** What the person has to allow. Until Android 11 whoever searches for Bluetooth devices could also find out where the phone is. */
    val permissions: List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else listOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun isAllowed(context: Context): Boolean = permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /**
     * What [of] makes of each call, for as long as somebody collects this; null leaves it out. Android gives nothing to a search without [filters]
     * while the screen is off. Throws a [NoSearchException] when the phone can't search.
     */
    fun <T : Any> calls(context: Context, filters: List<ScanFilter> = emptyList(), of: (ScanResult) -> T?): Flow<T> = callbackFlow {
        ready(context)
        // Android has none while Bluetooth is off.
        val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner ?: throw off()
        val search = object : ScanCallback() {
            override fun onScanResult(type: Int, result: ScanResult) {
                of(result)?.let(::trySend)
            }

            override fun onScanFailed(code: Int) {
                close(if (PairedDevices.isBluetoothOn(context)) NoSearchException(NoSearch.REFUSED, "Android doesn't search, code $code") else off())
            }
        }
        try {
            scanner.startScan(filters.ifEmpty { null }, SETTINGS, search)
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

    /** Throws a [NoSearchException] when the phone can't search as things stand. */
    fun ready(context: Context) {
        if (!isAllowed(context)) throw refused()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && context.getSystemService(LocationManager::class.java)?.isLocationEnabled != true) {
            throw NoSearchException(NoSearch.LOCATION_OFF, "this Android searches only with the location on")
        }
    }

    private fun off() = NoSearchException(NoSearch.BLUETOOTH_OFF, "Bluetooth is off")

    private fun refused() = NoSearchException(NoSearch.NOT_ALLOWED, "Android doesn't let the app search")

    /** Nobody searches for longer than a minute here. */
    private val SETTINGS = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()

    private const val LOOK_MS = 1_000L
}
