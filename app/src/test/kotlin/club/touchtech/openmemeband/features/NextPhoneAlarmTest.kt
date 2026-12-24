package club.touchtech.openmemeband.features

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The phone's next alarm, among the other times that apps give Android as if they were one. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class NextPhoneAlarmTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val alarms get() = context.getSystemService(AlarmManager::class.java)

    /** [app] asks Android for that time, and a touch on it is to open [show]. */
    private fun asks(app: String, show: PendingIntent?) {
        show?.let { shadowOf(it).setCreatorPackage(app) }
        alarms.setAlarmClock(AlarmManager.AlarmClockInfo(SEVEN, show), PendingIntent.getBroadcast(context, 1, Intent("rings"), PendingIntent.FLAG_IMMUTABLE))
    }

    private fun aPage() = PendingIntent.getActivity(context, 2, Intent("page"), PendingIntent.FLAG_IMMUTABLE)

    private fun aMessage() = PendingIntent.getBroadcast(context, 3, Intent("message"), PendingIntent.FLAG_IMMUTABLE)

    private fun aService() = PendingIntent.getService(context, 4, Intent("service"), PendingIntent.FLAG_IMMUTABLE)

    @Test
    fun `with nothing set there is none`() = assertNull(alarms.nextPhoneAlarm())

    @Test
    fun `an alarm of Samsung's clock opens the clock`() {
        asks("com.sec.android.app.clockpackage", aPage())
        assertEquals(SEVEN, alarms.nextPhoneAlarm())
    }

    /** The hour to go to bed or to get up, and an alarm turned off ahead of its time. */
    @Test
    fun `what else that clock keeps there opens nothing, and is no alarm`() {
        asks("com.sec.android.app.clockpackage", aMessage())
        assertNull(alarms.nextPhoneAlarm())
    }

    /** Samsung's calendar gives Android each of them as an alarm. */
    @Test
    fun `a meeting's reminder is no alarm`() {
        listOf(aMessage(), aPage()).forEach { show ->
            asks("com.android.providers.calendar", show)
            assertNull(alarms.nextPhoneAlarm())
        }
    }

    @Test
    fun `nor are Samsung's reminders and routines`() {
        for (app in listOf("com.samsung.android.app.reminder", "com.samsung.android.app.routines")) {
            listOf(aMessage(), aService(), aPage()).forEach { show ->
                asks(app, show)
                assertNull(app, alarms.nextPhoneAlarm())
            }
        }
    }

    /** Android doesn't give the name of an app without an icon among the others. Samsung's reminders and routines come without one. */
    @Test
    fun `one with no name has an alarm only if a touch opens a page`() {
        assertTrue(isAnAlarm(null, opensPage = true))
        assertFalse(isAnAlarm(null, opensPage = false))
    }

    @Test
    fun `any other app is taken at its word`() {
        listOf(aMessage(), aService(), aPage()).forEach { show ->
            asks("com.urbandroid.sleep", show)
            assertEquals(SEVEN, alarms.nextPhoneAlarm())
        }
    }

    @Test
    fun `and so is one that opens nothing at all`() {
        asks("anyone", null)
        assertEquals(SEVEN, alarms.nextPhoneAlarm())
    }

    /** Only since Android 12 does it say what a touch would open. */
    @Test
    @Config(sdk = [30])
    fun `on an older Android all that Samsung's clock keeps there counts`() {
        asks("com.sec.android.app.clockpackage", aMessage())
        assertEquals(SEVEN, alarms.nextPhoneAlarm())
    }

    private val listeners get() = shadowOf(context).registeredReceivers.filter { it.intentFilter.hasAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED) }

    @Test
    fun `whoever waits for a change is told of each, and then lets go`() = runTest {
        var told = 0
        val waiting = launch(UnconfinedTestDispatcher(testScheduler)) { context.nextPhoneAlarmChanges().collect { told++ } }
        assertEquals("only Android says so", ContextCompat.RECEIVER_NOT_EXPORTED, listeners.single().flags)
        repeat(2) {
            context.sendBroadcast(Intent(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals(2, told)
        waiting.cancelAndJoin()
        assertEquals(emptyList<Any>(), listeners)
    }

    private companion object {
        /** 2026-12-24, seven in the morning in Brasilia. */
        const val SEVEN = 1_798_106_400_000L
    }
}
