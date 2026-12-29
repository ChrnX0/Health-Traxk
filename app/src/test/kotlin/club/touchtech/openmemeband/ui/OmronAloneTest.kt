package club.touchtech.openmemeband.ui

import android.app.AlarmManager
import android.app.NotificationManager
import android.bluetooth.le.BluetoothLeScanner
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.bodyReadings
import club.touchtech.openmemeband.health.pressureReadings
import club.touchtech.openmemeband.omron.Mishap
import club.touchtech.openmemeband.omron.OmronInReach
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.omron.OmronWake
import club.touchtech.openmemeband.omron.PretendOmron
import club.touchtech.openmemeband.omron.ShadowPhoneListening
import java.time.Duration
import java.util.concurrent.CompletableFuture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowSystemClock

/**
 * A scale and a blood pressure monitor that are read by themselves when they call. The app is closed all along and the phone lies there asleep: Android
 * hears the device and wakes the app for it, and gives it a minute.
 */
class OmronAloneTest : RealOmron() {
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val health get() = app.features.health

    @Before
    fun exactAlarms() = ShadowAlarmManager.setCanScheduleExactAlarms(true) // as from Android 13 on

    /** What came of [now] in the end is what a failure tells of. */
    private fun <T> assertComes(expected: T, now: () -> T) {
        await { now() == expected }
        assertEquals(expected, now())
    }

    /** The newest first. */
    private fun kilos() = store.bodyReadings(0, Long.MAX_VALUE).map { it.reading.kg }

    private fun pressures() = store.pressureReadings(0, Long.MAX_VALUE).map { it.reading.systolic }

    /** What Android listens for with the app closed. */
    private fun searches(): List<ShadowPhoneListening.Search> = OmronInReach.listener?.searches.orEmpty()

    private fun assertListens(vararg devices: PretendOmron) = assertComes(devices.map { it.mac }.toSet()) { searches().map { it.filters.single().deviceAddress }.toSet() }

    /** [devices] are paired and from now on read by themselves, and the phone is put away. */
    private fun alone(vararg devices: PretendOmron) {
        devices.forEach {
            paired(it)
            reader(it).readAlone(true)
        }
        assertListens(*devices)
    }

    private fun alarm(device: PretendOmron): ShadowAlarmManager.ScheduledAlarm? = alarms.scheduledAlarms.singleOrNull {
        val news = shadowOf(it.operation).savedIntent
        news.component?.className == OmronWake::class.java.name && OmronWake.model(news) == device.model
    }

    private fun assertRings(device: PretendOmron, minutes: Int, wakes: Boolean) {
        fun left() = alarm(device)?.let { it.triggerAtMs - SystemClock.elapsedRealtime() }
        assertTrue("after ${left()} ms and not $minutes min", await { left()?.let { it in (minutes - 1) * 60_000 + 1..minutes * 60_000 } == true })
        val alarm = alarm(device)!!
        if (wakes) {
            val exact = alarm.run { type == AlarmManager.ELAPSED_REALTIME_WAKEUP && isAllowWhileIdle && windowLengthMs == ShadowAlarmManager.WINDOW_EXACT }
            assertTrue("waits for the phone to be picked up", exact)
        } else {
            assertEquals("wakes the phone for nothing", AlarmManager.ELAPSED_REALTIME, alarm.type)
        }
    }

    /** The phone lies there asleep until the alarm. */
    private fun rings(device: PretendOmron) {
        val alarm = alarm(device)!!
        ShadowSystemClock.simulateDeepSleep(Duration.ofMillis(alarm.triggerAtMs - SystemClock.elapsedRealtime()))
        alarms.fireAlarm(alarm)
    }

    /** The visit to [device] is over, and it is left alone for a while. */
    private fun assertVisited(device: PretendOmron) = assertTrue("still at it", await { watch(device).again != null })

    private fun watch(device: PretendOmron) = health.omronWatch.getValue(device.model).state.value

