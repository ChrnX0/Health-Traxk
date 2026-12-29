package club.touchtech.openmemeband.features

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract.Instances
import android.telephony.TelephonyManager
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationEngine.Meeting
import club.touchtech.openmemeband.protocol.rules.AutomationEngine.Signal
import club.touchtech.openmemeband.protocol.rules.AutomationLog.Event
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Screen
import club.touchtech.openmemeband.protocol.rules.Trigger
import club.touchtech.openmemeband.protocol.rules.TriggerTrial
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
import org.robolectric.shadows.ShadowContentResolver

/** The user's rules at work: kept, timed, and deciding what reaches the band. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class AutomationsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val proven = TriggerTrial.Result(List(3) { TriggerTrial.Case(it.toLong(), TriggerTrial.Outcome.SEEN) }, 0)
    private val unproven = TriggerTrial.Result(emptyList(), 0)
    private var trials: TriggerTrials? = TriggerTrials(proven, proven)
    private var meetings: List<Meeting>? = emptyList()
    private val asked = mutableListOf<Screen>()
    private var canAsk = true

    private val workout = AutomationRule("w", Trigger.WorkoutStarted, Action.LetThrough(Audience.CALLS))
    private val sleep = AutomationRule("s", Trigger.FellAsleep, Action.LetThrough(Audience.NOBODY))
    private val meeting = AutomationRule("m", Trigger.BeforeMeeting(10), Action.LetThrough(Audience.CALLS))
    private val heart = AutomationRule("h", Trigger.HeartHigh(110, 1), Action.Open(Screen.BREATHING))

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    private fun TestScope.automations(vararg rules: AutomationRule) = Automations(
        context, backgroundScope, { trials }, { meetings },
        { _, screen -> canAsk.also { asked += screen } },
        StandardTestDispatcher(testScheduler), { START + testScheduler.currentTime / 1000 },
    ).also {
        it.start()
        runCurrent()
        if (rules.isNotEmpty()) it.edit { rules.toList() }
        runCurrent()
    }

    private fun Automations.events() = view.value!!.log.map { it.event }

    @Test
    fun `rules and what they did are there after a restart`() = runTest {
        val first = automations(workout, sleep)
        first.on(Signal.Workout(true))
        first.on(Signal.Workout(false))
        runCurrent()
        val again = automations().view.value!!
        assertEquals(listOf(workout, sleep), again.rules)
        assertEquals(listOf(Event.ACTED, Event.ENDED), again.log.map { it.event })
    }

    @Test
    fun `what was on when the app was closed goes on`() = runTest {
        automations(sleep).on(Signal.Band(asleep = true, worn = true))
        runCurrent()
        val again = automations()
        assertFalse("Android closed the app in the middle of the night", again.lets(call = false, name = "Ana"))
        again.on(Signal.Linked)
        advanceTimeBy(200_000)
        assertFalse("the band has some minutes to say how things are", again.lets(call = false, name = "Ana"))
        again.on(Signal.Band(asleep = true, worn = null))
        advanceTimeBy(3_600_000)
        assertFalse(again.lets(call = false, name = "Ana"))
        again.on(Signal.Band(asleep = false, worn = null))
        runCurrent()
        assertTrue(again.lets(call = false, name = "Ana"))
        assertEquals(listOf(Event.ACTED, Event.ENDED), again.events())
    }

    /** What a band says of a sleep of fourteen hours can't be so. The rule waits until its wearer is up. */
    @Test
    fun `what ran too long still waits when the app was closed`() = runTest {
        val first = automations(sleep)
        first.on(Signal.Band(asleep = true, worn = true))
        advanceTimeBy(15 * 3_600_000L)
        assertEquals(listOf(Event.ACTED, Event.LOST), first.events())
        val again = automations()
        again.on(Signal.Band(asleep = true, worn = true))
        assertTrue("it began again", again.lets(call = false, name = "Ana"))
        again.on(Signal.Band(asleep = false, worn = null))
        runCurrent()
        val nextNight = automations()
        nextNight.on(Signal.Band(asleep = true, worn = true))
        assertFalse("it still waits", nextNight.lets(call = false, name = "Ana"))
    }

    @Test
    fun `a meeting that goes on when the app was closed doesn't begin again`() = runTest {
        meetings = listOf(Meeting(START - 600, START + 3_600))
        automations(meeting)
        runCurrent()
        val again = automations()
        assertFalse(again.lets(call = false, name = "Ana"))
        advanceTimeBy(3_700_000)
        assertTrue(again.lets(call = false, name = "Ana"))
        assertEquals(listOf(Event.ACTED, Event.ENDED), again.events())
    }

    /** The app that Android has just started, [hours] after it closed it, with nothing read yet: its files and the band's nights take a moment. */
    private fun TestScope.justOpened(hours: Long = 0) =
        Automations(context, backgroundScope, { trials }, { meetings }, { _, _ -> true }, StandardTestDispatcher(testScheduler), { START + hours * 3_600 }).also { it.start() }

    @Test
    fun `what arrives before the rules are read still counts`() = runTest {
        automations(workout)
        val again = justOpened()
        assertTrue("no workout goes on", again.lets(call = false, name = "Ana"))
        again.on(Signal.Workout(true))
        assertFalse("one goes on", again.lets(call = false, name = "Ana"))
        runCurrent()
        assertFalse(again.lets(call = false, name = "Ana"))
        assertTrue(again.lets(call = true, name = null))
        assertEquals(listOf(Event.ACTED), again.events())
    }

    /** The message for which Android started the app in the night comes before anything else. */
    @Test
    fun `what was on when the app was closed holds back the first message too`() = runTest {
        automations(sleep).on(Signal.Band(asleep = true, worn = true))
        runCurrent()
        val again = justOpened(hours = 2)
        assertFalse("it woke its wearer up", again.lets(call = false, name = "Ana"))
        runCurrent()
        assertFalse(again.lets(call = false, name = "Ana"))
        assertEquals("asking changes nothing of what the rule did", listOf(Event.ACTED), again.events())
    }

    @Test
    fun `what can't be on any more holds nothing back`() = runTest {
        automations(sleep).on(Signal.Band(asleep = true, worn = true))
        runCurrent()
        val again = justOpened(hours = 15)
        assertTrue("nobody sleeps that long", again.lets(call = false, name = "Ana"))
        runCurrent()
        assertTrue(again.lets(call = false, name = "Ana"))
        assertEquals(listOf(Event.ACTED, Event.LOST), again.events())
    }

    @Test
    fun `rules that can't be read hold nothing back`() = runTest {
        automations(sleep).on(Signal.Band(asleep = true, worn = true))
        runCurrent()
        context.filesDir.listFiles().orEmpty().filter { it.name.startsWith("automation_") }.forEach { it.writeText("{") }
        assertTrue(justOpened().lets(call = false, name = "Ana"))
    }

    @Test
    fun `asleep only acts once the band has proved it`() = runTest {
        trials = TriggerTrials(unproven, proven)
        val rules = automations(sleep)
        rules.on(Signal.Band(asleep = true, worn = true))
        assertTrue(rules.lets(call = false, name = null))
        assertEquals(listOf(Event.WATCHED), rules.events())
        rules.on(Signal.Band(asleep = false, worn = true))
        trials = TriggerTrials(proven, proven)
        rules.checkTrials()
        runCurrent()
        rules.on(Signal.Band(asleep = true, worn = true))
        assertFalse(rules.lets(call = false, name = null))
    }

    @Test
    fun `a meeting starts and ends its rule on time, even if no minute tick came`() = runTest {
        meetings = listOf(Meeting(START + 1_800, START + 3_600))
        val rules = automations(meeting)
        assertTrue(rules.lets(call = false, name = null))
        testScheduler.advanceTimeBy(1_200_000)
        assertFalse(rules.lets(call = false, name = null))
        testScheduler.advanceTimeBy(2_400_000)
        assertTrue(rules.lets(call = false, name = null))
    }

    @Test
    fun `the calendar is only read for a rule that needs it`() = runTest {
        var reads = 0
        val rules = Automations(context, backgroundScope, { trials }, { reads++; meetings }, { _, _ -> true }, StandardTestDispatcher(testScheduler), { START })
        rules.start()
        rules.edit { listOf(workout) }
        advanceTimeBy(3_600_000)
        assertEquals(0, reads)
        rules.edit { it + meeting }
        runCurrent()
        assertEquals(1, reads)
    }

    @Test
    fun `a screen that couldn't be offered is written down as failed`() = runTest {
        canAsk = false
        val rules = automations(heart)
        repeat(4) {
            rules.on(Signal.Heart(120, 500))
            testScheduler.advanceTimeBy(30_000)
        }
        runCurrent()
        assertEquals(listOf(Screen.BREATHING), asked)
        assertEquals(1, rules.events().count { it == Event.FAILED })
    }

    @Test
    fun `the report names no one`() = runTest {
        val rules = automations(sleep.copy(action = Action.LetThrough(Audience.PEOPLE), people = listOf("Ana")))
        rules.on(Signal.Band(asleep = true, worn = true))
        rules.lets(call = false, name = "Bruno")
        val report = rules.report().joinToString()
        assertTrue(report, "notifications 1" in report)
        assertFalse(report, "Ana" in report || "Bruno" in report)
    }

    /** One that stays on the phone, as an order on its way, is asked about every minute. */
    @Test
    fun `asked over and over about the same one it isn't held once more each time`() = runTest {
        val rules = automations(workout)
        assertTrue(rules.lets(call = false, name = "Pedido", counts = false))
        rules.on(Signal.Workout(true))
        assertFalse(rules.lets(call = false, name = "Ana"))
        repeat(3) { assertFalse(rules.lets(call = false, name = "Pedido", counts = false)) }
        val report = rules.report().joinToString()
        assertTrue(report, "notifications 1, calls 0" in report)
    }

    // --- calls ---

    private fun ring(state: String, number: String? = null) {
        context.sendBroadcast(Intent(TelephonyManager.ACTION_PHONE_STATE_CHANGED).putExtra(TelephonyManager.EXTRA_STATE, state).apply { number?.let { putExtra(TelephonyManager.EXTRA_INCOMING_NUMBER, it) } })
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    @Test
    @Config(qualifiers = "pt-rBR")
    fun `the entry that answers follows the phone's language and is never texted`() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.ANSWER_PHONE_CALLS)
        val link = FakeBandLink()
        val calls = CallAlerts(context, link, { FeatureState(callsOn = true, answerFromBand = true) }, { _, _ -> true })
        calls.onBand(Incoming.CannedReplies(listOf("Answer call", "Na reunião"), 1, 5))
        val written = link.sent.first { FakeBandLink.commandOf(it) == "7/12" }.decodeToString()
        assertTrue(written, "Atender" in written && "Na reunião" in written && "Answer call" !in written)
        assertEquals("what the band has, until it says otherwise", listOf("Answer call", "Na reunião"), calls.quickReplies.value?.replies)
        assertEquals(listOf("Na reunião"), CallAlerts.smsReplies(listOf("Answer call", "Atender", "Na reunião", "-")))
        // The band's list as it should be: nothing to write.
        val sent = link.sent.size
        calls.onReady()
        calls.onBand(Incoming.CannedReplies(listOf("Atender", "Na reunião"), 1, 5))
        assertEquals(sent + 1, link.sent.size)
    }

    @Test
    fun `a held call never shows, and its end isn't sent either`() {
        val link = FakeBandLink()
        var pass = false
        val calls = CallAlerts(context, link, { FeatureState(callsOn = true) }, { _, _ -> pass })
        calls.start()
        ring(TelephonyManager.EXTRA_STATE_RINGING, number = "11 91111-1111")
        calls.onReady() // the band came back into reach meanwhile
        ring(TelephonyManager.EXTRA_STATE_IDLE)
        assertEquals("only its quick replies were read", listOf("7/9"), link.commands)
        link.sent.clear()
        pass = true
        ring(TelephonyManager.EXTRA_STATE_RINGING, number = "11 91111-1111")
        ring(TelephonyManager.EXTRA_STATE_IDLE)
        assertEquals(2, link.sent.size)
    }

    // --- calendar ---

    private class Calendar(val rows: List<Map<String, Any>>) : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor =
            MatrixCursor(projection!!).apply { rows.forEach { row -> addRow(projection.map { row[it] ?: 0 }) } }
    }

    @Test
    fun `only events you are busy in and will be at count as meetings`() = runTest {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.READ_CALENDAR)
        fun event(start: Int, end: Int, vararg extra: Pair<String, Any>) =
            mapOf<String, Any>(Instances.BEGIN to start * 1000L, Instances.END to end * 1000L, Instances.VISIBLE to 1) + extra
        ShadowContentResolver.registerProviderInternal(
            "com.android.calendar",
            Calendar(
                listOf(
                    event(100, 200),
                    event(300, 400, Instances.ALL_DAY to 1),
                    event(500, 600, Instances.VISIBLE to 0),
                    event(700, 800, Instances.STATUS to Instances.STATUS_CANCELED),
                    event(900, 1000, Instances.SELF_ATTENDEE_STATUS to android.provider.CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED),
                    event(1100, 1200, Instances.AVAILABILITY to Instances.AVAILABILITY_FREE),
                    event(1300, 1300 + 9 * 3600),
                ),
            ),
        )
        assertEquals(listOf(Meeting(100, 200)), CalendarFeed(context, FakeBandLink(), backgroundScope, { FeatureState() }).meetings())
    }

    @Test
    fun `a declined event stays off the band, and out of its count`() = runTest {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.READ_CALENDAR)
        val soon = System.currentTimeMillis() + 3_600_000
        fun event(title: String, vararg extra: Pair<String, Any>) =
            mapOf<String, Any>(Instances.TITLE to title, Instances.BEGIN to soon, Instances.END to soon + 3_600_000, Instances.VISIBLE to 1) + extra
        ShadowContentResolver.registerProviderInternal(
            "com.android.calendar",
            Calendar(
                listOf(
                    event("Lunch"),
                    event("Declined", Instances.SELF_ATTENDEE_STATUS to android.provider.CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED),
                    event("Cancelled", Instances.STATUS to Instances.STATUS_CANCELED),
                ),
            ),
        )
        val band = FakeBandLink()
        val feed = CalendarFeed(context, band, backgroundScope, { FeatureState(calendarOn = true) })
        assertEquals(1, feed.count())
        feed.onReady()
        val sent = band.sent.single().decodeToString()
        assertTrue("Lunch" in sent)
        assertFalse("Declined" in sent || "Cancelled" in sent)
    }

    private companion object {
        const val START = 1_800_000_000L
    }
}
