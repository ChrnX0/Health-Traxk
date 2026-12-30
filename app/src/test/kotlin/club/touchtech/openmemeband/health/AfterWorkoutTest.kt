package club.touchtech.openmemeband.health

import android.content.Context
import android.os.SystemClock
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.ui.putStrength
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowSystemClock

/** The heart rate that is still heard once a workout is over. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class AfterWorkoutTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore

    /** Each time the band's general live stream was asked for (true) or let go. */
    private val wanted = mutableListOf<Boolean>()
    private val running = MutableStateFlow(false)

    @Before
    fun prepare() {
        context.deleteDatabase("health.db")
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    /** The time of day, in seconds since 1970. */
    private fun now() = 1_798_000_000L + SystemClock.elapsedRealtime() / 1000

    private fun TestScope.after() =
        AfterWorkout(context, backgroundScope, store, running, StandardTestDispatcher(testScheduler), ::now) { wanted += it }.also { runCurrent() }

    private fun AfterWorkout.hears(bpm: Int?) = onPulse(RealtimeStats(steps = 4_000, calories = 300, heartRate = bpm, standingHours = 3))

    /** [seconds] go by, in each of which the band tells the heart rate that [bpm] gives, or nothing. */
    private fun TestScope.pass(seconds: Int, after: AfterWorkout, bpm: (Int) -> Int? = { null }) = repeat(seconds) { second ->
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        bpm(second)?.let { after.hears(it) }
        advanceTimeBy(1_000)
        runCurrent()
    }

    /** What was kept, as seconds after [end] and heart rates. */
    private fun kept(end: Long = 0) = store.samples(0).map { (it.time - end).toInt() to it.hr }

    @Test
    fun `on a full phone what was heard waits for room`() = runTest {
        val after = after()
        val end = now()
        after.begin()
        val history = FullHistory(store).apply { fill() }
        pass(150, after) { 150 - it / 4 }
        assertEquals(emptyList<Pair<Int, Int?>>(), kept(end))
        history.makeRoom()
        Unsaved.tryAgain()
        runCurrent()
        assertEquals(List(150) { it + 1 to 150 - it / 4 }, kept(end))
        assertEquals("the pages hear of it", 1, store.changes.value)
    }

    @Test
    fun `the heart rate is heard for two and a half minutes after the end`() = runTest {
        val after = after()
        val end = now()
        after.begin()
        assertEquals(listOf(true), wanted)
        pass(149, after) { 150 - it / 4 }
        assertEquals("it isn't over yet", listOf(true), wanted)
        assertEquals("nothing is written in the middle of it", 0, store.changes.value)
        pass(1, after) { 90 }
        assertEquals(listOf(true, false), wanted)
        pass(30, after) { 88 }
        assertEquals("one for each second, from the first after the end on", List(149) { it + 1 to 150 - it / 4 } + (150 to 90), kept(end))
        assertEquals("an open page of it hears that there is more", 1, store.changes.value)
    }

    @Test
    fun `while something of it is only in memory, the app says it is busy`() = runTest {
        val after = after()
        assertFalse(after.busy)
        after.begin()
        val history = FullHistory(store).apply { fill() }
        pass(10, after) { 120 }
        assertTrue("being heard", after.busy)
        pass(150, after)
        assertTrue("waits for room", after.busy)
        history.makeRoom()
        Unsaved.tryAgain()
        runCurrent()
        assertFalse(after.busy)
    }

    @Test
    fun `nothing is heard of a day without workouts`() = runTest {
        val after = after()
        pass(200, after) { 70 }
        assertEquals(emptyList<Boolean>(), wanted)
        assertEquals(0, store.samples(0).size)
    }

    @Test
    fun `a band that tells only what changes is asked again when it goes quiet`() = runTest {
        val after = after()
        after.begin()
        pass(5, after)
        assertEquals(listOf(true), wanted)
        pass(1, after)
        assertEquals(listOf(true, true), wanted)
        pass(40, after) { if (it % 5 == 0) 140 - it else null }
        assertEquals("it speaks", 2, wanted.size)
        pass(20, after)
        assertEquals("and again for as long as it says nothing", listOf(true, true, true, true, true, true), wanted)
    }

    @Test
    fun `while the phone sleeps no timer runs, and each pulse that wakes it looks at the clock`() = runTest {
        val after = after()
        after.begin()
        repeat(170) {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            after.hears(150 - it / 3)
        }
        runCurrent()
        assertEquals(listOf(true, false), wanted)
        assertEquals(150, kept().size)
    }

    @Test
    fun `the phone stays awake for as long as this takes, and no longer`() = runTest {
        val after = after()
        after.begin()
        val lock = ShadowPowerManager.getLatestWakeLock()
        assertTrue(lock.isHeld)
        pass(100, after) { 120 - it / 10 }
        assertTrue(lock.isHeld)
        pass(50, after)
        assertFalse(lock.isHeld)
    }

    @Test
    fun `the next workout ends it, with what was heard until then`() = runTest {
        val after = after()
        after.begin()
        pass(130, after) { 150 - it / 4 }
        running.value = true
        runCurrent()
        assertEquals(listOf(true, false), wanted)
        assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld)
        pass(20, after) { 160 }
        assertEquals(130, kept().size)
        running.value = false
        after.begin()
        pass(150, after) { 170 - it / 4 }
        assertEquals("and that one has its own", 280, kept().size)
    }

    @Test
    fun `a heart rate that never moves is an old one said again, and tells of no fall`() = runTest {
        store.putStrength(now() - 600, seconds = 600)
        store.putSamples(now() - 600, List(600) { HealthStore.Sample(now() - 600 + it, 120 + it / 20, null, null) })
        val workout = store.workouts().single()
        val after = after()
        after.begin()
        pass(150, after) { 149 }
        assertEquals("what the band said is kept as it came", 150, kept().size)
        assertNull(store.falls(workout).after)
    }

    @Test
    fun `nought is no heart rate`() = runTest {
        val after = after()
        after.begin()
        pass(10, after) { 0 }
        assertEquals("the band is still measuring, and says so: it isn't quiet", listOf(true), wanted)
        pass(140, after) { if (it < 100) 140 - it / 2 else 0 }
        assertEquals(100, kept().size)
    }

    @Test
    fun `the report tells how closely it was heard, and never a value`() = runTest {
        val after = after()
        assertEquals("Heart rate after the last workout: none", after.report())
        after.begin()
        pass(12, after)
        pass(138, after) { if (it % 3 == 0) 141 - it / 9 else null }
        val told = after.report()
        assertEquals("Heart rate after the last workout: 46 in 150 s, first after 13 s, at most 13 s apart, the same number for 6 s at most, asked for 3 times", told)
        assertEquals("it outlives the app", told, after().report())
    }

    /** What the band is sent, from the hub that listens to it. */
    private val link = FakeBandLink()

    private fun TestScope.hub() = HealthHub(context, link, backgroundScope).also { runCurrent() }

    /** The page of a strength workout opens on the wrist. */
    private fun HealthHub.opens() = onBand(Incoming.Workout(WorkoutMessage.Open(STRENGTH, listOf(2), null)))

    private fun HealthHub.strength(status: Int) = onBand(Incoming.Workout(WorkoutMessage.Status(null, STRENGTH, status, emptyList())))

    /** Someone begins one there: it counts 3, 2, 1 before it starts. */
    private fun HealthHub.strength() {
        opens()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        strength(status = 0)
    }

    private fun TestScope.pass(seconds: Int, hub: HealthHub, bpm: (Int) -> Int? = { null }) = repeat(seconds) { second ->
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        bpm(second)?.let { hub.onBand(Incoming.Realtime(RealtimeStats(steps = 4_000, calories = 300, heartRate = it, standingHours = 3))) }
        advanceTimeBy(1_000)
        runCurrent()
    }

    /** How many heart rates the hub kept of what came after a workout. It writes them from a thread of its own, which can take a moment. */
    private fun HealthHub.kept(): Int {
        val patience = System.nanoTime() + 10_000_000_000
        while (store.samples(0).isEmpty() && System.nanoTime() < patience) Thread.sleep(10)
        return store.samples(0).size
    }

    private val on get() = link.count("8/45")
    private val off get() = link.count("8/46")

    @Test
    fun `the stream a workout needed goes on after its end without a break`() = runTest {
        val hub = hub()
        hub.strength()
        pass(60, hub) { 130 }
        assertEquals(1 to 0, on to off)
        hub.strength(status = 3)
        pass(149, hub) { 130 - it / 5 }
        assertEquals("never stopped, so never begun again", 0, off)
        pass(1, hub) { 99 }
        assertEquals(1, off)
    }

    @Test
    fun `a workout that told its own heart rate has the general stream asked for at its end`() = runTest {
        val hub = hub()
        hub.strength()
        repeat(60) {
            hub.onBand(Incoming.Workout(WorkoutMessage.Stats(heartRate = 140, calories = 57, steps = null, distanceM = null)))
            pass(1, hub)
        }
        assertEquals("it let go of the other one", 1 to 1, on to off)
        hub.strength(status = 3)
        assertEquals(2 to 1, on to off)
        pass(150, hub) { 140 - it / 5 }
        assertEquals(2 to 2, on to off)
    }

    @Test
    fun `the phone's own workout is followed after its end too`() = runTest {
        val hub = hub()
        hub.phone.begin(STRENGTH)
        hub.onBand(Incoming.Workout(WorkoutMessage.Answer(0)))
        repeat(60) {
            hub.onBand(Incoming.Workout(WorkoutMessage.Stats(heartRate = 128, calories = 57, steps = null, distanceM = null)))
            pass(1, hub)
        }
        val before = on
        hub.phone.finish()
        runCurrent()
        assertEquals(before + 1, on)
        pass(150, hub) { 128 - it / 5 }
        assertEquals(on, off)
    }

    @Test
    fun `a workout too short to keep leaves nothing to follow`() = runTest {
        val hub = hub()
        hub.phone.begin(STRENGTH)
        hub.onBand(Incoming.Workout(WorkoutMessage.Answer(0)))
        pass(5, hub)
        link.sent.clear()
        hub.phone.finish()
        pass(30, hub)
        assertEquals(0, on)
    }

    @Test
    fun `the band out of reach for a moment after the end costs only that moment`() = runTest {
        val hub = hub()
        hub.strength()
        pass(60, hub) { 130 }
        hub.strength(status = 3)
        pass(20, hub) { 130 - it / 2 }
        link.isReady = false
        hub.onDisconnected()
        pass(20, hub)
        link.isReady = true
        link.sent.clear()
        pass(6, hub)
        assertEquals("asked again without waiting for a screen or a sync", 1, on)
        pass(104, hub) { 118 - it / 8 }
        assertEquals(1, off)
        assertEquals(124, hub.kept())
    }

    @Test
    fun `out of reach nobody knows when a workout ended, so nothing is heard after it`() = runTest {
        val hub = hub()
        hub.strength()
        pass(60, hub) { 130 }
        link.isReady = false
        link.state.value = LinkState.Waiting(null, 0)
        hub.onDisconnected()
        pass(700, hub)
        link.isReady = true
        link.state.value = LinkState.Connected()
        hub.onBand(Incoming.Workout(WorkoutMessage.Running(null, paused = false, usesGps = null, byPhone = false)))
        link.sent.clear()
        pass(30, hub)
        assertEquals(0, on)
    }

    private companion object {
        /** Strength training, which has no route and no distance. */
        const val STRENGTH = 308
    }
}
