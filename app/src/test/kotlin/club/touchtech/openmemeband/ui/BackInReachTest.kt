package club.touchtech.openmemeband.ui

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.os.SystemClock
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The band was left behind for so long that the app looks for it only once in a while. */
class BackInReachTest : RealUse() {
    private fun nextTryIn() = (app.bandManager.link.value as? LinkState.Waiting)?.retryAtMillis?.minus(System.currentTimeMillis()) ?: 0

    @Test
    fun `with the phone in hand nobody waits for the next try`() {
        use()
        leave()
        band.carryAway()
        assertTrue("${app.bandManager.log.value.takeLast(8)}", await { nextTryIn() > 45_000 })
        band.turnOn()
        connectedSoonAfter { app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON)) }
    }

    /** Much sooner than the app would have looked again by itself. */
    private fun connectedSoonAfter(event: () -> Unit) {
        val since = SystemClock.elapsedRealtime()
        event()
        connected()
        val took = SystemClock.elapsedRealtime() - since
        assertTrue("$took ms", took < 20_000)
    }

    /** One more try, and how long the app waits for the one after it. */
    private fun waitAfterAnotherTry(): Long {
        fun next() = (app.bandManager.link.value as? LinkState.Waiting)?.retryAtMillis
        assertTrue("${app.bandManager.link.value}", await { next() != null })
        val before = next()
        app.bandManager.nudge()
        assertTrue("${app.bandManager.link.value}", await { next().let { it != null && it != before } })
        return nextTryIn()
    }

    @Test
    fun `with the app open the tries stay close together`() {
        use()
        band.carryAway()
        val open = List(6) { waitAfterAnotherTry() / 1000 }
        assertTrue("$open s", open.all { it <= 30 })
        leave()
        val inThePocket = waitAfterAnotherTry() / 1000
        assertTrue("$inThePocket s", inThePocket > 200)
    }

    private fun bluetooth(on: Boolean) {
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(on)
        val state = if (on) BluetoothAdapter.STATE_ON else BluetoothAdapter.STATE_OFF
        app.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, state))
    }

    /** "Reconnects by itself" isn't true any more, and the next try was minutes away. */
    @Test
    fun `Bluetooth turned off while the band is away is told at once`() {
        use()
        leave()
        band.carryAway()
        repeat(5) { waitAfterAnotherTry() }
        assertTrue("${nextTryIn()} ms", nextTryIn() > 200_000)
        assertTrue("${shade()}", shade().any { it.startsWith("Pulseira fora de alcance") })
        bluetooth(on = false)
        val told = await { shade().any { it.startsWith("Bluetooth desligado") } }
        assertTrue("${shade()}", told)
        band.turnOn()
        connectedSoonAfter { bluetooth(on = true) }
    }

    @Test
    fun `a tab first opened with the band out of reach has the lists it sent before`() {
        use()
        val read = await {
            app.features.run { listOf(alarms.book, schedule.tasks, schedule.clocks, files.faces, files.apps).all { it.value != null } }
        }
        assertTrue("the lists weren't read", read)
        band.carryAway()
        val away = await { !app.bandManager.connection.isReady }
        assertTrue("the band is still in reach", away)
        tap("Controle")
        assertRow("Alarmes", "06:30")
        assertRow("Mostradores e apps", "Clássico")
        tap("O que ela leva")
        assertRow("Tarefas", "1 pendente")
        assertRow("Relógios mundiais", "Lisboa")
    }

    /** The log keeps its last 200 lines, those of the tests before included. */
    @Test
    fun `what is sent as the band leaves is told from what was sent before`() {
        use()
        repeat(200) { LogBook.i("Sent the same") }
        asItLeaves("the same") { app.bandManager.connection.send(DeviceSettings.request(SettingKind.GOAL_ALERT), "the same") }
    }
}
