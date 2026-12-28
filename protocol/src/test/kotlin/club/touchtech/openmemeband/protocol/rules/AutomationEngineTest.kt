package club.touchtech.openmemeband.protocol.rules

import club.touchtech.openmemeband.protocol.rules.AutomationEngine.Meeting
import club.touchtech.openmemeband.protocol.rules.AutomationEngine.Signal
import club.touchtech.openmemeband.protocol.rules.AutomationEngine.State
import club.touchtech.openmemeband.protocol.rules.AutomationLog.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutomationEngineTest {
    private val everything = Trigger.Kind.entries.toSet()
    private val sleepRule = AutomationRule("sleep", Trigger.FellAsleep, Action.LetThrough(Audience.PEOPLE), people = listOf("Ana"))
    private val offRule = AutomationRule("off", Trigger.TookOff, Action.LetThrough(Audience.NOBODY))
    private val workoutRule = AutomationRule("workout", Trigger.WorkoutStarted, Action.LetThrough(Audience.CALLS))
    private val meetingRule = AutomationRule("meeting", Trigger.BeforeMeeting(10), Action.LetThrough(Audience.CALLS))
    private val heartRule = AutomationRule("heart", Trigger.HeartHigh(110, 5), Action.Open(Screen.BREATHING))

    /** Feeds signals one after the other and keeps what came out. */
    private class Run(val rules: MutableList<AutomationRule>, var trusted: Set<Trigger.Kind>) {
        constructor(rule: AutomationRule, trusted: Set<Trigger.Kind>) : this(mutableListOf(rule), trusted)

        var state = State()
        val log = mutableListOf<AutomationLog.Entry>()
        val opened = mutableListOf<Screen>()

        fun at(now: Long, signal: Signal): Run {
            val step = AutomationEngine.step(state, rules, trusted, signal, now)
            state = step.state
            log += step.log
            opened += step.open.map { it.screen }
            return this
        }

        val events get() = log.map { it.at to it.event }
        val filters get() = AutomationEngine.filters(state, rules)
    }

    // --- asleep and off the wrist ---

    @Test
    fun `falling asleep holds the filter until waking`() {
        val run = Run(sleepRule, everything).at(0, Signal.Linked).at(10, Signal.Band(asleep = false, worn = true))
        assertTrue(run.filters.isEmpty())
        run.at(100, Signal.Band(asleep = true, worn = null))
        assertEquals(listOf(sleepRule), run.filters)
        run.at(200, Signal.Tick).at(30_000, Signal.Band(asleep = false, worn = null))
        assertTrue(run.filters.isEmpty())
        assertEquals(listOf(100L to Event.ACTED, 30_000L to Event.ENDED), run.events)
    }

    @Test
    fun `a trigger nobody has confirmed is written down and changes nothing`() {
        val run = Run(sleepRule, everything - Trigger.Kind.FELL_ASLEEP).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true))
        assertTrue(run.filters.isEmpty())
        run.trusted = everything
        run.at(200, Signal.Tick)
        assertTrue(run.filters.isEmpty(), "trust gained midway waits for the next time")
        run.at(300, Signal.Band(asleep = false, worn = null))
        assertEquals(listOf(100L to Event.WATCHED, 300L to Event.ENDED), run.events)
    }

    @Test
    fun `taking the band off while asleep ends the sleep rule`() {
        val run = Run(mutableListOf(sleepRule, offRule), everything).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true))
        run.at(200, Signal.Band(asleep = null, worn = false))
        assertEquals(listOf(offRule), run.filters)
    }

    @Test
    fun `losing the band in the night keeps the rule, and the reading after it decides`() {
        val run = Run(sleepRule, everything).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true))
        run.at(1_000, Signal.Unlinked).at(9_000, Signal.Tick).at(9_100, Signal.Linked)
        assertEquals(listOf(sleepRule), run.filters)
        run.at(9_103, Signal.Band(asleep = true, worn = true)).at(20_000, Signal.Tick)
        assertEquals(listOf(100L to Event.ACTED), run.events)
    }

    @Test
    fun `a band that comes back and says nothing doesn't keep notifications held`() {
        val run = Run(sleepRule, everything).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true))
        run.at(1_000, Signal.Unlinked).at(9_000, Signal.Linked).at(9_299, Signal.Tick)
        assertEquals(1, run.filters.size)
        run.at(9_301, Signal.Tick)
        assertTrue(run.filters.isEmpty())
        assertEquals(9_301L to Event.LOST, run.events.last())
    }

    @Test
    fun `a sleep that never ends is let go once, and only a new sleep starts it again`() {
        val run = Run(sleepRule, everything).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true))
        val over = 100 + 14 * 3600L
        val late = over + 1
        run.at(late, Signal.Tick).at(late + 60, Signal.Tick).at(late + 120, Signal.Band(asleep = true, worn = null))
        assertTrue(run.filters.isEmpty())
        assertEquals(listOf(100L to Event.ACTED, over to Event.LOST), run.events)
        run.at(late + 200, Signal.Band(asleep = false, worn = null)).at(late + 300, Signal.Band(asleep = true, worn = null))
        assertEquals(1, run.filters.size)
    }

    @Test
    fun `a clock set back doesn't end a rule`() {
        val run = Run(sleepRule, everything).at(10_000, Signal.Linked).at(10_100, Signal.Band(asleep = true, worn = true)).at(6_500, Signal.Tick)
        assertEquals(1, run.filters.size)
    }

    // --- edits ---

    @Test
    fun `turning a rule off, deleting it or changing its trigger ends it at once`() {
        listOf<(MutableList<AutomationRule>) -> Unit>(
            { it[0] = it[0].copy(enabled = false) },
            { it.clear() },
            { it[0] = it[0].copy(trigger = Trigger.TookOff) },
        ).forEach { edit ->
            val run = Run(sleepRule, everything).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true))
            edit(run.rules)
            assertTrue(run.filters.isEmpty(), "even before the next signal")
            run.at(200, Signal.Tick)
            assertEquals(200L to Event.ENDED, run.events.last())
            assertEquals(2, run.log.size)
        }
    }

    @Test
    fun `changing who gets through applies to a rule already running`() {
        val run = Run(sleepRule, everything).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true))
        run.rules[0] = sleepRule.copy(action = Action.LetThrough(Audience.NOBODY))
        run.at(200, Signal.Tick)
        assertEquals(Action.LetThrough(Audience.NOBODY), run.filters.single().action)
        assertEquals(1, run.log.size)
    }

    // --- workout ---

    @Test
    fun `a workout runs from start to finish`() {
        val run = Run(workoutRule, everything).at(0, Signal.Linked).at(10, Signal.Workout(true)).at(20, Signal.Workout(true)).at(900, Signal.Workout(false))
        assertEquals(listOf(10L to Event.ACTED, 900L to Event.ENDED), run.events)
    }

    // --- meetings ---

    @Test
    fun `a meeting counts from the minutes before it until it ends, without the band`() {
        val run = Run(meetingRule, everything).at(0, Signal.Meetings(listOf(Meeting(1_000, 2_000))))
        run.at(399, Signal.Tick)
        assertTrue(run.filters.isEmpty())
        run.at(400, Signal.Tick)
        assertEquals(2_000L, AutomationEngine.until(run.state, meetingRule))
        run.at(1_999, Signal.Tick)
        assertEquals(1, run.filters.size)
        run.at(2_000, Signal.Tick)
        assertEquals(listOf(400L to Event.ACTED, 2_000L to Event.ENDED), run.events)
    }

    @Test
    fun `back-to-back meetings are one stretch`() {
        val run = Run(meetingRule, everything).at(1_000, Signal.Meetings(listOf(Meeting(1_000, 2_000), Meeting(2_300, 3_000), Meeting(9_000, 9_900))))
        assertEquals(3_000L, AutomationEngine.until(run.state, meetingRule))
        run.at(2_100, Signal.Tick).at(3_000, Signal.Tick)
        assertEquals(listOf(1_000L to Event.ACTED, 3_000L to Event.ENDED), run.events)
    }

    @Test
    fun `a cancelled meeting ends the rule`() {
        val run = Run(meetingRule, everything).at(1_000, Signal.Meetings(listOf(Meeting(1_000, 2_000)))).at(1_100, Signal.Meetings(emptyList()))
        assertEquals(1_100L to Event.ENDED, run.events.last())
    }

    // --- heart ---

    private fun Run.beat(from: Long, to: Long, bpm: Int, steps: (Long) -> Int? = { 100 }) = apply {
        for (t in from..to step 30) at(t, Signal.Heart(bpm, steps(t)))
    }

    @Test
    fun `a heart high while still opens the screen once, and the log says when it settled`() {
        val run = Run(heartRule, everything).at(0, Signal.Linked).beat(30, 300, 115)
        assertTrue(run.opened.isEmpty())
        run.beat(330, 600, 115)
        assertEquals(listOf(Screen.BREATHING), run.opened)
        run.at(630, Signal.Heart(95, 100))
        assertEquals(listOf(330L to Event.ACTED, 630L to Event.ENDED), run.events)
    }

    @Test
    fun `walking, a dip or a hole in the readings starts the count again`() {
        val walking = Run(heartRule, everything).at(0, Signal.Linked).beat(30, 900, 115) { t -> t.toInt() }
        val dip = Run(heartRule, everything).at(0, Signal.Linked).beat(30, 300, 115).at(320, Signal.Heart(100, 100)).beat(330, 600, 115)
        val hole = Run(heartRule, everything).at(0, Signal.Linked).beat(30, 240, 115).beat(420, 690, 115)
        listOf(walking, dip, hole).forEach { assertTrue(it.opened.isEmpty()) }
    }

    @Test
    fun `a workout is no reason to breathe`() {
        val run = Run(heartRule, everything).at(0, Signal.Linked).at(1, Signal.Workout(true)).beat(30, 900, 140)
        assertTrue(run.opened.isEmpty())
        run.at(910, Signal.Workout(false)).beat(930, 1_170, 140)
        assertTrue(run.opened.isEmpty(), "the minutes of the workout don't count")
    }

    @Test
    fun `it doesn't insist within half an hour`() {
        val run = Run(heartRule, everything).at(0, Signal.Linked).beat(0, 300, 115).at(330, Signal.Heart(90, 100)).beat(360, 1_770, 115)
        assertEquals(1, run.opened.size)
        run.beat(1_800, 2_100, 115)
        assertEquals(2, run.opened.size)
    }

    @Test
    fun `the last time survives an app restart`() {
        val run = Run(heartRule, everything)
        run.log += listOf(AutomationLog.Entry("heart", 100, Event.ACTED), AutomationLog.Entry("heart", 160, Event.ENDED))
        run.restart(200).at(200, Signal.Linked).beat(230, 900, 115)
        assertTrue(run.opened.isEmpty())
    }

    // --- the app closed and open again ---

    /** Android closes the app and it starts again [at] some time later: all it has is its log. */
    private fun Run.restart(at: Long) = apply {
        state = AutomationEngine.resume(log, rules, state.spent)
        at(at, Signal.Tick)
    }

    @Test
    fun `a rule that was on when the app was closed still is, until the band says otherwise`() {
        val run = Run(mutableListOf(sleepRule, workoutRule), everything).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true)).restart(9_000)
        assertEquals(listOf(sleepRule), run.filters)
        run.at(9_010, Signal.Linked).at(9_200, Signal.Tick)
        assertEquals(listOf(sleepRule), run.filters)
        run.at(9_210, Signal.Band(asleep = true, worn = null)).at(20_000, Signal.Tick).at(30_000, Signal.Band(asleep = false, worn = null))
        assertEquals(listOf(100L to Event.ACTED, 30_000L to Event.ENDED), run.events)
    }

    @Test
    fun `what ended while the app was closed ends as soon as that is known`() {
        val run = Run(sleepRule, everything).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true)).restart(9_000)
        run.at(9_010, Signal.Linked).at(9_190, Signal.Band(asleep = false, worn = null))
        assertTrue(run.filters.isEmpty())
        assertEquals(listOf(100L to Event.ACTED, 9_190L to Event.ENDED), run.events)
        assertEquals(1, run.restart(9_300).state.lastStart.size)
        assertTrue(run.state.active.isEmpty(), "over is over")
    }

    @Test
    fun `a band that says nothing after the app was closed lets notifications go`() {
        val run = Run(sleepRule, everything).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true)).restart(9_000).at(9_010, Signal.Linked)
        run.at(9_310, Signal.Tick)
        assertEquals(1, run.filters.size)
        run.at(9_311, Signal.Tick)
        assertEquals(listOf(100L to Event.ACTED, 9_311L to Event.LOST), run.events)
    }

    @Test
    fun `closed for days, it lasted no longer than it may`() {
        val run = Run(sleepRule, everything).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true)).restart(3 * 86_400)
        assertTrue(run.filters.isEmpty())
        assertEquals(listOf(100L to Event.ACTED, 100L + 14 * 3_600 to Event.LOST), run.events)
    }

    @Test
    fun `in the middle of a meeting nothing begins again`() {
        val opens = meetingRule.copy(action = Action.Open(Screen.NOTICE))
        val now = listOf(Meeting(1_000, 5_000))
        val run = Run(opens, everything).at(900, Signal.Meetings(now)).restart(2_000)
        assertEquals(1, run.state.active.size)
        run.at(2_001, Signal.Meetings(now)).at(4_999, Signal.Tick).at(5_000, Signal.Tick)
        assertEquals(listOf(900L to Event.ACTED, 5_000L to Event.ENDED), run.events)
        assertEquals(listOf(Screen.NOTICE), run.opened)
    }

    @Test
    fun `a rule changed or gone since doesn't come back`() {
        val run = Run(mutableListOf(sleepRule), everything).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true))
        run.rules.clear()
        assertTrue(run.restart(200).state.active.isEmpty())
        run.rules += sleepRule.copy(enabled = false)
        run.restart(300)
        assertEquals(300L to Event.ENDED, run.events.last())
    }

    @Test
    fun `written down only, it is still written down only`() {
        val run = Run(sleepRule, emptySet()).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true))
        run.trusted = everything
        run.restart(200).at(210, Signal.Linked).at(220, Signal.Band(asleep = true, worn = true))
        assertTrue(run.filters.isEmpty())
        assertEquals(listOf(100L to Event.WATCHED), run.events)
    }

    @Test
    fun `a screen that couldn't be shown doesn't end the rule`() {
        val run = Run(sleepRule, everything).at(0, Signal.Linked).at(100, Signal.Band(asleep = true, worn = true))
        run.log += AutomationLog.Entry("sleep", 101, Event.FAILED)
        assertEquals(1, run.restart(200).filters.size)
    }

    // --- who gets through ---

    @Test
    fun `the filters say who gets through`() {
        val people = sleepRule.copy(people = listOf("Ana", "Família", " ", "José"))
        fun lets(rule: AutomationRule, call: Boolean, name: String?) = AutomationEngine.lets(listOf(rule), call, name)
        assertTrue(lets(people, false, "ana souza"))
        assertTrue(lets(people, true, "Jose Lima"))
        assertTrue(lets(people, false, "FAMILIA ❤"))
        assertFalse(lets(people, false, "Mariana"))
        assertFalse(lets(people, true, null))
        assertTrue(lets(workoutRule, true, null))
        assertFalse(lets(workoutRule, false, "Ana"))
        assertFalse(lets(offRule, true, "Ana"))
        assertTrue(AutomationEngine.lets(emptyList(), false, null))
        assertFalse(AutomationEngine.lets(listOf(people, offRule), false, "Ana"), "every running rule must agree")
        assertFalse(lets(people.copy(people = listOf(" ")), false, "Ana"))
    }

    @Test
    fun `who is calling can't be known without permission, so a rule about people lets the call go`() {
        assertTrue(AutomationEngine.lets(listOf(sleepRule), call = true, name = null, nameKnown = false))
        assertFalse(AutomationEngine.lets(listOf(sleepRule), call = true, name = null))
        assertFalse(AutomationEngine.lets(listOf(offRule), call = true, name = null, nameKnown = false))
    }

    @Test
    fun `changing what starts a rule makes it another rule, so its proof starts over`() {
        assertEquals("meeting", meetingRule.with(Trigger.BeforeMeeting(30)) { "new" }.id)
        assertEquals("new", workoutRule.with(Trigger.TookOff) { "new" }.id)
        assertEquals(workoutRule, workoutRule.with(Trigger.WorkoutStarted) { "new" })
    }
}
