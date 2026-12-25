package club.touchtech.openmemeband.protocol.rules

import club.touchtech.openmemeband.protocol.activity.WearLog.Entry
import club.touchtech.openmemeband.protocol.activity.WearLog.Event
import club.touchtech.openmemeband.protocol.activity.WearLog.Span
import club.touchtech.openmemeband.protocol.rules.TriggerTrial.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TriggerTrialTest {
    private val day = 86_400L
    private val hour = 3_600L
    private fun night(i: Int) = Span(i * day + 23 * hour, i * day + 31 * hour)
    private fun said(i: Int, after: Long = 600, wake: Long = 300) =
        listOf(Entry(night(i).start + after, Event.ON), Entry(night(i).end + wake, Event.OFF))

    private fun outcomeOf(said: List<Entry>) = TriggerTrial.asleep(said, listOf(night(0))).cases.single().outcome

    @Test
    fun `three nights told on time are enough`() {
        val two = TriggerTrial.asleep(said(0) + said(1), (0..1).map(::night))
        assertEquals(2, two.seen)
        assertFalse(two.trusted)
        val three = TriggerTrial.asleep(said(0) + said(1) + said(2), (0..2).map(::night))
        assertTrue(three.trusted)
        assertEquals(600, three.medianDelaySeconds)
    }

    @Test
    fun `a night the band stayed quiet, was late or never said good morning counts against it`() {
        val nights = (0..3).map(::night)
        val good = said(0) + said(1) + said(2)
        assertEquals(Outcome.SILENT, TriggerTrial.asleep(good, nights).cases.last().outcome)
        assertFalse(TriggerTrial.asleep(good, nights).trusted)
        assertEquals(Outcome.SILENT, TriggerTrial.asleep(good + said(3, after = 4 * hour), nights).cases.last().outcome)
        assertEquals(Outcome.STUCK, TriggerTrial.asleep(good + said(3).take(1), nights).cases.last().outcome)
    }

    @Test
    fun `the band dates the start back, so it says so up to an hour after it`() {
        assertEquals(Outcome.SEEN, outcomeOf(said(0, after = hour)))
        assertEquals(Outcome.SILENT, outcomeOf(listOf(Entry(0, Event.OFF)) + said(0, after = 2 * hour)))
    }

    @Test
    fun `a night out of reach says nothing about the band`() {
        val away = said(0) + said(1) + said(2) + Entry(night(3).start - hour, Event.UNKNOWN) + Entry(night(3).end + 2 * hour, Event.OFF)
        val trial = TriggerTrial.asleep(away, (0..3).map(::night))
        assertEquals(Outcome.OUT_OF_REACH, trial.cases.last().outcome)
        assertTrue(trial.trusted)
    }

    @Test
    fun `out of reach only at the waking also says nothing`() {
        assertEquals(Outcome.OUT_OF_REACH, outcomeOf(said(0).take(1) + Entry(night(0).end - hour, Event.UNKNOWN)))
    }

    @Test
    fun `nor does a contact lost before the band is sure`() {
        assertEquals(Outcome.OUT_OF_REACH, outcomeOf(listOf(Entry(0, Event.OFF), Entry(night(0).start + 3_000, Event.UNKNOWN))))
    }

    @Test
    fun `the app closed after the waking takes nothing from the night`() {
        assertEquals(Outcome.SEEN, outcomeOf(said(0) + Entry(night(0).end + 301, Event.UNKNOWN)))
    }

    @Test
    fun `back to sleep soon after waking isn't a waking that was missed`() {
        assertEquals(Outcome.SEEN, outcomeOf(said(0) + Entry(night(0).end + 1_800, Event.ON)))
    }

    @Test
    fun `asleep on the sofa with no sleep recorded is a false alarm`() {
        val noon = Entry(day + 12 * hour, Event.ON)
        val trial = TriggerTrial.asleep(said(0) + said(1) + said(2) + noon + Entry(day + 13 * hour, Event.OFF), (0..2).map(::night))
        assertEquals(1, trial.falseAlarms)
        assertFalse(trial.trusted)
    }

    @Test
    fun `a nap may be over before the band is sure of it`() {
        val nights = (0..2).map(::night)
        val nap = Span(day + 14 * hour, day + 15 * hour)
        val quiet = TriggerTrial.asleep(said(0) + said(1) + said(2), nights + nap)
        assertEquals(3, quiet.cases.size)
        assertTrue(quiet.trusted)
        val told = listOf(Entry(nap.start + 3_000, Event.ON), Entry(nap.end, Event.OFF))
        assertEquals(0, TriggerTrial.asleep(said(0) + told + said(1) + said(2), nights + nap).falseAlarms, "nor is it a false alarm")
    }

    @Test
    fun `what comes after the last recorded night isn't judged yet`() {
        val trial = TriggerTrial.asleep((0..3).flatMap { said(it) }, (0..2).map(::night))
        assertEquals(0, trial.falseAlarms)
        assertTrue(trial.trusted)
    }

    @Test
    fun `only the last fourteen nights count`() {
        val nights = (0..19).map(::night)
        val trial = TriggerTrial.asleep((6..19).flatMap { said(it) }, nights)
        assertEquals(14, trial.cases.size)
        assertTrue(trial.trusted)
    }

    @Test
    fun `no nights, no trust`() = assertFalse(TriggerTrial.asleep(emptyList(), emptyList()).trusted)

    // --- off the wrist: a band on the charger can't be on the wrist ---

    private val worn = listOf(Entry(0, Event.ON))
    private fun charge(i: Int) = i * day + 12 * hour
    private fun off(i: Int) = listOf(Entry(charge(i) - 60, Event.OFF), Entry(charge(i) + hour, Event.ON))

    @Test
    fun `the charger proves the band was off`() {
        val trial = TriggerTrial.takenOff(worn + off(0) + off(1) + off(2), (0..2).map(::charge), heartAt = emptyList())
        assertEquals(3, trial.seen)
        assertTrue(trial.trusted)
        assertFalse(TriggerTrial.takenOff(worn, (0..2).map(::charge), emptyList()).trusted)
    }

    @Test
    fun `of two things said in the same second, the later one counts`() {
        val back = listOf(Entry(charge(3) - 60, Event.UNKNOWN), Entry(charge(3) - 60, Event.OFF))
        assertEquals(Outcome.SEEN, TriggerTrial.takenOff(worn + back, listOf(charge(3)), emptyList()).cases.single().outcome, "back in reach, and off the wrist")
        val lost = listOf(Entry(charge(3) - 60, Event.OFF), Entry(charge(3) - 60, Event.UNKNOWN))
        assertEquals(Outcome.OUT_OF_REACH, TriggerTrial.takenOff(worn + lost, listOf(charge(3)), emptyList()).cases.single().outcome, "off the wrist, and gone")
        val again = listOf(Entry(night(0).end + 1_800, Event.ON), Entry(night(0).end + 1_800, Event.OFF))
        assertEquals(Outcome.SEEN, outcomeOf(said(0).take(1) + again), "asleep and awake again")
    }

    @Test
    fun `charging with nobody listening proves nothing`() {
        val log = worn + off(0) + off(1) + off(2) + Entry(charge(3) - hour, Event.UNKNOWN)
        val trial = TriggerTrial.takenOff(log, (0..3).map(::charge), emptyList())
        assertEquals(Outcome.OUT_OF_REACH, trial.cases.last().outcome)
        assertTrue(trial.trusted)
    }

    @Test
    fun `a heart beating while off is a false alarm`() {
        val log = worn + off(0) + off(1) + off(2) + Entry(3 * day, Event.OFF) + Entry(3 * day + hour, Event.ON)
        val beats = listOf(3 * day + 600, 3 * day + 1_200)
        assertEquals(1, TriggerTrial.takenOff(log, (0..2).map(::charge), beats).falseAlarms)
        assertFalse(TriggerTrial.takenOff(log, (0..2).map(::charge), beats).trusted)
        assertEquals(0, TriggerTrial.takenOff(log, (0..2).map(::charge), listOf(3 * day + 10, 4 * day)).falseAlarms, "one at the edge is the band settling")
    }

    @Test
    fun `only the moment the charger comes counts, in seconds`() {
        fun sample(at: Long, charging: Boolean) = club.touchtech.openmemeband.protocol.data.BatteryDrain.Sample(at, 50, charging)
        val log = listOf(sample(1_000, true), sample(2_000, true), sample(3_000, false), sample(4_500, true), sample(5_000, true))
        assertEquals(listOf(4L), TriggerTrial.chargerStarts(log), "charging since before the log began says nothing about when")
    }
}
