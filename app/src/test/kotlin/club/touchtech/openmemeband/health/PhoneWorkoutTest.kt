package club.touchtech.openmemeband.health

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.health.PhoneWorkout.News
import club.touchtech.openmemeband.protocol.activity.LiveRaw
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.features.Incoming
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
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
import org.robolectric.shadows.ShadowSystemClock

/** A workout the phone commands and keeps. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PhoneWorkoutTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()
    private val wrist = Wrist()
    private lateinit var store: HealthStore
    private lateinit var phone: PhoneWorkout
    private var process: Job? = null
    private var gpsEnabled = true

    /** Whether the app's service says that the location is on. */
    private val sharing get() = WorkoutGps.users.value.isNotEmpty()

    /** What was not for this one, but for the workouts begun on the wrist. */
    private val passedOn = mutableListOf<WorkoutMessage>()

    /** Whether the band's general live stream was wanted, each time that changed. */
    private val pulseWanted = mutableListOf<Boolean>()

    @Before
    fun prepare() {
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

    /**
     * The band, as its program was read to work: one workout at a time, which obeys only whoever began it. One begun by the
     * phone is counted aloud every second, shows the phone's numbers, and ends when the link drops.
     */
    private inner class Wrist {
        var sport: Int? = null
        var byPhone = false
        var paused = false
        var pulse: Int? = 120

        /** Seconds counted since it began. A second is worth three steps and three metres; ten are worth a calorie. */
        var seconds = 0

        /** Commands it doesn't obey, and ones it obeys without a word. */
        var deafTo = emptySet<Int>()
        var muteTo = emptySet<Int>()

        /** What it calls the sport, when that isn't what it was told, and whether it says that the phone began it. */
        var alias: Int? = null
        var marks = true

        /** Goes on without the link, which the program doesn't say. */
        var survives = false
        var hushed = false
        var say: (Incoming) -> Unit = {}

        val orders = mutableListOf<String>()
        val shown = mutableListOf<Message>()

        fun hear(bytes: ByteArray) {
            val command = Message(bytes)
            val subtype = command.int(2)!!
            val order = command.message(10)?.message(20)
            if (order != null) orders += "${NAMES[order.int(4)!!]} ${order.int(3)}"
            if (subtype in deafTo) return
            val answer = when (subtype) {
                26 -> WorkoutMessage.Answer(obey(order!!.int(4)!!, order.int(3)!!))
                29 -> WorkoutMessage.Running(sport?.let { alias ?: it }, paused, null, byPhone && sport != null && marks)
                49 -> return shown.plusAssign(command.message(10)!!.message(41)!!)
                else -> return
            }
            if (subtype !in muteTo) say(Incoming.Workout(answer))
        }

        private fun obey(order: Int, wanted: Int): Int = when {
            order == 0 && sport != null -> if (byPhone) 0 else 1
            order == 0 && wanted == NO_SUCH_SPORT -> 4
            order == 0 -> 0.also { begin(wanted, byPhone = true) }
            sport == null -> 2
            !byPhone -> 1
            else -> 0.also { if (order == 3) sport = null else paused = order == 1 }
        }

        fun begin(sport: Int, byPhone: Boolean) {
            this.sport = sport
            this.byPhone = byPhone
            paused = false
            seconds = 0
        }

        /** The finger on the wrist: 1 pauses, 2 goes on, 3 ends. */
        fun press(status: Int) {
            say(Incoming.Workout(WorkoutMessage.Status(null, sport, status, emptyList())))
            if (status == 3) sport = null else paused = status == 1
        }

        /** What it says this second, if anything. */
        fun count(): Incoming? {
            if (sport == null || !byPhone || paused) return null
            seconds++
            return Incoming.Workout(WorkoutMessage.Stats(pulse, seconds / 10, seconds * 3, seconds * 3)).takeUnless { hushed }
        }
    }

    private fun TestScope.phone(context: Context = this@PhoneWorkoutTest.context): PhoneWorkout {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val life = Job(backgroundScope.coroutineContext[Job]).also { process = it }
        wrist.say = { event ->
            backgroundScope.launch {
                delay(ANSWER_MS)
                deliver(event)
            }
        }
        link.onSend = wrist::hear
        phone = PhoneWorkout(context, link, backgroundScope + life, store, dispatcher, { ZONES }, { gpsEnabled }) { pulseWanted += it }
        return phone
    }

    private fun deliver(event: Incoming) {
        if (link.isReady && !phone.onBand(event)) passedOn += (event as Incoming.Workout).message
    }

    /** Time for the band to answer, and to answer what is said to that. */
    private fun TestScope.answers() {
        advanceTimeBy(5 * ANSWER_MS)
        runCurrent()
    }

    private fun TestScope.begun(sport: Int = TREADMILL): PhoneWorkout {
        phone().begin(sport)
        answers()
        return phone
    }

    /** The phone's clock, the band's count and, [moving], the way go on together. */
    private fun TestScope.pass(seconds: Int, moving: Boolean = false) = repeat(seconds) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        if (moving) fix(gone + 3)
        wrist.count()?.let(::deliver)
        advanceTimeBy(1_000)
        runCurrent()
    }

    private var gone = 0
    private var fixTime = 1_700_000_000L

    /** The GPS finds the phone [metres] north of where it began. */
    private fun fix(metres: Int, accuracy: Float = 5f) {
        gone = metres
        val location = Location(LocationManager.GPS_PROVIDER).apply {
            latitude = -23.5 + metres / 111_195.0
            longitude = -46.6
            this.accuracy = accuracy
            time = fixTime++ * 1000
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        shadowOf(context.getSystemService(LocationManager::class.java)).simulateLocation(location)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun carryAway() {
        link.isReady = false
        if (!wrist.survives && wrist.byPhone) wrist.sport = null
        phone.onDisconnected()
    }

    private fun TestScope.comeBack() {
        link.isReady = true
        phone.onConnected()
        answers()
    }

    /** Android closes the app, without a word to it, and it opens again [away] seconds later. */
    private fun TestScope.closedAndOpened(away: Int): PhoneWorkout {
        process?.cancel()
        link.isReady = false
        if (wrist.byPhone) wrist.sport = null
        val locations = context.getSystemService(LocationManager::class.java)
        shadowOf(locations).requestLocationUpdateListeners.forEach(locations::removeUpdates)
        WorkoutGps.users.value = emptySet()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(away.toLong()))
        phone().takeUp()
        runCurrent()
        return phone
    }

    private val live get() = phone.state.value.live
    private val told get() = phone.state.value.told?.news

    /** What the wrist shows: seconds, pulse, calories, metres and steps. */
    private val shows get() = wrist.shown.last().let { shown -> listOf(1, 2, 3, 4, 7).map { shown.int(it) } }

    private fun rows(table: String) = store.readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use { it.moveToFirst(); it.getInt(0) }

    // --- the start ---

    @Test
    fun `it begins once the band says yes`() = runTest {
        phone().begin(TREADMILL)
        assertEquals(listOf("start 3"), wrist.orders)
        assertEquals(TREADMILL, phone.state.value.starting)
        assertNull(live)
        answers()
        assertNull(phone.state.value.starting)
        assertTrue(live!!.running && live!!.byPhone)
        assertEquals(TREADMILL, live!!.sport)
        assertEquals(SystemClock.elapsedRealtime(), live!!.startedAt)
        assertEquals("the wrist has its first numbers", 0, wrist.shown.single().int(1))
    }

    @Test
    fun `a workout on the wrist stands in the way`() = runTest {
        wrist.begin(TREADMILL, byPhone = false)
        begun()
        assertEquals(PhoneWorkout.State(told = PhoneWorkout.Told(News.BUSY, TREADMILL)), phone.state.value)
        assertEquals("whoever follows those hears of it", listOf(WorkoutMessage.Running(TREADMILL, false, null, false)), passedOn)
    }

    @Test
    fun `a sport the band doesn't have`() = runTest {
        begun(NO_SUCH_SPORT)
        assertEquals(PhoneWorkout.State(told = PhoneWorkout.Told(News.NO_SUCH_SPORT, NO_SUCH_SPORT)), phone.state.value)
    }

    @Test
    fun `a band that doesn't know the command`() = runTest {
        wrist.deafTo = setOf(26)
        begun()
        assertTrue(phone.onBand(Incoming.Ack(8, 26, 1)))
        assertEquals(News.UNSUPPORTED, told)
        assertNull(phone.state.value.starting)
    }

    @Test
    fun `an answer that is only a status counts too`() = runTest {
        wrist.deafTo = setOf(26)
        begun()
        assertTrue(phone.onBand(Incoming.Ack(8, 26, 3)))
        assertEquals(News.REFUSED, told)
        phone.begin(TREADMILL)
        assertTrue(phone.onBand(Incoming.Ack(8, 26, 0)))
        assertEquals(TREADMILL, live!!.sport)
    }

    @Test
    fun `an answer to something else is left alone`() = runTest {
        wrist.deafTo = setOf(26)
        begun()
        assertFalse(phone.onBand(Incoming.Ack(8, 30, 1)))
        assertFalse(phone.onBand(Incoming.Ack(17, 26, 1)))
        assertEquals(TREADMILL, phone.state.value.starting)
    }

    @Test
    fun `out of reach it isn't even asked`() = runTest {
        link.isReady = false
        begun()
        assertEquals(PhoneWorkout.State(told = PhoneWorkout.Told(News.NOT_CONNECTED, TREADMILL)), phone.state.value)
        assertEquals(0, link.sent.size)
    }

    @Test
    fun `a band that says nothing is asked what it is doing before giving up`() = runTest {
        wrist.deafTo = setOf(26, 29)
        begun()
        pass(14)
        assertEquals(TREADMILL, phone.state.value.starting)
        assertEquals(0, link.count("8/29"))
        pass(1)
        assertEquals(1, link.count("8/29"))
        pass(5)
        assertEquals(PhoneWorkout.State(told = PhoneWorkout.Told(News.NO_ANSWER, TREADMILL)), phone.state.value)
    }

    @Test
    fun `it began though its yes got lost`() = runTest {
        wrist.muteTo = setOf(26)
        begun()
        pass(15)
        answers()
        assertEquals(TREADMILL, live!!.sport)
        assertNull(told)
    }

    @Test
    fun `a band that calls the sport something else has it going all the same`() = runTest {
        wrist.alias = FREESTYLE
        wrist.muteTo = setOf(26)
        begun()
        pass(15)
        answers()
        assertEquals(TREADMILL, live!!.sport)
        wrist.hushed = true
        pass(70)
        assertTrue("asked again on the way", link.count("8/29") > 1)
        assertEquals(TREADMILL, live!!.sport)
        assertEquals(0, passedOn.size)
    }

    @Test
    fun `it didn't begin and says so when asked`() = runTest {
        wrist.deafTo = setOf(26)
        begun()
        pass(15)
        answers()
        assertEquals(News.NO_ANSWER, told)
        assertNull(live)
    }

    @Test
    fun `a yes that comes after all is taken up`() = runTest {
        wrist.muteTo = setOf(26)
        wrist.deafTo = setOf(29)
        begun()
        pass(20)
        assertEquals(News.NO_ANSWER, told)
        wrist.deafTo = emptySet()
        deliver(Incoming.Workout(WorkoutMessage.Answer(0)))
        answers()
        assertEquals(TREADMILL, live!!.sport)
    }

    @Test
    fun `the link that drops before the yes means no start`() = runTest {
        phone().begin(TREADMILL)
        carryAway()
        assertEquals(PhoneWorkout.State(told = PhoneWorkout.Told(News.NOT_CONNECTED, TREADMILL)), phone.state.value)
    }

    @Test
    fun `a start right after an end out of reach, which the band already had`() = runTest {
        begun()
        pass(70)
        carryAway()
        phone.finish()
        link.isReady = true
        phone.begin(FREESTYLE)
        answers()
        assertEquals("the band had nothing to end", FREESTYLE, live!!.sport)
    }

    @Test
    fun `a start right after the band is back`() = runTest {
        phone().onConnected()
        phone.begin(TREADMILL)
        answers()
        assertEquals("that nothing ran before says nothing about it", TREADMILL, live!!.sport)
    }

    @Test
    fun `an order the link took with it is not waited for`() = runTest {
        begun()
        pass(70)
        wrist.deafTo = setOf(26)
        phone.finish()
        carryAway()
        wrist.deafTo = emptySet()
        comeBack()
        phone.begin(FREESTYLE)
        answers()
        assertEquals(FREESTYLE, live!!.sport)
    }

    @Test
    fun `a band that takes neither the end nor the start still has the old one`() = runTest {
        begun()
        pass(70)
        wrist.deafTo = setOf(26)
        phone.finish()
        phone.begin(FREESTYLE)
        pass(14)
        assertEquals(FREESTYLE, phone.state.value.starting)
        wrist.deafTo = emptySet()
        pass(1)
        answers()
        assertEquals(News.NO_ANSWER, told)
        assertNull(live)
        assertNull("told once more to end it", wrist.sport)
    }

    @Test
    fun `a start ends first what the band may still have going`() = runTest {
        wrist.survives = true
        begun()
        pass(70)
        carryAway()
        phone.finish()
        link.isReady = true
        phone.begin(FREESTYLE)
        answers()
        assertEquals(listOf("start 3", "finish 3", "start 8"), wrist.orders)
        assertEquals(FREESTYLE, live!!.sport)
    }

    @Test
    fun `what the band says of a start of ours is no other workout`() = runTest {
        begun(OUTDOOR_RUN)
        deliver(Incoming.Workout(WorkoutMessage.Open(OUTDOOR_RUN, listOf(1, 2, 3), null)))
        deliver(Incoming.Workout(WorkoutMessage.Status(null, OUTDOOR_RUN, 0, emptyList())))
        answers()
        assertEquals(OUTDOOR_RUN, live!!.sport)
        assertEquals("it gets the location it asked for", 1, link.count("8/30"))
        assertEquals(0, passedOn.size)
    }

    /** The page of a workout asks for the phone's location every five seconds, for as long as the screen of the band is lit. */
    private fun asks(sport: Int) = deliver(Incoming.Workout(WorkoutMessage.Open(sport, listOf(2), null)))

    @Test
    fun `it goes on though the band asks for the location all through it`() = runTest {
        for (sport in listOf(TREADMILL, OUTDOOR_RUN)) {
            begun(sport)
            val start = live!!.startedAt
            repeat(12) {
                asks(sport)
                pass(5)
            }
            assertEquals(sport, live?.sport)
            assertEquals(start, live!!.startedAt)
            assertNull(told)
            assertEquals("each time it gets its answer", 12, link.count("8/30"))
            assertEquals("none of it begins one on the wrist", emptyList<WorkoutMessage>(), passedOn)
            phone.finish()
            answers()
            link.sent.clear()
        }
    }

    @Test
    fun `each time that the band asks, it hears how good the phone's signal is by then`() = runTest {
        fun hears(sport: Int = OUTDOOR_RUN): Int? {
            asks(sport)
            return Message(link.sent.last()).message(10)!!.message(26)!!.int(3)
        }
        begun(OUTDOOR_RUN)
        assertEquals("no place yet", LiveWorkout.ACCURACY_UNKNOWN, hears())
        fix(0)
        assertEquals(LiveWorkout.ACCURACY_HIGH, hears())
        pass(1)
        fix(3, accuracy = 30f)
        assertEquals(LiveWorkout.ACCURACY_MEDIUM, hears())
        pass(11)
        assertEquals("no place for a while", LiveWorkout.ACCURACY_LOW, hears())
        gpsEnabled = false
        phone.checkLocation()
        assertEquals("nobody looks for one", LiveWorkout.ACCURACY_UNKNOWN, hears())
        phone.finish()
        answers()
        begun(TREADMILL)
        assertEquals("indoors it needs none", LiveWorkout.ACCURACY_LOW, hears(TREADMILL))
    }

    @Test
    fun `a question still on its way at the end is of the one that is over`() = runTest {
        begun(OUTDOOR_RUN)
        pass(90)
        wrist.deafTo = setOf(26)
        phone.finish()
        asks(OUTDOOR_RUN)
        assertEquals("the band still has it going", emptyList<WorkoutMessage>(), passedOn)
        wrist.deafTo = emptySet()
        pass(20)
        answers()
        assertNull("it is told once more to end it", wrist.sport)
        begun(OUTDOOR_RUN)
        pass(90)
        phone.finish()
        answers()
        asks(OUTDOOR_RUN)
        assertEquals("the band has just ended it", emptyList<WorkoutMessage>(), passedOn)
        pass(6)
        asks(OUTDOOR_RUN)
        assertEquals("by now it is of another page", 1, passedOn.size)
    }

    @Test
    fun `one start at a time, and none during a workout`() = runTest {
        phone().begin(TREADMILL)
        phone.begin(FREESTYLE)
        answers()
        phone.begin(FREESTYLE)
        answers()
        assertEquals(listOf("start 3"), wrist.orders)
        assertEquals(TREADMILL, live!!.sport)
    }

    @Test
    fun `what was told goes away once heard, or when another begins`() = runTest {
        link.isReady = false
        begun()
        phone.heardNews()
        assertNull(told)
        phone.begin(TREADMILL)
        assertEquals(News.NOT_CONNECTED, told)
        link.isReady = true
        phone.begin(TREADMILL)
        assertNull(told)
    }

    // --- while it runs ---

    @Test
    fun `each time the band counts, the wrist gets the numbers`() = runTest {
        begun()
        pass(60)
        assertEquals((0..60).toList(), wrist.shown.map { it.int(1) })
        assertEquals(listOf(60, 120, 6, 180, 180), shows)
        assertEquals(listOf(120, 6, 180), listOf(live!!.heartRate, live!!.kcal, live!!.distanceM))
        assertEquals(120, live!!.session!!.averageHeartRate)
        assertEquals(0, passedOn.size)
    }

    @Test
    fun `a band that counts nothing aloud shows the time all the same`() = runTest {
        wrist.hushed = true
        begun()
        repeat(60) {
            pass(1)
            phone.onPulse(pulse(143))
        }
        assertEquals("every second from the fourth on", listOf(0) + (4..60), wrist.shown.map { it.int(1) }.distinct())
        assertEquals(listOf(60, 143), shows.take(2))
        phone.finish()
        answers()
        assertEquals(143, store.workouts().single().avgHr)
    }

    @Test
    fun `outdoors the distance is the phone's`() = runTest {
        begun(OUTDOOR_RUN)
        assertTrue(sharing && live!!.active)
        fix(0)
        pass(60, moving = true)
        assertEquals(180.0, shows[3]!!.toDouble(), 2.0)
        wrist.seconds = 1_000
        pass(1, moving = true)
        assertEquals("not the band's", 183.0, shows[3]!!.toDouble(), 2.0)
        assertEquals(62, live!!.fixes)
    }

    @Test
    fun `indoors the phone's place is nobody's business`() = runTest {
        begun(TREADMILL)
        assertFalse(sharing || live!!.active)
    }

    @Test
    fun `without the phone's place the steps make the distance`() = runTest {
        gpsEnabled = false
        begun(OUTDOOR_RUN)
        assertFalse(sharing || live!!.active)
        pass(60)
        assertEquals(180, shows[3])
        phone.finish()
        gpsEnabled = true
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        answers()
        begun(OUTDOOR_RUN)
        assertFalse(sharing || live!!.active)
    }

    @Test
    fun `what the person decides about the location counts in the middle too`() = runTest {
        begun(OUTDOOR_RUN)
        gpsEnabled = false
        phone.checkLocation()
        assertFalse(sharing || live!!.active)
        gpsEnabled = true
        phone.checkLocation()
        assertTrue(sharing && live!!.active)
    }

    @Test
    fun `the GPS can be looked for before the start, and is let go without one`() = runTest {
        phone().look(OUTDOOR_RUN)
        runCurrent()
        assertTrue(sharing)
        assertEquals(PhoneWorkout.Place(), phone.state.value.place)
        fix(0, accuracy = 7.6f)
        assertEquals(PhoneWorkout.Place(8, at = SystemClock.elapsedRealtime()), phone.state.value.place)
        phone.look(null)
        assertFalse(sharing)
        assertNull(phone.state.value.place)
        phone.look(TREADMILL)
        assertNull(phone.state.value.place)
    }

    @Test
    fun `a phone that gives no place says so before the start`() = runTest {
        val placeless = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? = if (name == LOCATION_SERVICE) null else super.getSystemService(name)
        }
        phone(placeless).look(OUTDOOR_RUN)
        runCurrent()
        assertEquals(PhoneWorkout.Place(failed = true), phone.state.value.place)
        assertFalse(sharing)
        phone.look(OUTDOOR_RUN)
        assertEquals("asked again", PhoneWorkout.Place(), phone.state.value.place)
        phone.look(null)
        assertNull(phone.state.value.place)
    }

    @Test
    fun `the same place told twice is one`() = runTest {
        begun(OUTDOOR_RUN)
        fix(0)
        pass(1)
        fixTime--
        fix(0)
        assertEquals(1, live!!.fixes)
    }

    @Test
    fun `found before the start it stays, and the sheet that closes doesn't take it away`() = runTest {
        phone().look(OUTDOOR_RUN)
        runCurrent()
        fix(0)
        phone.begin(OUTDOOR_RUN)
        phone.look(null)
        assertTrue("until the band answers", sharing)
        answers()
        phone.look(null)
        assertTrue(sharing && live!!.active)
        pass(1, moving = true)
        assertEquals(1, live!!.fixes)
    }

    @Test
    fun `a start that fails lets the GPS go`() = runTest {
        phone().look(OUTDOOR_RUN)
        wrist.begin(FREESTYLE, byPhone = false)
        phone.begin(OUTDOOR_RUN)
        answers()
        assertEquals(News.BUSY, told)
        assertTrue("the sheet is still open", sharing)
        phone.begin(OUTDOOR_RUN)
        phone.look(null)
        answers()
        assertFalse(sharing)
    }

    // --- pauses ---

    @Test
    fun `a pause from the phone stops the clock, and going on moves it`() = runTest {
        begun()
        val began = live!!.startedAt!!
        pass(60)
        phone.pause()
        assertEquals(began + 60_000, live!!.pausedAt)
        answers()
        assertTrue(wrist.paused)
        pass(30)
        phone.resume()
        assertNull(live!!.pausedAt)
        assertEquals(began + 30_000, live!!.startedAt)
        answers()
        assertFalse(wrist.paused)
        pass(60)
        assertEquals(listOf(120, 120, 12, 360, 360), shows)
        assertEquals(listOf("start 3", "pause 3", "resume 3"), wrist.orders)
    }

    @Test
    fun `a pause on the wrist does the same, and is not said back`() = runTest {
        begun()
        pass(60)
        wrist.press(1)
        answers()
        assertNotNull(live!!.pausedAt)
        pass(30)
        wrist.press(2)
        answers()
        assertNull(live!!.pausedAt)
        pass(60)
        assertEquals(120, shows[0])
        assertEquals(listOf("start 3"), wrist.orders)
        assertEquals(0, passedOn.size)
    }

    @Test
    fun `a press that changes nothing is not said to the band`() = runTest {
        begun()
        phone.resume()
        phone.pause()
        phone.pause()
        answers()
        assertEquals(listOf("start 3", "pause 3"), wrist.orders)
    }

    @Test
    fun `a pause the band didn't take is said again`() = runTest {
        begun()
        pass(60)
        wrist.deafTo = setOf(26)
        phone.pause()
        pass(14)
        wrist.deafTo = emptySet()
        pass(1)
        answers()
        assertTrue(wrist.paused)
        assertEquals(listOf("start 3", "pause 3", "pause 3"), wrist.orders)
        pass(40)
        assertEquals("and not once more", 3, wrist.orders.size)
    }

    @Test
    fun `a pause the band took without a word is not`() = runTest {
        begun()
        pass(60)
        wrist.muteTo = setOf(26)
        phone.pause()
        pass(40)
        assertEquals(listOf("start 3", "pause 3"), wrist.orders)
        assertNotNull(live!!.pausedAt)
    }

    @Test
    fun `a band that never takes the pause doesn't undo it`() = runTest {
        begun()
        pass(60)
        wrist.deafTo = setOf(26)
        phone.pause()
        pass(100)
        assertEquals("said again three times", 4, wrist.orders.count { it == "pause 3" })
        assertNotNull(live!!.pausedAt)
        phone.resume()
        phone.pause()
        pass(100)
        assertEquals("and as often for the next", 8, wrist.orders.count { it == "pause 3" })
    }

    @Test
    fun `a pause forgotten for two hours ends it where it began, on the wrist too`() = runTest {
        begun()
        pass(90)
        phone.pause()
        answers()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(119))
        deliver(Incoming.Workout(WorkoutMessage.Stats(80, 9, 270, 270)))
        pass(2)
        assertNotNull(live!!.pausedAt)
        pass(60)
        assertNull(live)
        assertNull(wrist.sport)
        val w = store.workouts().single()
        assertEquals(listOf(90L, 90L), listOf(w.durationS!!.toLong(), w.end - w.start))
        assertEquals(News.CUT, told)
    }

    @Test
    fun `an order that finds no workout ends it where it was last seen`() = runTest {
        begun()
        pass(90)
        wrist.sport = null
        pass(20)
        phone.pause()
        answers()
        assertNull(live)
        assertEquals(90, store.workouts().single().durationS)
    }

    // --- the end ---

    @Test
    fun `the end puts it in the history, with every reading`() = runTest {
        begun()
        pass(20)
        assertEquals("not every second", 0, rows("workout_samples"))
        pass(105)
        phone.finish()
        assertNull("at once", live)
        answers()
        assertNull(wrist.sport)
        val w = store.workouts().single()
        assertTrue(w.fromPhone)
        assertEquals(listOf(TREADMILL, 125, 375, 12, 375), listOf(w.sport, w.durationS, w.distanceM, w.kcal, w.steps))
        assertEquals(listOf(120, 120, 120, 333, 180), listOf(w.avgHr, w.maxHr, w.minHr, w.avgPaceS, w.avgCadence))
        assertEquals(w.start + 125, w.end)
        assertEquals("Sao Paulo, where the tests run", -3 * 3600, w.tz)
        assertEquals((1..125L).map { w.start + it }, store.samples(w.start).map { it.time })
        assertEquals(HealthStore.Sample(w.end, 120, 3.0, 180), store.samples(w.start).last())
        assertEquals(PhoneWorkout.Told(News.SAVED, TREADMILL, w.start), phone.state.value.told)
    }

    @Test
    fun `a sport not done on foot has neither steps nor a distance`() = runTest {
        begun(FREESTYLE)
        pass(70)
        phone.finish()
        answers()
        val w = store.workouts().single()
        assertEquals(listOf(8, 8, 7, null, null, null, null), listOf(w.sport, w.fileSubtype, w.kcal, w.distanceM, w.steps, w.avgPaceS, w.avgCadence))
    }

    @Test
    fun `what stayed at nought is left out`() = runTest {
        wrist.hushed = true
        begun()
        repeat(70) {
            deliver(Incoming.Workout(WorkoutMessage.Stats(90, 0, 0, 0)))
            pass(1)
        }
        phone.finish()
        answers()
        val w = store.workouts().single()
        assertEquals(listOf(90, null, null, null, null), listOf(w.avgHr, w.kcal, w.distanceM, w.steps, w.avgCadence))
    }

    @Test
    fun `outdoors with the way it went`() = runTest {
        begun(OUTDOOR_RUN)
        fix(0)
        pass(120, moving = true)
        phone.finish()
        answers()
        val w = store.workouts().single()
        assertEquals(360.0, w.distanceM!!.toDouble(), 3.0)
        assertTrue(w.phoneGps)
        val route = store.route(w.start)
        assertEquals("a step every six metres", 60.0, route.size.toDouble(), 2.0)
        assertEquals(-23.5, route.first().lat, 1e-6)
        assertFalse(sharing)
    }

    @Test
    fun `on a full phone it waits for room, with its way and every reading`() = runTest {
        begun(OUTDOOR_RUN)
        fix(0)
        pass(60, moving = true)
        val history = FullHistory(store).apply { fill() }
        pass(60, moving = true)
        phone.finish()
        answers()
        assertEquals(emptyList<HealthStore.Workout>(), store.workouts())
        assertEquals("nobody opens the page of what isn't there yet", null, told)
        history.makeRoom()
        Unsaved.tryAgain()
        runCurrent()
        val w = store.workouts().single()
        assertEquals(PhoneWorkout.Told(News.SAVED, OUTDOOR_RUN, w.start), phone.state.value.told)
        assertEquals(120, w.durationS)
        assertEquals((0..120L).map { w.start + it }, store.samples(w.start).map { it.time })
        assertEquals("a step every six metres", 60.0, store.route(w.start).size.toDouble(), 2.0)
        assertTrue(w.phoneGps)
    }

    @Test
    fun `the end pressed on the wrist saves it too`() = runTest {
        begun()
        pass(120)
        wrist.press(3)
        answers()
        assertNull(live)
        assertEquals(120, store.workouts().single().durationS)
        assertEquals("nothing is said back", listOf("start 3"), wrist.orders)
        assertEquals(News.SAVED, told)
        assertEquals(0, passedOn.size)
    }

    @Test
    fun `too short to keep, it leaves nothing behind`() = runTest {
        begun(OUTDOOR_RUN)
        fix(0)
        pass(31, moving = true)
        assertTrue("written down on the way", rows("workout_samples") > 0)
        phone.finish()
        answers()
        assertEquals(PhoneWorkout.Told(News.TOO_SHORT, OUTDOOR_RUN), phone.state.value.told)
        assertEquals(0, rows("workouts") + rows("workout_samples") + rows("route"))
    }

    @Test
    fun `what the band still counts after the end belongs to nobody`() = runTest {
        begun()
        pass(120)
        phone.finish()
        wrist.say(Incoming.Workout(WorkoutMessage.Stats(120, 12, 360, 360)))
        answers()
        assertNull(live)
        assertEquals(0, passedOn.size)
        pass(6)
        deliver(Incoming.Workout(WorkoutMessage.Stats(120, 1, 3, 3)))
        assertEquals("a later workout is another's", 1, passedOn.size)
    }

    @Test
    fun `ended here and then on the wrist too`() = runTest {
        begun()
        pass(70)
        wrist.deafTo = setOf(26)
        phone.finish()
        wrist.press(3)
        answers()
        pass(30)
        assertEquals("the end of another's", emptyList<WorkoutMessage>(), passedOn.filterIsInstance<WorkoutMessage.Status>())
        assertEquals(listOf("start 3", "finish 3"), wrist.orders)
        assertEquals(1, store.workouts().size)
    }

    @Test
    fun `an end the band didn't take is said again`() = runTest {
        begun()
        pass(120)
        wrist.deafTo = setOf(26)
        phone.finish()
        pass(14)
        assertEquals("saved without waiting", 120, store.workouts().single().durationS)
        wrist.deafTo = emptySet()
        pass(1)
        answers()
        assertNull(wrist.sport)
        assertEquals(listOf("start 3", "finish 3", "finish 3"), wrist.orders)
        assertEquals("what it counted meanwhile started nothing", 0, passedOn.size)
        assertNull(live)
    }

    @Test
    fun `the end can't wait for the band to come back`() = runTest {
        wrist.survives = true
        begun()
        pass(120)
        carryAway()
        phone.finish()
        runCurrent()
        assertNull(live)
        assertEquals(120, store.workouts().single().durationS)
        comeBack()
        assertNull("told as soon as it is back", wrist.sport)
        assertEquals(1, store.workouts().size)
        assertNull(live)
    }

    @Test
    fun `finished while the band is being told to begin again, it is told to stop`() = runTest {
        begun()
        pass(120)
        carryAway()
        pass(5)
        link.isReady = true
        phone.onConnected()
        advanceTimeBy(ANSWER_MS + 10)
        runCurrent()
        assertEquals(listOf("start 3", "start 3"), wrist.orders)
        phone.finish()
        answers()
        assertNull(wrist.sport)
        assertNull(live)
        assertEquals(1, store.workouts().size)
    }

    // --- the link ---

    @Test
    fun `it goes on without the link, and the band begins again when it is back`() = runTest {
        begun()
        pass(60)
        carryAway()
        val lost = SystemClock.elapsedRealtime()
        assertEquals(lost, live!!.lostAt)
        assertTrue("still going on", live!!.running)
        assertNull(live!!.pulse(lost))
        pass(30)
        phone.onDisconnected()
        assertEquals("said again on every step of the reconnecting", lost, live!!.lostAt)
        comeBack()
        assertEquals(listOf("start 3", "start 3"), wrist.orders)
        assertNull(live!!.lostAt)
        pass(60)
        assertEquals(listOf(150, 120, 12, 360, 360), shows)
        assertEquals("its pulse is there in time", emptyList<Boolean>(), pulseWanted)
    }

    /** The phone finds out up to a minute and a half after the band's last word, and the way goes on without either. */
    @Test
    fun `out of reach begins with the band's last word, also after the app was closed`() = runTest {
        begun(OUTDOOR_RUN)
        pass(60, moving = true)
        val last = SystemClock.elapsedRealtime().also { link.heardAt = it }
        wrist.hushed = true
        pass(50, moving = true)
        carryAway()
        assertEquals(last, live!!.lostAt)
        pass(120, moving = true)
        closedAndOpened(away = 20)
        assertEquals(last, live!!.lostAt)
    }

    @Test
    fun `paused, it comes back paused`() = runTest {
        begun()
        pass(60)
        carryAway()
        phone.pause()
        pass(30)
        comeBack()
        assertEquals(listOf("start 3", "start 3", "pause 3"), wrist.orders)
        assertTrue(wrist.paused)
        assertNotNull(live!!.pausedAt)
        assertNull(live!!.lostAt)
    }

    @Test
    fun `a pause pressed out of reach is told to a band that went on`() = runTest {
        wrist.survives = true
        begun()
        pass(60)
        carryAway()
        phone.pause()
        comeBack()
        assertEquals(listOf("start 3", "pause 3"), wrist.orders)
        assertTrue(wrist.paused)
        assertNotNull(live!!.pausedAt)
    }

    @Test
    fun `a pause pressed before the band has begun again`() = runTest {
        begun()
        pass(60)
        carryAway()
        wrist.deafTo = setOf(29)
        comeBack()
        phone.pause()
        answers()
        assertNotNull("the band has nothing to pause yet", live)
        pass(5)
        answers()
        assertEquals(listOf("start 3", "start 3", "pause 3"), wrist.orders)
        assertTrue(wrist.paused)
    }

    @Test
    fun `a pause taken by the band doesn't stand against what the wrist did since`() = runTest {
        wrist.survives = true
        begun()
        pass(60)
        phone.pause()
        answers()
        carryAway()
        wrist.paused = false
        comeBack()
        assertNull(live!!.pausedAt)
        assertEquals(listOf("start 3", "pause 3"), wrist.orders)
    }

    @Test
    fun `a pause pressed out of reach is where a forgotten one ends`() = runTest {
        begun()
        pass(90)
        carryAway()
        pass(60)
        phone.pause()
        ShadowSystemClock.advanceBy(Duration.ofHours(2))
        pass(1)
        val w = store.workouts().single()
        assertEquals(listOf(150L, 150L), listOf(w.durationS!!.toLong(), w.end - w.start))
    }

    @Test
    fun `a band that doesn't mark it as the phone's has it going all the same`() = runTest {
        wrist.marks = false
        wrist.survives = true
        begun()
        pass(10)
        wrist.hushed = true
        pass(70)
        assertTrue("asked on the way", link.count("8/29") > 0)
        assertEquals(TREADMILL, live!!.sport)
        carryAway()
        comeBack()
        assertEquals("told to begin, to learn whose it is", listOf("start 3", "start 3"), wrist.orders)
        assertEquals(TREADMILL, live!!.sport)
        assertNull(live!!.lostAt)
    }

    @Test
    fun `going on after a long pause out of reach is a sign of it`() = runTest {
        begun()
        pass(90)
        phone.pause()
        answers()
        carryAway()
        ShadowSystemClock.advanceBy(Duration.ofHours(1))
        phone.resume()
        pass(40)
        assertEquals(TREADMILL, live!!.sport)
        assertNull(live!!.pausedAt)
    }

    @Test
    fun `what was on its way when the link dropped doesn't bring it back`() = runTest {
        begun()
        pass(60)
        carryAway()
        phone.onBand(Incoming.Workout(WorkoutMessage.Stats(120, 6, 183, 183)))
        phone.onBand(Incoming.Workout(WorkoutMessage.Running(TREADMILL, paused = false, usesGps = null, byPhone = true)))
        pass(6)
        phone.onPulse(pulse(120))
        assertNotNull(live!!.lostAt)
        assertNull(live!!.pulse(SystemClock.elapsedRealtime()))
    }

    @Test
    fun `a band that kept it going is not told to begin`() = runTest {
        wrist.survives = true
        begun()
        pass(60)
        carryAway()
        pass(30)
        comeBack()
        assertEquals(listOf("start 3"), wrist.orders)
        assertNull(live!!.lostAt)
    }

    @Test
    fun `a pause it missed is taken from what the band says`() = runTest {
        wrist.survives = true
        begun()
        pass(60)
        carryAway()
        wrist.paused = true
        comeBack()
        assertNotNull(live!!.pausedAt)
        carryAway()
        wrist.paused = false
        comeBack()
        assertNull(live!!.pausedAt)
        assertEquals(listOf("start 3"), wrist.orders)
    }

    @Test
    fun `another begun on the wrist meanwhile ends it where the link dropped`() = runTest {
        for (sport in listOf(FREESTYLE, TREADMILL)) {
            begun()
            pass(90)
            carryAway()
            wrist.begin(sport, byPhone = false)
            pass(60)
            comeBack()
            answers()
            assertNull(live)
            assertEquals(90, store.workouts().first().durationS)
            assertEquals(PhoneWorkout.Told(News.CUT, TREADMILL, store.workouts().first().start), phone.state.value.told)
            assertEquals("the other one goes on, for whoever follows those", sport, passedOn.filterIsInstance<WorkoutMessage.Running>().last().sport)
            store.deleteWorkoutsRange(0, Long.MAX_VALUE)
            wrist.sport = null
        }
    }

    @Test
    fun `ten minutes out of reach end it where it was last seen`() = runTest {
        begun()
        pass(90)
        carryAway()
        pass(590)
        assertTrue(live!!.running)
        pass(40)
        assertNull(live)
        val w = store.workouts().single()
        assertEquals(listOf(90L, 90L), listOf(w.durationS!!.toLong(), w.end - w.start))
        assertEquals(News.CUT, told)
        comeBack()
        assertEquals("over for good", listOf("start 3"), wrist.orders)
    }

    @Test
    fun `outdoors the way alone keeps it going`() = runTest {
        begun(OUTDOOR_RUN)
        fix(0)
        pass(60, moving = true)
        carryAway()
        assertTrue(sharing)
        pass(900, moving = true)
        assertEquals(2_880.0, live!!.distanceM!!.toDouble(), 20.0)
        phone.finish()
        answers()
        assertEquals(960, store.workouts().single().durationS)
    }

    @Test
    fun `standing still out of reach ends it where it stopped, and nothing is kept of the time after`() = runTest {
        begun(OUTDOOR_RUN)
        fix(0)
        pass(90, moving = true)
        carryAway()
        repeat(620) {
            pass(1)
            fix(gone)
        }
        assertNull(live)
        answers()
        val w = store.workouts().single()
        assertEquals(90.0, (w.end - w.start).toDouble(), 2.0)
        assertEquals(w.end, store.samples(w.start).last().time)
        assertTrue(store.route(w.start).last().time <= fixTime - 620)
    }

    @Test
    fun `a pause out of reach has two hours`() = runTest {
        begun()
        pass(90)
        phone.pause()
        answers()
        carryAway()
        pass(1_800)
        assertNotNull(live!!.pausedAt)
        ShadowSystemClock.advanceBy(Duration.ofHours(2))
        pass(40)
        assertNull(live)
        assertEquals(90, store.workouts().single().durationS)
    }

    @Test
    fun `a band that doesn't say what it is doing is told to begin all the same`() = runTest {
        begun()
        pass(60)
        carryAway()
        wrist.deafTo = setOf(29)
        comeBack()
        assertEquals(1, wrist.orders.size)
        pass(5)
        answers()
        assertEquals(listOf("start 3", "start 3"), wrist.orders)
        assertNull(live!!.lostAt)
    }

    @Test
    fun `it keeps trying to begin again`() = runTest {
        begun()
        pass(60)
        carryAway()
        wrist.deafTo = setOf(26)
        comeBack()
        pass(20)
        assertNotNull(live!!.lostAt)
        wrist.deafTo = emptySet()
        pass(40)
        assertNull(live!!.lostAt)
        assertEquals(TREADMILL, wrist.sport)
        assertNull("nothing to tell", told)
    }

    // --- silence ---

    @Test
    fun `a band gone quiet is asked, and ends it if nothing runs`() = runTest {
        begun()
        pass(90)
        wrist.hushed = true
        pass(200)
        assertEquals("it says that it runs", TREADMILL, live!!.sport)
        assertEquals("once a minute", 3, link.count("8/29"))
        wrist.sport = null
        pass(61)
        answers()
        assertNull(live)
        assertEquals(News.CUT, told)
    }

    @Test
    fun `silence alone ends nothing while the band is there`() = runTest {
        begun()
        pass(90)
        wrist.hushed = true
        wrist.deafTo = setOf(29)
        pass(20 * 60)
        assertEquals(TREADMILL, live!!.sport)
        assertNull(live!!.lostAt)
    }

    @Test
    fun `quiet in a pause means nothing`() = runTest {
        begun()
        pass(90)
        phone.pause()
        answers()
        pass(300)
        assertEquals(0, link.count("8/29"))
        assertNotNull(live!!.pausedAt)
    }

    // --- the wrist's own ---

    @Test
    fun `one that begins on the wrist means that this one is over`() = runTest {
        for (sport in listOf(FREESTYLE, TREADMILL)) {
            passedOn.clear()
            begun()
            pass(90)
            val start = WorkoutMessage.Status(null, sport, 0, emptyList())
            deliver(Incoming.Workout(start))
            answers()
            assertNull(live)
            assertEquals(90, store.workouts().first().durationS)
            assertEquals(listOf(start), passedOn)
            store.deleteWorkoutsRange(0, Long.MAX_VALUE)
            wrist.sport = null
        }
    }

    @Test
    fun `without a workout here nothing is taken from the wrist's`() = runTest {
        phone()
        val theirs = listOf(
            WorkoutMessage.Open(OUTDOOR_RUN, listOf(1, 2), null), WorkoutMessage.Status(null, OUTDOOR_RUN, 0, emptyList()),
            WorkoutMessage.Stats(120, 1, 3, 3), WorkoutMessage.Running(OUTDOOR_RUN, false, true, false), WorkoutMessage.Running(null, false, null, false),
        )
        theirs.forEach { deliver(Incoming.Workout(it)) }
        assertEquals(theirs, passedOn)
        assertEquals(PhoneWorkout.State(), phone.state.value)
    }

    @Test
    fun `one of ours that nobody here knows of is taken up`() = runTest {
        phone()
        wrist.begin(TREADMILL, byPhone = true)
        comeBack()
        assertEquals(TREADMILL, live!!.sport)
        pass(10)
        assertEquals(10, shows[0])
    }

    // --- the app closed in the middle ---

    @Test
    fun `closed just after it began it goes on all the same`() = runTest {
        begun()
        pass(5)
        closedAndOpened(away = 5)
        assertEquals(TREADMILL, live!!.sport)
    }

    @Test
    fun `closed after a pause its time is still left out`() = runTest {
        begun()
        pass(30)
        phone.pause()
        answers()
        pass(20)
        phone.resume()
        answers()
        pass(30)
        closedAndOpened(away = 10)
        comeBack()
        pass(10)
        assertEquals(80, shows[0])
    }

    @Test
    fun `closed by Android it goes on where it was`() = runTest {
        wrist.pulse = 100
        begun()
        val began = live!!.startedAt
        pass(90)
        closedAndOpened(away = 20)
        assertEquals(began, live!!.startedAt)
        assertEquals(listOf(9, 270), listOf(live!!.kcal, live!!.distanceM))
        assertNotNull("until the band speaks", live!!.lostAt)
        wrist.pulse = 140
        comeBack()
        pass(60)
        assertEquals(listOf(170, 140, 15, 450, 450), shows)
        phone.finish()
        answers()
        val w = store.workouts().single()
        assertEquals(170, w.durationS)
        assertEquals("a minute and a half at 100 and one at 140", listOf(116, 140, 100), listOf(w.avgHr, w.maxHr, w.minHr))
        assertEquals(150, store.samples(w.start).size)
    }

    /** The answer from before would end the rules that hold during a workout, in the middle of it, and take its notice out of the shade. */
    @Test
    fun `whoever asks as the app opens again hears at once that it goes on`() = runTest {
        begun()
        pass(90)
        process?.cancel()
        link.isReady = false
        val hub = HealthHub(context, link, backgroundScope)
        runCurrent()
        assertFalse(hub.workout.value.running)
        hub.phone.takeUp()
        val heard = mutableListOf<Boolean>()
        backgroundScope.launch { hub.workout.collect { heard += it.running } }
        assertTrue("whoever looks", hub.workout.value.running)
        runCurrent()
        assertEquals("whoever listens", listOf(true), heard)
    }

    @Test
    fun `outdoors the GPS goes on too`() = runTest {
        begun(OUTDOOR_RUN)
        fix(0)
        pass(90, moving = true)
        closedAndOpened(away = 5)
        assertTrue(sharing && live!!.active)
        fix(gone + 15)
        pass(30, moving = true)
        assertEquals(375.0, live!!.distanceM!!.toDouble(), 8.0)
    }

    @Test
    fun `opened too late it is saved as it was`() = runTest {
        begun()
        pass(90)
        closedAndOpened(away = 11 * 60)
        answers()
        assertNull(live)
        val w = store.workouts().single()
        assertEquals(listOf(90L, 90L), listOf(w.durationS!!.toLong(), w.end - w.start))
        assertEquals(90, store.samples(w.start).size)
        assertEquals(News.CUT, told)
        closedAndOpened(away = 1)
        assertNull("once", told)
    }

    @Test
    fun `after a restart of the phone too`() = runTest {
        begun()
        pass(90)
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 7)
        closedAndOpened(away = 20)
        answers()
        assertNull(live)
        assertEquals(90, store.workouts().single().durationS)
    }

    @Test
    fun `closed in a pause it stays paused`() = runTest {
        begun()
        pass(60)
        phone.pause()
        answers()
        closedAndOpened(away = 30 * 60)
        assertNotNull(live!!.pausedAt)
        comeBack()
        assertEquals(listOf("start 3", "pause 3", "start 3", "pause 3"), wrist.orders)
        phone.resume()
        answers()
        pass(60)
        assertEquals(120, shows[0])
    }

    // --- the pulse ---

    @Test
    fun `a pulse missing from the count is taken from the general stream`() = runTest {
        wrist.pulse = null
        begun()
        pass(8)
        assertEquals(emptyList<Boolean>(), pulseWanted)
        pass(1)
        assertEquals(listOf(true), pulseWanted)
        phone.onPulse(pulse(143))
        pass(1)
        assertEquals(143, shows[1])
        assertEquals(143, live!!.heartRate)
        wrist.pulse = 120
        pass(29)
        assertEquals("a single pulse is no stream", listOf(true), pulseWanted)
        pass(5)
        assertEquals(listOf(true, false), pulseWanted)
    }

    @Test
    fun `its own pulse comes first, and nought is none`() = runTest {
        begun()
        pass(10)
        phone.onPulse(pulse(90))
        assertEquals(120, live!!.heartRate)
        wrist.pulse = null
        pass(30)
        phone.onPulse(pulse(0))
        assertNull("the band is still measuring", live!!.heartRate)
        phone.onPulse(pulse(90))
        assertEquals(90, live!!.heartRate)
    }

    @Test
    fun `a pulse of the general stream counts for five seconds, and shows for twenty more`() = runTest {
        wrist.pulse = null
        begun()
        phone.onPulse(pulse(143))
        pass(25)
        assertEquals(listOf(143, 143), listOf(live!!.heartRate, shows[1]))
        pass(1)
        assertEquals(listOf(null, 0), listOf(live!!.heartRate, shows[1]))
        pass(50)
        phone.finish()
        answers()
        assertEquals(5, store.samples(store.workouts().single().start).count { it.hr != null })
    }

    @Test
    fun `the general stream is asked for again while it is silent, and not out of reach`() = runTest {
        wrist.pulse = null
        begun()
        pass(39)
        assertEquals(listOf(true), pulseWanted)
        pass(1)
        assertEquals(listOf(true, true), pulseWanted)
        carryAway()
        assertEquals(listOf(true, true, false), pulseWanted)
    }

    @Test
    fun `in a pause the pulse comes from the general stream`() = runTest {
        begun()
        pass(20)
        phone.pause()
        answers()
        pass(10)
        assertEquals(listOf(true), pulseWanted)
        phone.onPulse(pulse(95))
        assertEquals(95, live!!.heartRate)
    }

    @Test
    fun `with the phone asleep every message looks after it`() = runTest {
        wrist.pulse = null
        begun()
        // No timer runs: only the clock and the band go on.
        repeat(40) {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            deliver(wrist.count()!!)
        }
        assertEquals(listOf(true, true), pulseWanted)
        wrist.deafTo = setOf(26)
        phone.pause()
        phone.resume()
        repeat(15) {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            deliver(wrist.count()!!)
        }
        assertEquals("an order without an answer", 1, link.count("8/29"))
    }

    @Test
    fun `with the phone asleep and a band that counts nothing aloud the pulse keeps the wrist going`() = runTest {
        wrist.hushed = true
        begun()
        repeat(60) {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            phone.onPulse(pulse(143))
        }
        assertEquals(listOf(60, 143), shows.take(2))
    }

    @Test
    fun `ten minutes into a pause the general stream is let go, until it goes on`() = runTest {
        wrist.pulse = null
        begun()
        pass(9)
        phone.pause()
        answers()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(9))
        pass(1)
        assertTrue(pulseWanted.last())
        ShadowSystemClock.advanceBy(Duration.ofMinutes(1))
        pass(1)
        assertFalse(pulseWanted.last())
        phone.resume()
        answers()
        pass(1)
        assertTrue(pulseWanted.last())
    }

    @Test
    fun `the end lets the general stream go`() = runTest {
        wrist.pulse = null
        begun()
        pass(70)
        phone.finish()
        answers()
        assertEquals(false, pulseWanted.last())
    }

    @Test
    fun `the report says what the band answered, and never a value`() = runTest {
        begun()
        pass(75)
        phone.finish()
        answers()
        val text = phone.report().joinToString()
        for (part in listOf("sport 3: SAVED", "8/26 answer 0: 2", "8/50: 75", "8/50 with a pulse: 75")) assertTrue("$part in $text", part in text)
        assertFalse(text, "120" in text)
        closedAndOpened(away = 1)
        assertEquals("it outlives the app", text, phone.report().joinToString())
    }

    @Test
    fun `the report says what only a real band can tell`() = runTest {
        begun(OUTDOOR_RUN)
        deliver(Incoming.Workout(WorkoutMessage.Status(null, OUTDOOR_RUN, 0, emptyList())))
        pass(70)
        wrist.press(1)
        answers()
        deliver(Incoming.Workout(WorkoutMessage.Stats(120, 7, 210, 210, LiveRaw(fields = setOf(11, 12)))))
        carryAway()
        comeBack()
        phone.finish()
        answers()
        val text = phone.report().joinToString()
        for (part in listOf("8/26 status 0: 1", "8/26 status 1: 1", "8/50 in a pause: 1", "8/50 field 11: 1", "link lost: 1", "8/29 none: 1")) {
            assertTrue("$part in $text", part in text)
        }
    }

    @Test
    fun `a start that failed is in the report too`() = runTest {
        begun(NO_SUCH_SPORT)
        closedAndOpened(away = 1)
        val text = phone.report().joinToString()
        for (part in listOf("sport 1001: NO_SUCH_SPORT", "8/26 answer 4: 1")) assertTrue("$part in $text", part in text)
    }

    @Test
    fun `the report has the last five, and a start out of reach adds none`() = runTest {
        begun(NO_SUCH_SPORT)
        for (sport in listOf(TREADMILL, FREESTYLE, TREADMILL, FREESTYLE, OUTDOOR_RUN)) {
            phone.begin(sport)
            answers()
            phone.finish()
            answers()
        }
        carryAway()
        phone.begin(TREADMILL)
        assertEquals(News.NOT_CONNECTED, told)
        assertEquals(listOf(1, 8, 3, 8, 3), phone.report().map { it.substringAfter("sport ").substringBefore(":").toInt() })
    }

    @Test
    fun `without any the report says so`() = runTest {
        assertEquals(1, phone().report().size)
    }

    private fun pulse(bpm: Int) = RealtimeStats(steps = 5_000, calories = 300, heartRate = bpm, standingHours = null)

    private companion object {
        const val ANSWER_MS = 40L
        val NAMES = listOf("start", "pause", "resume", "finish")
        val ZONES = listOf(100, 120, 140, 160, 180)
        const val OUTDOOR_RUN = 1
        const val TREADMILL = 3
        const val FREESTYLE = 8

        /** The app has a name for it, the band doesn't have it. */
        const val NO_SUCH_SPORT = 1001
    }
}
