package club.touchtech.openmemeband.features

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Looper
import android.os.PowerManager
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.features.PhoneUse
import club.touchtech.openmemeband.protocol.features.PhoneUse.Ask
import club.touchtech.openmemeband.protocol.features.PhoneUse.Screen
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.SensorBuilder
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowPowerManager

/** The band asks about the phone at bedtime, and the phone answers from its real screen, lock and accelerometer. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PhoneUseAnswersTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val power get() = shadowOf(context.getSystemService(PowerManager::class.java))
    private val lock get() = shadowOf(context.getSystemService(KeyguardManager::class.java))
    private val sensors get() = shadowOf(context.getSystemService(SensorManager::class.java))
    private val accelerometer = SensorBuilder.newBuilder().setType(Sensor.TYPE_ACCELEROMETER).build()
    private val on = MutableStateFlow(true)
    private val band = FakeBandLink()
    private var proofs = 0
    private lateinit var phone: PhoneUseAnswers

    @Before
    fun asleepOnTheTable() {
        sensors.addSensor(accelerometer)
        lock.setKeyguardLocked(true)
        power.turnScreenOn(false)
        ShadowPowerManager.clearWakeLocks()
    }

    private fun TestScope.start() {
        phone = PhoneUseAnswers(context, band, backgroundScope) { proofs++ }
        phone.start(on)
        runCurrent()
    }

    private fun android(says: String) {
        context.sendBroadcast(Intent(says))
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** The side button. Android itself says that the screen came on or went off. */
    private fun comesOn(locked: Boolean = true) {
        lock.setKeyguardLocked(locked)
        power.turnScreenOn(true)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun isUnlocked() {
        lock.setKeyguardLocked(false)
        android(says = Intent.ACTION_USER_PRESENT)
    }

    private fun goesOff() {
        lock.setKeyguardLocked(true)
        power.turnScreenOn(false)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** What gravity does to a phone tilted by so many degrees. */
    private fun tilts(vararg degrees: Int) = degrees.forEach {
        val angle = Math.toRadians(it.toDouble())
        val felt = floatArrayOf(0f, (9.81 * Math.sin(angle)).toFloat(), (9.81 * Math.cos(angle)).toFloat())
        sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder(accelerometer, felt).build(), accelerometer)
    }

    private fun answers(vararg expected: ByteArray) {
        assertEquals(expected.map { it.toHexString() }, band.sent.map { it.toHexString() })
        band.sent.clear()
    }

    private fun state(screen: Screen) = PhoneUse.state(screen)
    private fun moved(times: Int) = PhoneUse.trace(times)

    private val listening get() = shadowOf(context).registeredReceivers.any { it.intentFilter.hasAction(Intent.ACTION_USER_PRESENT) }

    @Test
    fun `until the band asks, nothing is watched and nothing is said`() = runTest {
        start()
        comesOn()
        isUnlocked()
        goesOff()
        answers()
        assertFalse(listening)
    }

    @Test
    fun `asked, it says how the screen is at once`() = runTest {
        start()
        phone.onBand(Ask.WATCH)
        answers(state(Screen.OFF))
        phone.onBand(Ask.STOP_WATCHING)
        comesOn()
        phone.onBand(Ask.WATCH)
        answers(state(Screen.LOCKED))
        phone.onBand(Ask.STOP_WATCHING)
        isUnlocked()
        phone.onBand(Ask.WATCH)
        answers(state(Screen.UNLOCKED))
    }

    @Test
    fun `from then on each change of the screen is said once`() = runTest {
        start()
        phone.onBand(Ask.WATCH)
        band.sent.clear()
        comesOn()
        answers(state(Screen.LOCKED))
        isUnlocked()
        answers(state(Screen.UNLOCKED))
        android(says = Intent.ACTION_SCREEN_ON)
        answers()
        goesOff()
        answers(state(Screen.OFF))
    }

    @Test
    fun `a screen that comes on without a lock is in use already`() = runTest {
        start()
        phone.onBand(Ask.WATCH)
        band.sent.clear()
        comesOn(locked = false)
        isUnlocked()
        answers(state(Screen.UNLOCKED))
    }

    @Test
    fun `the phone says that someone is there before it says that the lock is open`() = runTest {
        start()
        phone.onBand(Ask.WATCH)
        comesOn()
        band.sent.clear()
        android(says = Intent.ACTION_USER_PRESENT)
        answers(state(Screen.UNLOCKED))
    }

    /** Robolectric hands a broadcast to every receiver. A phone keeps the unlock, announced by the lock screen's own app, from one that isn't exported. */
    @Test
    fun `it is open to what the lock screen announces`() = runTest {
        start()
        phone.onBand(Ask.WATCH)
        val ear = shadowOf(context).registeredReceivers.single { it.intentFilter.hasAction(Intent.ACTION_USER_PRESENT) }
        assertTrue(ear.flags and Context.RECEIVER_EXPORTED != 0)
    }

    @Test
    fun `once the band sees its wearer awake nothing more is said`() = runTest {
        start()
        phone.onBand(Ask.WATCH)
        comesOn()
        band.sent.clear()
        phone.onBand(Ask.STOP_WATCHING)
        assertFalse(listening)
        isUnlocked()
        goesOff()
        answers()
    }

    @Test
    fun `asked how the phone moves, it counts until the band wants the answer`() = runTest {
        start()
        comesOn(locked = false)
        phone.onBand(Ask.WATCH)
        band.sent.clear()
        phone.onBand(Ask.TRACE)
        tilts(40, 45, 41)
        answers()
        phone.onBand(Ask.FINISH_TRACE)
        answers(moved(2))
        assertTrue("the sensor rests", sensors.listeners.isEmpty())
        phone.onBand(Ask.FINISH_TRACE)
        answers()
    }

    @Test
    fun `a phone at rest didn't move, and one without the sensor neither`() = runTest {
        start()
        comesOn(locked = false)
        phone.onBand(Ask.WATCH)
        band.sent.clear()
        phone.onBand(Ask.TRACE)
        tilts(65, 65, 65)
        phone.onBand(Ask.FINISH_TRACE)
        answers(moved(0))
        sensors.removeSensor(accelerometer)
        phone.onBand(Ask.TRACE)
        phone.onBand(Ask.FINISH_TRACE)
        answers(moved(0))
    }

    @Test
    fun `it goes on counting after the screen goes off`() = runTest {
        start()
        comesOn(locked = false)
        phone.onBand(Ask.WATCH)
        phone.onBand(Ask.TRACE)
        band.sent.clear()
        tilts(40)
        goesOff()
        tilts(10)
        phone.onBand(Ask.FINISH_TRACE)
        answers(state(Screen.OFF), moved(1))
    }

    @Test
    fun `asked again before it answered, it answers and starts over`() = runTest {
        start()
        comesOn(locked = false)
        phone.onBand(Ask.WATCH)
        band.sent.clear()
        phone.onBand(Ask.TRACE)
        tilts(40, 45)
        phone.onBand(Ask.TRACE)
        answers(moved(1))
        tilts(45, 45)
        phone.onBand(Ask.FINISH_TRACE)
        answers(moved(0))
    }

    @Test
    fun `a band that never wants the answer gets it anyway, and the sensor rests`() = runTest {
        start()
        comesOn(locked = false)
        phone.onBand(Ask.WATCH)
        band.sent.clear()
        phone.onBand(Ask.TRACE)
        tilts(40, 45)
        // The band wants it after one minute.
        advanceTimeBy(90_000)
        answers()
        advanceTimeBy(300_000)
        answers(moved(1))
        assertTrue(sensors.listeners.isEmpty())
    }

    @Test
    fun `asked how the phone moves while it isn't watched, it stays quiet`() = runTest {
        start()
        phone.onBand(Ask.TRACE)
        phone.onBand(Ask.FINISH_TRACE)
        answers()
        assertTrue(sensors.listeners.isEmpty())
    }

    @Test
    fun `out of reach it stops, and the band asks again when it is back`() = runTest {
        start()
        comesOn(locked = false)
        phone.onBand(Ask.WATCH)
        phone.onBand(Ask.TRACE)
        band.sent.clear()
        phone.onDisconnected()
        assertFalse(listening)
        assertTrue(sensors.listeners.isEmpty())
        goesOff()
        answers()
        phone.onBand(Ask.WATCH)
        answers(state(Screen.OFF))
    }

    @Test
    fun `turned off in the app, it answers nothing`() = runTest {
        on.value = false
        start()
        phone.onBand(Ask.WATCH)
        comesOn(locked = false)
        phone.onBand(Ask.TRACE)
        phone.onBand(Ask.FINISH_TRACE)
        answers()
        assertFalse(listening)
    }

    @Test
    fun `turned off while the band wants to know, its last word is a screen that is off`() = runTest {
        start()
        comesOn(locked = false)
        phone.onBand(Ask.WATCH)
        phone.onBand(Ask.TRACE)
        band.sent.clear()
        on.value = false
        runCurrent()
        answers(state(Screen.OFF))
        assertFalse(listening)
        assertTrue(sensors.listeners.isEmpty())
    }

    @Test
    fun `turned on while the band wants to know, it says how the screen is`() = runTest {
        on.value = false
        start()
        phone.onBand(Ask.WATCH)
        comesOn(locked = false)
        on.value = true
        runCurrent()
        answers(state(Screen.UNLOCKED))
        phone.onBand(Ask.STOP_WATCHING)
        on.value = false
        runCurrent()
        on.value = true
        runCurrent()
        answers()
    }

    @Test
    fun `the phone stays awake until what it said has left`() = runTest {
        start()
        phone.onBand(Ask.WATCH)
        comesOn(locked = false)
        ShadowPowerManager.clearWakeLocks()
        goesOff()
        assertTrue(ShadowPowerManager.getLatestWakeLock()?.isHeld == true)
        ShadowPowerManager.clearWakeLocks()
        android(says = Intent.ACTION_SCREEN_OFF)
        assertNull("nothing was said", ShadowPowerManager.getLatestWakeLock())
    }

    @Test
    fun `a band that asks how the phone moves understood what was said of the screen`() = runTest {
        start()
        phone.onBand(Ask.WATCH)
        comesOn(locked = false)
        assertEquals(0, proofs)
        phone.onBand(Ask.TRACE)
        phone.onBand(Ask.FINISH_TRACE)
        phone.onBand(Ask.TRACE)
        assertEquals(1, proofs)
    }

    @Test
    fun `the diagnostic counts the questions and the answers`() = runTest {
        start()
        phone.onBand(Ask.WATCH)
        comesOn(locked = false)
        phone.onBand(Ask.TRACE)
        tilts(40, 45)
        phone.onBand(Ask.FINISH_TRACE)
        phone.onBand(Ask.TRACE)
        phone.onBand(Ask.FINISH_TRACE)
        assertEquals(listOf("Phone use at bedtime: on: true, band asked: 1, screen told: 2, movement asked: 2, moved: 1"), phone.report())
    }
}