    /** Android hears [device] call, tells the app and waits for it to be done with that. Gives when it was, by the clock that all in the app goes by. */
    private fun assertAnswered(device: PretendOmron): Long {
        device.waitsForApp = false
        val news = Intent(shadowOf(searches().single { it.filters.single().deviceAddress == device.mac }.tell).savedIntent)
            .putParcelableArrayListExtra(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT, arrayListOf(inReach(device).result()))
        val over = CompletableFuture<Long>()
        val done = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                over.complete(DelayClock.now())
            }
        }
        app.sendOrderedBroadcast(news, null, done, null, 0, null, null)
        assertTrue("the app never lets go of it", await { over.isDone })
        return over.get()
    }

    private fun lock(): PowerManager.WakeLock? = ShadowPowerManager.getLatestWakeLock()?.takeIf { shadowOf(it).tag == "HealthTraxk:omron" }

    @Test
    fun `what is measured with the app closed is kept by itself, and nobody is told of it`() {
        alone(scale, monitor)
        scale.weigh(0, today("07:10"), 81.4)
        press(scale)
        assertComes(listOf(81.4), ::kilos)
        monitor.press(0, today("07:15"), 121, 78, 62)
        press(monitor)
        assertComes(listOf(121), ::pressures)
        assertEquals(listOf(null, null), listOf(scale, monitor).map { reader(it).state.value.trouble })
        assertEquals(emptyList<Any>(), app.getSystemService(NotificationManager::class.java).activeNotifications.toList())
    }

    @Test
    fun `after a visit the device is left alone for a minute, and the phone wakes up to listen again`() {
        alone(scale, monitor)
        scale.weigh(0, today("07:10"), 81.4)
        press(scale)
        assertRings(scale, 1, wakes = true)
        assertListens(monitor)
        assertRings(monitor, 60, wakes = false)
        rings(scale)
        assertListens(scale, monitor)
        assertRings(scale, 60, wakes = false)
        scale.weigh(0, today("07:40"), 81.9)
        press(scale)
        assertComes(listOf(81.9, 81.4), ::kilos)
    }

    @Test
    fun `the phone stays awake while the device is read, and no longer`() {
        scale.weigh(0, today("07:10"), 81.4)
        alone(scale)
        ShadowPowerManager.clearWakeLocks()
        val awake = mutableListOf<Boolean>()
        scale.mishap = {
            awake += lock()?.isHeld == true
            null
        }
        press(scale)
        assertVisited(scale)
        assertTrue("$awake", awake.size > 30 && awake.all { it })
        val lock = lock()!!
        assertTrue("the phone never sleeps again", await { !lock.isHeld })
        // Listening again is a matter of a moment, but the phone has to be awake for that too.
        ShadowPowerManager.clearWakeLocks()
        rings(scale)
        assertListens(scale)
        assertEquals("one lock for each time", listOf(1, false), lock()!!.let { listOf(shadowOf(it).timesHeld, shadowOf(it).isReferenceCounted) })
        assertTrue("the phone never sleeps again", await { !lock()!!.isHeld })
    }

    /** Android closes an app that keeps it waiting for a minute, and with it goes the link with the band. */
    @Test
    fun `Android doesn't wait for a minute, though the device keeps the app busy for longer`() {
        repeat(30) { scale.weigh(0, today("07:10").minusDays(30L - it), 82.0) }
        alone(scale)
        // It tells each place only at the third time of asking, and at the end Android never says whether the device heard that this is all.
        val asked = mutableMapOf<String, Int>()
        scale.mishap = { word -> Mishap.SILENCE.takeIf { word.startsWith("read 0") && word != "read 01a0 8" && asked.merge(word, 1, Int::plus)!! % 3 != 0 } }
        val began = DelayClock.now()
        inReach(scale).swallows = { it == "ask" && DelayClock.now() - began > Duration.ofSeconds(45).toNanos() }
        val waited = Duration.ofNanos(assertAnswered(scale) - began)
        assertTrue("$waited", waited in Duration.ofSeconds(45)..Duration.ofSeconds(56))
        assertTrue("the visit was cut off with it", inReach(scale).links.any { it.linked })
        assertComes(true) { inReach(scale).links.all { it.closed } }
        assertRings(scale, 60, wakes = false)
    }

    /** It goes to Health Connect and into the copy on Drive, and the band gets the new weight. */
    @Test
    fun `what follows a new measurement has some seconds before the phone goes back to sleep`() {
        // A monitor waits for the phone to hang up, while a scale does it by itself.
        alone(monitor)
        monitor.press(0, today("07:15"), 121, 78, 62)
        val hungUp = CompletableFuture<Long>()
        monitor.left = { hungUp.complete(DelayClock.now()) }
        val over = assertAnswered(monitor)
        assertEquals(listOf(121), pressures())
        val waited = Duration.ofNanos(over - hungUp.getNow(over))
        assertTrue("$waited", waited in Duration.ofSeconds(1)..Duration.ofSeconds(6))
    }

    @Test
    fun `a search that Android ends begins anew after a while, and the phone isn't woken for that`() {
        alone(scale)
        OmronInReach.listener!!.fails(2)
        assertRings(scale, 1, wakes = false)
        assertEquals(emptyList<Any>(), searches())
        rings(scale)
        assertListens(scale)
    }

    @Test
    fun `with Bluetooth off nothing is heard, and as it comes back the phone listens again`() {
        alone(scale, monitor)
        OmronInReach.radio(false)
        settle(1_000)
        assertEquals(emptyList<Any>(), searches())
        OmronInReach.radio(true)
        assertListens(scale, monitor)
    }

    @Test
    fun `switched off the phone listens no longer, and has no alarm for it`() {
        alone(scale, monitor)
        reader(scale).readAlone(false)
        assertListens(monitor)
        assertComes(null) { alarm(scale) }
        assertRings(monitor, 60, wakes = false)
        scale.weigh(0, today("07:10"), 81.4)
        press(scale)
        settle(3_000)
        assertEquals(emptyList<Double>(), kilos())
    }

    /** What it knew is gone then, but for what stands in the alarm. */
    @Test
    fun `an app that Android closed meanwhile goes on from where it was`() {
        alone(scale)
        press(scale)
        assertVisited(scale)
        assertRings(scale, 1, wakes = true)
        rings(scale)
        assertListens(scale)
        press(scale)
        assertVisited(scale)
        assertRings(scale, 2, wakes = true)
        val rested = Intent(shadowOf(alarm(scale)!!.operation).savedIntent)
        forget()
        app.sendBroadcast(rested)
        settle(1_000)
        press(scale)
        assertVisited(scale)
        assertRings(scale, 4, wakes = true)
        // The same for a phone that can't listen, which is another matter.
        forget()
        androidGivesUp()
        assertRings(scale, 1, wakes = false)
        rings(scale)
        assertListens(scale)
        androidGivesUp()
        assertRings(scale, 2, wakes = false)
        val refused = Intent(shadowOf(alarm(scale)!!.operation).savedIntent)
        forget()
        app.sendBroadcast(refused)
        settle(1_000)
        androidGivesUp()
        assertRings(scale, 4, wakes = false)
    }

    /** Android ends the search for the scale, and says so. */
    private fun androidGivesUp() {
        OmronInReach.listener!!.fails(2)
        assertComes(OmronTrouble.NO_SEARCH) { watch(scale).trouble }
    }

    /** As good as a new life of the app: it begins to listen, and knows nothing of what was before. */
    private fun forget() {
        reader(scale).readAlone(false)
        assertComes(null) { alarm(scale) }
        reader(scale).readAlone(true)
        assertListens(scale)
    }

    @Test
    fun `only this app can send it, and what it doesn't know does nothing`() {
        assertFalse(app.packageManager.getReceiverInfo(ComponentName(app, OmronWake::class.java), 0).exported)
        alone(scale)
        ShadowPowerManager.clearWakeLocks()
        val call = shadowOf(searches().single().tell).savedIntent
        app.sendBroadcast(Intent(app, OmronWake::class.java))
        app.sendBroadcast(Intent(call).putExtra("model", "HEM-7600T"))
        settle(1_000)
        assertNull("the phone is kept awake for nothing", lock())
        // One that says that something was heard, and not what.
        app.sendBroadcast(call)
        settle(1_000)
        assertListens(scale)
        assertEquals(1, inReach(scale).links.size)
    }

    @Test
    fun `the diagnostic says how it stands with each of them`() {
        fun lines() = health.report().filter { "Omron" in it && "listen" in it }
        assertEquals(emptyList<String>(), lines())
        alone(scale)
        assertEquals(listOf("Omron scale listens for its call"), lines())
        OmronInReach.radio(false)
        assertComes(listOf("Omron scale can't listen: bluetooth_off"), ::lines)
    }
}
