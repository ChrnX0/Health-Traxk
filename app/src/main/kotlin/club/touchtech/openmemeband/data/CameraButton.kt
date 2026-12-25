package club.touchtech.openmemeband.data

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.ParcelUuid
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import club.touchtech.openmemeband.diagnostics.LogBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The button of the band's Camera app. The band is a Bluetooth remote for it by itself, with no setting and no message of ours: a touch
 * presses one of the phone's volume keys, and the camera app that is open takes the photo. What can be missing is the phone's side, because
 * Android 17 turns a remote away until the phone itself has connected to it once. See docs/protocol/spec-camera-remote.md.
 */
@SuppressLint("MissingPermission") // Without it Android throws, as it does for whatever else it doesn't let an app do.
internal object CameraButton {
    /** Kept with what the band has proven, once a touch of its button has arrived. */
    const val PROOF = "camera_button"

    /** What the band calls its Camera in its own list of apps. */
    const val BAND_APP = "com.xiaomi.miwear.remote_camera"

    /** The service that keyboards, mice and remotes offer over Bluetooth. */
    private val REMOTE = ParcelUuid.fromString("00001124-0000-1000-8000-00805f9b34fb")

    /** Whether an app may have the phone connect to the button. */
    @get:ChecksSdkIntAtLeast(api = 37)
    val canAsk: Boolean get() = Build.VERSION.SDK_INT >= 37

    /** The button of [band] among the phone's input devices, or null while Android hasn't taken it. Android tells no address there, only a name that begins with the band's. */
    fun inputDevice(context: Context, band: SavedBand): Int? {
        val name = (device(context, band)?.let { runCatching { it.name }.getOrNull() } ?: band.name)?.trim().orEmpty().ifEmpty { return null }
        val input = context.getSystemService(InputManager::class.java) ?: return null
        return input.inputDeviceIds.firstOrNull { id -> input.getInputDevice(id)?.name?.trim()?.startsWith(name) == true }
    }

    /** Whether Android has the button in the list that it keeps of what [band] offers. It connects to nothing that isn't there. */
    private fun known(device: BluetoothDevice) = REMOTE in device.uuids.orEmpty()

    /** Has Android ask the band again what it offers, when its list lacks the button. True when an answer is on its way. */
    fun lookFor(context: Context, band: SavedBand): Boolean = runCatching {
        device(context, band)?.let { !known(it) && it.fetchUuidsWithSdp() } == true
    }.getOrDefault(false)

    /**
     * Has the phone connect to the button, which has to be done once before it takes the band's own calls. The band has to be registered as
     * this app's ([CompanionLink]). True once Android has the button, false when it turned the app away or nothing came of it.
     */
    @RequiresApi(37)
    suspend fun ask(context: Context, band: SavedBand): Boolean {
        val device = device(context, band) ?: return false
        val answer = try {
            if (lookFor(context, band)) within(SEARCH_MS) { known(device) }
            withContext(Dispatchers.IO) { device.connect() }
        } catch (e: SecurityException) {
            LogBook.w("Android doesn't let the app ask for the camera button", e)
            return false
        }
        if (answer != BluetoothStatusCodes.SUCCESS) {
            LogBook.w("Android didn't ask for the camera button: $answer")
            return false
        }
        return within(CONNECT_MS) { inputDevice(context, band) != null }
            .also { came -> LogBook.i("Asked for the camera button: ${if (came) "Android has it" else "it didn't come"}") }
    }

    /** For the diagnosis. */
    fun report(context: Context, band: SavedBand): String {
        val taken = if (inputDevice(context, band) != null) "an input device of the phone" else "not an input device of the phone"
        val offered = runCatching { device(context, band)?.let(::known) }.getOrNull() == true
        return "Camera button: $taken, which ${if (offered) "knows" else "doesn't know"} that the band offers it"
    }

    private fun device(context: Context, band: SavedBand): BluetoothDevice? =
        runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(band.address) }.getOrNull()

    private suspend fun within(millis: Long, done: () -> Boolean): Boolean = withTimeoutOrNull(millis) {
        while (!done()) delay(LOOK_MS)
        true
    } == true

    /** How long the band may take to say what it offers. */
    private const val SEARCH_MS = 10_000L

    /** How long the button may take to come, once the phone asked for it. */
    private const val CONNECT_MS = 15_000L
    private const val LOOK_MS = 500L
}
