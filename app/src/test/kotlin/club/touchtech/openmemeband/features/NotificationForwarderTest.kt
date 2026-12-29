package club.touchtech.openmemeband.features

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.os.Process
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.diagnostics.LogBook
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

    /** Whether a band is registered with Android. */
    private var registered = false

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
        forwarder = NotificationForwarder(context, link, { state }, { title -> lets(title) }, wakeAt, registered = { registered }) { testScheduler.currentTime }
        return forwarder
    }

    @Suppress("DEPRECATION") // the only public constructor
    private fun posted(text: String, app: String = CHAT, id: Int = 1, flags: Int = 0, at: Long = 1_700_000_000_000, tap: PendingIntent? = null): StatusBarNotification {
        val n = Notification.Builder(context, "c").setContentTitle("Ana").setContentText(text).setContentIntent(tap).build()
        n.flags = n.flags or flags
        return StatusBarNotification(app, app, id, null, 1000, 0, 0, n, Process.myUserHandle(), at)
    }

    /** What the band shows below the title: field 5 inside the command. */
    private fun textOf(notify: ByteArray): String =
        Regex("^ +5: \"(.*)\"$", RegexOption.MULTILINE).find(ProtoDump.describe(notify))!!.groupValues[1]

    /** The id the band knows a sent notification by: field 7 inside the command. */
    private fun idOf(notify: ByteArray): Int =
        Regex("^ +7: (\\d+)$", RegexOption.MULTILINE).find(ProtoDump.describe(notify))!!.groupValues[1].toInt()

    /** Whether the band has its "Open on phone" for it: field 13 inside the command. */
    private fun opens(notify: ByteArray): Boolean = Regex("^ +13: 1$", RegexOption.MULTILINE).containsMatchIn(ProtoDump.describe(notify))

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

    /** A chat with these messages, from Ana: what each says and when she wrote it. Android adds an [answer] given on the phone. */
    private fun chat(vararg messages: Pair<String, Long>, answer: String? = null): StatusBarNotification {
        val style = Notification.MessagingStyle(Person.Builder().setName("Eu").build())
        messages.forEach { (text, at) -> style.addMessage(text, at, Person.Builder().setName("Ana").build()) }
        if (answer != null) style.addMessage(answer, messages.last().second + 5_000, null as Person?)
        @Suppress("DEPRECATION") // the only public constructor
        return StatusBarNotification(CHAT, CHAT, 1, null, 1000, 0, 0, Notification.Builder(context, "c").setStyle(style).build(), Process.myUserHandle(), messages.last().second)
    }

    /** The phone buzzes for both. */
    @Test
    fun `the same words written again in a chat are news, and the chat posted again isn't`() = runTest {
        val forwarder = forwarder()
        val first = chat("Hi" to 1_000)
        val second = chat("Hi" to 1_000, "Hi" to 61_000)
        listOf(first, first, second, second).forEach(forwarder::onPosted)
        assertEquals(listOf("Hi", "Hi"), link.sent.map(::textOf))
        assertEquals("replaces it on the band", idOf(link.sent[0]), idOf(link.sent[1]))
    }

    @Test
    fun `an app that gives its messages a new time whenever it posts them buzzes once`() = runTest {
        val forwarder = forwarder()
        forwarder.onPosted(chat("Hi" to 1_000, "Are you there?" to 1_001))
        forwarder.onPosted(chat("Hi" to 61_000, "Are you there?" to 61_001))
        assertEquals(listOf("Are you there?"), link.sent.map(::textOf))
    }

    /** Who answers has read what came before. */
    @Test
    fun `a message answered on the phone buzzes neither late nor again`() = runTest {
        state = state.copy(appRules = mapOf(CHAT to AppRule(repeatEveryMinutes = 5, repeatTimes = 2)))
        val forwarder = forwarder()
        out()
        forwarder.onPosted(chat("Hi" to 1_000))
        forwarder.onPosted(chat("Hi" to 1_000, answer = "Hello"))
        back(forwarder)
        assertEquals("late", emptyList<String>(), link.commands)
        forwarder.onPosted(chat("Hi" to 1_000, "Where are you?" to 61_000))
        forwarder.onPosted(chat("Hi" to 1_000, "Where are you?" to 61_000, answer = "On my way"))
        advanceTimeBy(60 * 60_000L)
        assertEquals("again", listOf("7/0"), link.commands)
    }

    /** That is how Android 15 hides the text of a message, but this one is older and hides none. */
    @Test
    fun `what the user wrote stays on the phone also in an app that knows no name for them`() = runTest {
        val nobody = Person.Builder().setName("").build()
        val n = Notification.Builder(context, "c").setStyle(Notification.MessagingStyle(nobody).addMessage("On my way", 1_000, nobody)).build()
        @Suppress("DEPRECATION") // the only public constructor
        forwarder().onPosted(StatusBarNotification(CHAT, CHAT, 1, null, 1000, 0, 0, n, Process.myUserHandle(), 1_000))
        assertEquals(emptyList<String>(), link.commands)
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

    /** The band keeps showing what it has: read on the phone in another room, a message would stay on the wrist for good. */
    @Test
    fun `what is cleared out of reach leaves the band once it is back`() = runTest {
        val forwarder = forwarder()
        val ids = arrive(forwarder, 3)
        out()
        forwarder.onRemoved(posted("hi", id = 1))
        forwarder.onRemoved(posted("hi", id = 3))
        forwarder.onReady()
        assertEquals(emptyList<String>(), link.commands)
        back(forwarder)
        assertEquals(listOf("7/1"), link.commands)
        assertEquals(listOf(ids[0], ids[2]), clearedIn(link.sent.single()))
        forwarder.onReady()
        assertEquals("once is enough", 1, link.sent.size)
    }

    /** For up to a minute and a half what the phone sends goes nowhere, and only the band's silence tells. */
    @Test
    fun `what was cleared just before the loss was noticed goes again, and nothing older`() = runTest {
        val forwarder = forwarder()
        val ids = arrive(forwarder, 3)
        forwarder.onRemoved(posted("hi", id = 1))
        link.gone = true
        forwarder.onRemoved(posted("hi", id = 2))
        out()
        back(forwarder)
        assertEquals(listOf("7/1"), link.commands)
        assertEquals(listOf(ids[1]), clearedIn(link.sent.single()))
    }

    @Test
    fun `many cleared out of reach go a few at a time`() = runTest {
        val forwarder = forwarder()
        val ids = arrive(forwarder, 25)
        out()
        (1..25).forEach { forwarder.onRemoved(posted("hi", id = it)) }
        back(forwarder)
        assertEquals(listOf(10, 10, 5), link.sent.map { clearedIn(it).size })
        assertEquals(ids, link.sent.flatMap(::clearedIn))
    }

    /** Each one buzzes, so not everything the phone got in a day apart. */
    @Test
    fun `the newest that came out of reach go once it is back, in the order they came`() = runTest {
        val forwarder = forwarder()
        out()
        (1..7).forEach { forwarder.onPosted(posted("text $it", id = it)) }
        forwarder.onPosted(posted("text 3 again", id = 3))
        forwarder.onRemoved(posted("text 5", id = 5))
        back(forwarder)
        assertEquals(listOf("text 4", "text 6", "text 7", "text 3 again"), link.sent.map(::textOf))
        forwarder.onReady()
        assertEquals("once is enough", 4, link.sent.size)
    }

    /** Only one of them may buzz, and an older one would leave the wrist behind the phone. */
    @Test
    fun `of an app that buzzes only now and then the newest goes that its rules let by`() = runTest {
        state = state.copy(allowedApps = setOf(CHAT, "mail"), appRules = mapOf(CHAT to AppRule(cooldownSeconds = 600, neverIf = listOf("sale"))))
        val forwarder = forwarder()
        out()
        listOf("mail" to "mail 1", CHAT to "chat 1", CHAT to "chat 2", "mail" to "mail 2", CHAT to "a sale").forEachIndexed { i, (app, text) ->
            forwarder.onPosted(posted(text, app = app, id = i))
            advanceTimeBy(60_000)
        }
        back(forwarder)
        assertEquals(setOf("mail 1", "chat 2", "mail 2"), link.sent.map(::textOf).toSet())
        assertEquals("the mails in the order they came", listOf("mail 1", "mail 2"), link.sent.map(::textOf) - "chat 2")
    }

    @Test
    fun `what came more than an hour before the band is back stays on the phone`() = runTest {
        val forwarder = forwarder()
        out()
        forwarder.onPosted(posted("old"))
        advanceTimeBy(50 * 60_000L)
        forwarder.onPosted(posted("new", id = 2))
        advanceTimeBy(20 * 60_000L)
        back(forwarder)
        assertEquals(listOf("new"), link.sent.map(::textOf))
    }

    @Test
    fun `a rule that began meanwhile holds it back`() = runTest {
        val forwarder = forwarder()
        out()
        forwarder.onPosted(posted("hi"))
        lets = { false }
        back(forwarder)
        assertEquals(emptyList<String>(), link.commands)
    }

    /** The band keeps the older text under the same id, and the app's pause between buzzes counts only those that were felt. */
    @Test
    fun `what was sent to a band already gone goes again in the place of the older text`() = runTest {
        state = state.copy(appRules = mapOf(CHAT to AppRule(cooldownSeconds = 600)))
        val forwarder = forwarder()
        forwarder.onPosted(posted("on the band"))
        val id = idOf(link.sent.single())
        state = state.copy(appRules = emptyMap())
        link.gone = true
        forwarder.onPosted(posted("into the void"))
        state = state.copy(appRules = mapOf(CHAT to AppRule(cooldownSeconds = 600)))
        out()
        back(forwarder)
        assertEquals(listOf("into the void"), link.sent.map(::textOf))
        assertEquals(id, idOf(link.sent.single()))
        forwarder.onPosted(posted("into the void"))
        assertEquals("a repost is no news", 1, link.sent.size)
    }

    /** Android may begin to tell the app anew right then, and it looks at all that is there. */
    @Test
    fun `what was sent to a band already gone goes again though the app looked at the shade meanwhile`() = runTest {
        val forwarder = forwarder()
        val message = posted("into the void")
        link.gone = true
        forwarder.onPosted(message)
        forwarder.catchUp(forwarder.sawUntil()) { listOf(message) }
        out()
        back(forwarder)
        assertEquals(listOf("into the void"), link.sent.map(::textOf))
    }

    @Test
    fun `a text that came and went out of reach isn't told late`() = runTest {
        val forwarder = forwarder()
        forwarder.onPosted(posted("1 message"))
        out()
        forwarder.onPosted(posted("2 messages"))
        forwarder.onPosted(posted("1 message"))
        back(forwarder)
        assertEquals("the band shows it already", emptyList<String>(), link.commands)
    }

    /** [count] notifications from different chats, and the ids the band has them under. */
    private fun arrive(forwarder: NotificationForwarder, count: Int): List<Int> {
        (1..count).forEach { forwarder.onPosted(posted("hi", id = it)) }
        return link.sent.map(::idOf).also { assertEquals(count, it.size) }
    }

    private fun out() {
        link.lose()
        link.sent.clear()
    }

    private fun back(forwarder: NotificationForwarder) {
        link.isReady = true
        forwarder.onReady()
    }

    /** The ids a 7/1 takes off the band. */
    private fun clearedIn(dismiss: ByteArray): List<Int> =
        ProtoDump.describe(dismiss).lines().map { it.trim() }.filter { it.startsWith("1: ") }.drop(1).map { it.substringAfter(": ").toInt() }

    /** Android tells the app that it may look at the shade, and the next message may be faster than the look. */
    @Test
    fun `one that comes before the app looked doesn't hide those it never saw`() = runTest {
        val forwarder = forwarder()
        val now = System.currentTimeMillis()
        forwarder.onPosted(posted("seen", at = now - 3_000))
        val unseen = posted("unseen", id = 2, at = now - 2_000)
        val since = forwarder.sawUntil()
        val next = posted("next", id = 3, at = now - 1_000)
        forwarder.onPosted(next)
        forwarder.catchUp(since) { listOf(unseen, next) }
        assertEquals(listOf("seen", "next", "unseen"), link.sent.filterIndexed { i, _ -> link.commands[i] == "7/0" }.map(::textOf))
    }

    /** Android can close the app at any moment, also between that message and the look. */
    @Test
    fun `nor when the app is closed before it looked`() = runTest {
        val now = System.currentTimeMillis()
        val closed = forwarder()
        closed.onPosted(posted("seen", at = now - 3_000))
        val unseen = posted("unseen", id = 2, at = now - 2_000)
        val next = posted("next", id = 3, at = now - 1_000)
        closed.sawUntil()
        closed.onPosted(next)
        val forwarder = forwarder()
        forwarder.catchUp(forwarder.sawUntil()) { listOf(unseen, next) }
        assertEquals(listOf("seen", "next", "unseen"), link.sent.filterIndexed { i, _ -> link.commands[i] == "7/0" }.map(::textOf))
    }

    /** What is on the phone the first time that the app may look is none of the band's business, and what comes from then on is. */
    @Test
    fun `closed before it looked for the first time it still knows since when it could`() = runTest {
        val before = posted("before", at = System.currentTimeMillis() - 1_000)
        forwarder().sawUntil()
        val after = posted("after", id = 2, at = System.currentTimeMillis() + 1)
        val forwarder = forwarder()
        Thread.sleep(3)
        forwarder.catchUp(forwarder.sawUntil()) { listOf(before, after) }
        assertEquals(listOf("after"), link.sent.map(::textOf))
    }

    /** The rules had their say when it came. */
    @Test
    fun `what a rule held back doesn't come after a restart either`() = runTest {
        val now = System.currentTimeMillis()
        val closed = forwarder()
        val seen = posted("seen", at = now - 3_000)
        closed.onPosted(seen)
        closed.catchUp(closed.sawUntil()) { listOf(seen) }
        lets = { false }
        val held = posted("held", id = 2, at = now - 1_000)
        closed.onPosted(held)
        lets = { true }
        val forwarder = forwarder()
        forwarder.catchUp(forwarder.sawUntil()) { listOf(seen, held) }
        assertEquals(listOf("seen"), link.sent.map(::textOf))
    }

    /** Android can close the app right after a few messages and start it again, and the band tells them apart only by their numbers. */
    @Test
    fun `after a restart, a new one doesn't take the number of one on the wrist`() = runTest {
        val before = arrive(forwarder(), 3)
        val restarted = forwarder()
        restarted.onPosted(posted("new", id = 4))
        assertFalse("$before, then ${idOf(link.sent.last())}", idOf(link.sent.last()) in before)
    }

    /** An update closes the app too. The number was written down by the version before. */
    @Test
    fun `after an update, what the band already shows isn't sent again`() = runTest {
        val shown = """{"shown":[{"id":7,"app":"$CHAT","key":"${posted("one").key}","content":66815971}],"leaving":[],"waiting":[]}"""
        context.getSharedPreferences("band_notifications", Context.MODE_PRIVATE).edit().putString("notifications", shown).commit()
        val updated = forwarder()
        updated.onPosted(posted("one"))
        assertEquals(emptyList<String>(), link.commands)
        updated.onPosted(posted("two"))
        assertEquals(7, idOf(link.sent.single()))
    }

    @Test
    fun `after a restart, a new one doesn't take the number of one that still has to leave the wrist`() = runTest {
        val forwarder = forwarder()
        val before = arrive(forwarder, 3)
        out()
        (1..3).forEach { forwarder.onRemoved(posted("hi", id = it)) }
        val restarted = forwarder()
        back(restarted)
        restarted.onPosted(posted("new", id = 4))
        assertFalse("$before, then ${idOf(link.sent.last())}", idOf(link.sent.last()) in before)
    }

    @Test
    fun `a title-only app never sends the message text`() = runTest {
        state = state.copy(appRules = mapOf(CHAT to AppRule(titleOnly = true)))
        forwarder().onPosted(posted("secret text"))
        val sent = ProtoDump.describe(link.sent.single())
        assertTrue(sent.contains("Ana"))
        assertFalse(sent.contains("secret"))
    }

    /** An app that isn't on the screen opens another one's only with a band registered, and Android doesn't say when it refuses. */
    @Test
    fun `the wrist offers to open on the phone only what would open there`() = runTest {
        val forwarder = forwarder()
        val page = PendingIntent.getActivity(context, 1, Intent("page"), PendingIntent.FLAG_IMMUTABLE)
        val word = PendingIntent.getBroadcast(context, 2, Intent("word"), PendingIntent.FLAG_IMMUTABLE)
        forwarder.onPosted(posted("a page", id = 1, tap = page))
        forwarder.onPosted(posted("a word to the app", id = 2, tap = word))
        forwarder.onPosted(posted("nothing", id = 3))
        assertEquals(listOf(false, true, false), link.sent.map(::opens))
        registered = true
        forwarder.onPosted(posted("a page", id = 4, tap = page))
        forwarder.onPosted(posted("a word to the app", id = 5, tap = word))
        forwarder.onPosted(posted("nothing", id = 6))
        assertEquals(listOf(true, true, false), link.sent.drop(3).map(::opens))
    }

    /** Someone who looks for why nothing opened has only this to go by: Android doesn't say that it refused. */
    @Test
    fun `with the band taken off Android's list, the log doesn't say that it opened`() = runTest {
        registered = true
        val forwarder = forwarder()
        forwarder.onPosted(posted("a page", tap = PendingIntent.getActivity(context, 1, Intent("page"), PendingIntent.FLAG_IMMUTABLE)))
        val open = Incoming.OpenOnPhone(NotificationRef(idOf(link.sent.single()), CHAT))
        forwarder.onBand(open)
        assertFalse(LogBook.tail.value.last(), "no band is registered" in LogBook.tail.value.last())
        registered = false
        forwarder.onBand(open)
        assertTrue(LogBook.tail.value.last(), "no band is registered" in LogBook.tail.value.last())
    }

    /** Its "Open on phone" is a yes, and opens nothing. */
    @Test
    fun `a question of the app's own can be answered on the wrist with no band registered`() = runTest {
        forwarder().ask("q", 1, "Did you take it?", "Yes")
        assertTrue(ProtoDump.describe(link.sent.single()), opens(link.sent.single()))
    }

    @Test
    fun `a repeat that never got there takes nothing off the band`() = runTest {
        state = state.copy(appRules = mapOf(CHAT to AppRule(repeatEveryMinutes = 5, repeatTimes = 1)))
        val forwarder = forwarder()
        forwarder.onPosted(posted("hi"))
        link.gone = true
        advanceTimeBy(5 * 60_000L + 1)
        out()
        back(forwarder)
        assertEquals("the old one leaves, and then the wrist buzzes", listOf("7/1", "7/0"), link.commands)
        assertEquals("hi", textOf(link.sent.last()))
    }

    @Test
    fun `nor does one that the link is lost right before`() = runTest {
        state = state.copy(appRules = mapOf(CHAT to AppRule(repeatEveryMinutes = 5, repeatTimes = 1)))
        val forwarder = forwarder()
        forwarder.onPosted(posted("hi"))
        link.onSend = { link.isReady = false }
        advanceTimeBy(5 * 60_000L + 1)
        assertEquals("the old one had left", listOf("7/0", "7/1"), link.commands)
        link.onSend = {}
        out()
        back(forwarder)
        assertEquals("hi", textOf(link.sent.last()))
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

    /** The rule looks at what came, not at what the band shows of it. */
    @Test
    fun `a title-only app buzzes again for the word in its text that let it through`() = runTest {
        state = state.copy(appRules = mapOf(CHAT to AppRule(onlyIf = listOf("secret"), titleOnly = true, repeatEveryMinutes = 5, repeatTimes = 1)))
        forwarder().onPosted(posted("secret text"))
        advanceTimeBy(5 * 60_000L + 1)
        assertEquals(listOf("7/0", "7/1", "7/0"), link.commands)
    }

    @Test
    fun `an emoji goes as the band's own drawing each time it buzzes, and the rules see it as it came`() = runTest {
        state = state.copy(appRules = mapOf(CHAT to AppRule(onlyIf = listOf("❤"), repeatEveryMinutes = 5, repeatTimes = 1)))
        forwarder().onPosted(posted("Te amo ❤️"))
        advanceTimeBy(5 * 60_000L + 1)
        assertEquals(listOf("Te amo \uA001", "Te amo \uA001"), listOf(link.sent.first(), link.sent.last()).map(::textOf))
        assertEquals(listOf("7/0", "7/1", "7/0"), link.commands)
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

    /** One of this app's own, as it puts it in the shade. */
    private fun notice(text: String): Notification = Notification.Builder(context, "c").setContentTitle("Health Traxk").setContentText(text).build()

    /** What Android says of it to whoever may see the shade. The test's one counts the time from its start. */
    @Suppress("DEPRECATION") // the only public constructor
    private fun shown(id: Int, notice: Notification): StatusBarNotification {
        val system = context.getSystemService(NotificationManager::class.java)
        system.notify(id, notice)
        return system.activeNotifications.single { it.id == id }
            .let { StatusBarNotification(it.packageName, it.opPkg, it.id, it.tag, it.uid, 0, 0, it.notification, it.user, System.currentTimeMillis()) }
    }

    @Test
    fun `a notice of the app's own goes to the band whatever apps were chosen, and leaves with the phone's`() = runTest {
        state = FeatureState(notificationsOn = false)
        val forwarder = forwarder()
        val notice = notice("14:02")
        val shown = shown(OWN, notice)
        forwarder.tell(OWN, notice)
        forwarder.onPosted(shown)
        assertEquals(listOf("7/0"), link.commands)
        assertEquals("14:02", textOf(link.sent.single()))
        assertEquals("it isn't an app to pick", emptyList<String>(), forwarder.recentApps.value)
        forwarder.onRemoved(shown)
        assertEquals(listOf("7/0", "7/1"), link.commands)
        assertEquals(listOf(idOf(link.sent[0])), clearedIn(link.sent[1]))
    }

    @Test
    fun `told out of reach, it goes once the band is back`() = runTest {
        state = FeatureState(notificationsOn = false)
        val forwarder = forwarder()
        out()
        forwarder.tell(OWN, notice("14:02"))
        assertEquals(emptyList<String>(), link.commands)
        back(forwarder)
        assertEquals(listOf("14:02"), link.sent.map(::textOf))
        forwarder.onReady()
        assertEquals("once is enough", 1, link.sent.size)
    }

    /** The app has others of its own in the shade, as the one that says it is connected. */
    @Test
    fun `after a restart the one that waited goes, and nothing else of the app's own`() = runTest {
        out()
        val waited = notice("14:02")
        forwarder().tell(OWN, waited)
        val restarted = forwarder()
        link.isReady = true
        restarted.catchUp(System.currentTimeMillis() - 60_000) { listOf(shown(1, notice("Conectado")), shown(OWN, waited)) }
        assertEquals(listOf("14:02"), link.sent.map(::textOf))
    }

    @Test
    fun `the user's rules hold back the app's own too`() = runTest {
        lets = { false }
        forwarder().tell(OWN, notice("by a rule"))
        lets = { true }
        state = state.copy(skipWhenScreenOn = true)
        forwarder().tell(OWN, notice("with the phone in use"))
        assertEquals(emptyList<String>(), link.commands)
    }

    /** The end of a rest between two sets is news for a moment only. */
    @Test
    fun `one that can't wait is not kept for a band out of reach`() = runTest {
        val forwarder = forwarder()
        out()
        forwarder.tell(OWN, notice("8 × 60 kg"), waits = false)
        back(forwarder)
        assertEquals(emptyList<String>(), link.commands)
        link.gone = true
        forwarder.tell(OWN, notice("8 × 60 kg"), waits = false)
        out()
        back(forwarder)
        assertEquals("sent before the phone noticed that nobody was there", emptyList<String>(), link.commands)
        forwarder.tell(OWN, notice("8 × 60 kg"), waits = false)
        assertEquals("the next one buzzes, though it says the same", listOf("7/0"), link.commands)
    }

    /** Not each one of the app's own is in the shade, so nobody else may say that it is over. */
    @Test
    fun `one of the app's own is taken back, and what says the same buzzes again`() = runTest {
        val forwarder = forwarder()
        forwarder.untell(OWN)
        forwarder.tell(OWN, notice("8 × 60 kg"), waits = false)
        forwarder.tell(OWN, notice("8 × 60 kg"), waits = false)
        assertEquals("a repost is no news", listOf("7/0"), link.commands)
        forwarder.untell(OWN)
        forwarder.untell(OWN)
        assertEquals(listOf("7/0", "7/1"), link.commands)
        assertEquals(listOf(idOf(link.sent[0])), clearedIn(link.sent[1]))
        forwarder.tell(OWN, notice("8 × 60 kg"), waits = false)
        assertEquals(listOf("7/0", "7/1", "7/0"), link.commands)
    }

    /** The app may have something to tell right after a restart, before it looked at what came without it. */
    @Test
    fun `one of the app's own doesn't hide those it never saw`() = runTest {
        val now = System.currentTimeMillis()
        val seen = posted("seen", at = now - 3_000)
        forwarder().onPosted(seen)
        val restarted = forwarder()
        val own = notice("14:02")
        restarted.tell(OWN, own)
        restarted.catchUp(restarted.sawUntil()) { listOf(seen, posted("unseen", id = 2, at = now - 2_000), shown(OWN, own)) }
        assertEquals(listOf("seen", "14:02", "unseen"), link.sent.map(::textOf))
    }

    private companion object {
        const val CHAT = "chat.app"
        const val OWN = 41390
    }
}
