package club.touchtech.openmemeband.features

import android.app.AlarmManager
import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.AlarmClock
import android.service.notification.StatusBarNotification
import kotlin.concurrent.thread
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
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
import org.robolectric.shadows.ShadowPowerManager

/** Hearing the phone's alarm: Android's sounds, alarm times and notifications, as they come. What they mean is in AlarmSignsTest. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PhoneAlarmClockTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val audio get() = context.getSystemService(AudioManager::class.java)
    private val alarms get() = context.getSystemService(AlarmManager::class.java)
    private val on = MutableStateFlow(true)

    /** Whether the app makes the phone ring to be found. */
    private var ours = false

    /** What is on the phone; null while Android doesn't show it to the app. */
    private var shade: List<StatusBarNotification>? = null

    /** For how long the phone slept, in milliseconds: the time goes on, and a wait stands still. */
    private var asleep = 0L

    /** Happens right after the app was given [shade]. */
    private var whileRead = {}
    private lateinit var clock: PhoneAlarmClock

    @Before
    fun noWakeLocks() = ShadowPowerManager.clearWakeLocks()

    /** The test begins at seven in the morning. */
    private fun TestScope.start() {
        clock = PhoneAlarmClock(context, backgroundScope, { ours }, { shade.also { whileRead() } }) { SEVEN + testScheduler.currentTime + asleep }
        clock.start(on)
        runCurrent()
    }

    private fun TestScope.told() {
        shadowOf(Looper.getMainLooper()).idle()
        runCurrent()
    }

    private fun TestScope.seconds(n: Int) {
        advanceTimeBy(n * 1_000L)
        told()
    }

    /** What plays on the phone from now on. */
    private fun TestScope.plays(vararg usages: Int) {
        shadowOf(audio).setActivePlaybackConfigurationsFor(usages.map { AudioAttributes.Builder().setUsage(it).build() }, true)
        told()
    }

    private fun intent(action: String) = PendingIntent.getBroadcast(context, action.hashCode(), Intent(action), PendingIntent.FLAG_IMMUTABLE)

    private fun nextAlarm(at: Long?, show: PendingIntent? = null) {
        alarms.cancel(intent("rings"))
        if (at != null) alarms.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), intent("rings"))
        context.sendBroadcast(Intent(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
    }

    /** What a touch on the hour to go to bed opens, which Samsung's clock gives to Android as if it were an alarm. */
    private fun bedtime() = intent("bedtime").also { shadowOf(it).setCreatorPackage(SAMSUNGS) }

    @Suppress("DEPRECATION") // the only public constructor
    private fun TestScope.note(
        app: String = CLOCK, id: Int = 1, category: String? = Notification.CATEGORY_ALARM, comesUp: Boolean = true, buttons: List<String> = listOf("Adiar", "Dispensar"),
    ): StatusBarNotification {
        val n = Notification.Builder(context, "c").setContentTitle("Consulta com a Dra. Ana").setCategory(category)
        if (comesUp) n.setFullScreenIntent(intent("comes up"), true)
        buttons.forEach { n.addAction(Notification.Action.Builder(null, it, intent("$app $id $it")).build()) }
        return StatusBarNotification(app, app, id, null, 1000, 0, 0, n.build(), Process.myUserHandle(), SEVEN + testScheduler.currentTime)
    }

    /** Says to Android that [app] takes alarms, as a clock does. */
    private fun isAClock(app: String) {
        val activity = ComponentName(app, "$app.Alarms")
        shadowOf(context.packageManager).addActivityIfNotPresent(activity)
        shadowOf(context.packageManager).addIntentFilterForActivity(activity, IntentFilter(AlarmClock.ACTION_SET_ALARM).apply { addCategory(Intent.CATEGORY_DEFAULT) })
    }

    /** The clock that comes with Samsung's phones is on this one. */
    private fun samsungs() = shadowOf(context.packageManager).installPackage(PackageInfo().apply { packageName = SAMSUNGS })

    /** Samsung's clock says this to every app. */
    private fun TestScope.says(word: String) {
        context.sendBroadcast(Intent("com.samsung.sec.android.clockpackage.alarm.$word"))
        told()
    }

    private val pressed get() = shadowOf(context).broadcastIntents.mapNotNull { it.action }.filter { it.startsWith(CLOCK) }

    /** What the app asked of Samsung's clock. */
    private val asked get() = shadowOf(context).broadcastIntents.filter { it.`package` == SAMSUNGS }.map { it.action }

    private fun since(second: Int, heard: Boolean) = PhoneRinging(SEVEN / 1_000 + second, heard)

    @Test
    fun `a sound at the time of the alarm`() = runTest {
        nextAlarm(SEVEN)
        start()
        seconds(1)
        plays(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_ALARM)
        assertEquals(since(1, heard = true), clock.ringing.value)
        plays(AudioAttributes.USAGE_MEDIA)
        seconds(2)
        assertNull(clock.ringing.value)
    }

    @Test
    fun `music at that time is not an alarm, and neither is a call`() = runTest {
        nextAlarm(SEVEN)
        start()
        plays(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_NOTIFICATION_RINGTONE, AudioAttributes.USAGE_NOTIFICATION)
        assertNull(clock.ringing.value)
    }

    /** It may have been playing for hours. */
    @Test
    fun `a sound nobody saw begin is no alarm, also once another joins it`() = runTest {
        nextAlarm(SEVEN)
        plays(AudioAttributes.USAGE_ALARM)
        start()
        plays(AudioAttributes.USAGE_ALARM, AudioAttributes.USAGE_MEDIA)
        assertNull(clock.ringing.value)
    }

    @Test
    fun `an alarm set later is known by its new time`() = runTest {
        start()
        nextAlarm(SEVEN + 60_000)
        told()
        seconds(60)
        nextAlarm(SEVEN + 86_400_000) // it moves on to the next before the first sound
        told()
        plays(AudioAttributes.USAGE_ALARM)
        assertEquals(since(60, heard = true), clock.ringing.value)
    }

    /** Samsung's clock gives Android the hour to go to bed as if it were an alarm. */
    @Test
    fun `the time of something that is no alarm explains no sound`() = runTest {
        nextAlarm(SEVEN, show = bedtime())
        start()
        plays(AudioAttributes.USAGE_ALARM)
        assertNull(clock.ringing.value)
    }

    @Test
    fun `nothing is heard while it is off`() = runTest {
        on.value = false
        nextAlarm(SEVEN)
        start()
        plays(AudioAttributes.USAGE_ALARM)
        clock.onPosted(note())
        assertNull(clock.ringing.value)
        assertFalse(clock.press(AlarmButton.OFF))
    }

    @Test
    fun `turned off while it rings, it is over`() = runTest {
        nextAlarm(SEVEN)
        start()
        plays(AudioAttributes.USAGE_ALARM)
        assertEquals(since(0, heard = true), clock.ringing.value)
        on.value = false
        runCurrent()
        assertNull(clock.ringing.value)
        on.value = true
        runCurrent()
        assertNull("nobody knows since when it plays", clock.ringing.value)
    }

    /** The setting is read from all the app's settings, and any of them may change. */
    @Test
    fun `said again that it is on, nothing changes`() = runTest {
        nextAlarm(SEVEN)
        clock = PhoneAlarmClock(context, backgroundScope, { ours }, { shade.also { whileRead() } }) { SEVEN + testScheduler.currentTime + asleep }
        clock.start(flow {
            emit(true)
            delay(5_000)
            emit(true)
        })
        runCurrent()
        plays(AudioAttributes.USAGE_ALARM)
        seconds(10)
        assertEquals(since(0, heard = true), clock.ringing.value)
    }

    @Test
    fun `off, it leaves nothing behind`() = runTest {
        start()
        clock.onPosted(note())
        on.value = false
        runCurrent()
        assertTrue(shadowOf(context).registeredReceivers.none { it.intentFilter.hasAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED) })
        on.value = true
        runCurrent()
        clock.onPosted(note())
        assertEquals("seen for the first time again", 2, clock.report().count { "a notification" in it })
    }

    @Test
    fun `a notification that comes up as an alarm, until two seconds after it leaves`() = runTest {
        start()
        val note = note()
        clock.onPosted(note)
        assertEquals(since(0, heard = false), clock.ringing.value)
        seconds(30)
        clock.onRemoved(note)
        seconds(1)
        assertEquals(since(0, heard = false), clock.ringing.value)
        seconds(1)
        assertNull(clock.ringing.value)
    }

    @Test
    fun `one that turns into something else ends it too`() = runTest {
        start()
        clock.onPosted(note())
        assertEquals(since(0, heard = false), clock.ringing.value)
        clock.onPosted(note(category = null, comesUp = false, buttons = emptyList()))
        seconds(2)
        assertNull(clock.ringing.value)
    }

    /** With the alarm's sound over the phone may go to sleep, and a wait stands still then: the wrist would go on ringing. */
    @Test
    fun `the phone stays awake until it is over`() = runTest {
        start()
        val note = note()
        clock.onPosted(note)
        assertNull(ShadowPowerManager.getLatestWakeLock())
        clock.onRemoved(note)
        assertTrue(ShadowPowerManager.getLatestWakeLock().isHeld)
    }

    @Test
    fun `a call that comes up explains no sound`() = runTest {
        start()
        clock.onPosted(note(app = "calls", category = Notification.CATEGORY_CALL))
        plays(AudioAttributes.USAGE_ALARM)
        assertNull(clock.ringing.value)
    }

    @Test
    fun `the app's own notifications say nothing`() = runTest {
        start()
        clock.onPosted(note(app = context.packageName))
        assertNull(clock.ringing.value)
        shade = listOf(note(app = context.packageName))
        clock.onShade()
        assertNull(clock.ringing.value)
    }

    @Test
    fun `a clock is an app that takes alarms`() = runTest {
        nextAlarm(SEVEN)
        start()
        clock.onPosted(note(app = "other", category = null, comesUp = false))
        assertNull(clock.ringing.value)
        isAClock(CLOCK)
        clock.onPosted(note(app = CLOCK, category = null, comesUp = false))
        assertEquals(since(0, heard = false), clock.ringing.value)
    }

    @Test
    fun `the sound that makes the phone be found is not an alarm`() = runTest {
        nextAlarm(SEVEN)
        start()
        ours = true
        plays(AudioAttributes.USAGE_ALARM)
        assertNull(clock.ringing.value)
        seconds(3)
        plays(AudioAttributes.USAGE_ALARM, AudioAttributes.USAGE_ALARM)
        assertEquals("another beside it is", since(3, heard = true), clock.ringing.value)
    }

    @Test
    fun `one that was on the phone when the app began to look`() = runTest {
        val chat = note(app = "chat", category = null, comesUp = false)
        shade = listOf(chat, note())
        start()
        assertEquals(since(0, heard = false), clock.ringing.value)
        clock.onRemoved(chat)
        assertEquals("nothing is kept of the others", listOf("a notification: alarm, comes up, buttons known 2 of 2", "rings, heard: false"), clock.report().drop(1).map { it.substringAfter("07:00:00 ") })
    }

    @Test
    fun `one that Android shows to the app only later`() = runTest {
        start()
        shade = listOf(note())
        seconds(20)
        clock.onShade()
        assertEquals(since(0, heard = false), clock.ringing.value)
    }

    @Test
    fun `one that left while Android told the app nothing`() = runTest {
        start()
        clock.onPosted(note())
        seconds(20)
        assertEquals(since(0, heard = false), clock.ringing.value)
        shade = emptyList()
        clock.onShade()
        seconds(2)
        assertNull(clock.ringing.value)
    }

    /** Android tells of it on another thread, right after the app was given the others. */
    @Test
    fun `one that comes while the others are read isn't lost`() = runTest {
        start()
        val note = note()
        lateinit var system: Thread
        shade = emptyList()
        whileRead = {
            system = thread { clock.onPosted(note) }
            system.join(200)
        }
        clock.onShade()
        system.join()
        seconds(3)
        assertEquals(since(0, heard = false), clock.ringing.value)
    }

    @Test
    fun `after an alarm, a sound tried with the phone in the hand is not another`() = runTest {
        val screen = shadowOf(context.getSystemService(PowerManager::class.java))
        val lock = shadowOf(context.getSystemService(KeyguardManager::class.java))
        start()
        val note = note()
        clock.onPosted(note)
        clock.onRemoved(note)
        seconds(60)
        screen.setIsInteractive(true)
        lock.setKeyguardLocked(false)
        plays(AudioAttributes.USAGE_ALARM)
        assertNull(clock.ringing.value)
        plays()
        lock.setKeyguardLocked(true)
        plays(AudioAttributes.USAGE_ALARM)
        assertEquals("on the lock screen", since(60, heard = true), clock.ringing.value)
        plays()
        seconds(2)
        screen.setIsInteractive(false)
        lock.setKeyguardLocked(false)
        plays(AudioAttributes.USAGE_ALARM)
        assertEquals("with the screen off", since(62, heard = true), clock.ringing.value)
    }

    @Test
    fun `its buttons are pressed on the phone`() = runTest {
        start()
        clock.onPosted(note())
        assertTrue(clock.press(AlarmButton.SNOOZE))
        assertEquals(listOf("$CLOCK 1 Adiar"), pressed)
        assertTrue(clock.press(AlarmButton.OFF))
        assertEquals(listOf("$CLOCK 1 Adiar", "$CLOCK 1 Dispensar"), pressed)
    }

    @Test
    fun `a button it doesn't have can't be pressed`() = runTest {
        start()
        assertFalse("nothing rings", clock.press(AlarmButton.OFF))
        clock.onPosted(note(buttons = listOf("+1 min", "Parar")))
        assertFalse(clock.press(AlarmButton.SNOOZE))
        assertTrue(clock.press(AlarmButton.OFF))
        assertEquals(listOf("$CLOCK 1 Parar"), pressed)
    }

    @Test
    fun `nor one the clock took back`() = runTest {
        start()
        clock.onPosted(note())
        intent("$CLOCK 1 Dispensar").cancel()
        assertFalse(clock.press(AlarmButton.OFF))
        assertEquals(emptyList<String>(), pressed)
    }

    @Test
    fun `nor one of a notification that is gone`() = runTest {
        nextAlarm(SEVEN)
        start()
        plays(AudioAttributes.USAGE_ALARM)
        val note = note()
        clock.onPosted(note)
        clock.onRemoved(note)
        assertEquals("it still sounds", since(0, heard = true), clock.ringing.value)
        assertFalse(clock.press(AlarmButton.OFF))
    }

    @Test
    fun `Samsung's clock says itself that an alarm rings, and that it stopped`() = runTest {
        samsungs()
        start()
        seconds(1)
        says("ALARM_STARTED_IN_ALERT")
        assertEquals(since(1, heard = true), clock.ringing.value)
        seconds(100)
        assertEquals("with nothing else to show for it", since(1, heard = true), clock.ringing.value)
        says("ALARM_STOPPED_IN_ALERT")
        assertNull("at once", clock.ringing.value)
    }

    /** Android lets another app's message through only to one that is open to all. */
    @Test
    fun `its words are let in`() = runTest {
        samsungs()
        start()
        val ear = shadowOf(context).registeredReceivers.single { it.intentFilter.hasAction("com.samsung.sec.android.clockpackage.alarm.ALARM_STARTED_IN_ALERT") }
        assertEquals(Context.RECEIVER_EXPORTED, ear.flags and (Context.RECEIVER_EXPORTED or Context.RECEIVER_NOT_EXPORTED))
        assertTrue(ear.intentFilter.hasAction("com.samsung.sec.android.clockpackage.alarm.ALARM_STOPPED_IN_ALERT"))
        on.value = false
        runCurrent()
        assertFalse("off, it is closed again", ear in shadowOf(context).registeredReceivers)
    }

    @Test
    fun `without that clock nobody is let in`() = runTest {
        start()
        says("ALARM_STARTED_IN_ALERT")
        assertNull(clock.ringing.value)
        assertTrue(shadowOf(context).registeredReceivers.none { it.intentFilter.hasAction("com.samsung.sec.android.clockpackage.alarm.ALARM_STARTED_IN_ALERT") })
    }

    @Test
    fun `while it speaks for itself the phone may sleep`() = runTest {
        samsungs()
        start()
        says("ALARM_STARTED_IN_ALERT")
        assertNull(ShadowPowerManager.getLatestWakeLock())
    }

    /** Android closed it in the middle of the alarm. */
    @Test
    fun `it is not waited for longer than an alarm rings`() = runTest {
        samsungs()
        start()
        says("ALARM_STARTED_IN_ALERT")
        seconds(301)
        assertEquals(since(0, heard = true), clock.ringing.value)
        seconds(1)
        assertNull(clock.ringing.value)
    }

    @Test
    fun `Samsung's clock is asked to turn it off, again each second until it does`() = runTest {
        samsungs()
        start()
        says("ALARM_STARTED_IN_ALERT")
        assertTrue(clock.press(AlarmButton.OFF))
        runCurrent()
        assertEquals("right away", listOf("AlarmStopAlert"), asked)
        seconds(2)
        assertEquals(List(3) { "AlarmStopAlert" }, asked)
        says("ALARM_STOPPED_IN_ALERT")
        seconds(10)
        assertEquals(3, asked.size)
    }

    /** As soon as an alarm begins it tells Android when it rings again: after the half hour that is the longest of its snoozes, at most. */
    @Test
    fun `and to put it off, when it has a snooze left`() = runTest {
        samsungs()
        start()
        says("ALARM_STARTED_IN_ALERT")
        nextAlarm(SEVEN + HALF_AN_HOUR)
        assertTrue(clock.press(AlarmButton.SNOOZE))
        runCurrent()
        assertEquals(listOf("AlarmSnooze"), asked)
    }

    /** It would take that for "turn it off", and nothing would ring again. */
    @Test
    fun `with no snooze left it isn't asked to put it off`() = runTest {
        samsungs()
        start()
        says("ALARM_STARTED_IN_ALERT")
        for (next in listOf(null, SEVEN, SEVEN + HALF_AN_HOUR + 1, SEVEN + 86_400_000)) {
            nextAlarm(next)
            assertFalse("the next one at $next", clock.press(AlarmButton.SNOOZE))
        }
        nextAlarm(SEVEN + 300_000, show = bedtime())
        assertFalse("what comes next is no alarm", clock.press(AlarmButton.SNOOZE))
        runCurrent()
        assertEquals(emptyList<String>(), asked)
        assertEquals("- 07:00:00 asked for a snooze, and the clock has none left", clock.report().last())
        assertTrue("it can always be turned off", clock.press(AlarmButton.OFF))
        runCurrent()
        assertEquals(listOf("AlarmStopAlert"), asked)
    }

    @Test
    fun `one that rings on is left alone after five seconds`() = runTest {
        samsungs()
        start()
        says("ALARM_STARTED_IN_ALERT")
        clock.press(AlarmButton.OFF)
        seconds(60)
        assertEquals(5, asked.size)
    }

    @Test
    fun `asked for something else, it is no longer asked for the first`() = runTest {
        samsungs()
        start()
        says("ALARM_STARTED_IN_ALERT")
        nextAlarm(SEVEN + 300_000)
        clock.press(AlarmButton.SNOOZE)
        runCurrent()
        clock.press(AlarmButton.OFF)
        seconds(3)
        assertEquals(listOf("AlarmSnooze") + List(4) { "AlarmStopAlert" }, asked)
    }

    /** Two alarms close together: the clock ends the first one for the second. */
    @Test
    fun `what was pressed is not for the next alarm`() = runTest {
        samsungs()
        start()
        says("ALARM_STARTED_IN_ALERT")
        clock.press(AlarmButton.OFF)
        runCurrent()
        says("ALARM_STOPPED_IN_ALERT")
        says("ALARM_STARTED_IN_ALERT")
        seconds(10)
        assertEquals(since(0, heard = true), clock.ringing.value)
        assertEquals(1, asked.size)
        assertEquals("rang 2", clock.report().first().split(", ")[2])
    }

    /** Android closed the clock in the middle of the first, and the phone slept until the second. */
    @Test
    fun `nor for one that begins before the first was known to be over`() = runTest {
        samsungs()
        start()
        says("ALARM_STARTED_IN_ALERT")
        clock.press(AlarmButton.OFF)
        runCurrent()
        asleep = 600_000
        says("ALARM_STARTED_IN_ALERT")
        seconds(10)
        assertEquals(since(600, heard = true), clock.ringing.value)
        assertEquals(1, asked.size)
        assertEquals("rang 2", clock.report().first().split(", ")[2])
    }

    @Test
    fun `turned off in the app, it asks no more`() = runTest {
        samsungs()
        start()
        says("ALARM_STARTED_IN_ALERT")
        clock.press(AlarmButton.OFF)
        runCurrent()
        on.value = false
        runCurrent()
        on.value = true
        runCurrent()
        says("ALARM_STARTED_IN_ALERT")
        seconds(3)
        assertEquals(1, asked.size)
    }

    /** Its page takes a second or two to come up on a phone that slept, and only then does it say so. */
    @Test
    fun `it is asked as well when only its sound was heard`() = runTest {
        samsungs()
        nextAlarm(SEVEN)
        start()
        plays(AudioAttributes.USAGE_ALARM)
        assertTrue(clock.press(AlarmButton.OFF))
        runCurrent()
        assertEquals(listOf("AlarmStopAlert"), asked)
    }

    @Test
    fun `another clock's alarm has its own button`() = runTest {
        samsungs()
        start()
        clock.onPosted(note())
        assertTrue(clock.press(AlarmButton.SNOOZE))
        assertTrue(clock.press(AlarmButton.OFF))
        runCurrent()
        assertEquals("whatever Samsung's has left", listOf("$CLOCK 1 Adiar", "$CLOCK 1 Dispensar"), pressed)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `the clock that spoke is the one asked`() = runTest {
        samsungs()
        start()
        says("ALARM_STARTED_IN_ALERT")
        clock.onPosted(note())
        assertTrue(clock.press(AlarmButton.OFF))
        runCurrent()
        assertEquals(listOf("AlarmStopAlert"), asked)
        assertEquals(emptyList<String>(), pressed)
    }

    @Test
    fun `with nothing ringing nobody is asked`() = runTest {
        samsungs()
        start()
        assertFalse(clock.press(AlarmButton.OFF))
        says("ALARM_STARTED_IN_ALERT")
        says("ALARM_STOPPED_IN_ALERT")
        assertFalse(clock.press(AlarmButton.OFF))
        runCurrent()
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `whether the clock speaks for itself`() = runTest {
        start()
        assertFalse(clock.speaks)
        samsungs()
        start()
        assertTrue(clock.speaks)
    }

    @Test
    fun `the diagnostic tells what the clock said and what it was asked`() = runTest {
        samsungs()
        start()
        says("ALARM_STARTED_IN_ALERT")
        says("ALARM_STARTED_IN_ALERT") // its page came back to the screen
        nextAlarm(SEVEN + 300_000)
        clock.press(AlarmButton.SNOOZE)
        seconds(1)
        says("ALARM_STOPPED_IN_ALERT")
        assertEquals(
            listOf(
                "Phone's alarm: listening, notifications shown to the app: false, rang 1, Samsung's clock: true",
                "- 07:00:00 the clock says an alarm rings",
                "- 07:00:00 rings, heard: true",
                "- 07:00:00 asked the clock: snooze",
                "- 07:00:01 the clock says it stopped",
                "- 07:00:01 over",
            ),
            clock.report(),
        )
    }

    /** How this phone's clock shows an alarm is known only by looking, and this is what the shared diagnostic says of it. */
    @Test
    fun `the diagnostic says what was seen, and never what a notification says`() = runTest {
        isAClock(CLOCK)
        nextAlarm(SEVEN)
        start()
        nextAlarm(null)
        told()
        plays(AudioAttributes.USAGE_ALARM)
        val note = note(buttons = listOf("Adiar", "Dispensar", "Ver"))
        clock.onPosted(note)
        clock.onPosted(note) // a clock may write it again every second
        seconds(20)
        plays()
        clock.onRemoved(note)
        seconds(2)
        val report = clock.report()
        assertEquals(
            listOf(
                "Phone's alarm: listening, notifications shown to the app: false, rang 1, Samsung's clock: false",
                "- 07:00:00 the time of an alarm",
                "- 07:00:00 an alarm sound, phone in use: true",
                "- 07:00:00 rings, heard: true",
                "- 07:00:00 a notification: clock, alarm, comes up, buttons known 2 of 3",
                "- 07:00:20 the alarm sound ended",
                "- 07:00:20 the notification left",
                "- 07:00:22 over",
            ),
            report,
        )
        assertFalse(report.any { "Ana" in it || "Adiar" in it || CLOCK in it })
    }

    @Test
    fun `it keeps only the last things seen`() = runTest {
        start()
        repeat(30) {
            plays(AudioAttributes.USAGE_ALARM)
            plays()
        }
        assertEquals(1 + 20, clock.report().size)
        on.value = false
        runCurrent()
        assertEquals("Phone's alarm: off, notifications shown to the app: false, rang 0, Samsung's clock: false", clock.report().first())
    }

    private companion object {
        /** 2026-12-24, seven in the morning in Brasilia. */
        const val SEVEN = 1_798_106_400_000L
        const val HALF_AN_HOUR = 1_800_000L
        const val CLOCK = "some.clock"
        const val SAMSUNGS = "com.sec.android.app.clockpackage"
    }
}
