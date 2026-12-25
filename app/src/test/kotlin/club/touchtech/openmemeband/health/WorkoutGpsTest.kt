package club.touchtech.openmemeband.health

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** The phone's GPS, turned on by whichever workout needs it. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class WorkoutGpsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val gps get() = shadowOf(context.getSystemService(LocationManager::class.java))
    private val found = mutableListOf<Double>()
    private var failures = 0

    @Before
    fun prepare() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        ShadowSystemClock.advanceBy(Duration.ofHours(1))
    }

    @After
    fun close() {
        Dispatchers.resetMain()
        WorkoutGps.users.value = emptySet()
    }

    private fun TestScope.location(context: Context = this@WorkoutGpsTest.context): WorkoutGps {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        return WorkoutGps(context, backgroundScope) { found += it.latitude }
    }

    private fun WorkoutGps.turnOn() = start { failures++ }

    private fun at(latitude: Double, secondsAgo: Long = 0, accuracy: Float? = null) = Location(LocationManager.GPS_PROVIDER).apply {
        this.latitude = latitude
        accuracy?.let { this.accuracy = it }
        time = System.currentTimeMillis() - secondsAgo * 1000
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
    }

    private fun move(latitude: Double, accuracy: Float? = null) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        gps.simulateLocation(at(latitude, accuracy = accuracy))
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `it tells every place until it is turned off`() = runTest {
        val location = location()
        assertFalse(location.stop())
        location.turnOn()
        runCurrent()
        assertTrue(location.on)
        move(1.0)
        move(2.0)
        assertTrue(location.stop())
        runCurrent()
        move(3.0)
        assertEquals(listOf(1.0, 2.0), found)
        assertFalse(location.on)
    }

    @Test
    fun `turned off before it was asked for, it stays off`() = runTest {
        val location = location()
        location.turnOn()
        location.stop()
        runCurrent()
        move(1.0)
        assertEquals(emptyList<Double>(), found)
    }

    @Test
    fun `where the phone has just been counts at once, and where it was before doesn't`() = runTest {
        gps.setLastKnownLocation(LocationManager.GPS_PROVIDER, at(1.0, secondsAgo = 11))
        location().turnOn()
        runCurrent()
        gps.setLastKnownLocation(LocationManager.GPS_PROVIDER, at(2.0, secondsAgo = 9))
        location().turnOn()
        runCurrent()
        assertEquals(listOf(2.0), found)
    }

    @Test
    fun `how good its signal is goes by the last place, for as long as that is recent`() = runTest {
        val location = location()
        assertEquals("nobody has turned it on", LiveWorkout.ACCURACY_UNKNOWN, location.signal())
        location.turnOn()
        runCurrent()
        assertEquals("it still searches", LiveWorkout.ACCURACY_UNKNOWN, location.signal())
        val signals = listOf(4f, 20f, 21f, 50f, 51f, null).associateWith { metres ->
            move(1.0, metres)
            location.signal()
        }
        val (low, medium, high) = listOf(LiveWorkout.ACCURACY_LOW, LiveWorkout.ACCURACY_MEDIUM, LiveWorkout.ACCURACY_HIGH)
        assertEquals(mapOf(4f to high, 20f to high, 21f to medium, 50f to medium, 51f to low, null to low), signals)
        move(1.0, 4f)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
        assertEquals(high, location.signal())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        assertEquals("no place for a while", low, location.signal())

        location.stop()
        assertEquals("off again", LiveWorkout.ACCURACY_UNKNOWN, location.signal())
        gps.setLastKnownLocation(LocationManager.GPS_PROVIDER, at(1.0, secondsAgo = 11))
        location.turnOn()
        runCurrent()
        assertEquals("what it found the time before says nothing", LiveWorkout.ACCURACY_UNKNOWN, location.signal())
        location.stop()
        gps.setLastKnownLocation(LocationManager.GPS_PROVIDER, at(1.0, secondsAgo = 9, accuracy = 30f))
        location.turnOn()
        runCurrent()
        assertEquals("unless it was a moment ago", medium, location.signal())
    }

    @Test
    fun `without permission it stays off`() = runTest {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val location = location()
        location.turnOn()
        assertFalse(location.on)
    }

    @Test
    fun `a phone that refuses leaves it off and says so`() = runTest {
        val broken = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? = if (name == LOCATION_SERVICE) null else super.getSystemService(name)
        }
        val location = location(broken)
        location.turnOn()
        assertTrue(location.on)
        runCurrent()
        assertFalse(location.on)
        assertEquals(1, failures)
    }

    @Test
    fun `two can have it on, and the end of one leaves it to the other`() = runTest {
        val (one, other) = List(2) { location() }
        one.turnOn()
        other.turnOn()
        runCurrent()
        one.stop()
        runCurrent()
        assertEquals(setOf(other), WorkoutGps.users.value)
        move(1.0)
        assertEquals(listOf(1.0), found)
    }
}
