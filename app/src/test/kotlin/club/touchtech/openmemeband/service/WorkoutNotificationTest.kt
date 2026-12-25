package club.touchtech.openmemeband.service

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateFormat
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.HealthHub
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.Duration
import java.util.Date
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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

/** What the workout notification says, from the band's messages on. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "pt-rBR")
class WorkoutNotificationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()

    @Before
    fun allow() = shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun TestScope.hub(): HealthHub = HealthHub(context, link, backgroundScope).also {
        WorkoutNotification(context, backgroundScope) { null }.start(it.workout, link.state)
        runCurrent()
    }

    /** The page of a strength workout opens on the wrist. */
    private fun HealthHub.opens() = onBand(Incoming.Workout(WorkoutMessage.Open(STRENGTH, listOf(2), null)))

    private fun HealthHub.strength(status: Int) = onBand(Incoming.Workout(WorkoutMessage.Status(null, STRENGTH, status, emptyList())))

    /** Someone begins one there: it counts 3, 2, 1 before it starts. */
    private fun HealthHub.strength() {
        opens()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        strength(status = 0)
    }

    private fun TestScope.pass(seconds: Int, each: () -> Unit = {}) = repeat(seconds) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        each()
        advanceTimeBy(1_000)
        runCurrent()
    }

    private fun HealthHub.pulse(bpm: Int?) = onBand(Incoming.Realtime(RealtimeStats(steps = 4_000, calories = 300, heartRate = bpm, standingHours = 3)))

    /** One begun on the phone; the band says yes. */
    private fun HealthHub.begun(sport: Int = STRENGTH) {
        phone.begin(sport)
        onBand(Incoming.Workout(WorkoutMessage.Answer(0)))
    }

    /** What the band counts aloud in one of those. */
    private fun HealthHub.counts(bpm: Int, metres: Int? = null) =
        onBand(Incoming.Workout(WorkoutMessage.Stats(heartRate = bpm, calories = 57, steps = metres?.let { it * 5 / 4 }, distanceM = metres)))

    private fun buttons() = shown()!!.actions.orEmpty().map { it.title.toString() }

    private fun shown(): Notification? = shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(41360)
    private fun words() = shown()?.text()
    private fun Notification.text() = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT).mapNotNull { extras.getCharSequence(it) }.joinToString(" | ").replace('\u00a0', ' ')

    @Test
    fun `the pulse on screen is in the notification too`() = runTest {
        val hub = hub()
        hub.watchLive(true)
        hub.strength()
        pass(20) { hub.pulse(128) }
        assertEquals("the app shows it", 128, hub.live.value?.heartRate)
        assertTrue(shown()!!.text(), "128 bpm" in shown()!!.text())
    }

    @Test
    fun `with no screen open the workout asks for the pulse itself, and lets go once the heart had time to settle`() = runTest {
        val hub = hub()
        hub.strength()
        pass(20)
        assertEquals("one request, not one a second", 1, link.count("8/45"))
        assertTrue(words()!!, "Esperando os batimentos" in words()!!)
        pass(10) { hub.pulse(131) }
        assertTrue(words()!!, "131 bpm" in words()!!)
        assertEquals("nothing else takes it as a live reading", null, hub.live.value)
        hub.strength(status = 3)
        pass(5)
        assertNull(shown())
        assertEquals("how it settles is still to be heard", 0, link.count("8/46"))
        pass(145)
        assertEquals(1, link.count("8/46"))
        assertNull("nor does that bring the workout back", shown())
    }

    @Test
    fun `closing the live screen leaves the workout its pulse`() = runTest {
        val hub = hub()
        hub.strength()
        pass(20)
        hub.watchLive(true)
        hub.watchLive(false)
        assertEquals(0, link.count("8/46"))
        pass(6) { hub.pulse(99) }
        assertTrue(words()!!, "99 bpm" in words()!!)
    }

    @Test
    fun `a workout that sends its own pulse soon lets go of the other stream`() = runTest {
        val hub = hub()
        hub.strength()
        repeat(40) {
            // Each message wakes the phone for a moment, too short for a timer to get on.
            sleep(seconds = 1)
            hub.onBand(Incoming.Workout(WorkoutMessage.Stats(heartRate = 140, calories = 57, steps = null, distanceM = null)))
            runCurrent()
        }
        assertEquals(1, link.count("8/45"))
        assertEquals(1, link.count("8/46"))
        pass(20) { hub.onBand(Incoming.Workout(WorkoutMessage.Stats(heartRate = 141, calories = 58, steps = null, distanceM = null))) }
        assertEquals("and doesn't ask again", 1, link.count("8/45"))
        assertTrue(words()!!, "141 bpm" in words()!! && "58 kcal" in words()!!)
    }

    @Test
    fun `an old pulse is not shown as the current one`() = runTest {
        val hub = hub()
        hub.strength()
        pass(20) { hub.pulse(128) }
        pass(30)
        assertFalse(words()!!, "128" in words()!!)
        assertTrue(words()!!, "Sem batimentos desde" in words()!!)
        pass(10) { hub.pulse(117) }
        assertTrue(words()!!, "117 bpm" in words()!!)
    }

    @Test
    fun `paused, it says so and how long it had run`() = runTest {
        val hub = hub()
        hub.strength()
        pass(75) { hub.pulse(128) }
        hub.strength(status = 1)
        pass(10) { hub.pulse(104) }
        assertTrue(words()!!, "Pausado" in words()!! && "01:15" in words()!! && "104 bpm" in words()!!)
        assertFalse(shown()!!.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        hub.strength(status = 2)
        pass(10) { hub.pulse(110) }
        assertTrue(shown()!!.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        pass(120) { hub.pulse(110) }
        assertNotNull("it sends no numbers of its own, so their absence isn't the end", shown())
    }

    @Test
    fun `a lost link is told, and the wait ends`() = runTest {
        val hub = hub()
        hub.strength()
        pass(20) { hub.pulse(128) }
        link.state.value = LinkState.Waiting(null, 0)
        hub.onDisconnected()
        pass(5)
        assertTrue(words()!!, "Sem contato" in words()!! && "128" !in words()!! && "%" !in words()!!)
        hub.onDisconnected()
        pass(5)
        assertNotNull("each step of the reconnecting says it again", shown())
        pass(600)
        assertNull(shown())
    }

    /** The time of day of [at]. The clock on the wall stands still here while the phone's own goes on, so a few seconds may pass. */
    private fun since(at: Long) = (0..5).map {
        DateFormat.getTimeFormat(context).format(Date(System.currentTimeMillis() - (SystemClock.elapsedRealtime() - at) + it * 1_000))
    }

    /** First the pulse is missed, and a minute later the phone finds out that nobody answers. It is one silence, with one beginning. */
    private fun TestScope.fallsSilent(hub: HealthHub, tell: () -> Unit) {
        pass(20) {
            tell()
            link.heardAt = SystemClock.elapsedRealtime()
        }
        val last = SystemClock.elapsedRealtime()
        pass(95)
        assertTrue("${since(last)}: ${words()}", words()?.contains("Sem batimentos") == true)
        link.isReady = false
        link.state.value = LinkState.Waiting(null, 0)
        hub.onDisconnected()
        pass(5)
        assertTrue("${since(last)}: ${words()}", since(last).any { "Sem contato com a pulseira desde $it" in words()!! })
    }

    @Test
    fun `without a pulse and then without the band, it says the same since when`() = runTest {
        val hub = hub()
        hub.strength()
        fallsSilent(hub) { hub.pulse(128) }
    }

    @Test
    fun `and so it does of one that sends its own numbers`() = runTest {
        val hub = hub()
        hub.strength()
        fallsSilent(hub) { hub.counts(128) }
    }

    @Test
    fun `and of one begun on the phone`() = runTest {
        val hub = hub()
        hub.begun()
        fallsSilent(hub) { hub.counts(128) }
    }

    @Test
    fun `the next one begun on the phone waits for its first pulse, whatever the one before had`() = runTest {
        val hub = hub()
        hub.begun()
        pass(20) { hub.counts(128) }
        hub.phone.finish()
        hub.onBand(Incoming.Workout(WorkoutMessage.Answer(0)))
        pass(60)
        hub.begun()
        pass(5)
        assertTrue(words()!!, "Esperando os batimentos" in words()!!)
    }

    @Test
    fun `a reading left in the queue when the link dropped changes nothing`() = runTest {
        val hub = hub()
        hub.watchLive(true)
        hub.strength()
        pass(20) { hub.pulse(128) }
        link.isReady = false
        hub.onDisconnected()
        hub.pulse(129)
        hub.onBand(Incoming.Workout(WorkoutMessage.Stats(heartRate = 129, calories = 5, steps = null, distanceM = null)))
        assertNull(hub.live.value)
        assertFalse(hub.gps.state.value.running)
    }

    @Test
    fun `turning the connection off takes it away`() = runTest {
        val hub = hub()
        hub.strength()
        pass(5)
        link.state.value = LinkState.Idle
        hub.onDisconnected()
        pass(5)
        assertNull(shown())
    }

    @Test
    fun `the band's battery is there and nothing rings`() = runTest {
        link.state.value = LinkState.Connected(battery = BatteryStatus(55, false))
        val hub = hub()
        hub.strength()
        pass(10) { hub.pulse(128) }
        val n = shown()!!
        assertTrue(n.text(), "Pulseira 55%" in n.text())
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(n.channelId)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertTrue(n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertTrue("One UI", n.extras.getBoolean(WorkoutNotification.SAMSUNG_LIVE))
        RouteRequest.take(shadowOf(n.contentIntent).savedIntent)
        assertEquals("a tap opens Treinos", Tab.WORKOUTS, RouteRequest.tab.value)
        RouteRequest.consume()
        assertFalse("undoes it", n.extras.containsKey("android.ongoingActivityNoti.style"))
    }

    @Test
    fun `swiped away, it stays away until the next workout`() = runTest {
        val hub = hub()
        hub.strength()
        pass(5)
        WorkoutNotification.Dismissed().onReceive(context, Intent())
        context.getSystemService(NotificationManager::class.java).cancel(WorkoutNotification.ID)
        pass(20) { hub.pulse(128) }
        assertNull(shown())
        assertNull("the service takes its own notification back", WorkoutNotification.current.value)
        hub.strength(status = 3)
        pass(5)
        hub.strength()
        pass(5)
        assertNotNull(shown())
    }

    private fun sleep(minutes: Long = 0, seconds: Long = 0) = ShadowSystemClock.advanceBy(Duration.ofMinutes(minutes).plusSeconds(seconds))

    private fun TestScope.lightUp() {
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        shadowOf(Looper.getMainLooper()).idle()
        runCurrent()
    }

    @Test
    fun `while the phone sleeps no timer runs, and each pulse that wakes it still counts`() = runTest {
        shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(false)
        val hub = hub()
        hub.strength()
        pass(20) { hub.pulse(128) }
        repeat(3) {
            sleep(seconds = 6)
            hub.pulse(90 + it)
            runCurrent()
            assertTrue(words()!!, "${90 + it} bpm" in words()!!)
        }
        sleep(seconds = 1)
        hub.strength(status = 1)
        runCurrent()
        assertTrue("a pause doesn't wait its turn: ${words()}", "Pausado" in words()!!)
    }

    @Test
    fun `asleep in a pocket from the start, the workout has its pulse all the same`() = runTest {
        shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(false)
        val hub = hub()
        hub.opens()
        assertEquals("the band waits for another answer first", 0, link.count("8/45"))
        sleep(seconds = 3)
        hub.strength(status = 0)
        repeat(5) {
            sleep(seconds = 6)
            // The band sends this stream only once it was asked to, and nothing else would wake the phone.
            if (link.count("8/45") > 0) hub.pulse(118)
            runCurrent()
        }
        assertTrue(words()!!, "118 bpm" in words()!!)
        assertEquals(1, link.count("8/45"))
    }

    @Test
    fun `lighting the screen takes away what got old while the phone slept`() = runTest {
        val hub = hub()
        hub.strength()
        pass(20) { hub.pulse(128) }
        sleep(minutes = 3)
        lightUp()
        assertTrue(words()!!, "Sem batimentos desde" in words()!! && "128" !in words()!!)
        link.state.value = LinkState.Waiting(null, 0)
        hub.onDisconnected()
        runCurrent()
        assertTrue(words()!!, "Sem contato" in words()!!)
        sleep(minutes = 11)
        lightUp()
        assertNull("nobody waits that long", shown())
    }

    @Test
    fun `a pulse of its own only now and then doesn't switch the other stream on and off`() = runTest {
        val hub = hub()
        hub.strength()
        var second = 0
        pass(180) {
            val own = if (second++ % 15 == 0) 120 else null
            hub.onBand(Incoming.Workout(WorkoutMessage.Stats(heartRate = own, calories = 5, steps = null, distanceM = null)))
            // The band sends this stream only once it was asked to.
            if (link.count("8/45") > 0) hub.pulse(121)
        }
        assertEquals(1, link.count("8/45"))
        assertEquals(0, link.count("8/46"))
        pass(60) { hub.onBand(Incoming.Workout(WorkoutMessage.Stats(heartRate = 120, calories = 5, steps = null, distanceM = null))) }
        assertEquals("with one every second it isn't needed any more", 1, link.count("8/46"))
    }

    @Test
    fun `only one begun on the phone has buttons, and ending it takes two`() = runTest {
        val hub = hub()
        hub.strength()
        pass(5)
        assertEquals("the band obeys for none of its own", emptyList<String>(), buttons())
        hub.strength(status = 3)
        pass(5)
        hub.begun()
        pass(5)
        assertEquals(listOf("Pausar"), buttons())
        hub.phone.pause()
        runCurrent()
        assertEquals("without waiting its turn", listOf("Retomar", "Encerrar"), buttons())
        hub.phone.resume()
        runCurrent()
        assertEquals(listOf("Pausar"), buttons())
    }

    @Test
    fun `begun on the phone, it goes on without the band`() = runTest {
        val hub = hub()
        hub.begun()
        pass(20) { hub.counts(128) }
        link.isReady = false
        link.state.value = LinkState.Waiting(null, 0)
        hub.onDisconnected()
        pass(40)
        assertTrue(words()!!, "Sem contato" in words()!! && "128" !in words()!!)
        assertTrue("its time goes on", shown()!!.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        hub.phone.pause()
        pass(5)
        assertTrue("a pause pressed here is known: ${words()}", "Pausado" in words()!! && "01:00" in words()!! && "Sem contato com" in words()!!)
        assertFalse(shown()!!.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        pass(700)
        assertNotNull("and nobody has to wait for the band", shown())
    }

    @Test
    fun `the distance is there once there is one`() = runTest {
        val hub = hub()
        hub.begun(RUNNING)
        pass(5) { hub.counts(150, metres = 0) }
        assertFalse(words()!!, "km" in words()!!)
        var metres = 1_000
        pass(10) { hub.counts(150, ++metres) }
        assertTrue(words()!!, "150 bpm · 1,01 km · 57 kcal" in words()!!)
    }

    private companion object {
        const val RUNNING = 1

        /** Strength training, which has no route and no distance. */
        const val STRENGTH = 308
    }
}
