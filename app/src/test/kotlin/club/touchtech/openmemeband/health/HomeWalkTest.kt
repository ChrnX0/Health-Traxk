package club.touchtech.openmemeband.health

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.data.noRoomFor
import club.touchtech.openmemeband.health.HomeWalk.End
import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage
import club.touchtech.openmemeband.service.HomeWalkService
import java.io.File
import java.time.Duration
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers

/** A walk of six minutes that goes on with the phone in a pocket. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HomeWalkTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val satellites get() = shadowOf(context.getSystemService(LocationManager::class.java))
    private lateinit var walk: HomeWalk

    /** Each time the band's general live stream was asked for (true) or let go. */
    private val pulseWanted = mutableListOf<Boolean>()
    private val guide = Told()

    /** The seconds that have gone by since the walk was asked to begin. */
    private var second = 0
    private var north = 0.0
    private var steps = 4_000

    /** Writes down what it would say, and when. */
    private inner class Told : WalkGuide {
        override val voiceless = MutableStateFlow(false)
        val words = mutableListOf<Pair<Int, String>>()
        var open = false

        override fun ready() {
            open = true
        }

        override fun say(word: WalkWord, metres: Int?) {
            assertTrue("said without a voice", open)
            words += second to word.name + metres?.let { " $it" }.orEmpty()
        }

        override fun close() {
            open = false
        }
    }

    @Before
    fun prepare() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        ShadowSystemClock.advanceBy(Duration.ofHours(1))
        ShadowPowerManager.clearWakeLocks()
    }

    @After
    fun close() {
        Dispatchers.resetMain()
        WorkoutGps.users.value = emptySet()
    }

    /** The time of day, in seconds since 1970. */
    private fun now() = 1_798_000_000L + SystemClock.elapsedRealtime() / 1000

    private fun TestScope.walk(context: Context = this@HomeWalkTest.context): HomeWalk {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        return HomeWalk(context, backgroundScope, guide, dispatcher, ::now) { pulseWanted += it }.also { walk = it }
    }

    private val state get() = walk.state.value
    private val lock get() = ShadowPowerManager.getLatestWakeLock()
    private val kept get() = HomeTestStore.walks(context)
    private val searching get() = satellites.requestLocationUpdateListeners.isNotEmpty()

    /**
     * [seconds] go by. In each the satellites tell a place that is [speed] metres further on, unless that is null, and the band the pulse and the steps, unless
     * [bpm] is.
     */
    private fun TestScope.pass(seconds: Int, speed: Double? = null, bpm: Int? = null, accuracy: Float = 4f) = repeat(seconds) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        second++
        if (speed != null) found(speed, accuracy)
        if (bpm != null) walk.onPulse(RealtimeStats(steps = steps, calories = 300, heartRate = bpm, standingHours = 3))
        advanceTimeBy(1_000)
        runCurrent()
    }

    private fun found(speed: Double, accuracy: Float = 4f) {
        north += speed
        if (speed > 0) steps += 2
        satellites.simulateLocation(Location(LocationManager.GPS_PROVIDER).apply {
            latitude = -23.5 + north / 111_195.0
            longitude = -46.6
            this.accuracy = accuracy
            this.speed = speed.toFloat()
            time = now() * 1000
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        })
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Somebody opens the page, the phone finds its place, and they press the button. */
    private fun TestScope.begun(bpm: Int? = null) {
        walk().look(null)
        pass(8, 0.0, bpm)
        second = 0
        walk.begin()
        runCurrent()
    }

    private fun TestScope.begunOnCourse(lengthM: Double = 30.0) {
        walk().look(lengthM)
        pass(3)
        second = 0
        walk.begin()
        runCurrent()
    }

    @Test
    fun `it may begin once the phone knows its place`() = runTest {
        walk().look(null)
        runCurrent()
        assertTrue("the satellites are asked", searching)
        assertEquals("and the band, so that the pulse of before the walk is known", listOf(true), pulseWanted)
        assertTrue("a voice takes time to be found", guide.open)
        assertEquals(HomeWalk.State(lengthM = null), state)
        walk.begin()
        pass(1)
        assertEquals("not without a place", Stage.LOOKING, state?.stage)
        pass(8, 0.0, accuracy = 40f)
        assertEquals(40, state?.accuracyM)
        assertFalse(state!!.mayBegin)
        pass(8, 0.0)
        assertEquals(4, state?.accuracyM)
        assertTrue(state!!.mayBegin)
        assertNull("nothing goes on without the page yet", shadowOf(context).nextStartedService)
        walk.begin()
        assertEquals("at once, not with the next second", Stage.COUNTDOWN, state?.stage)
        assertEquals("with the screen off only a service sees the satellites", HomeWalkService::class.java.name, shadowOf(context).nextStartedService?.component?.className)
    }

    @Test
    fun `whoever leaves before it begins leaves nothing on`() = runTest {
        walk().look(null)
        pass(8, 0.0, 70)
        walk.leave()
        runCurrent()
        assertNull(state)
        assertFalse(searching)
        assertFalse(guide.open)
        assertEquals(listOf(true, false), pulseWanted)
        pass(20)
        assertEquals("and nothing is asked for again", listOf(true, false), pulseWanted)
        walk.look(null)
        pass(2, 0.0)
        assertTrue("back on the page it looks anew", searching)
        assertFalse(state!!.mayBegin)
    }

    @Test
    fun `whoever walks is told where they are in it`() = runTest {
        begun(bpm = 70)
        pass(380, 1.5, 120)
        assertEquals(
            listOf(
                0 to "SOON", 7 to "COUNT", 8 to "COUNT", 9 to "COUNT", 10 to "GO", 70 to "FIVE_LEFT", 130 to "FOUR_LEFT", 190 to "HALFWAY", 250 to "TWO_LEFT",
                310 to "ONE_LEFT", 370 to "STOP_AND_STAND",
            ),
            guide.words,
        )
        pass(60, 0.0, 100)
        assertEquals("once the minute of standing still is over too", 436 to "DONE", guide.words.last().let { it.first to it.second.substringBefore(' ') })
        assertEquals("the metres it says are the ones it kept", "DONE ${Math.round(kept.single().walked.metres)}", guide.words.last().second)
        assertFalse("then the voice may go", guide.open)
    }

    @Test
    fun `whoever stands is told to go on`() = runTest {
        begun()
        pass(100, 1.4)
        pass(40, 0.0)
        assertTrue("${guide.words}", guide.words.any { it.second == "GO_ON" && it.first in 128..141 })
        assertTrue(state!!.resting)
        pass(20, 1.4)
        assertFalse(state!!.resting)
    }

    @Test
    fun `the walk is kept with all that was told of it`() = runTest {
        begun(bpm = 70)
        pass(10, 0.0, 72)
        val began = now()
        assertEquals(Stage.WALKING, state?.stage)
        pass(360, 1.5, 120)
        assertEquals(Stage.RECOVERY, state?.stage)
        assertEquals("not before the last places are in", emptyList<WalkDone>(), kept)
        pass(3, 0.0, 118)
        val first = kept.single()
        assertEquals("the second it began", began, first.at)
        assertEquals(540.0, first.walked.metres, 6.0)
        assertEquals(6, first.walked.minutes.size)
        assertEquals(listOf(72, 120, 120), listOf(first.body.before, first.body.end, first.body.highest))
        assertEquals(720, first.body.steps!!, 4)
        assertNull(first.course)
        assertEquals(End.Kept(began), state?.end)
        assertNull("nobody knows yet how fast the pulse falls", first.body.drop)
        assertFalse("the satellites have nothing more to tell", searching)
        repeat(63) { pass(1, bpm = 118 - it / 2) }
        assertEquals(Stage.OVER, state?.stage)
        assertEquals("the same walk", began, kept.single().at)
        assertEquals(HeartRateRecovery.Drop(30, exact = true), kept.single().body.drop)
        assertEquals(first.walked, kept.single().walked)
    }

    private fun assertEquals(expected: Int, actual: Int, off: Int) = assertEquals(expected.toDouble(), actual.toDouble(), off.toDouble())

    @Test
    fun `without a pulse nobody stands still for it`() = runTest {
        begun()
        pass(370, 1.5)
        assertEquals(370 to "STOP", guide.words.last())
        assertEquals(Stage.RECOVERY, state?.stage)
        assertNull("no minute is counted down that nobody has to wait for", state?.until)
        pass(3, 0.0)
        assertEquals("DONE", guide.words.last().second.substringBefore(' '))
        assertEquals(Stage.OVER, state?.stage)
        runCurrent()
        assertEquals(End.Kept(kept.single().at), state?.end)
        assertNull(kept.single().body.end)
    }

    @Test
    fun `nobody has to stand still to the end of that minute`() = runTest {
        begun(bpm = 70)
        pass(371, 1.5, 120)
        assertNotNull(state?.until)
        walk.skip()
        assertEquals("the last places come first", Stage.RECOVERY, state?.stage)
        assertNull("told at once", state?.until)
        pass(2, 0.0, 120)
        assertEquals(Stage.OVER, state?.stage)
        assertEquals(End.Kept(kept.single().at), state?.end)
        assertNull(kept.single().body.drop)
        assertEquals(120, kept.single().body.end)
    }

    @Test
    fun `once the last places are in, whoever doesn't want to stand still has the result at once`() = runTest {
        begun(bpm = 70)
        pass(380, 1.5, 120)
        assertEquals(Stage.RECOVERY, state?.stage)
        walk.skip()
        assertEquals(Stage.OVER, state?.stage)
        assertEquals(End.Kept(kept.single().at), state?.end)
        assertEquals("DONE", guide.words.last().second.substringBefore(' '))
        assertFalse("the band is no longer asked", pulseWanted.last())
        pass(3, 0.0, 120)
        assertEquals("it is said once", 1, guide.words.count { it.second.startsWith("DONE") })
    }

    @Test
    fun `where the satellites fail no number is made up`() = runTest {
        begun(bpm = 70)
        pass(130, 1.5, 120)
        pass(230, null, 120)
        pass(13, 1.5, 120)
        assertEquals("no use to stand still for it", 373 to "UNMEASURED", guide.words.last())
        assertEquals(Stage.OVER, state?.stage)
        assertEquals(End.Unmeasured, state?.end)
        assertEquals(emptyList<WalkDone>(), kept)
    }

    @Test
    fun `on a phone without room the walk is told all the same, and written once there is some`() = runTest {
        begun()
        noRoomFor(File(context.filesDir, "home_tests.json.new"))
        pass(10 + 365, 1.5)
        assertEquals(End.Kept(kept.single().at), state?.end)
        assertFalse(File(context.filesDir, "home_tests.json").exists())
        Unsaved.tryAgain()
        assertTrue(File(context.filesDir, "home_tests.json").exists())
    }

    @Test
    fun `the phone stays awake from the countdown until the last word is said`() = runTest {
        walk().look(null)
        pass(8, 0.0)
        assertFalse("the page is open: it doesn't sleep", lock?.isHeld == true)
        walk.begin()
        assertTrue(lock.isHeld)
        pass(436, 1.5, 100)
        assertEquals(Stage.OVER, state?.stage)
        assertTrue("the voice has just begun", lock.isHeld)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(15))
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(lock.isHeld)
    }

    @Test
    fun `stopped before the end it leaves nothing on, and keeps nothing`() = runTest {
        begun(bpm = 70)
        pass(200, 1.5, 120)
        walk.stop()
        runCurrent()
        assertNull(state)
        assertFalse(searching)
        assertFalse(lock.isHeld)
        assertFalse(guide.open)
        assertEquals(false, pulseWanted.last())
        val said = guide.words.size
        pass(300, 1.5, 120)
        assertEquals("not a word more", said, guide.words.size)
        assertEquals(emptyList<WalkDone>(), kept)
        assertEquals(false, pulseWanted.last())
    }

    @Test
    fun `stopped after the end it is kept all the same`() = runTest {
        begun(bpm = 70)
        pass(375, 1.5, 120)
        walk.stop()
        pass(1, 0.0, 110)
        assertEquals(Stage.OVER, state?.stage)
        assertEquals(1, kept.size)
    }

    @Test
    fun `the page that opens again finds the walk that is under way`() = runTest {
        begun(bpm = 70)
        pass(100, 1.5, 120)
        val before = state
        walk.leave()
        assertEquals("the phone goes into the pocket", before, state)
        walk.look(null)
        assertEquals(before, state)
        walk.look(25.0)
        assertEquals(before, state)
        walk.begin()
        assertEquals(before, state)
        pass(273, 1.5, 120)
        assertEquals(1, kept.size)
        walk.leave()
        walk.look(null)
        assertEquals("what came of it waits to be seen", Stage.RECOVERY, state?.stage)
        pass(70, 0.0, 90)
        walk.look(null)
        assertEquals(End.Kept(kept.single().at), state?.end)
        walk.close()
        assertNull(state)
        walk.look(null)
        assertEquals("and then there may be another", Stage.LOOKING, state?.stage)
    }

    @Test
    fun `no walk is closed that isn't over`() = runTest {
        begun(bpm = 70)
        pass(100, 1.5, 120)
        walk.close()
        assertEquals(Stage.WALKING, state?.stage)
    }

    @Test
    fun `between two things that change the page is told nothing`() = runTest {
        begun(bpm = 70)
        pass(1, 0.0, 70)
        val countdown = state
        pass(5, 0.0, 70)
        assertEquals("the page's clock counts by itself", countdown, state)
        assertEquals(SystemClock.elapsedRealtime() + 4_000, state?.until)
        pass(5, 0.0, 70)
        val walking = state
        pass(3, 0.0, 70)
        assertEquals(walking, state)
        assertEquals(SystemClock.elapsedRealtime() + 356_000, state?.until)
    }

    @Test
    fun `the metres so far and the pulse are told while they are new`() = runTest {
        begun(bpm = 70)
        pass(70, 1.5, 110)
        assertEquals(90, state!!.metres!!, 4)
        assertEquals(110, state?.pulse)
        pass(20, 1.5)
        assertEquals(110, state?.pulse)
        pass(1, 1.5)
        assertNull("too old to pass for the pulse of now", state?.pulse)
        assertEquals(121, state!!.metres!!, 5)
    }

    @Test
    fun `a band that went quiet is asked again`() = runTest {
        walk().look(null)
        pass(5)
        assertEquals(listOf(true), pulseWanted)
        pass(1)
        assertEquals(listOf(true, true), pulseWanted)
        repeat(4) {
            pass(1, bpm = 70)
            pass(4)
        }
        assertEquals("it speaks", listOf(true, true), pulseWanted)
        pass(2)
        assertEquals(listOf(true, true, true), pulseWanted)
    }

    @Test
    fun `while the phone sleeps no timer runs, and each place that wakes it looks at the clock`() = runTest {
        begun()
        repeat(374) {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            second++
            found(1.5)
        }
        runCurrent()
        assertEquals(listOf("SOON", "COUNT", "GO", "FIVE_LEFT", "FOUR_LEFT", "HALFWAY", "TWO_LEFT", "ONE_LEFT", "STOP", "DONE"), guide.words.map { it.second.substringBefore(' ') }.distinct())
        assertEquals(1, kept.size)
    }

    @Test
    fun `a measured course goes by the taps, and asks nothing of the satellites`() = runTest {
        shadowOf(context).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        begunOnCourse()
        assertEquals("SOON_ON_COURSE", guide.words.single().second)
        assertFalse(searching)
        assertNull("the phone is in the hand", shadowOf(context).nextStartedService)
        assertEquals(30.0, state!!.lengthM!!, 0.0)
        pass(5)
        assertFalse("nobody walks yet", walk.turn())
        pass(5)
        repeat(17) {
            pass(21)
            assertTrue(walk.turn())
            assertEquals("at once", it + 1, state?.lengths)
        }
        assertFalse("a finger that touched twice", walk.turn())
        walk.takeBack()
        assertEquals(16, state?.lengths)
        assertTrue(walk.turn())
        pass(3)
        assertEquals("STOP", guide.words.last().second)
        pass(3)
        assertEquals(WalkDone.Course(30.0, 17), kept.single().course)
        assertEquals(514.0, kept.single().walked.metres, 1.0)
        assertEquals("DONE ${Math.round(kept.single().walked.metres)}", guide.words.last().second)
    }

    @Test
    fun `a course that nobody tapped was not measured`() = runTest {
        begunOnCourse()
        pass(374)
        assertEquals("UNTAPPED", guide.words.last().second)
        assertEquals(End.Unmeasured, state?.end)
        assertEquals(emptyList<WalkDone>(), kept)
    }

    /** Ends tapped every 20 seconds, but for the ones in [missed]. */
    private fun TestScope.tapped(vararg missed: Int) {
        begunOnCourse()
        pass(10)
        for (end in 1..18) {
            pass(20)
            if (end !in missed) assertTrue(walk.turn())
        }
        pass(3)
    }

    @Test
    fun `a tap that may be missing is asked for, and changes the walk that was kept`() = runTest {
        tapped(7)
        assertEquals(End.Kept(kept.single().at), state?.end)
        assertEquals(17, kept.single().course?.lengths)
        assertEquals("the seventh took twice as long", 7, state?.doubtful)
        walk.settle(missed = true)
        runCurrent()
        assertNull(state?.doubtful)
        assertEquals(18, kept.single().course?.lengths)
        assertEquals(540.0, kept.single().walked.metres, 0.5)
        assertEquals(18, state?.lengths)
    }

    @Test
    fun `whoever says that no tap is missing isn't asked again`() = runTest {
        tapped(7)
        walk.settle(missed = false)
        runCurrent()
        assertNull(state?.doubtful)
        assertEquals(17, kept.single().course?.lengths)
    }

    @Test
    fun `two taps may be missing`() = runTest {
        tapped(5, 12)
        assertEquals(5, state?.doubtful)
        walk.settle(missed = true)
        assertEquals("the twelfth, as they are counted now", 12, state?.doubtful)
        walk.settle(missed = true)
        runCurrent()
        assertNull(state?.doubtful)
        assertEquals(18, kept.single().course?.lengths)
    }

    @Test
    fun `another way to measure can be chosen until it begins`() = runTest {
        walk().look(null)
        pass(8, 0.0, 70)
        assertTrue(searching)
        walk.look(30.0)
        runCurrent()
        assertFalse(searching)
        assertEquals(30.0, state?.lengthM!!, 0.0)
        assertTrue(state!!.mayBegin)
        assertEquals("the band goes on telling the same body's pulse", 70, state?.pulse)
        walk.look(50.0)
        assertEquals(50.0, state?.lengthM!!, 0.0)
        pass(6)
        walk.look(null)
        runCurrent()
        assertTrue(searching)
        assertFalse("what it knew before is too old", state!!.mayBegin)
        assertEquals("one look, for the band", listOf(true), pulseWanted.distinct())
    }

    @Test
    fun `a phone that gives no place says so, and may be asked again or done without`() = runTest {
        val placeless = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? = if (name == LOCATION_SERVICE) null else super.getSystemService(name)
        }
        walk(placeless).look(null)
        assertFalse("it hasn't answered yet", state!!.failed)
        runCurrent()
        assertTrue(state!!.failed)
        assertFalse(state!!.mayBegin)
        walk.look(null)
        assertFalse("asked again", state!!.failed)
        runCurrent()
        assertTrue(state!!.failed)
        walk.look(null)
        walk.look(30.0)
        runCurrent()
        assertFalse("up and down a course nobody needs its place", state!!.failed)
        assertTrue(state!!.mayBegin)
    }

    @Test
    fun `whoever rested before choosing the course rested all the same`() = runTest {
        walk().look(null)
        pass(30, 0.0, 70)
        walk.look(30.0)
        walk.begin()
        pass(40)
        assertTrue(walk.turn())
        pass(340)
        assertEquals(70, kept.single().body.before)
        assertEquals(30.0, kept.single().course!!.lengthM, 0.0)
    }

    /** What a phone has that knows when something is right before its screen. */
    private fun nearnessKnown(known: Boolean = true) =
        shadowOf(context.getSystemService(PowerManager::class.java)).setIsWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, known)

    private fun level(lock: PowerManager.WakeLock) = ReflectionHelpers.getField<Int>(lock, "mFlags")

    @Test
    fun `in a pocket the screen goes dark until the walk is over`() = runTest {
        nearnessKnown()
        walk().look(null)
        assertTrue(walk.darkInPocket)
        val pocket = lock
        assertEquals(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, level(pocket))
        pass(8, 0.0)
        assertFalse("the page is being read, with a hand before it", pocket.isHeld)
        walk.begin()
        assertTrue(pocket.isHeld)
        pass(372, 1.5, 100)
        assertEquals(Stage.RECOVERY, state?.stage)
        assertTrue(pocket.isHeld)
        pass(64, 0.0, 90)
        assertEquals(Stage.OVER, state?.stage)
        assertFalse(pocket.isHeld)
    }

    @Test
    fun `a walk given up gives the screen back`() = runTest {
        nearnessKnown()
        begun()
        assertTrue(walk.darkInPocket)
        pass(100, 1.5)
        walk.stop()
        assertFalse(lock.isHeld)
    }

    @Test
    fun `on a measured course no hand before the phone darkens it`() = runTest {
        nearnessKnown()
        begunOnCourse()
        assertTrue(walk.darkInPocket)
        assertEquals(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, level(lock))
        assertFalse(lock.isHeld)
    }

    @Test
    fun `a phone that knows of no pocket walks all the same`() = runTest {
        begun()
        assertFalse(walk.darkInPocket)
        assertEquals(PowerManager.PARTIAL_WAKE_LOCK, level(lock))
        pass(375, 1.5)
        assertEquals(1, kept.size)
    }

    @Test
    fun `it isn't taken for a workout`() = runTest {
        begun()
        pass(30, 1.5)
        assertEquals("the app's service would say that a workout uses the location", emptySet<WorkoutGps>(), WorkoutGps.users.value)
    }

    @Test
    fun `whatever is pressed, in whatever order, nothing stays on`() {
        repeat(60) { seed ->
            val random = Random(seed)
            prepare()
            nearnessKnown(seed % 2 == 0)
            pulseWanted.clear()
            runTest {
                walk()
                val pressed = mutableListOf<String>()
                repeat(random.nextInt(4, 25)) {
                    when (random.nextInt(11)) {
                        0, 1 -> walk.look(null.also { pressed += "look" })
                        2 -> walk.look(30.0.also { pressed += "look at a course" })
                        3 -> walk.leave().also { pressed += "leave" }
                        4, 5 -> walk.begin().also { pressed += "begin" }
                        6 -> walk.stop().also { pressed += "stop" }
                        7 -> walk.skip().also { pressed += "skip" }
                        8 -> walk.close().also { pressed += "close" }
                        9 -> walk.settle(random.nextBoolean()).also { pressed += "settle" }
                        else -> repeat(random.nextInt(1, 20)) { walk.turn().also { pass(random.nextInt(5, 30), 1.4, 100) } }.also { pressed += "turns" }
                    }
                    val seconds = random.nextInt(0, 60)
                    pressed += "$seconds s"
                    if (seconds > 0) pass(seconds, 1.4, random.nextInt(60, 150).takeIf { random.nextBoolean() })
                }
                // Now the phone lies there, and nobody presses anything any more.
                walk.leave()
                pass(500, 1.4, 90)
                ShadowSystemClock.advanceBy(Duration.ofSeconds(15))
                shadowOf(Looper.getMainLooper()).idle()
                val told = "seed $seed: $pressed"
                assertTrue(told, state == null || state?.stage == Stage.OVER)
                assertFalse(told, searching)
                assertFalse(told, lock?.isHeld == true)
                assertFalse(told, guide.open)
                assertFalse(told, pulseWanted.lastOrNull() == true)
                state?.let { assertTrue(told, it.end != null) }
            }
            Dispatchers.resetMain()
        }
    }
}
