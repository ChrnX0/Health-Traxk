package club.touchtech.openmemeband.ui

import android.app.AlarmManager
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.RepeatAlarm
import club.touchtech.openmemeband.protocol.rules.AppRule
import java.time.Duration
import java.util.concurrent.ExecutorService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers

/** "Repeat every 5 minutes" is for the notification nobody saw, so it has to work with the phone asleep in a pocket. */
class RepeatedNotificationTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))

    private fun arrive() {
        open()
        band.connect()
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT), appRules = mapOf(CHAT to AppRule(repeatEveryMinutes = 5, repeatTimes = 2))) }
        await { app.features.state.value.notificationsOn }
        app.features.notifications.onPosted(posted())
        assertBuzzed(1)
    }

    @Suppress("DEPRECATION") // the only public constructor
    private fun posted() = StatusBarNotification(
        CHAT, CHAT, 1, null, 1000, 0, 0, Notification.Builder(app, "c").setContentTitle("Ana").setContentText("Oi").build(), Process.myUserHandle(), System.currentTimeMillis(),
    )

    private fun assertBuzzed(times: Int) {
        await { band.commands.count { it == "7/0" } >= times }
        assertEquals("buzzes on the band", times, band.commands.count { it == "7/0" })
    }

    /** What wakes the phone up for the next one. */
    private fun next(): ShadowAlarmManager.ScheduledAlarm? = alarms.scheduledAlarms.singleOrNull { it.type == AlarmManager.ELAPSED_REALTIME_WAKEUP }

    @Test
    fun `a notification nobody saw buzzes again on time with the phone asleep`() {
        arrive()
        for (buzz in 2..3) {
            val alarm = next()
            assertNotNull("nothing wakes the phone up for buzz $buzz", alarm)
            assertTrue("waits for the phone to be picked up", alarm!!.isAllowWhileIdle)
            assertEquals("minutes until buzz $buzz", 5.0, (alarm.triggerAtMs - SystemClock.elapsedRealtime()) / 60_000.0, 0.1)
            ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(5))
            alarms.fireAlarm(alarm)
            assertBuzzed(buzz)
        }
        assertEquals("the rule's count is used up", null, next())
    }

    /** Android lets the phone go back to sleep as soon as the alarm's receiver is done. */
    @Test
    fun `the phone stays awake until the buzz is on its way`() {
        arrive()
        ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(5))
        ReflectionHelpers.getField<ExecutorService>(app.bandManager.connection, "writer").execute { Thread.sleep(300) } // still busy with something else
        var buzzed: Int? = null
        val done = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                buzzed = band.commands.count { it == "7/0" }
            }
        }
        app.sendOrderedBroadcast(Intent(app, RepeatAlarm.Receiver::class.java), null, done, null, 0, null, null)
        await { buzzed != null }
        assertEquals("buzzes on the band when the receiver was done", 2, buzzed)
    }

    @Test
    fun `where Android doesn't grant exact alarms it still buzzes again`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        try {
            arrive()
            assertTrue("no alarm Android would refuse", next()!!.run { isAllowWhileIdle && windowLengthMs != ShadowAlarmManager.WINDOW_EXACT })
        } finally {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
        }
    }

    @Test
    fun `once cleared on the phone, nothing wakes it up again`() {
        arrive()
        app.features.notifications.onRemoved(posted())
        assertEquals(null, next())
    }

    @After
    fun letGo() = band.disconnect()

    private companion object {
        const val CHAT = "chat.app"
    }
}
