package club.touchtech.openmemeband.health

import android.Manifest
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.provider.Settings
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.activity.LiveRaw
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.features.Incoming
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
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

/** Lending the phone's GPS to a workout on the band. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PhoneGpsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()
    private lateinit var store: HealthStore
    private var finished = 0

    @Before
    fun prepare() {
        context.getSharedPreferences("phone_gps", Context.MODE_PRIVATE).edit().clear().commit()
        context.deleteDatabase("health.db")
        store = HealthStore(context)
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    @After
    fun close() {
        Dispatchers.resetMain()
        PhoneLocation.users.value = emptySet()
        store.close()
    }

    private var process: Job? = null

    /** Whether the app's service says that the location is on. */
    private val sharing get() = PhoneLocation.users.value.isNotEmpty()

    private fun TestScope.gps(zones: (Int) -> List<Int>? = { null }): PhoneGps {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val life = Job(backgroundScope.coroutineContext[Job]).also { process = it }
        return PhoneGps(context, link, backgroundScope + life, store, dispatcher, zones) { finished++ }
    }

    /** Android closes the app, without a word to it, and it opens again [away] seconds later. */
    private fun TestScope.closedAndOpened(away: Int, zones: (Int) -> List<Int>? = { null }): PhoneGps {
        process?.cancel()
        val locations = context.getSystemService(LocationManager::class.java)
        shadowOf(locations).requestLocationUpdateListeners.forEach(locations::removeUpdates)
        PhoneLocation.users.value = emptySet()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(away.toLong()))
        return gps(zones).apply { start() }
    }

    private fun open(sport: Int = OUTDOOR_RUN) = Incoming.Workout(WorkoutMessage.Open(sport, listOf(1, 2), null))

    private fun status(status: Int) = Incoming.Workout(WorkoutMessage.Status(null, OUTDOOR_RUN, status, emptyList()))

    private val stats = Incoming.Workout(WorkoutMessage.Stats(heartRate = 120, calories = 10, steps = 100, distanceM = 80))

    private fun yes(accuracy: Int = LiveWorkout.ACCURACY_HIGH) = LiveWorkout.openReply(LiveWorkout.CODE_OK, 2, accuracy)

    /** Moves the coroutines and the phone's clock together, with stats from the band every second if [talking]. */
    private fun TestScope.pass(seconds: Int, gps: PhoneGps, talking: Boolean = false) = repeat(seconds) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        if (talking) gps.onBand(stats)
        advanceTimeBy(1_000)
        runCurrent()
    }

    /** [seconds]: GPS time. [elapsed]: the phone's own clock, which Android spaces the updates by. */
    private fun fix(seconds: Long, elapsed: Long = seconds) {
        val location = Location(LocationManager.GPS_PROVIDER).apply {
            latitude = -23.5
            longitude = -46.6
            accuracy = 5f
            time = seconds * 1000
            elapsedRealtimeNanos = elapsed * 1_000_000_000
        }
        shadowOf(context.getSystemService(LocationManager::class.java)).simulateLocation(location)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `an outdoor workout gets a yes within seconds even without a fix`() = runTest {
        val gps = gps()
        gps.onBand(open())
        pass(3, gps)
        assertEquals(0, link.sent.size)
        pass(1, gps)
        assertArrayEquals(yes(), link.sent.single())
        assertTrue(sharing)
        gps.onBand(open())
        assertEquals("the band repeats itself until it hears back", 2, link.count("8/30"))
    }

    @Test
    fun `fixes go to the band, one per second of GPS time`() = runTest {
        val gps = gps()
        gps.onBand(open())
        runCurrent()
        fix(1_700_000_000)
        assertEquals("the first fix answers the band", listOf("8/30", "8/48"), link.commands)
        fix(1_700_000_001)
        fix(1_700_000_001, elapsed = 1_700_000_003)
        assertEquals(2, link.count("8/48"))
        assertEquals(2, gps.state.value.fixes)
    }

    @Test
    fun `an indoor workout never gets the location`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        pass(10, gps)
        assertArrayEquals(yes(LiveWorkout.ACCURACY_LOW), link.sent.single())
        assertFalse(gps.state.value.active)
        assertFalse(sharing)
    }

    @Test
    fun `the location somebody else turned on is not this one's to turn off`() = runTest {
        val gps = gps()
        val other = PhoneLocation(context, backgroundScope) {}
        other.start {}
        gps.onDisconnected()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(3))
        runCurrent()
        assertTrue(sharing)
        gps.onBand(open())
        assertTrue(gps.state.value.active)
        gps.onBand(status(3))
        assertTrue("on for the other", sharing)
        other.stop()
        assertFalse(sharing)
    }

    @Test
    fun `turned off, the band hears no and gets no location`() = runTest {
        val gps = gps()
        gps.setEnabled(false)
        gps.onBand(open())
        pass(10, gps)
        assertArrayEquals(LiveWorkout.openReply(LiveWorkout.CODE_NO_PERMISSION, 2, LiveWorkout.ACCURACY_UNKNOWN), link.sent.single())
        assertFalse(sharing)
    }

    @Test
    fun `the end of the workout stops the GPS and then fetches its files`() = runTest {
        val gps = gps()
        gps.onBand(open())
        pass(5, gps, talking = true)
        gps.onBand(status(3))
        runCurrent()
        assertFalse(gps.state.value.active)
        assertFalse(sharing)
        assertEquals(0, finished)
        pass(5, gps)
        assertEquals(1, finished)
        gps.onBand(stats)
        assertFalse("late stats don't start it again", gps.state.value.active)
    }

    @Test
    fun `a workout cut by a dropped link goes on after reconnecting`() = runTest {
        val gps = gps()
        gps.onBand(open())
        pass(5, gps, talking = true)
        gps.onDisconnected()
        assertFalse(sharing)
        link.sent.clear()
        gps.onBand(stats)
        runCurrent()
        assertTrue(gps.state.value.active)
        assertTrue(sharing)
        fix(1_700_000_100)
        assertEquals("already answered before the drop", listOf("8/48"), link.commands)
    }

    @Test
    fun `a start said again once the link is back is the same outdoor workout asking for the GPS`() = runTest {
        val gps = gps()
        gps.onBand(open())
        pass(5, gps)
        gps.onBand(status(0))
        val start = gps.state.value.startedAt
        beats(60, gps, 145)
        gps.onDisconnected()
        pass(120, gps)
        link.sent.clear()
        gps.onBand(status(0))
        runCurrent()
        with(gps.state.value) {
            assertTrue(running)
            assertEquals("its time goes on", start, startedAt)
            assertEquals("and what it had counted is still there", 145, session?.averageHeartRate)
            assertEquals(null, lostAt)
        }
        fix(1_700_000_100)
        assertEquals("the band gets the phone's location again", listOf("8/48"), link.commands)
    }

    @Test
    fun `a workout begun on the wrist after the link came back is another one`() = runTest {
        val gps = gps()
        gps.onBand(open())
        gps.onBand(status(0))
        val start = gps.state.value.startedAt
        gps.onDisconnected()
        pass(120, gps)
        // Any workout asks for the GPS before it begins.
        gps.onBand(open())
        gps.onBand(status(0))
        assertEquals(start!! + 120_000, gps.state.value.startedAt)
    }

    @Test
    fun `a dropped link doesn't look like the end, not even for a moment`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        val seen = mutableListOf<PhoneGps.State>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { gps.state.collect { seen += it } }
        gps.onDisconnected()
        assertTrue("$seen", seen.all { it.running || it.lostAt != null })
        assertFalse(gps.state.value.running)
    }

    @Test
    fun `a band that goes quiet for a minute ends it`() = runTest {
        val gps = gps()
        gps.onBand(open())
        pass(90, gps, talking = true)
        assertTrue(gps.state.value.active)
        pass(75, gps)
        assertFalse(gps.state.value.active)
        assertEquals(1, finished)
    }

    @Test
    fun `an outdoor workout that never begins lets the GPS go after a minute`() = runTest {
        val gps = gps()
        gps.onBand(open())
        pass(75, gps)
        assertFalse(gps.state.value.active)
        assertFalse(gps.state.value.running)
    }

    @Test
    fun `an outdoor workout that began keeps the GPS though it sends no numbers`() = runTest {
        val gps = gps()
        gps.onBand(open())
        gps.onBand(status(0))
        pass(180, gps)
        assertTrue(gps.state.value.active)
        gps.onBand(status(3))
        assertFalse(gps.state.value.active)
    }

    @Test
    fun `numbers that come back after a silent minute bring the workout and its GPS back`() = runTest {
        val gps = gps()
        gps.onBand(open())
        gps.onBand(status(0))
        val start = gps.state.value.startedAt
        pass(5, gps, talking = true)
        pass(75, gps)
        assertFalse(gps.state.value.running)
        gps.onBand(stats)
        runCurrent()
        with(gps.state.value) {
            assertTrue(running)
            assertTrue(active)
            assertEquals(start, startedAt)
            assertEquals(OUTDOOR_RUN, sport)
        }
    }

    @Test
    fun `a workout that began unheard shows once its numbers come`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(3))
        gps.onBand(stats)
        assertFalse("that one was still on its way", gps.state.value.running)
        gps.onDisconnected()
        pass(1_200, gps)
        gps.onBand(stats)
        with(gps.state.value) {
            assertTrue(running)
            assertEquals("nobody knows which", null, sport)
            assertEquals("nor since when", null, startedAt)
            assertEquals(120, heartRate)
        }
    }

    @Test
    fun `the end of a pause shows a workout that began unheard`() = runTest {
        val gps = gps()
        gps.onBand(status(1))
        assertTrue(gps.state.value.pausedAt != null)
        pass(30, gps)
        gps.onBand(status(2))
        with(gps.state.value) {
            assertTrue(running)
            assertEquals(OUTDOOR_RUN, sport)
            assertEquals(null, startedAt)
            assertEquals(null, pausedAt)
        }
    }

    @Test
    fun `a file doesn't end a workout whose numbers still come`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        pass(5, gps, talking = true)
        val now = System.currentTimeMillis() / 1000
        store.putWorkout(HealthStore.Workout(now, now + 5, 0, INDOOR, 0, 5, null, 3, null, null, null, null, null, null, null, null, null, null), "f")
        gps.onSynced()
        assertTrue(gps.state.value.running)
        pass(80, gps)
        assertFalse(gps.state.value.running)
    }

    @Test
    fun `a file that still grows doesn't end a workout without numbers`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        val start = System.currentTimeMillis() / 1000
        pass(300, gps)
        store.putWorkout(HealthStore.Workout(start, start + 290, 0, INDOOR, 0, 290, null, 3, null, null, null, null, null, null, null, null, null, null), "f")
        gps.onSynced()
        assertTrue(gps.state.value.running)
        pass(180, gps)
        gps.onSynced()
        assertFalse("it grew no more, so it ended minutes ago", gps.state.value.running)
    }

    @Test
    fun `back in contact, a workout known to send no pulse asks for it at once`() = runTest {
        val asked = mutableListOf<Boolean>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val gps = PhoneGps(context, link, backgroundScope, store, dispatcher, { null }, { asked += it }) { finished++ }
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        pass(20, gps)
        gps.onDisconnected()
        assertEquals(listOf(true, false), asked)
        pass(30, gps)
        gps.onSynced(reconnected = true)
        assertEquals(listOf(true, false, true), asked)
        pass(20, gps)
        assertEquals("and not again right after", 3, asked.size)
    }

    @Test
    fun `a long pause keeps the workout and its GPS`() = runTest {
        val gps = gps()
        gps.onBand(open())
        gps.onBand(status(0))
        pass(5, gps, talking = true)
        gps.onBand(status(1))
        pass(180, gps)
        assertTrue(gps.state.value.running)
        gps.onBand(status(2))
        pass(30, gps)
        assertTrue("the band gets a minute to speak up", gps.state.value.active)
        pass(10, gps, talking = true)
        assertTrue(gps.state.value.active)
        gps.onBand(status(1))
        pass(2 * 3_600 + 20, gps)
        assertFalse("nobody pauses that long: the end was missed", gps.state.value.active)
        assertEquals(1, finished)
    }

    @Test
    fun `an indoor workout shows as running until it ends`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        val start = gps.state.value.startedAt
        pass(5, gps, talking = true)
        gps.onBand(open(sport = INDOOR))
        with(gps.state.value) {
            assertTrue(running)
            assertFalse(active)
            assertEquals("the band repeating itself doesn't restart the time", start, startedAt)
            assertEquals(120, heartRate)
            assertEquals(10, kcal)
        }
        gps.onBand(status(3))
        assertFalse(gps.state.value.running)
    }

    @Test
    fun `time paused is left out`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        val start = gps.state.value.startedAt!!
        gps.onBand(status(1))
        pass(90, gps)
        assertTrue("a pause is quiet but not the end", gps.state.value.running)
        gps.onBand(status(2))
        assertEquals(start + 90_000, gps.state.value.startedAt)
        assertEquals(null, gps.state.value.pausedAt)
    }

    @Test
    fun `an indoor workout that goes quiet or loses the link stops showing`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        pass(5, gps, talking = true)
        gps.onDisconnected()
        assertFalse(gps.state.value.running)
        gps.onBand(stats)
        assertTrue("its stats say it still runs", gps.state.value.running)
        pass(80, gps)
        assertFalse(gps.state.value.running)
    }

    @Test
    fun `a pause cut by a dropped link leaves the time unknown`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        gps.onBand(status(1))
        pass(90, gps)
        gps.onDisconnected()
        pass(30, gps)
        gps.onBand(stats)
        assertTrue(gps.state.value.running)
        assertEquals("when it went on wasn't heard", null, gps.state.value.startedAt)
    }

    private fun beat(hr: Int) = Incoming.Workout(WorkoutMessage.Stats(heartRate = hr, calories = null, steps = null, distanceM = null))

    /** One reading a second. */
    private fun TestScope.beats(seconds: Int, gps: PhoneGps, hr: Int) = repeat(seconds) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        gps.onBand(beat(hr))
    }

    @Test
    fun `a running workout counts its zones, average and highest`() = runTest {
        val gps = gps(zones = { sport -> ZONES.takeIf { sport == INDOOR } })
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        assertEquals("nothing before the band's first numbers", null, gps.state.value.session)
        beats(60, gps, 125)
        beats(60, gps, 145)
        with(gps.state.value.session!!) {
            assertEquals(3, zone)
            assertEquals(145, maxHeartRate)
            assertTrue("$averageHeartRate", averageHeartRate!! in 134..136)
            assertEquals(119, zoneSeconds.sum())
        }
        gps.onBand(open(sport = INDOOR))
        assertEquals("the band repeating itself keeps the count", 145, gps.state.value.session?.maxHeartRate)
        gps.onBand(status(3))
        gps.onBand(open(sport = INDOOR))
        assertEquals("another workout starts clean", null, gps.state.value.session)
    }

    @Test
    fun `a pause adds no zone time`() = runTest {
        val gps = gps(zones = { ZONES })
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        beats(30, gps, 125)
        val before = gps.state.value.session!!.zoneSeconds.sum()
        gps.onBand(status(1))
        beats(5, gps, 125)
        gps.onBand(status(2))
        beats(1, gps, 125)
        assertEquals(before, gps.state.value.session!!.zoneSeconds.sum())
    }

    @Test
    fun `the report names unconfirmed fields and never their values`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(Incoming.Workout(WorkoutMessage.Stats(120, 10, 100, 80, LiveRaw(impact = 98_765, fields = setOf(9)))))
        val text = gps.report().joinToString()
        assertTrue(text, "beyond 1-4: [9]" in text)
        assertFalse(text, "98765" in text)
    }

    private fun pulse(bpm: Int?) = RealtimeStats(steps = 4_000, calories = 300, heartRate = bpm, standingHours = 3)

    @Test
    fun `a workout without numbers of its own counts zones from the live pulse`() = runTest {
        val gps = gps(zones = { ZONES })
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        repeat(61) {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            gps.onPulse(pulse(145))
        }
        with(gps.state.value) {
            assertEquals(145, heartRate)
            assertEquals(60, session!!.zoneSeconds[2])
            assertEquals("the day's calories are not the workout's", null, kcal)
        }
        gps.onPulse(pulse(null))
        assertEquals("still measuring isn't a reading", 145, gps.state.value.heartRate)
    }

    @Test
    fun `the workout's own pulse comes first`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(stats)
        gps.onPulse(pulse(90))
        assertEquals(120, gps.state.value.heartRate)
        pass(10, gps)
        gps.onBand(Incoming.Workout(WorkoutMessage.Stats(heartRate = null, calories = 12, steps = null, distanceM = null)))
        gps.onPulse(pulse(91))
        assertEquals("its messages bring none any more", 91, gps.state.value.heartRate)
        assertEquals(12, gps.state.value.kcal)
    }

    @Test
    fun `a workout that never sends numbers outlives a pause and a dropped link`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        val start = gps.state.value.startedAt
        gps.onBand(status(1))
        pass(30, gps)
        gps.onBand(status(2))
        pass(120, gps)
        assertTrue(gps.state.value.running)
        gps.onDisconnected()
        assertFalse(gps.state.value.running)
        pass(60, gps)
        gps.onSynced(reconnected = true)
        with(gps.state.value) {
            assertTrue("no file of it, so it goes on", running)
            assertEquals(null, lostAt)
            assertEquals(start!! + 30_000, startedAt)
        }
        gps.onBand(status(3))
        assertFalse(gps.state.value.running)
    }

    @Test
    fun `a file of the workout means its end was missed`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        gps.onDisconnected()
        val now = System.currentTimeMillis() / 1000
        store.putWorkout(HealthStore.Workout(now, now + 5, 0, INDOOR, 0, 5, null, 3, null, null, null, null, null, null, null, null, null, null), "f")
        gps.onSynced(reconnected = true)
        assertFalse(gps.state.value.running)
        assertEquals(null, gps.state.value.lostAt)
    }

    /** Out of reach for longer than the app waits, it is forgotten. A pause brings it back, but since when it runs nobody knows. */
    @Test
    fun `a workout heard of only halfway ends with its file too`() = runTest {
        val gps = gps()
        gps.onBand(status(1))
        assertTrue(gps.state.value.running)
        gps.onDisconnected()
        pass(30, gps)
        val now = System.currentTimeMillis() / 1000
        store.putWorkout(HealthStore.Workout(now - 2_400, now + 5, 0, OUTDOOR_RUN, 0, 2_400, null, 3, null, null, null, null, null, null, null, null, null, null), "f")
        gps.onSynced(reconnected = true)
        assertFalse(gps.state.value.running)
        assertEquals(null, gps.state.value.lostAt)
    }

    @Test
    fun `the file of the workout before doesn't end the one begun right after it`() = runTest {
        val gps = gps()
        val now = System.currentTimeMillis() / 1000
        store.putWorkout(HealthStore.Workout(now - 40, now - 5, 0, INDOOR, 0, 35, null, 3, null, null, null, null, null, null, null, null, null, null), "f")
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        gps.onDisconnected()
        pass(30, gps)
        gps.onSynced(reconnected = true)
        assertTrue(gps.state.value.running)
    }

    @Test
    fun `a pause heard after reconnecting says it still runs`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(0))
        gps.onDisconnected()
        pass(30, gps)
        gps.onBand(status(1))
        assertTrue(gps.state.value.running)
        gps.onDisconnected()
        gps.onBand(status(3))
        assertFalse(gps.state.value.running)
        assertEquals("the end was heard", null, gps.state.value.lostAt)
    }

    @Test
    fun `a workout goes on after Android closes the app`() = runTest {
        val before = gps()
        before.onBand(open(sport = INDOOR))
        before.onBand(status(0))
        val start = before.state.value.startedAt
        pass(600, before)
        val gps = closedAndOpened(away = 60)
        with(gps.state.value) {
            assertFalse("the band hasn't spoken yet", running)
            assertTrue("$this", lostAt != null)
            assertEquals(INDOOR, sport)
            assertEquals(start, startedAt)
        }
        gps.onSynced(reconnected = true)
        assertTrue("no file of it, so it goes on", gps.state.value.running)
        assertEquals(start, gps.state.value.startedAt)
        gps.onBand(status(3))
        assertEquals("once it ended there is nothing to bring back", PhoneGps.State(), closedAndOpened(away = 5).state.value)
    }

    @Test
    fun `what a workout had counted is still there after the app was closed`() = runTest {
        val before = gps(zones = { ZONES })
        before.onBand(open(sport = INDOOR))
        before.onBand(status(0))
        val start = before.state.value.startedAt
        beats(90, before, 165)
        val gps = closedAndOpened(away = 20, zones = { ZONES })
        beats(90, gps, 125)
        with(gps.state.value) {
            assertEquals(start, startedAt)
            assertEquals("the highest came before", 165, session!!.maxHeartRate)
            assertTrue("$session", session.averageHeartRate!! in 140..150)
            assertTrue("$session", session.zoneSeconds[3] in 60..90 && session.zoneSeconds[1] in 88..90)
        }
    }

    @Test
    fun `an outdoor workout gets the GPS again after the app was closed`() = runTest {
        val before = gps()
        before.onBand(open())
        pass(5, before, talking = true)
        val gps = closedAndOpened(away = 20)
        link.sent.clear()
        gps.onBand(stats)
        runCurrent()
        assertTrue(gps.state.value.active)
        assertTrue(sharing)
        fix(1_700_000_200)
        assertEquals("the band had our yes already", listOf("8/48"), link.commands)
    }

    @Test
    fun `a workout paused when the app was closed is still paused`() = runTest {
        val before = gps()
        before.onBand(open(sport = INDOOR))
        before.onBand(status(0))
        val start = before.state.value.startedAt!!
        pass(60, before)
        before.onBand(status(1))
        pass(30, before)
        val gps = closedAndOpened(away = 30)
        gps.onSynced(reconnected = true)
        assertTrue(gps.state.value.pausedAt != null)
        gps.onBand(status(2))
        assertEquals("the pause is left out", start + 60_000, gps.state.value.startedAt)
        assertEquals(null, gps.state.value.pausedAt)
    }

    @Test
    fun `a workout that ended while the app was closed doesn't come back`() = runTest {
        val before = gps()
        before.onBand(open(sport = INDOOR))
        before.onBand(status(0))
        val gps = closedAndOpened(away = 60)
        val now = System.currentTimeMillis() / 1000
        store.putWorkout(HealthStore.Workout(now, now + 5, 0, INDOOR, 0, 5, null, 3, null, null, null, null, null, null, null, null, null, null), "f")
        gps.onSynced(reconnected = true)
        assertFalse(gps.state.value.running)
        assertEquals(null, gps.state.value.lostAt)
    }

    @Test
    fun `closed for too long, or by the phone restarting, nothing says it is the same workout`() = runTest {
        fun train() = gps().run {
            onBand(open(sport = INDOOR))
            onBand(status(0))
        }
        train()
        assertEquals(PhoneGps.State(), closedAndOpened(away = 11 * 60).state.value)
        train()
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 7)
        assertEquals(PhoneGps.State(), closedAndOpened(away = 60).state.value)
    }

    @Test
    fun `the report says what each stream brought and never a value`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        repeat(3) { gps.onPulse(pulse(143)) }
        gps.onBand(status(3))
        val text = gps.report().joinToString()
        assertTrue(text, "0 of 8/50 (0 with a pulse, 0 with calories), 3 pulses of 8/47, no word of its start" in text)
        assertFalse(text, "143" in text)
    }

    @Test
    fun `the report says when the app was closed in the middle`() = runTest {
        val before = gps()
        before.onBand(open(sport = INDOOR))
        before.onBand(status(0))
        val gps = closedAndOpened(away = 20)
        gps.onSynced(reconnected = true)
        repeat(2) { gps.onPulse(pulse(143)) }
        gps.onBand(status(3))
        val text = gps.report().joinToString()
        assertTrue(text, "2 pulses of 8/47, its start said, not counted from its start" in text)
    }

    private companion object {
        val ZONES = listOf(100, 120, 140, 160, 180)
        const val OUTDOOR_RUN = 1
        const val INDOOR = 3
    }
}
