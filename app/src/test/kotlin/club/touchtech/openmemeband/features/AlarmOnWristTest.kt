package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * One of the phone's alarms on the wrist, against a band that does what its program does: it rings for a minute, says how
 * that ended, and says "snoozed" too when nobody touched it. JUnit 4, for Robolectric.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class AlarmOnWristTest {
    private val link = FakeBandLink()
    private val on = MutableStateFlow(true)
    private val phone = MutableStateFlow<PhoneRinging?>(null)

    /** What was pressed on the phone, the alarms that are over, and what came of each. */
    private val pressed = mutableListOf<AlarmButton>()
    private val over = mutableListOf<Long>()
    private val results = mutableListOf<WristRing>()

    /** Whether the phone's alarm shows its buttons, and stops at them. */
    private var hasButtons = true
    private var stops = true
    private var ownAlarm = false

    /** How long the phone was busy with something else while it told the band. */
    private var busy = 0L
    private lateinit var wrist: AlarmOnWrist

    private fun TestScope.start() {
        wrist = AlarmOnWrist(
            link,
            backgroundScope,
            phone,
            press = { button ->
                pressed += button
                if (hasButtons && stops) phone.value = null
                hasButtons
            },
            ownAlarmRings = { ownAlarm },
            ended = { alarm, how ->
                over += alarm
                results += how
            },
        ) { testScheduler.currentTime + busy }
        wrist.start(on)
        runCurrent()
    }

    private fun TestScope.rings(since: Long = SEVEN, heard: Boolean = true) {
        phone.value = PhoneRinging(since, heard)
        runCurrent()
    }

    /** The phone's alarm ends, on the phone. */
    private fun TestScope.stopped() {
        phone.value = null
        runCurrent()
    }

    private fun TestScope.seconds(n: Int) {
        advanceTimeBy(n * 1_000L)
        runCurrent()
    }

    private fun TestScope.wristSays(off: Boolean, id: Long = SEVEN) {
        wrist.onBand(Incoming.PhoneAlarmAnswer(id, off))
        runCurrent()
    }

    private fun TestScope.outOfReach() {
        link.lose()
        link.state.value = LinkState.Connecting
        runCurrent()
    }

    private fun TestScope.back() {
        link.isReady = true
        link.state.value = LinkState.Connected()
        runCurrent()
    }

    /** What the band was told since the last look: "ring" or "over", and which alarm. */
    private fun told(): List<String> = link.sent.map { bytes ->
        assertEquals("17/16", FakeBandLink.commandOf(bytes))
        val message = Message(bytes).message(19)!!.message(16)!!
        val alarm = message.message(2)!!
        when (message.int(1)) {
            0 -> "ring ${alarm.int(1)} at ${alarm.int(2)}"
            1 -> "over ${alarm.int(1)}"
            else -> "action ${message.int(1)}"
        }
    }.also { link.sent.clear() }

    @Test
    fun `an alarm of the phone's rings on the wrist`() = runTest {
        start()
        assertEquals(emptyList<String>(), told())
        rings()
        assertEquals(listOf("ring 1700000000 at 1700000000"), told())
    }

    @Test
    fun `nothing goes to the wrist while the setting is off`() = runTest {
        on.value = false
        start()
        rings()
        seconds(120)
        stopped()
        assertEquals(emptyList<String>(), told())
        assertEquals("and there is nothing to tell", emptyList<WristRing>(), results)
    }

    @Test
    fun `stopped on the phone it stops on the wrist`() = runTest {
        start()
        rings()
        seconds(8)
        told()
        stopped()
        assertEquals(listOf("over 1700000000"), told())
        assertEquals(listOf(WristRing.TOLD), results)
        assertEquals("which alarm it was", listOf(SEVEN), over)
    }

    @Test
    fun `turned off on the wrist it stops on the phone`() = runTest {
        start()
        rings()
        seconds(8)
        told()
        wristSays(off = true)
        assertEquals(listOf(AlarmButton.OFF), pressed)
        assertEquals(listOf(WristRing.OFF), results)
        assertEquals("the band closed its page by itself", emptyList<String>(), told())
    }

    @Test
    fun `put off on the wrist it is put off on the phone`() = runTest {
        start()
        rings()
        seconds(58)
        told()
        wristSays(off = false)
        assertEquals(listOf(AlarmButton.SNOOZE), pressed)
        assertEquals(listOf(WristRing.SNOOZED), results)
        assertEquals(emptyList<String>(), told())
    }

    /** Half a second before the band gives up, someone may still touch it. */
    @Test
    fun `turned off in the last second is turned off`() = runTest {
        start()
        rings()
        advanceTimeBy(59_500)
        wristSays(off = true)
        assertEquals(listOf(AlarmButton.OFF), pressed)
        assertEquals(listOf(WristRing.OFF), results)
    }

    /** After a minute with no touch the band says "snoozed" as well. Taken for a snooze, it would stop the alarm of someone asleep. */
    @Test
    fun `a minute nobody touches is not a snooze, and it rings again`() = runTest {
        start()
        rings()
        seconds(60)
        told()
        wristSays(off = false)
        assertEquals(emptyList<AlarmButton>(), pressed)
        seconds(4)
        assertEquals("the band still shows that it was put off", emptyList<String>(), told())
        seconds(1)
        assertEquals(listOf("ring 1700000000 at 1700000000"), told())
        seconds(10)
        wristSays(off = true)
        assertEquals(listOf(AlarmButton.OFF), pressed)
        assertEquals(listOf(WristRing.OFF), results)
    }

    @Test
    fun `ended on the phone after an untouched minute, there is nothing left to stop on the wrist`() = runTest {
        start()
        rings()
        seconds(60)
        wristSays(off = false)
        told()
        seconds(2)
        stopped()
        seconds(60)
        assertEquals("it would stop an alarm of the band's own", emptyList<String>(), told())
        assertEquals(listOf(WristRing.UNTOUCHED), results)
    }

    /** The minutes of an alarm nobody touches, up to where the wrist gives up. */
    private fun TestScope.untouched(): Int {
        var rung = 0
        repeat(20) {
            rung += told().size
            seconds(60)
            wristSays(off = false)
            seconds(5)
        }
        return rung
    }

    /** Its minute runs from when the band was told, however long the phone took to come back from telling it. */
    @Test
    fun `on a busy phone too, a minute that nobody touched puts nothing off`() = runTest {
        start()
        link.onSend = { busy += 3_000 }
        rings()
        seconds(60 - 3)
        wristSays(off = false)
        assertEquals("whoever sleeps would lose the alarm", emptyList<AlarmButton>(), pressed)
        seconds(5)
        assertEquals("the wrist rings again", listOf("ring 1700000000 at 1700000000", "ring 1700000000 at 1700000000"), told())
    }

    @Test
    fun `it gives up after ten minutes that nobody touches`() = runTest {
        start()
        rings()
        assertEquals(10, untouched())
        assertEquals(listOf(WristRing.UNTOUCHED), results)
    }

    /** A notification that stays there says less than a sound that goes on. */
    @Test
    fun `an alarm that is never heard rings for three minutes only`() = runTest {
        start()
        rings(heard = false)
        assertEquals(3, untouched())
    }

    @Test
    fun `its sound beginning after its notification is the same alarm`() = runTest {
        start()
        rings(heard = false)
        seconds(1)
        rings(heard = true)
        assertEquals(1, told().size)
        assertEquals("and from then on it counts as heard", 9, untouched())
    }

    @Test
    fun `out of reach at first, it rings once the band is back`() = runTest {
        start()
        outOfReach()
        rings()
        seconds(30)
        assertEquals(emptyList<String>(), told())
        back()
        assertEquals(listOf("ring 1700000000 at 1700000000"), told())
        stopped()
        assertEquals(listOf(WristRing.TOLD), results)
    }

    @Test
    fun `over before the band is back, it never rings there`() = runTest {
        start()
        outOfReach()
        rings()
        seconds(30)
        stopped()
        assertEquals(listOf(WristRing.OUT_OF_REACH), results)
        back()
        seconds(120)
        assertEquals(emptyList<String>(), told())
    }

    @Test
    fun `carried away while it rings, it rings again on coming back`() = runTest {
        start()
        rings()
        seconds(10)
        outOfReach()
        told()
        seconds(20)
        back()
        assertEquals(listOf("ring 1700000000 at 1700000000"), told())
        seconds(5)
        wristSays(off = true)
        assertEquals(listOf(AlarmButton.OFF), pressed)
    }

    /** The band goes on ringing by itself for the rest of its minute. */
    @Test
    fun `over while the band is away, it stops there on coming back within the minute`() = runTest {
        start()
        rings()
        seconds(10)
        outOfReach()
        stopped()
        told()
        seconds(20)
        back()
        assertEquals(listOf("over 1700000000"), told())
        outOfReach()
        rings(since = SEVEN + 30)
        stopped()
        back()
        assertEquals("once, also when the next one never got there", emptyList<String>(), told())
    }

    @Test
    fun `over while the band is away, it isn't told after the minute`() = runTest {
        start()
        rings()
        seconds(10)
        outOfReach()
        stopped()
        told()
        seconds(51)
        back()
        assertEquals("it would stop an alarm of the band's own", emptyList<String>(), told())
    }

    @Test
    fun `answered once, the same alarm isn't sent again, and the next one is`() = runTest {
        stops = false
        start()
        rings()
        seconds(5)
        wristSays(off = true)
        told()
        seconds(120)
        outOfReach()
        back()
        assertEquals(emptyList<String>(), told())
        stopped()
        rings(since = SEVEN + 600)
        assertEquals(listOf("ring 1700000600 at 1700000600"), told())
    }

    @Test
    fun `what is said of another alarm doesn't count`() = runTest {
        start()
        wristSays(off = true)
        rings()
        assertEquals("said before this one began", emptyList<AlarmButton>(), pressed)
        seconds(5)
        wristSays(off = true, id = SEVEN - 600)
        assertEquals(emptyList<AlarmButton>(), pressed)
        wristSays(off = true)
        assertEquals(listOf(AlarmButton.OFF), pressed)
    }

    @Test
    fun `a band that says nothing is told again`() = runTest {
        start()
        rings()
        told()
        seconds(74)
        assertEquals(emptyList<String>(), told())
        seconds(1)
        assertEquals(listOf("ring 1700000000 at 1700000000"), told())
        seconds(5)
        stopped()
        assertEquals(listOf(WristRing.NO_REPLY), results)
    }

    @Test
    fun `what a later minute brings doesn't hide what the first one did`() = runTest {
        start()
        rings()
        seconds(60)
        wristSays(off = false)
        seconds(5 + 75 + 1)
        assertEquals(3, told().size)
        stopped()
        assertEquals("the second one had no answer", listOf(WristRing.UNTOUCHED), results)

        rings(since = SEVEN + 600)
        seconds(60)
        wristSays(off = false, id = SEVEN + 600)
        ownAlarm = true
        seconds(20)
        stopped()
        assertEquals("the band's own came before the second one", listOf(WristRing.UNTOUCHED, WristRing.UNTOUCHED), results)
    }

    @Test
    fun `what can't be sent is tried again a second later`() = runTest {
        start()
        link.isReady = false
        rings()
        seconds(3)
        link.isReady = true
        seconds(1)
        assertEquals(listOf("ring 1700000000 at 1700000000"), told())
        link.isReady = false
        stopped()
        seconds(3)
        link.isReady = true
        seconds(1)
        assertEquals(listOf("over 1700000000"), told())
    }

    @Test
    fun `a refusal is the end of it`() = runTest {
        start()
        rings()
        told()
        wrist.onBand(Incoming.Ack(17, 16, 1))
        runCurrent()
        assertEquals(listOf(WristRing.REFUSED), results)
        seconds(300)
        stopped()
        assertEquals(emptyList<String>(), told())
        assertEquals(1, results.size)
    }

    @Test
    fun `having got the message is no answer`() = runTest {
        start()
        rings()
        wrist.onBand(Incoming.Ack(17, 16, 0))
        wrist.onBand(Incoming.Ack(17, 0, 1))
        wrist.onBand(Incoming.Ack(8, 16, 1))
        runCurrent()
        assertEquals("nothing is over yet", emptyList<WristRing>(), results)
        wristSays(off = true)
        assertEquals(listOf(WristRing.OFF), results)
    }

    /** They share the one page of the band: ours would take the place of its own, which would then be lost. */
    @Test
    fun `an alarm of the band's own at the same time goes first`() = runTest {
        ownAlarm = true
        start()
        rings()
        seconds(90)
        assertEquals(emptyList<String>(), told())
        ownAlarm = false
        seconds(15)
        assertEquals(listOf("ring 1700000000 at 1700000000"), told())
    }

    @Test
    fun `with an alarm of its own, the band is told nothing at the end either`() = runTest {
        ownAlarm = true
        start()
        rings()
        seconds(20)
        stopped()
        seconds(60)
        assertEquals(emptyList<String>(), told())
        assertEquals(listOf(WristRing.OWN_ALARM), results)
    }

    @Test
    fun `the setting turned off while it rings stops the wrist`() = runTest {
        start()
        rings()
        seconds(5)
        told()
        on.value = false
        runCurrent()
        assertEquals(listOf("over 1700000000"), told())
        seconds(120)
        assertEquals(emptyList<String>(), told())
    }

    @Test
    fun `turned on while the phone rings, the wrist rings too`() = runTest {
        on.value = false
        start()
        rings()
        seconds(20)
        on.value = true
        runCurrent()
        assertEquals(listOf("ring 1700000000 at 1700000000"), told())
    }

    @Test
    fun `a phone that goes on after its button was pressed is told as that`() = runTest {
        stops = false
        start()
        rings()
        seconds(5)
        wristSays(off = true)
        seconds(4)
        assertEquals("it may take a moment", emptyList<WristRing>(), results)
        seconds(1)
        assertEquals(listOf(WristRing.WENT_ON), results)
        stopped()
        assertEquals(1, results.size)
    }

    @Test
    fun `without a button to turn it off, only the phone goes on`() = runTest {
        hasButtons = false
        start()
        rings()
        seconds(5)
        wristSays(off = true)
        assertEquals(listOf(WristRing.WENT_ON), results)
        assertEquals(listOf(AlarmButton.OFF), pressed)
        told()
        seconds(120)
        assertEquals("whoever turned it off is awake", emptyList<String>(), told())
    }

    /** Someone who wants to sleep a little longer counts on being woken, and by the phone alone may not be. */
    @Test
    fun `put off where the phone has no way to, both go on`() = runTest {
        hasButtons = false
        start()
        rings()
        seconds(8)
        told()
        wristSays(off = false)
        assertEquals(listOf(AlarmButton.SNOOZE), pressed)
        seconds(4)
        assertEquals("the band still shows that it was put off", emptyList<String>(), told())
        seconds(1)
        assertEquals(listOf("ring 1700000000 at 1700000000"), told())
        assertEquals("it isn't over", emptyList<WristRing>(), results)
        stopped()
        assertEquals(listOf("over 1700000000"), told())
        assertEquals(listOf(WristRing.NO_SNOOZE), results)
    }

    @Test
    fun `put off, and the phone goes on all the same, so does the wrist`() = runTest {
        stops = false
        start()
        rings()
        seconds(8)
        told()
        wristSays(off = false)
        seconds(4)
        assertEquals("the phone may take a moment", emptyList<String>(), told())
        seconds(1)
        assertEquals(listOf("ring 1700000000 at 1700000000"), told())
        stopped()
        assertEquals(listOf(WristRing.WENT_ON), results)
    }

    @Test
    fun `turned off after it couldn't be put off, it is over`() = runTest {
        hasButtons = false
        start()
        rings()
        seconds(8)
        wristSays(off = false)
        seconds(5)
        told()
        hasButtons = true
        wristSays(off = true)
        assertEquals(listOf(AlarmButton.SNOOZE, AlarmButton.OFF), pressed)
        assertEquals(listOf(WristRing.OFF), results)
        assertEquals(emptyList<String>(), told())
    }

    @Test
    fun `stopped on the phone while the wrist still shows that it was put off, nothing more is told there`() = runTest {
        hasButtons = false
        start()
        rings()
        seconds(8)
        told()
        wristSays(off = false)
        seconds(2)
        stopped()
        seconds(60)
        assertEquals("it would stop an alarm of the band's own", emptyList<String>(), told())
        assertEquals(listOf(WristRing.NO_SNOOZE), results)
    }

    @Test
    fun `one alarm right after another is a ring of its own`() = runTest {
        start()
        rings()
        seconds(20)
        rings(since = SEVEN + 20)
        assertEquals(listOf("ring 1700000000 at 1700000000", "ring 1700000020 at 1700000020"), told())
        seconds(5)
        wristSays(off = true, id = SEVEN + 20)
        assertEquals(listOf(WristRing.TOLD, WristRing.OFF), results)
    }

    private fun TestScope.tries() {
        wrist.tryNow(SEVEN)
        runCurrent()
    }

    @Test
    fun `a try rings there with no alarm on the phone, and with the setting off`() = runTest {
        on.value = false
        start()
        tries()
        assertEquals(listOf("ring 1700000000 at 1700000000"), told())
        assertEquals("it rings", WristTry(SEVEN), wrist.tried.value)
        wristSays(off = true)
        assertEquals(WristTry(SEVEN, WristRing.OFF), wrist.tried.value)
        assertEquals("nothing rings on the phone", emptyList<AlarmButton>(), pressed)
        assertEquals("and no alarm of the phone's is over", emptyList<WristRing>(), results)
        seconds(120)
        assertEquals("the band closed its page by itself", emptyList<String>(), told())
    }

    @Test
    fun `a try put off is told apart from one that nobody touches`() = runTest {
        start()
        tries()
        seconds(58)
        wristSays(off = false)
        assertEquals(WristRing.SNOOZED, wrist.tried.value?.end)
        assertEquals(emptyList<AlarmButton>(), pressed)

        tries()
        val again = wrist.tried.value!!.id
        assertEquals("the same second, another try", SEVEN + 1, again)
        told()
        seconds(60)
        wristSays(off = false, id = SEVEN)
        assertEquals("said of the one before", null, wrist.tried.value?.end)
        wristSays(off = false, id = again)
        assertEquals(WristRing.UNTOUCHED, wrist.tried.value?.end)
        seconds(120)
        assertEquals("a minute is enough", emptyList<String>(), told())
    }

    @Test
    fun `asked for again while it rings, a try goes on`() = runTest {
        start()
        tries()
        told()
        seconds(5)
        tries()
        assertEquals(emptyList<String>(), told())
        assertEquals(WristTry(SEVEN), wrist.tried.value)
    }

    @Test
    fun `a try stopped in the app stops on the wrist, with nothing to tell`() = runTest {
        start()
        tries()
        told()
        wrist.stopTrying()
        runCurrent()
        assertEquals(listOf("over 1700000000"), told())
        assertEquals(null, wrist.tried.value)
    }

    @Test
    fun `stopped and asked for again at once, it is a new try`() = runTest {
        start()
        tries()
        told()
        wrist.stopTrying()
        wrist.tryNow(SEVEN + 1)
        runCurrent()
        assertEquals(listOf("ring 1700000001 at 1700000001"), told())
        assertEquals(WristTry(SEVEN + 1), wrist.tried.value)
    }

    @Test
    fun `a try that ended stays told until the next one`() = runTest {
        start()
        tries()
        wristSays(off = true)
        wrist.stopTrying()
        runCurrent()
        assertEquals("there is nothing to stop", WristRing.OFF, wrist.tried.value?.end)
        told()
        tries()
        assertEquals(null, wrist.tried.value?.end)
        assertEquals(listOf("ring 1700000001 at 1700000001"), told())
    }

    @Test
    fun `how a try ended is forgotten once it was told, and one that rings goes on`() = runTest {
        start()
        tries()
        wrist.forgetTry()
        runCurrent()
        assertEquals(WristTry(SEVEN), wrist.tried.value)
        wristSays(off = true)
        wrist.forgetTry()
        assertEquals(null, wrist.tried.value)
    }

    @Test
    fun `a band that turns a try down, or says nothing of it`() = runTest {
        start()
        tries()
        wrist.onBand(Incoming.Ack(17, 16, 1))
        runCurrent()
        assertEquals(WristRing.REFUSED, wrist.tried.value?.end)
        tries()
        seconds(74)
        assertEquals("still waiting", null, wrist.tried.value?.end)
        seconds(1)
        assertEquals(WristRing.NO_REPLY, wrist.tried.value?.end)
    }

    @Test
    fun `out of reach there is nothing to try, and none is kept for later`() = runTest {
        start()
        outOfReach()
        tries()
        assertEquals(WristRing.OUT_OF_REACH, wrist.tried.value?.end)
        back()
        seconds(120)
        assertEquals(emptyList<String>(), told())
        link.isReady = false
        tries()
        assertEquals("connected, and it can't be sent", WristRing.OUT_OF_REACH, wrist.tried.value?.end)
    }

    @Test
    fun `the band carried away during a try, it stops there on coming back within the minute`() = runTest {
        start()
        tries()
        seconds(10)
        outOfReach()
        assertEquals(WristRing.OUT_OF_REACH, wrist.tried.value?.end)
        told()
        seconds(20)
        back()
        assertEquals(listOf("over 1700000000"), told())
    }

    @Test
    fun `an alarm of the band's own isn't disturbed by a try`() = runTest {
        ownAlarm = true
        start()
        tries()
        assertEquals(emptyList<String>(), told())
        assertEquals(WristRing.OWN_ALARM, wrist.tried.value?.end)
    }

    @Test
    fun `the phone's alarm takes the place of a try`() = runTest {
        start()
        tries()
        told()
        seconds(5)
        rings(since = SEVEN + 5)
        assertEquals(listOf("ring 1700000005 at 1700000005"), told())
        assertEquals("nothing to tell of the try", null, wrist.tried.value)
        wristSays(off = true, id = SEVEN + 5)
        assertEquals(listOf(AlarmButton.OFF), pressed)
        assertEquals(listOf(WristRing.OFF), results)
        assertEquals("and it doesn't come back", emptyList<String>(), told())
    }

    @Test
    fun `while the phone's alarm rings there is nothing to try`() = runTest {
        start()
        rings()
        told()
        tries()
        assertEquals("it rings there already", emptyList<String>(), told())
        stopped()
        seconds(120)
        assertEquals("nor does the try come afterwards", listOf("over 1700000000"), told())
        assertEquals(null, wrist.tried.value)
    }

    private companion object {
        /** When the phone's alarm began, in seconds. */
        const val SEVEN = 1_700_000_000L
    }
}
