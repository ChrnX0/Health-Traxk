package club.touchtech.openmemeband.health

import android.Manifest
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.Unsaved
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

    /** What was told of each workout that ended, or was given up as lost, and how often it was said that one goes on. */
    private val ends = mutableListOf<PhoneGps.Ended>()
    private var goings = 0

    /** How often the files of one that ended were to be fetched. */
    private val finished get() = ends.count { it.lostAt == null }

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
        WorkoutGps.users.value = emptySet()
        store.close()
    }

    private var process: Job? = null

    /** Each time the band's general live stream was asked for (true) or let go. */
    private val general = mutableListOf<Boolean>()

    /** Whether the app's service says that the location is on. */
    private val sharing get() = WorkoutGps.users.value.isNotEmpty()

    private fun TestScope.gps(zones: (Int) -> List<Int>? = { null }): PhoneGps {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val life = Job(backgroundScope.coroutineContext[Job]).also { process = it }
        return PhoneGps(context, link, backgroundScope + life, store, dispatcher, zones, { general += it }, onGoesOn = { goings++ }) { ends += it }
    }

    /** Android closes the app, without a word to it, and it opens again [away] seconds later. */
    private fun TestScope.closedAndOpened(away: Int, zones: (Int) -> List<Int>? = { null }): PhoneGps {
        process?.cancel()
        val locations = context.getSystemService(LocationManager::class.java)
        shadowOf(locations).requestLocationUpdateListeners.forEach(locations::removeUpdates)
        WorkoutGps.users.value = emptySet()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(away.toLong()))
        return gps(zones).apply { start() }
    }

    private fun open(sport: Int = OUTDOOR_RUN) = Incoming.Workout(WorkoutMessage.Open(sport, listOf(1, 2), null))

    private fun status(status: Int, sport: Int = OUTDOOR_RUN) = Incoming.Workout(WorkoutMessage.Status(null, sport, status, emptyList()))

    /** One begins on the wrist: its page asks for the phone's location, the screen counts 3, 2, 1, and the band says the start. */
    private fun TestScope.begins(gps: PhoneGps, sport: Int = OUTDOOR_RUN) {
        gps.onBand(open(sport))
        pass(COUNT_DOWN_S, gps)
        gps.onBand(status(0, sport))
    }

    /** A page that is open asks every five seconds, for as long as the screen of the band is lit. */
    private fun TestScope.asks(gps: PhoneGps, sport: Int, times: Int) = repeat(times) {
        pass(5, gps)
        gps.onBand(open(sport))
    }

    private val stats = Incoming.Workout(WorkoutMessage.Stats(heartRate = 120, calories = 10, steps = 100, distanceM = 80))

    private fun yes(accuracy: Int = LiveWorkout.ACCURACY_HIGH) = LiveWorkout.openReply(LiveWorkout.CODE_OK, 2, accuracy)

    /** How good the phone's signal was said to be, in the answers to the band's questions (8/30) and with the places (8/48). */
    private fun answers() = link.sent.map(::Message).filter { it.int(2) == 30 }.map { it.message(10)!!.message(26)!!.int(3) }

    private fun places() = link.sent.map(::Message).filter { it.int(2) == 48 }.map { it.message(10)!!.message(40)!!.int(1) }

    /** Moves the coroutines and the phone's clock together, with stats from the band every second if [talking]. */
    private fun TestScope.pass(seconds: Int, gps: PhoneGps, talking: Boolean = false) = repeat(seconds) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        if (talking) gps.onBand(stats)
        advanceTimeBy(1_000)
        runCurrent()
    }

    /** [seconds]: GPS time. [elapsed]: the phone's own clock, which Android spaces the updates by. */
    private fun fix(seconds: Long, elapsed: Long = seconds, accuracy: Float? = 5f) {
        val location = Location(LocationManager.GPS_PROVIDER).apply {
            latitude = -23.5
            longitude = -46.6
            accuracy?.let { this.accuracy = it }
            time = seconds * 1000
            elapsedRealtimeNanos = elapsed * 1_000_000_000
        }
        shadowOf(context.getSystemService(LocationManager::class.java)).simulateLocation(location)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `an outdoor workout gets a yes within seconds, which says when no place is found yet`() = runTest {
        val gps = gps()
        gps.onBand(open())
        pass(3, gps)
        assertEquals(0, link.sent.size)
        pass(1, gps)
        // Told of any signal at all, the wrist would shake and show it.
        assertArrayEquals(yes(LiveWorkout.ACCURACY_UNKNOWN), link.sent.single())
        assertTrue(sharing)
        asks(gps, OUTDOOR_RUN, times = 3)
        assertEquals("asked again, it answers again", List(4) { LiveWorkout.ACCURACY_UNKNOWN }, answers())
    }

    @Test
    fun `the band hears of the first place at once, also after it was told that there was none`() = runTest {
        val gps = gps()
        gps.onBand(open())
        pass(4, gps)
        link.sent.clear()
        fix(1_700_000_000)
        assertEquals(listOf("8/30", "8/48"), link.commands)
        assertArrayEquals(yes(), link.sent.first())
        fix(1_700_000_001)
        assertEquals("once is enough", listOf("8/30", "8/48", "8/48"), link.commands)
    }

    @Test
    fun `each time that the band asks, it hears how good the phone's signal is by then`() = runTest {
        val gps = gps()
        begins(gps)
        fix(1_700_000_000, accuracy = 40f)
        asks(gps, OUTDOOR_RUN, times = 3)
        val (low, medium, high) = listOf(LiveWorkout.ACCURACY_LOW, LiveWorkout.ACCURACY_MEDIUM, LiveWorkout.ACCURACY_HIGH)
        assertEquals("the first is the oldest, and the last comes when no place has for 15 s", listOf(medium, medium, medium, low), answers())
        fix(1_700_000_020)
        fix(1_700_000_021, accuracy = 60f)
        fix(1_700_000_022, accuracy = null)
        assertEquals("each place says it too", listOf(medium, high, low, low), places())
        assertEquals("and needs no other answer", 4, answers().size)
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
        begins(gps, INDOOR)
        pass(10, gps)
        assertArrayEquals(yes(LiveWorkout.ACCURACY_LOW), link.sent.single())
        assertFalse(gps.state.value.active)
        assertFalse(sharing)
    }

    @Test
    fun `the location somebody else turned on is not this one's to turn off`() = runTest {
        val gps = gps()
        val other = WorkoutGps(context, backgroundScope) {}
        other.start {}
        gps.onDisconnected()
        gps.onBand(open(sport = INDOOR))
        gps.onBand(status(3))
        pass(6, gps)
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
        begins(gps)
        pass(5, gps, talking = true)
        gps.onBand(status(3))
        runCurrent()
        assertFalse(gps.state.value.active)
        assertFalse(sharing)
        assertEquals(1, finished)
        gps.onBand(stats)
        assertFalse("late stats don't start it again", gps.state.value.active)
    }

    @Test
    fun `a workout cut by a dropped link goes on after reconnecting`() = runTest {
        val gps = gps()
        begins(gps)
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
        begins(gps)
        val start = gps.state.value.startedAt
        gps.onDisconnected()
        pass(120, gps)
        // Any workout asks for the GPS before it begins.
        begins(gps)
        assertEquals(start!! + (120 + COUNT_DOWN_S) * 1000, gps.state.value.startedAt)
    }

    @Test
    fun `a dropped link doesn't look like the end, not even for a moment`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        val seen = mutableListOf<PhoneGps.State>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { gps.state.collect { seen += it } }
        gps.onDisconnected()
        assertTrue("$seen", seen.all { it.running || it.lostAt != null })
        assertFalse(gps.state.value.running)
    }

    /** Carried away, the band falls silent at once. The phone finds out up to a minute and a half later. */
    @Test
    fun `out of reach begins with the band's last word, not when the phone finds out`() = runTest {
        for (after in listOf(8, 50, 90)) {
            val before = gps()
            before.onBand(open(sport = INDOOR))
            before.onBand(status(0))
            pass(20, before, talking = true)
            val last = SystemClock.elapsedRealtime().also { link.heardAt = it }
            pass(after, before)
            before.onDisconnected()
            assertEquals("found out $after s after it", last, before.state.value.lostAt)
            assertEquals("nor does it move when the app is closed meanwhile", last, closedAndOpened(away = 60).state.value.lostAt)
            link.heardAt = null
        }
    }

    @Test
    fun `a band that says nothing at all has ended nothing`() = runTest {
        for (sport in listOf(INDOOR, OUTDOOR_RUN)) {
            val gps = gps()
            gps.onBand(open(sport))
            gps.onBand(status(0))
            pass(20, gps, talking = true)
            val last = SystemClock.elapsedRealtime().also { link.heardAt = it }
            pass(95, gps)
            assertTrue("it may only be out of reach: ${gps.state.value}", gps.state.value.running)
            assertEquals("no file of it is asked for", 0, finished)
            gps.onDisconnected()
            assertEquals(last, gps.state.value.lostAt)
        }
    }

    @Test
    fun `one that says everything but how the workout goes has ended it`() = runTest {
        for (sport in listOf(INDOOR, OUTDOOR_RUN)) {
            val gps = gps()
            ends.clear()
            gps.onBand(open(sport))
            gps.onBand(status(0))
            pass(20, gps, talking = true)
            repeat(80) {
                link.heardAt = SystemClock.elapsedRealtime()
                pass(1, gps)
            }
            assertFalse("${gps.state.value}", gps.state.value.running)
            assertEquals(null, gps.state.value.lostAt)
            assertEquals("its files are fetched, once", 1, finished)
        }
    }

    @Test
    fun `a band that goes quiet for a minute ends it`() = runTest {
        val gps = gps()
        begins(gps)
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
        begins(gps)
        pass(180, gps)
        assertTrue(gps.state.value.active)
        gps.onBand(status(3))
        assertFalse(gps.state.value.active)
    }

    @Test
    fun `numbers that come back after a silent minute bring the workout and its GPS back`() = runTest {
        val gps = gps()
        begins(gps)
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
        begins(gps, INDOOR)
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
    fun `numbers with no word of a start are of the sport that its page asked for`() = runTest {
        val gps = gps()
        gps.onBand(open())
        pass(COUNT_DOWN_S, gps)
        gps.onBand(stats)
        with(gps.state.value) {
            assertTrue(running)
            assertEquals(OUTDOOR_RUN, sport)
            assertEquals("since when, nobody said", null, startedAt)
            assertTrue("it keeps the location that the page had", active)
        }
        assertTrue(sharing)
        gps.onBand(status(3))
        assertFalse(sharing)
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

    /** What the band has going, as it says when asked (8/29). */
    private fun going(sport: Int?, paused: Boolean = false) = Incoming.Workout(WorkoutMessage.Running(sport, paused, usesGps = null, byPhone = false))

    @Test
    fun `asked, the band tells of a workout nobody heard of`() = runTest {
        val gps = gps()
        gps.onBand(going(INDOOR))
        with(gps.state.value) {
            assertTrue(running)
            assertEquals(INDOOR, sport)
            assertEquals("since when, it doesn't say", null, startedAt)
            assertEquals(null, pausedAt)
        }
        gps.onDisconnected()
        assertTrue("out of reach it is still known", gps.state.value.lostAt != null)
        gps.onBand(going(INDOOR))
        gps.onBand(status(3))
        assertFalse(gps.state.value.running)
        assertEquals(null, gps.state.value.lostAt)
    }

    @Test
    fun `and of one that is paused`() = runTest {
        val gps = gps()
        gps.onBand(going(INDOOR, paused = true))
        with(gps.state.value) {
            assertTrue(running)
            assertTrue(pausedAt != null)
            assertEquals(null, startedAt)
        }
        gps.onBand(going(INDOOR))
        assertEquals("it went on and nobody heard", null, gps.state.value.pausedAt)
        assertTrue(gps.state.value.running)
    }

    @Test
    fun `back in contact, the band says that it goes on, and its time with it`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        val start = gps.state.value.startedAt
        beats(60, gps, 145)
        gps.onDisconnected()
        pass(120, gps)
        gps.onBand(going(INDOOR))
        with(gps.state.value) {
            assertTrue(running)
            assertEquals(null, lostAt)
            assertEquals(start, startedAt)
            assertEquals("what it had counted is still there", 145, session?.maxHeartRate)
        }
    }

    @Test
    fun `a pause that began out of reach leaves the time unknown, and so does one that ended there`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        gps.onDisconnected()
        pass(30, gps)
        gps.onBand(going(INDOOR, paused = true))
        assertTrue(gps.state.value.pausedAt != null)
        assertEquals(null, gps.state.value.startedAt)

        gps.onBand(status(3))
        begins(gps, INDOOR)
        gps.onBand(status(1))
        gps.onDisconnected()
        pass(30, gps)
        gps.onBand(going(INDOOR))
        assertEquals(null, gps.state.value.pausedAt)
        assertEquals(null, gps.state.value.startedAt)
        assertTrue(gps.state.value.running)
    }

    @Test
    fun `paused before and still paused, it is the same pause`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        val start = gps.state.value.startedAt!!
        pass(60, gps)
        gps.onBand(status(1))
        pass(30, gps)
        gps.onDisconnected()
        pass(30, gps)
        gps.onBand(going(INDOOR, paused = true))
        assertTrue(gps.state.value.running)
        assertEquals(start + 60_000, gps.state.value.pausedAt)
        gps.onBand(status(2))
        assertEquals("the pause is left out", start + 60_000, gps.state.value.startedAt)
    }

    @Test
    fun `a pause that nobody heard of adds no zone time`() = runTest {
        val gps = gps(zones = { ZONES })
        fun pulses(seconds: Int): Int {
            repeat(seconds) {
                ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
                gps.onPulse(pulse(125))
            }
            return gps.state.value.session!!.zoneSeconds.sum()
        }
        gps.onBand(going(INDOOR))
        assertEquals(29, pulses(30))
        gps.onBand(going(INDOOR, paused = true))
        assertEquals(29, pulses(10))
        gps.onBand(going(INDOOR))
        assertEquals("and then it counts again", 38, pulses(10))
    }

    @Test
    fun `one that its pause told of is over once the band has none going`() = runTest {
        val gps = gps()
        gps.onBand(going(INDOOR))
        gps.onBand(status(3))
        gps.onBand(status(1))
        assertTrue(gps.state.value.running)
        gps.onBand(going(null))
        assertFalse(gps.state.value.running)
    }

    @Test
    fun `with none going at the band, the end was missed and its files are there`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        gps.onBand(going(INDOOR))
        gps.onDisconnected()
        pass(60, gps)
        gps.onBand(going(null))
        assertFalse(gps.state.value.running)
        assertEquals(null, gps.state.value.lostAt)
        assertEquals(1, finished)
        assertEquals("nothing to bring back", PhoneGps.State(), closedAndOpened(away = 5).state.value)
        assertEquals(1, finished)
    }

    @Test
    fun `in contact too, none going at the band means the end was missed`() = runTest {
        val gps = gps()
        gps.onBand(going(OUTDOOR_RUN))
        gps.onBand(status(0))
        assertTrue(sharing)
        gps.onBand(going(null))
        assertFalse(gps.state.value.running)
        assertFalse("nobody needs the location any more", sharing)
        gps.onBand(stats)
        assertFalse("still on its way", gps.state.value.running)
    }

    @Test
    fun `with none known and none going there is nothing to end`() = runTest {
        val gps = gps()
        gps.onBand(going(INDOOR))
        gps.onBand(status(3))
        pass(5, gps)
        assertEquals(1, finished)
        gps.onBand(going(null))
        pass(5, gps)
        assertEquals(1, finished)
        gps.onDisconnected()
        gps.onBand(stats)
        assertTrue("one that nobody heard of begins with its numbers", gps.state.value.running)
    }

    @Test
    fun `a band that never named a workout of the wrist isn't believed when it says there is none`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        gps.onBand(going(null))
        assertTrue(gps.state.value.running)
        gps.onDisconnected()
        gps.onBand(going(null))
        assertTrue(gps.state.value.lostAt != null)
        gps.onSynced(reconnected = true)
        assertTrue("the old ways still tell", gps.state.value.running)
        gps.onBand(going(INDOOR))
        val again = closedAndOpened(away = 5)
        again.onBand(going(null))
        assertEquals("once it did, it is believed for good", null, again.state.value.lostAt)
    }

    @Test
    fun `with none going, a page that waits for the phone's location keeps it`() = runTest {
        val gps = gps()
        gps.onBand(going(INDOOR))
        gps.onBand(status(3))
        pass(6, gps)
        assertEquals(1, finished)
        gps.onBand(open())
        gps.onBand(going(null))
        assertTrue("one may begin any moment", sharing)
        assertFalse(gps.state.value.running)
        pass(6, gps)
        assertEquals("nothing ended", 1, finished)
    }

    @Test
    fun `the page of an indoor sport, opened and left, is no workout`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        asks(gps, INDOOR, times = 20)
        assertFalse(gps.state.value.running)
        assertEquals(null, gps.state.value.startedAt)
        assertEquals("nobody needs its pulse", emptyList<Boolean>(), general)
        assertEquals("each time it gets its answer", 21, link.count("8/30"))
        gps.onDisconnected()
        assertEquals("nothing went on that could be lost", null, gps.state.value.lostAt)
        assertEquals(PhoneGps.State(), closedAndOpened(away = 5).state.value)
    }

    @Test
    fun `the page of a run has the location for as long as it asks, and a minute more`() = runTest {
        val gps = gps()
        gps.onBand(open())
        asks(gps, OUTDOOR_RUN, times = 24)
        with(gps.state.value) {
            assertTrue("so that it is there once the run begins", active)
            assertFalse(running)
            assertEquals(null, startedAt)
            assertEquals(OUTDOOR_RUN, sport)
        }
        pass(55, gps)
        assertTrue(sharing)
        pass(20, gps)
        assertFalse(sharing)
        assertFalse(gps.state.value.active)
        assertEquals("nothing ended, so there are no files", 0, finished)
    }

    @Test
    fun `the place found while the page was open goes on into the run`() = runTest {
        val gps = gps()
        gps.onBand(open())
        runCurrent()
        fix(1_700_000_000)
        pass(COUNT_DOWN_S, gps)
        val now = SystemClock.elapsedRealtime()
        gps.onBand(status(0))
        with(gps.state.value) {
            assertTrue(running)
            assertTrue(active)
            assertEquals(now, startedAt)
            assertEquals(1, fixes)
        }
        fix(1_700_000_010)
        assertEquals(2, gps.state.value.fixes)
        runCurrent()
        assertEquals("its route begins with it", listOf(1_700_000_010L), store.route(0).map { it.time })
    }

    @Test
    fun `on a full phone the way waits for room`() = runTest {
        val gps = gps()
        begins(gps)
        fix(1_700_000_000)
        runCurrent()
        val history = FullHistory(store).apply { fill() }
        for (second in 1..3) fix(1_700_000_000L + second)
        runCurrent()
        assertEquals(1, store.route(0).size)
        history.makeRoom()
        Unsaved.tryAgain()
        assertEquals(List(4) { 1_700_000_000L + it }, store.route(0).map { it.time })
    }

    @Test
    fun `asked again before it has answered, it doesn't put its yes off`() = runTest {
        val gps = gps()
        gps.onBand(open())
        pass(3, gps)
        gps.onBand(open())
        pass(1, gps)
        assertEquals(1, link.count("8/30"))
        assertTrue(gps.state.value.active)
    }

    @Test
    fun `the question that comes all through a workout changes nothing`() = runTest {
        for (sport in listOf(INDOOR, OUTDOOR_RUN)) {
            val gps = gps()
            begins(gps, sport)
            val start = gps.state.value.startedAt
            repeat(12) {
                beats(5, gps, 145)
                gps.onBand(open(sport))
            }
            with(gps.state.value) {
                assertTrue(running)
                assertEquals(start, startedAt)
                assertEquals(145, session?.maxHeartRate)
                assertEquals(sport == OUTDOOR_RUN, active)
            }
            gps.onBand(status(3, sport))
            assertFalse(gps.state.value.running)
        }
    }

    @Test
    fun `back in contact, a question that comes first doesn't begin the workout again`() = runTest {
        for (sport in listOf(INDOOR, OUTDOOR_RUN)) {
            val gps = gps()
            begins(gps, sport)
            val start = gps.state.value.startedAt
            beats(60, gps, 145)
            gps.onDisconnected()
            pass(30, gps)
            gps.onBand(open(sport))
            gps.onBand(going(sport))
            with(gps.state.value) {
                assertTrue(running)
                assertEquals("its time goes on", start, startedAt)
                assertEquals("and what it had counted is still there", 145, session?.maxHeartRate)
                assertEquals(null, lostAt)
                assertEquals(sport == OUTDOOR_RUN, active)
            }
            gps.onBand(status(3, sport))
        }
    }

    @Test
    fun `back in contact, a question right before the start said again changes nothing in it`() = runTest {
        val gps = gps()
        begins(gps)
        val start = gps.state.value.startedAt
        beats(60, gps, 145)
        gps.onDisconnected()
        pass(30, gps)
        gps.onBand(open())
        gps.onBand(status(0))
        assertEquals(start, gps.state.value.startedAt)
        assertEquals(145, gps.state.value.session?.maxHeartRate)
        assertTrue(sharing)
    }

    @Test
    fun `counted down to on the wrist it is a new workout, even with another taken as still going`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        beats(60, gps, 145)
        val now = SystemClock.elapsedRealtime()
        begins(gps, INDOOR)
        with(gps.state.value) {
            assertTrue(running)
            assertEquals(now + COUNT_DOWN_S * 1000, startedAt)
            assertEquals("it has counted nothing yet", null, session)
        }
        pass(5, gps)
        assertEquals("the end of the other was missed, and its files are there", 1, finished)
    }

    @Test
    fun `it is the start that says which sport it is`() = runTest {
        val gps = gps()
        gps.onBand(open())
        pass(COUNT_DOWN_S, gps)
        assertTrue(sharing)
        gps.onBand(status(0, INDOOR))
        assertEquals(INDOOR, gps.state.value.sport)
        assertTrue(gps.state.value.startedAt != null)
        assertFalse("indoors nobody needs the location", sharing)
        assertFalse(gps.state.value.active)
    }

    @Test
    fun `a question while none is known makes it ask what goes on, once a minute`() = runTest {
        val gps = gps()
        pass(300, gps)
        gps.onBand(open(sport = INDOOR))
        assertEquals(1, link.count("8/29"))
        asks(gps, INDOOR, times = 11)
        assertEquals(1, link.count("8/29"))
        asks(gps, INDOOR, times = 1)
        assertEquals(2, link.count("8/29"))
        gps.onBand(going(null))
        assertFalse("only the page is open", gps.state.value.running)
        assertEquals(0, finished)
        gps.onBand(going(INDOOR))
        with(gps.state.value) {
            assertTrue("it began and nobody heard", running)
            assertEquals(INDOOR, sport)
            assertEquals(null, startedAt)
        }
    }

    @Test
    fun `one begun out of reach gets its location as soon as its page asks`() = runTest {
        val gps = gps()
        gps.onBand(going(OUTDOOR_RUN))
        assertFalse(sharing)
        gps.onBand(open())
        with(gps.state.value) {
            assertTrue(active)
            assertTrue(running)
            assertEquals(null, startedAt)
        }
        assertTrue(sharing)
    }

    @Test
    fun `a question still on its way at the end lends nothing`() = runTest {
        val gps = gps()
        begins(gps)
        pass(60, gps)
        gps.onBand(status(3))
        val answers = link.count("8/30")
        gps.onBand(open())
        assertEquals("it still gets its answer", answers + 1, link.count("8/30"))
        assertFalse(sharing)
        assertFalse(gps.state.value.active)
        pass(6, gps)
        gps.onBand(open())
        assertTrue("another page is open by now", sharing)
        assertFalse(gps.state.value.running)
    }

    @Test
    fun `another sport is another workout`() = runTest {
        val gps = gps(zones = { ZONES })
        begins(gps, INDOOR)
        beats(60, gps, 165)
        gps.onDisconnected()
        pass(60, gps)
        gps.onBand(going(INDOOR_CYCLING))
        with(gps.state.value) {
            assertTrue(running)
            assertEquals(INDOOR_CYCLING, sport)
            assertEquals(null, startedAt)
            assertEquals("it has counted nothing yet", null, session)
        }
        pass(5, gps)
        assertEquals("the first one's files are there", 1, finished)
        gps.onBand(beat(120))
        assertEquals(120, gps.state.value.session?.maxHeartRate)
        assertEquals(INDOOR_CYCLING, gps.state.value.sport)
    }

    @Test
    fun `another sport while in contact is another workout too`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        gps.onBand(going(INDOOR_CYCLING))
        assertTrue(gps.state.value.running)
        assertEquals(INDOOR_CYCLING, gps.state.value.sport)
        assertEquals(null, gps.state.value.startedAt)
        pass(5, gps)
        assertEquals(1, finished)
    }

    @Test
    fun `it names the sport of one that only its numbers told of`() = runTest {
        val gps = gps()
        beats(30, gps, 145)
        assertEquals(null, gps.state.value.sport)
        gps.onBand(going(INDOOR))
        with(gps.state.value) {
            assertEquals(INDOOR, sport)
            assertEquals(145, session?.maxHeartRate)
        }
        assertEquals(0, finished)
    }

    @Test
    fun `one that was taken as over for its silence goes on`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        val start = gps.state.value.startedAt
        pass(5, gps, talking = true)
        pass(75, gps)
        assertFalse(gps.state.value.running)
        assertEquals("its files are looked for", 1, finished)
        gps.onBand(going(INDOOR))
        assertTrue(gps.state.value.running)
        assertEquals(start, gps.state.value.startedAt)
        pass(10, gps, talking = true)
        assertEquals("it wasn't over", 1, finished)
    }

    @Test
    fun `an answer still on its way when the link dropped says nothing about now`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        link.isReady = false
        gps.onDisconnected()
        gps.onBand(going(INDOOR))
        assertFalse(gps.state.value.running)
        assertTrue(gps.state.value.lostAt != null)
    }

    @Test
    fun `one that began as the link dropped is over once the band has none going`() = runTest {
        val gps = gps()
        gps.onBand(open(sport = INDOOR))
        gps.onDisconnected()
        assertEquals("only its page was open", null, gps.state.value.lostAt)
        pass(30, gps)
        gps.onBand(going(INDOOR))
        assertTrue(gps.state.value.running)
        gps.onBand(going(null))
        assertFalse(gps.state.value.running)
    }

    @Test
    fun `a pause it told of is still there after the app was closed`() = runTest {
        val before = gps()
        begins(before, INDOOR)
        before.onBand(going(INDOOR, paused = true))
        assertTrue(closedAndOpened(away = 5).state.value.pausedAt != null)
    }

    @Test
    fun `the file of one that nobody heard begin says that its end was missed`() = runTest {
        val gps = gps()
        gps.onBand(going(INDOOR))
        pass(300, gps)
        val now = System.currentTimeMillis() / 1000
        store.putWorkout(HealthStore.Workout(now, now + 5, 0, INDOOR, 0, 5, null, 3, null, null, null, null, null, null, null, null, null, null), "f")
        gps.onSynced()
        assertFalse(gps.state.value.running)
    }

    @Test
    fun `numbers may stop as long as the band says that it goes on`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        pass(5, gps, talking = true)
        repeat(5) {
            pass(60, gps)
            assertTrue(gps.state.value.running)
            gps.onBand(going(INDOOR))
        }
        pass(75, gps)
        assertFalse(gps.state.value.running)
    }

    @Test
    fun `once a minute the band is asked whether it goes on`() = runTest {
        val gps = gps()
        pass(300, gps)
        begins(gps, INDOOR)
        link.sent.clear()
        pass(59, gps)
        assertEquals(0, link.count("8/29"))
        pass(1, gps)
        assertEquals(1, link.count("8/29"))
        pass(59, gps)
        assertEquals(1, link.count("8/29"))
        gps.onBand(status(1))
        pass(1, gps)
        assertEquals("a pause may end unheard too", 2, link.count("8/29"))
        gps.onDisconnected()
        pass(120, gps)
        assertEquals("nobody there to ask", 2, link.count("8/29"))
        gps.onBand(going(INDOOR, paused = true))
        pass(59, gps)
        assertEquals(2, link.count("8/29"))
        pass(1, gps)
        assertEquals(3, link.count("8/29"))
        gps.onBand(status(3))
        pass(180, gps)
        assertEquals(3, link.count("8/29"))
    }

    @Test
    fun `a ride of hours keeps the GPS for as long as the band says it goes on`() = runTest {
        val gps = gps()
        begins(gps)
        repeat(5 * 60) {
            pass(60, gps)
            gps.onBand(going(OUTDOOR_RUN))
        }
        assertTrue(gps.state.value.running)
        assertTrue(gps.state.value.active)
        assertEquals(0, finished)
        pass(2 * 3_600 + 20, gps)
        assertFalse("nothing heard of it for two hours", gps.state.value.active)
    }

    @Test
    fun `hours of an indoor workout last as long as the band says so`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        repeat(5) {
            pass(3_600, gps)
            assertTrue(gps.state.value.running)
            gps.onBand(going(INDOOR))
        }
        assertTrue(gps.state.value.running)
        pass(4 * 3_600 + 20, gps)
        assertFalse("nothing heard of it for four hours", gps.state.value.running)
    }

    @Test
    fun `a start said again after a long time away is no new workout`() = runTest {
        val gps = gps()
        begins(gps)
        pass(60, gps)
        gps.onDisconnected()
        pass(11 * 60, gps)
        assertEquals(null, gps.state.value.lostAt)
        link.sent.clear()
        gps.onBand(status(0))
        runCurrent()
        with(gps.state.value) {
            assertTrue(running)
            assertEquals(OUTDOOR_RUN, sport)
            assertEquals("a pause may have come and gone, or it is another one", null, startedAt)
        }
        fix(1_700_000_800)
        assertEquals("and the band wants the location", listOf("8/48"), link.commands)
    }

    @Test
    fun `one that began as the link dropped didn't begin when the link came back`() = runTest {
        val gps = gps()
        gps.onBand(open())
        gps.onDisconnected()
        pass(120, gps)
        gps.onBand(status(0))
        assertTrue(gps.state.value.running)
        assertEquals("nobody heard when it did", null, gps.state.value.startedAt)
    }

    @Test
    fun `an outdoor workout begun away from the phone gets its location once it says so`() = runTest {
        val gps = gps()
        gps.onBand(status(0))
        runCurrent()
        assertEquals(null, gps.state.value.startedAt)
        assertTrue(gps.state.value.running)
        assertTrue(sharing)
        fix(1_700_000_000)
        assertEquals(listOf("8/48"), link.commands)
        gps.onBand(status(3))
        assertFalse(sharing)
    }

    @Test
    fun `and so it does when the band was heard first to have it going`() = runTest {
        val gps = gps()
        gps.onBand(going(OUTDOOR_RUN))
        assertFalse("nobody asked for it", sharing)
        pass(30, gps)
        gps.onBand(status(0))
        assertEquals("this isn't when it began", null, gps.state.value.startedAt)
        assertTrue(gps.state.value.running)
        assertTrue(sharing)
    }

    @Test
    fun `said again, a workout doesn't begin again`() = runTest {
        val gps = gps()
        begins(gps)
        val start = gps.state.value.startedAt
        beats(30, gps, 145)
        pass(30, gps)
        gps.onBand(status(0))
        assertEquals(start, gps.state.value.startedAt)
        assertEquals(145, gps.state.value.session?.maxHeartRate)
    }

    @Test
    fun `said again, a workout indoors gets no location, nor does anyone with the GPS turned off`() = runTest {
        val gps = gps()
        gps.onBand(Incoming.Workout(WorkoutMessage.Status(null, INDOOR, 0, emptyList())))
        assertTrue(gps.state.value.running)
        assertFalse(sharing)
        gps.onBand(status(3))
        gps.setEnabled(false)
        gps.onBand(status(0))
        assertTrue(gps.state.value.running)
        assertFalse(sharing)
    }

    @Test
    fun `a start after a long wait for the location is a new workout`() = runTest {
        val gps = gps()
        gps.onBand(open())
        pass(75, gps)
        assertFalse("nobody waits that long", sharing)
        val now = SystemClock.elapsedRealtime()
        gps.onBand(status(0))
        assertTrue(gps.state.value.running)
        assertEquals(now, gps.state.value.startedAt)
        assertTrue("it has its location all the same", sharing)
    }

    @Test
    fun `the phone's own workout takes the place of the wrist's`() = runTest {
        val gps = gps()
        begins(gps)
        gps.giveWay()
        assertFalse(gps.state.value.running)
        assertFalse(sharing)
        pass(5, gps)
        assertEquals("its files are there", 1, finished)
        gps.giveWay()
        pass(5, gps)
        assertEquals("once", 1, finished)

        gps.onBand(open())
        assertTrue(sharing)
        gps.giveWay()
        assertFalse("the page that was open gave way to it", sharing)
        pass(5, gps)
        assertEquals("no workout ended with it", 1, finished)

        begins(gps, INDOOR)
        gps.onDisconnected()
        gps.giveWay()
        assertEquals(null, gps.state.value.lostAt)
        assertEquals(PhoneGps.State(), closedAndOpened(away = 5).state.value)
    }

    @Test
    fun `the report says how often the band was asked and answered`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        pass(180, gps)
        gps.onBand(going(INDOOR))
        gps.onBand(going(INDOOR))
        gps.onBand(status(3))
        val text = gps.report().joinToString()
        assertTrue(text, "asked 3 times whether it went on, 2 answers" in text)
    }

    @Test
    fun `a file doesn't end a workout whose numbers still come`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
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
        begins(gps, INDOOR)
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
        val gps = gps()
        begins(gps, INDOOR)
        pass(20, gps)
        gps.onDisconnected()
        assertEquals(listOf(true, false), general)
        pass(30, gps)
        gps.onSynced(reconnected = true)
        assertEquals(listOf(true, false, true), general)
        pass(20, gps)
        assertEquals("and not again right after", 3, general.size)
    }

    @Test
    fun `a long pause lets the general stream go, and its end asks for it again`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        gps.onBand(status(1))
        pass(9 * 60, gps)
        assertFalse("somebody catching their breath still wants to see the pulse", false in general)
        pass(2 * 60, gps)
        assertEquals(false, general.last())
        general.clear()
        pass(5 * 60, gps)
        assertEquals("it stays off", emptyList<Boolean>(), general)
        gps.onBand(status(2))
        pass(10, gps)
        assertEquals(listOf(true), general)
    }

    @Test
    fun `right after another, a workout doesn't take that one's pulse for its own`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        pass(40, gps, talking = true)
        gps.onBand(status(3))
        general.clear()
        begins(gps, INDOOR)
        pass(20, gps)
        assertEquals(listOf(true), general)
    }

    @Test
    fun `a long pause keeps the workout and its GPS`() = runTest {
        val gps = gps()
        begins(gps)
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
        begins(gps, INDOOR)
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
        begins(gps, INDOOR)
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
        begins(gps, INDOOR)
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
        begins(gps, INDOOR)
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
        begins(gps, INDOOR)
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
        begins(gps, INDOOR)
        assertEquals("another workout starts clean", null, gps.state.value.session)
    }

    @Test
    fun `a pause adds no zone time`() = runTest {
        val gps = gps(zones = { ZONES })
        begins(gps, INDOOR)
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
        begins(gps, INDOOR)
        gps.onBand(Incoming.Workout(WorkoutMessage.Stats(120, 10, 100, 80, LiveRaw(impact = 98_765, fields = setOf(9)))))
        val text = gps.report().joinToString()
        assertTrue(text, "beyond 1-4: [9]" in text)
        assertFalse(text, "98765" in text)
    }

    private fun pulse(bpm: Int?) = RealtimeStats(steps = 4_000, calories = 300, heartRate = bpm, standingHours = 3)

    @Test
    fun `a workout without numbers of its own counts zones from the live pulse`() = runTest {
        val gps = gps(zones = { ZONES })
        begins(gps, INDOOR)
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
        begins(gps, INDOOR)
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
        begins(gps, INDOOR)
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
        begins(gps, INDOOR)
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
        begins(gps, INDOOR)
        gps.onDisconnected()
        pass(30, gps)
        gps.onSynced(reconnected = true)
        assertTrue(gps.state.value.running)
    }

    @Test
    fun `the phone's own workout ended later doesn't end the one on the wrist`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        gps.onDisconnected()
        pass(30, gps)
        val now = System.currentTimeMillis() / 1000
        store.putPhoneWorkout(HealthStore.Workout(now - 600, now + 5, 0, INDOOR, 0, 605, null, 3, null, null, null, null, null, null, null, null, null, null))
        gps.onSynced(reconnected = true)
        assertTrue(gps.state.value.running)
    }

    /** A link was lost in the workout before, which ended in reach if [cameBack]. The band lists the file of the next one before its end. */
    private suspend fun TestScope.nextAfterACut(cameBack: Boolean) {
        val gps = gps()
        begins(gps, INDOOR)
        beats(60, gps, 170)
        gps.onDisconnected()
        pass(60, gps)
        if (cameBack) {
            beats(10, gps, 170)
            gps.onBand(status(3, INDOOR))
        }
        begins(gps, INDOOR)
        beats(300, gps, 120)
        wrote(100, kcal = 15)
        gps.onSynced()
        assertTrue(gps.state.value.startedAt != null)
    }

    @Test
    fun `a link lost in the workout before says nothing of this one`() = runTest { nextAfterACut(cameBack = true) }

    @Test
    fun `so it is if the workout before ended out of reach`() = runTest { nextAfterACut(cameBack = false) }

    @Test
    fun `one begun from a page that the phone's own answered has its time, however often the page asked`() = runTest {
        val gps = gps()
        repeat(4) {
            gps.overheard(WorkoutMessage.Open(INDOOR, listOf(1, 2), null))
            pass(1, gps)
        }
        gps.onBand(status(0, INDOOR))
        assertTrue(gps.state.value.startedAt != null)
    }

    /** The band's file of a workout that began [ago] seconds before now and lasted [seconds]. The clock on the wall stands still in these tests. */
    private fun wrote(seconds: Long, kcal: Int, ago: Long = 0) {
        val start = System.currentTimeMillis() / 1000 - ago
        store.putWorkout(HealthStore.Workout(start, start + seconds, 0, INDOOR, 0, seconds.toInt(), null, kcal, null, null, null, null, null, null, null, null, null, null), "f")
    }

    private fun counted(kcal: Int) = Incoming.Workout(WorkoutMessage.Stats(heartRate = 120, calories = kcal, steps = 100, distanceM = 80))

    /** Out of reach one ended and another one of its sport began. Its numbers look the same: only the file tells. */
    @Test
    fun `numbers after a lost link are another one's once the file of the one before is there`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        beats(60, gps, 170)
        gps.onDisconnected()
        pass(500, gps)
        gps.onBand(counted(20))
        assertTrue("until then it goes for the same one", gps.state.value.startedAt != null)
        wrote(200, kcal = 15)
        gps.onSynced(reconnected = true)
        assertEquals("the band is asked what it has going", "8/29", link.commands.last())
        gps.onBand(counted(21))
        gps.onBand(going(INDOOR))
        with(gps.state.value) {
            assertTrue(running)
            assertEquals(INDOOR, sport)
            assertEquals("nobody knows since when it runs", null, startedAt)
            assertEquals("the pulse of the one before isn't its own", 120, session?.maxHeartRate)
        }
    }

    @Test
    fun `so are they if the one before lasted only a moment`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        gps.onDisconnected()
        pass(300, gps)
        gps.onBand(counted(9))
        wrote(8, kcal = 1)
        gps.onSynced(reconnected = true)
        gps.onBand(counted(9))
        assertTrue(gps.state.value.running)
        assertEquals(null, gps.state.value.startedAt)
    }

    /** What is counted up never goes down. */
    @Test
    fun `fewer calories than before the link was lost are another one's`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        beats(60, gps, 170)
        gps.onBand(counted(40))
        gps.onDisconnected()
        pass(120, gps)
        gps.onBand(beat(121))
        assertTrue("without calories it goes for the same one", gps.state.value.startedAt != null)
        gps.onDisconnected()
        pass(20, gps)
        gps.onBand(Incoming.Workout(WorkoutMessage.Stats(heartRate = 120, calories = 5, steps = null, distanceM = null)))
        with(gps.state.value) {
            assertTrue(running)
            assertEquals(INDOOR, sport)
            assertEquals("nobody knows since when it runs", null, startedAt)
            assertEquals(5, kcal)
            assertEquals("nor are the metres its own", null, distanceM)
            assertEquals(120, session?.maxHeartRate)
        }
    }

    /** The band writes the file a while after the end, so it may not be there yet as the link comes back. */
    @Test
    fun `a file that comes a moment after the band is back ends one that nobody said goes on`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        gps.onBand(counted(10))
        gps.onBand(status(1, INDOOR))
        gps.onDisconnected()
        pass(30, gps)
        gps.onSynced(reconnected = true)
        assertTrue("without a file it may be paused still", gps.state.value.running)
        pass(10, gps)
        wrote(25, kcal = 10)
        gps.onSynced()
        assertFalse(gps.state.value.running)
        assertEquals("it is over, and not out of reach", null, gps.state.value.lostAt)
    }

    @Test
    fun `nor is it taken for another one if that file is seen only minutes later`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        gps.onBand(counted(10))
        gps.onBand(status(1, INDOOR))
        gps.onDisconnected()
        pass(30, gps)
        gps.onSynced(reconnected = true)
        pass(300, gps)
        wrote(25, kcal = 10)
        gps.onSynced()
        assertFalse(gps.state.value.running)
    }

    /** Nobody has checked that the band never lists the file of a workout while it grows. */
    @Test
    fun `a file that may still grow ends nothing after a lost link, neither now nor at the next sync`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        val start = gps.state.value.startedAt
        gps.onBand(counted(10))
        gps.onDisconnected()
        pass(120, gps)
        gps.onBand(counted(12))
        wrote(120, kcal = 11)
        gps.onSynced(reconnected = true)
        assertEquals(start, gps.state.value.startedAt)
        repeat(30) {
            pass(10, gps)
            gps.onBand(counted(13))
        }
        gps.onSynced()
        assertTrue(gps.state.value.running)
        assertEquals("its numbers never stopped", start, gps.state.value.startedAt)
    }

    /** The band's clock may be a few seconds ahead of the phone's. */
    @Test
    fun `the file of the workout before ends nothing after a lost link either`() = runTest {
        val gps = gps()
        wrote(38, kcal = 5, ago = 35)
        begins(gps, INDOOR)
        val start = gps.state.value.startedAt
        gps.onBand(counted(6))
        gps.onDisconnected()
        pass(200, gps)
        gps.onBand(counted(9))
        gps.onSynced(reconnected = true)
        assertTrue(gps.state.value.running)
        assertEquals(start, gps.state.value.startedAt)
    }

    /** A strength workout sends no numbers: the band says that one goes on when it is asked. */
    @Test
    fun `one that goes on without numbers is still there after the file of the one before`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        gps.onDisconnected()
        pass(400, gps)
        gps.onBand(going(INDOOR))
        assertTrue("until then it goes for the same one", gps.state.value.startedAt != null)
        wrote(150, kcal = 15)
        gps.onSynced(reconnected = true)
        assertEquals("the band is asked what it has going", "8/29", link.commands.last())
        gps.onBand(going(INDOOR))
        assertTrue(gps.state.value.running)
        assertEquals("nobody knows since when it runs", null, gps.state.value.startedAt)
    }

    @Test
    fun `a pause heard after reconnecting says it still runs`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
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
        begins(before, INDOOR)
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
        begins(before, INDOOR)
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
        begins(before)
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
    fun `and also when the band was out of reach as Android closed it`() = runTest {
        val before = gps()
        begins(before)
        pass(5, before, talking = true)
        before.onDisconnected()
        val gps = closedAndOpened(away = 20)
        gps.onBand(stats)
        runCurrent()
        assertTrue(gps.state.value.active)
        assertTrue(sharing)
    }

    @Test
    fun `a workout paused when the app was closed is still paused`() = runTest {
        val before = gps()
        begins(before, INDOOR)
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
        begins(before, INDOOR)
        val gps = closedAndOpened(away = 60)
        val now = System.currentTimeMillis() / 1000
        store.putWorkout(HealthStore.Workout(now, now + 5, 0, INDOOR, 0, 5, null, 3, null, null, null, null, null, null, null, null, null, null), "f")
        gps.onSynced(reconnected = true)
        assertFalse(gps.state.value.running)
        assertEquals(null, gps.state.value.lostAt)
    }

    @Test
    fun `closed for too long, or by the phone restarting, nothing says it is the same workout`() = runTest {
        fun train() = begins(gps(), INDOOR)
        train()
        assertEquals(PhoneGps.State(), closedAndOpened(away = 11 * 60).state.value)
        train()
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 7)
        assertEquals(PhoneGps.State(), closedAndOpened(away = 60).state.value)
    }

    private fun wall() = System.currentTimeMillis() / 1000

    /** What was told of the one end there was, but for the moment it began, which is that of [began]. */
    private fun told(began: Long): PhoneGps.Ended = ends.single().also { assertTrue("${it.since} for $began", it.since - began in 0..20) }.copy(since = 0)

    @Test
    fun `an end that is heard tells until when, and how long it ran without its pauses`() = runTest {
        val gps = gps()
        val began = wall()
        begins(gps, INDOOR)
        pass(60, gps)
        gps.onBand(status(1, INDOOR))
        pass(90, gps)
        gps.onBand(status(2, INDOOR))
        pass(30, gps)
        // On the wrist one is ended from its pause.
        gps.onBand(status(1, INDOOR))
        pass(7, gps)
        gps.onBand(status(3, INDOOR))
        val at = told(began).at!!
        assertTrue("$at for ${wall()}", wall() - at in 0..20)
        assertEquals(PhoneGps.Ended(INDOOR, 0, fromStart = true, at = at, seconds = 90), told(began))
        gps.onBand(status(3, INDOOR))
        assertEquals("said again, it is the same", 1, ends.size)
        begins(gps, INDOOR)
        gps.onBand(status(3, INDOOR))
        assertEquals("the next one is another", 2, ends.size)
    }

    @Test
    fun `an end still on its way when the link dropped was when the band was last heard`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        pass(60, gps)
        link.heardAt = SystemClock.elapsedRealtime()
        pass(40, gps)
        link.isReady = false
        gps.onBand(status(3, INDOOR))
        with(ends.single()) {
            assertEquals(60, seconds)
            assertTrue("$at for ${wall()}", wall() - at!! in 40..60)
        }
    }

    @Test
    fun `of an end that was missed nobody knows when it was`() = runTest {
        val gps = gps()
        val began = wall()
        begins(gps, INDOOR)
        gps.onBand(going(INDOOR))
        pass(60, gps)
        gps.onBand(going(null))
        assertEquals(PhoneGps.Ended(INDOOR, 0, fromStart = true), told(began))
        ends.clear()
        begins(gps, INDOOR)
        begins(gps, INDOOR_CYCLING)
        assertEquals("the next one began before a word of its end", PhoneGps.Ended(INDOOR, 0, fromStart = true), told(began))
    }

    @Test
    fun `one that went quiet is only taken for over, and it is said when it goes on`() = runTest {
        val gps = gps()
        val began = wall()
        begins(gps, INDOOR)
        pass(5, gps, talking = true)
        assertEquals(0, goings)
        pass(75, gps)
        assertEquals(PhoneGps.Ended(INDOOR, 0, fromStart = true, sure = false), told(began))
        gps.onBand(going(INDOOR))
        assertEquals(1, goings)
    }

    @Test
    fun `one out of reach for ten minutes is told too, with the last word there was of it`() = runTest {
        val gps = gps()
        val began = wall()
        begins(gps, INDOOR)
        gps.onBand(going(INDOOR))
        pass(60, gps)
        link.heardAt = SystemClock.elapsedRealtime() - 50_000
        gps.onDisconnected()
        pass(500, gps)
        assertEquals("it may still come back", emptyList<PhoneGps.Ended>(), ends)
        pass(100, gps)
        val lost = told(began).lostAt!!
        // Here the clock on the wall stands still while the phone's own goes on.
        assertTrue("$lost for ${wall()}", wall() - lost in 600..605)
        assertEquals(PhoneGps.Ended(INDOOR, 0, fromStart = true, lostAt = lost, sure = false), told(began))
        gps.onBand(going(null))
        assertEquals("the band has none going, so it is over", ends.first().copy(lostAt = null, sure = true), ends.last())
        assertEquals(2, ends.size)
        gps.onBand(going(INDOOR))
        assertEquals("another one", 1, goings)
    }

    /** Those stop at ten minutes by the clock. What comes in its place there begins with what is told here. */
    @Test
    fun `one out of reach is given up as soon as the screens stop showing it`() = runTest {
        val gps = gps()
        begins(gps, INDOOR)
        gps.onBand(going(INDOOR))
        pass(60, gps)
        link.heardAt = SystemClock.elapsedRealtime() - 23_000
        gps.onDisconnected()
        val away = LinkState.Waiting(LinkError.DISCONNECTED, 0)
        val nothing = (1..700).count {
            pass(1, gps)
            gps.state.value.lostSince(SystemClock.elapsedRealtime(), away) == null && ends.isEmpty()
        }
        assertTrue("for $nothing s neither", nothing <= 5)
    }

    /** Nobody is told of a record that is here already. */
    @Test
    fun `one that was given up, and whose file came, isn't told once more`() = runTest {
        fun file() = wall().let { now ->
            store.putWorkout(HealthStore.Workout(now, now + 5, 0, INDOOR, 0, 5, null, 3, null, null, null, null, null, null, null, null, null, null), "f")
        }
        for (lost in listOf(true, false)) {
            val gps = gps()
            ends.clear()
            begins(gps, INDOOR)
            gps.onBand(going(INDOOR))
            if (lost) {
                gps.onDisconnected()
                pass(620, gps)
            } else {
                pass(5, gps, talking = true)
                pass(75, gps)
            }
            assertEquals("lost $lost", 1, ends.size)
            file()
            gps.onSynced()
            gps.onBand(going(null))
            gps.giveWay()
            assertEquals("lost $lost", 1, ends.size)
        }
    }

    @Test
    fun `the end of one that nobody knew of says so`() = runTest {
        val gps = gps()
        gps.onBand(status(3, INDOOR))
        with(ends.single()) {
            assertEquals(INDOOR, sport)
            assertFalse("its record is found by its end", fromStart)
            assertTrue("$since for ${wall()}", wall() - since in 60..80)
            assertEquals(null, seconds)
            assertTrue(sure)
        }
        ends.clear()
        val heard = wall()
        gps.onBand(going(INDOOR))
        pass(200, gps)
        gps.onBand(status(3, INDOOR))
        assertEquals("it was heard of, but not since when it ran", PhoneGps.Ended(INDOOR, 0, fromStart = false, at = ends.single().at), told(heard))
    }

    @Test
    fun `the report says what each stream brought and never a value`() = runTest {
        val gps = gps()
        fun report(): String {
            repeat(3) { gps.onPulse(pulse(143)) }
            gps.onBand(status(3))
            return gps.report().joinToString()
        }
        begins(gps, INDOOR)
        val text = report()
        assertTrue(text, "0 of 8/50 (0 with a pulse, 0 with calories), 3 pulses of 8/47, its start said, asked" in text)
        assertFalse(text, "143" in text)
        gps.onDisconnected()
        gps.onBand(stats)
        val unheard = report()
        assertTrue(unheard, "1 of 8/50 (1 with a pulse, 1 with calories), 3 pulses of 8/47, no word of its start, not counted from its start" in unheard)
    }

    @Test
    fun `the report says when the app was closed in the middle`() = runTest {
        val before = gps()
        begins(before, INDOOR)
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
        const val INDOOR_CYCLING = 7
        const val COUNT_DOWN_S = 3
    }
}
