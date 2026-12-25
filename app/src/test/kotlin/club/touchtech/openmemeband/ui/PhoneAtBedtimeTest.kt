package club.touchtech.openmemeband.ui

import android.app.KeyguardManager
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.PowerManager
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandBedtime.Companion.LOCKED
import club.touchtech.openmemeband.data.BandBedtime.Companion.OFF
import club.touchtech.openmemeband.data.BandBedtime.Companion.UNLOCKED
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.SensorBuilder
import org.robolectric.shadows.SensorEventBuilder

/** Someone lies in bed with the phone, and the band wants to know whether they use it before it takes them for asleep. */
class PhoneAtBedtimeTest : RealUse() {
    private val power by lazy { shadowOf(app.getSystemService(PowerManager::class.java)) }
    private val lock by lazy { shadowOf(app.getSystemService(KeyguardManager::class.java)) }
    private val sensors by lazy { shadowOf(app.getSystemService(SensorManager::class.java)) }
    private val accelerometer = SensorBuilder.newBuilder().setType(Sensor.TYPE_ACCELEROMETER).build()

    private fun screen(on: Boolean, locked: Boolean) {
        lock.setKeyguardLocked(locked)
        power.turnScreenOn(on)
        settle(60)
    }

    private fun toBed() {
        sensors.addSensor(accelerometer)
        useAtRest()
        screen(on = false, locked = true)
        band.bedtime.lieDown()
        assertTrue("the band wasn't told of the screen", await { band.bedtime.screens == listOf(OFF) })
    }

    /** The phone taken up and read: it is never as still in a hand as it is on a table. */
    private fun read() {
        screen(on = true, locked = true)
        assertTrue("${band.bedtime.screens}", await { band.bedtime.screens.last() == LOCKED })
        lock.setKeyguardLocked(false)
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        assertTrue("${band.bedtime.screens}", await { band.bedtime.screens.last() == UNLOCKED })
        goOnReading(1)
    }

    /** Whenever the phone moves the band finds its wearer awake, and has it followed again two minutes later. */
    private fun goOnReading(times: Int) {
        val before = band.bedtime.foundAwake
        assertTrue("the band thinks that the phone lies there: ${band.bedtime.traces}", await { sway(); band.bedtime.foundAwake >= before + times })
    }

    /** Naming the sensor here too would go through the listeners while the app, on its own thread, takes itself off the list or puts itself on it. */
    private fun sway() = listOf(30.0, 40.0).map(Math::toRadians).forEach { angle ->
        val pull = floatArrayOf(0f, (9.81 * Math.sin(angle)).toFloat(), (9.81 * Math.cos(angle)).toFloat())
        sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder(accelerometer, pull).build())
    }

    private fun report() = runBlocking { app.bandManager.featureReport() }.first { it.startsWith("Phone use at bedtime") }

    @Test
    fun `reading in bed isn't taken for sleep, and putting the phone down lets the night begin`() {
        toBed()
        read()
        goOnReading(3)
        assertFalse(band.bedtime.asleep)
        screen(on = false, locked = true)
        assertTrue("the band waits for a phone nobody uses", await { band.bedtime.asleep })
        assertEquals(OFF, band.bedtime.screens.last())
    }

    @Test
    fun `a phone taken up in the middle of the night shows that its owner is awake`() {
        toBed()
        assertTrue(await { band.bedtime.asleep })
        read()
        assertFalse(band.bedtime.asleep)
    }

    @Test
    fun `a phone left on the table with its screen on isn't in use`() {
        toBed()
        screen(on = true, locked = false)
        assertTrue("the night doesn't begin", await { band.bedtime.asleep })
        assertTrue("it said nothing of how it moved", await { band.bedtime.traces.size >= 2 })
        assertEquals(setOf(0), band.bedtime.traces.toSet())
        assertEquals(0, band.bedtime.foundAwake)
        assertTrue(report(), "on: true, band asked: 1, screen told: 2" in report() && report().endsWith("moved: 0"))
    }

    @Test
    fun `once awake, nobody follows the phone any more`() {
        toBed()
        screen(on = true, locked = false)
        assertTrue("the phone isn't followed", await { sensors.listeners.isNotEmpty() })
        band.bedtime.getUp()
        assertTrue("the phone is still followed", await { sensors.listeners.isEmpty() })
        val told = band.bedtime.screens.size
        screen(on = false, locked = true)
        screen(on = true, locked = false)
        settle(1_500)
        assertEquals(told, band.bedtime.screens.size)
    }

    @Test
    fun `the band comes back during the night and is told again`() {
        toBed()
        screen(on = true, locked = false)
        assertTrue(await { band.bedtime.screens.last() == UNLOCKED })
        val before = band.bedtime.screens.size
        band.carryAway()
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
        band.turnOn()
        connected()
        assertTrue("the band wasn't told again", await { band.bedtime.screens.size > before })
        assertEquals(UNLOCKED, band.bedtime.screens.last())
    }

    @Test
    fun `turned off in Controle, the band is left with a phone nobody uses`() {
        toBed()
        screen(on = true, locked = false)
        assertTrue("${band.bedtime.screens}", await { band.bedtime.screens.last() == UNLOCKED })
        tap("Controle")
        type("Buscar qualquer ajuste", "dormir")
        assertSees("Celular na hora de dormir")
        flip(switches().indexOfFirst { it.startsWith("Celular na hora de dormir") })
        assertTrue("the band wasn't told: ${report()}", await { band.bedtime.screens.last() == OFF })
        val told = band.bedtime.screens.size
        screen(on = false, locked = true)
        screen(on = true, locked = false)
        settle(1_500)
        assertEquals("it still tells the band", told, band.bedtime.screens.size)
        assertTrue("it still follows how the phone moves", sensors.listeners.isEmpty())
    }

    @Test
    fun `the seal goes once the band asks how the phone moves`() {
        useAtRest()
        tap("Controle")
        type("Buscar qualquer ajuste", "celular na hora de dormir")
        assertRow("Celular na hora de dormir", "em teste")
        sensors.addSensor(accelerometer)
        screen(on = true, locked = false)
        band.bedtime.lieDown()
        assertTrue("the seal is still there: ${row("Celular na hora de dormir")}", await { "em teste" !in row("Celular na hora de dormir") })
    }

    @Test
    fun `the page about sleep has the switch and the seal too`() {
        open()
        go(Route.SettingsSub(SettingsPage.SLEEP_TRACKING))
        assertSees("Celular na hora de dormir")
        assertSees("em teste")
        app.features.settingMemory.proved(PhoneSettings.PHONE_USE)
        assertGone("em teste")
        assertTrue("it isn't on by itself", app.features.state.value.phoneUseAtBedtime)
        flip(switches().indexOfFirst { it.startsWith("Celular na hora de dormir") })
        assertTrue("it is still on", await { !app.features.state.value.phoneUseAtBedtime })
    }

    /** What the rows with a switch say, from the top. */
    private fun switches(): List<String> = nodes().filter { it.config.contains(SemanticsProperties.ToggleableState) }.map(::words)
}
