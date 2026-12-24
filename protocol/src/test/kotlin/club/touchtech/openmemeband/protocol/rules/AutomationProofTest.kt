package club.touchtech.openmemeband.protocol.rules

import club.touchtech.openmemeband.protocol.rules.AutomationEngine.Active
import club.touchtech.openmemeband.protocol.rules.AutomationEngine.Meeting
import club.touchtech.openmemeband.protocol.rules.AutomationEngine.State
import club.touchtech.openmemeband.protocol.rules.AutomationLog.Entry
import club.touchtech.openmemeband.protocol.rules.AutomationLog.Event
import club.touchtech.openmemeband.protocol.rules.TriggerTrial.Case
import club.touchtech.openmemeband.protocol.rules.TriggerTrial.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals

class AutomationProofTest {
    private val sleep = AutomationRule("s", Trigger.FellAsleep, Action.LetThrough(Audience.CALLS))
    private val meeting = AutomationRule("m", Trigger.BeforeMeeting(10), Action.LetThrough(Audience.CALLS))
    private val proven = TriggerTrial.Result(List(3) { Case(it.toLong(), Outcome.SEEN) }, 0)

    private fun of(
        rule: AutomationRule, state: State = State(), log: List<Entry> = emptyList(), trial: TriggerTrial.Result? = proven, untold: Set<Trigger.Kind> = emptySet(),
    ) = AutomationProof.of(rule, state, log, trial, untold)

    @Test
    fun `a rule turned off says only that`() =
        assertEquals(AutomationProof.Off, of(sleep.copy(enabled = false), log = listOf(Entry("s", 5, Event.ACTED))))

    @Test
    fun `a running rule tells since when and, for a meeting, until when`() {
        val running = State(now = 100, meetings = listOf(Meeting(200, 900)), active = mapOf("m" to Active(meeting.trigger, 90, true), "s" to Active(sleep.trigger, 50, true)))
        assertEquals(AutomationProof.Now(90, 900), of(meeting, running))
        assertEquals(AutomationProof.Now(50, null), of(sleep, running))
    }

    @Test
    fun `an unproven trigger tells how many times the band got it right, leaving out the ones it was away for`() {
        val trial = TriggerTrial.Result(listOf(Case(1, Outcome.SEEN), Case(2, Outcome.SILENT), Case(3, Outcome.OUT_OF_REACH), Case(4, Outcome.STUCK)), 1)
        val running = State(active = mapOf("s" to Active(sleep.trigger, 50, acting = false)))
        assertEquals(AutomationProof.Testing(1, 3, 1), of(sleep, running, trial = trial))
        assertEquals(AutomationProof.Testing(0, 0, 0), of(sleep, trial = null))
    }

    @Test
    fun `a trigger that needs no proof is never in testing`() = assertEquals(AutomationProof.Waiting, of(meeting, trial = null))

    @Test
    fun `a trigger this band never tells of isn't in testing, whatever was seen before`() {
        val untold = setOf(Trigger.Kind.FELL_ASLEEP)
        assertEquals(AutomationProof.Never, of(sleep, trial = null, untold = untold))
        assertEquals(AutomationProof.Never, of(sleep, log = listOf(Entry("s", 5, Event.ACTED)), untold = untold))
        assertEquals(AutomationProof.Off, of(sleep.copy(enabled = false), untold = untold))
        assertEquals(AutomationProof.Waiting, of(meeting, untold = untold))
    }

    @Test
    fun `afterwards it tells what it did`() {
        val log = listOf(Entry("s", 100, Event.WATCHED), Entry("s", 200, Event.ENDED), Entry("s", 90_000, Event.ACTED), Entry("s", 91_000, Event.LOST))
        assertEquals(AutomationProof.Done(AutomationLog.tally(log, "s")), of(sleep, log = log))
        assertEquals(AutomationProof.Waiting, of(sleep, log = log.take(2)), "only watched: it hasn't acted yet")
    }
}
