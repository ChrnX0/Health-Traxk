package club.touchtech.openmemeband.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** Bluetooth is turned on and off over the open app, which stays in front and isn't told of any return. */
class BluetoothFromTheShadeTest : RealApp() {
    private fun bluetooth(on: Boolean) {
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(on)
        val state = if (on) BluetoothAdapter.STATE_ON else BluetoothAdapter.STATE_OFF
        app.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, state))
    }

    @Test
    fun `the page where the band is chosen looks for it as soon as it can`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        bluetooth(on = false)
        open()
        go(Route.Setup)
        assertSees("Ative o Bluetooth para localizar a pulseira.")
        bluetooth(on = true)
        assertGone("Ative o Bluetooth para localizar a pulseira.")
        assertSees("Nenhum dispositivo pareado")
        bluetooth(on = false)
        assertSees("Ative o Bluetooth para localizar a pulseira.")
    }
}
