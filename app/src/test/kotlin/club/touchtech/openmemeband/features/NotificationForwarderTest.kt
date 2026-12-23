package club.touchtech.openmemeband.features

import android.app.Notification
import android.content.Context
import android.os.Process
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.NotificationRef
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.wire.ProtoDump
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Which phone notifications reach the band, and how they leave it again. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class NotificationForwarderTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()
    private var lets: (String) -> Boolean = { true }
    private var state = FeatureState(notificationsOn = true, allowedApps = setOf(CHAT))

    /** The alarm is the test's own clock here; RepeatedNotificationTest has the phone's. */
    private fun TestScope.forwarder(): NotificationForwarder {
        lateinit var forwarder: NotificationForwarder
        var alarm: Job? = null
        val wakeAt = { at: Long? ->
            alarm?.cancel()
            alarm = at?.let {
                backgroundScope.launch {
                    delay(it - testScheduler.currentTime)
                    alarm = null
                    forwarder.repeatDue()
                }
            }
        }
        forwarder = NotificationForwarder(context, link, { state }, { title -> lets(title) }, wakeAt) { testScheduler.currentTime }
        return forwarder
    }

    @Suppress("DEPRECATION") // the only public constructor
    private fun posted(text: String, app: String = CHAT, id: Int = 1, flags: Int = 0): StatusBarNotification {
        val n = Notification.Builder(context, "c").setContentTitle("Ana").setContentText(text).build()
        n.flags = n.flags or flags
        return StatusBarNotification(app, app, id, null, 1000, 0, 0, n, Process.myUserHandle(), 1_700_000_000_000)
    }

    /** The id the band knows a sent notification by: field 7 inside the command. */
    private fun idOf(notify: ByteArray): Int =
        Regex("^ +7: (\\d+)$", RegexOption.MULTILINE).find(ProtoDump.describe(notify))!!.groupValues[1].toInt()

    @Test
    fun `only chosen apps get through, and never ongoing or summary ones`() = runTest {
        val forwarder = forwarder()
        forwarder.onPosted(posted("hi", app = "other.app"))
        forwarder.onPosted(posted("hi", flags = Notification.FLAG_ONGOING_EVENT))
        forwarder.onPosted(posted("hi", flags = Notification.FLAG_GROUP_SUMMARY))
        assertEquals(0, link.sent.size)
        forwarder.onPosted(posted("hi"))
        assertEquals(listOf("7/0"), link.commands)
        state = state.copy(notificationsOn = false)
        forwarder.onPosted(posted("again", id = 2))
        assertEquals(1, link.sent.size)
    }

    @Test
    fun `a repost is sent only when its text changed, under the same id`() = runTest {
        val forwarder = forwarder()
        forwarder.onPosted(posted("one"))
        forwarder.onPosted(posted("one"))
        assertEquals(1, link.sent.size)
        forwarder.onPosted(posted("two"))
        assertEquals(2, link.sent.size)
        assertEquals("replaces it on the band", idOf(link.sent[0]), idOf(link.sent[1]))
        forwarder.onPosted(posted("one", id = 2))
        assertNotEquals(idOf(link.sent[0]), idOf(link.sent[2]))
    }

    @Test
    fun `one that couldn't go out is sent when it is posted again`() = runTest {
        val forwarder = forwarder()
        link.isReady = false
        forwarder.onPosted(posted("hi"))
        link.isReady = true
        forwarder.onPosted(posted("hi"))
        assertEquals(listOf("7/0"), link.commands)
    }

    @Test
    fun `clearing it on the phone clears it on the band, once`() = runTest {
        val forwarder = forwarder()
        forwarder.onPosted(posted("hi"))
        forwarder.onRemoved(posted("hi"))
        forwarder.onRemoved(posted("hi"))
        forwarder.onRemoved(posted("never sent", id = 9))
        assertEquals(listOf("7/0", "7/1"), link.commands)
    }

    @Test
    fun `a title-only app never sends the message text`() = runTest {
        state = state.copy(appRules = mapOf(CHAT to AppRule(titleOnly = true)))
        forwarder().onPosted(posted("secret text"))
        val sent = ProtoDump.describe(link.sent.single())
        assertTrue(sent.contains("Ana"))
        assertFalse(sent.contains("secret"))
    }

    @Test
    fun `it buzzes again until the rule's count is used up`() = runTest {
        state = state.copy(appRules = mapOf(CHAT to AppRule(repeatEveryMinutes = 5, repeatTimes = 2)))
        forwarder().onPosted(posted("hi"))
        advanceTimeBy(5 * 60_000L + 1)
        assertEquals("the old one leaves before the new one buzzes", listOf("7/0", "7/1", "7/0"), link.commands)
        advanceTimeBy(60 * 60_000L)
        assertEquals(5, link.sent.size)
    }

    @Test
    fun `seen on the band, it stops buzzing`() = runTest {
        // Leaving it on the phone: clearing there needs the notification listener.
        state = state.copy(dismissOnPhone = false, appRules = mapOf(CHAT to AppRule(repeatEveryMinutes = 5, repeatTimes = 3)))
        val forwarder = forwarder()
        forwarder.onPosted(posted("hi"))
        runCurrent()
        forwarder.onBand(Incoming.DismissedOnBand(listOf(NotificationRef(idOf(link.sent.single()), CHAT))))
        advanceTimeBy(60 * 60_000L)
        assertEquals(1, link.sent.size)
    }

    @Test
    fun `a rule holds back a notification and its repeats, and lets go when it ends`() = runTest {
        state = state.copy(appRules = mapOf(CHAT to AppRule(repeatEveryMinutes = 5, repeatTimes = 3)))
        val forwarder = forwarder()
        lets = { it != "Ana" }
        forwarder.onPosted(posted("held"))
        assertEquals(0, link.sent.size)
        lets = { true }
        forwarder.onPosted(posted("shown", id = 2))
        lets = { false }
        advanceTimeBy(5 * 60_000L + 1)
        assertEquals("the repeat is held too", 1, link.sent.size)
        lets = { true }
        advanceTimeBy(5 * 60_000L)
        assertEquals(listOf("7/0", "7/1", "7/0"), link.commands)
    }

    private companion object {
        const val CHAT = "chat.app"
    }
}
