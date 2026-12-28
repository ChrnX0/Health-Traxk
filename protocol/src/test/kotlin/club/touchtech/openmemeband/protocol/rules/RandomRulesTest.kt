package club.touchtech.openmemeband.protocol.rules

import club.touchtech.openmemeband.protocol.rules.AutomationEngine.Meeting
import club.touchtech.openmemeband.protocol.rules.AutomationEngine.Signal
import club.touchtech.openmemeband.protocol.rules.AutomationEngine.State
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertNull

/**
 * Days drawn by chance, lived by two phones with the same rules and the same band. On one the app stays open and only loses the band.
 * On the other Android closes it, and it starts again from what it wrote down. Both must know, tell and do the same.
 */
class RandomRulesTest {
    private enum class Act(val weight: Int) {
        /** A tick a minute, as while the phone is awake. */
        WAIT(16),

        /** The same with the phone asleep: one tick when it is over. */
        DOZE(6),
        SLEEP(9),
        WRIST(6),
        WORKOUT(7),
        HEART(7),
        MEETING(6),
        SWITCH(5),
        CHANGE(4),
        TRUST(3),
        LINK(8),
        CLOSED(12),
    }

    private data class Step(val act: Act, val minutes: Int, val pick: Int)

    /** An app and all that it has. */
    private class Phone(val closes: Boolean) {
        var state = State()
        var log = emptyList<AutomationLog.Entry>()
        var spent = emptySet<String>()
        val opened = ArrayList<Pair<Long, Screen>>()

        fun hear(signal: Signal, rules: List<AutomationRule>, trusted: Set<Trigger.Kind>, now: Long) {
            val step = AutomationEngine.step(state, rules, trusted, signal, now)
            state = step.state
            if (step.log.isNotEmpty()) log = AutomationLog.trim(log + step.log, now)
            spent = state.spent
            opened += step.open.map { now to it.screen }
        }

        /** What it knew is gone, but for what it wrote down. */
        fun start(rules: List<AutomationRule>) {
            state = AutomationEngine.resume(log, rules, spent)
        }

        fun told() = "active=${state.active.values.map { "${it.trigger.kind}@${it.since}" }} spent=${state.spent} log=${log.takeLast(4).map { "${it.ruleId} ${it.event}@${it.at}" }}"
    }

    private class Life {
        private val rules = mutableListOf(
            AutomationRule("sleep", Trigger.FellAsleep, Action.LetThrough(Audience.NOBODY)),
            AutomationRule("off", Trigger.TookOff, Action.LetThrough(Audience.CALLS)),
            AutomationRule("workout", Trigger.WorkoutStarted, Action.Open(Screen.NOTICE)),
            AutomationRule("meeting", Trigger.BeforeMeeting(10), Action.Open(Screen.NOTICE)),
            AutomationRule("heart", Trigger.HeartHigh(110, 5), Action.Open(Screen.BREATHING)),
        )
        private var trusted = Trigger.Kind.entries.toSet()
        private val phones = listOf(Phone(closes = false), Phone(closes = true))
        private var now = START
        private var meetings = emptyList<Meeting>()

        private var asleep = false
        private var worn = true
        private var training = false
        private var steps = 0

        private var linked = false

        /** The band has said since it was back how all that is. */
        private var told = false

        /** When the band was last heard, and whether it was in a workout then. */
        private var heardAt = 0L
        private var ran = false

        init {
            tell(Signal.Meetings(meetings))
            back(silent = 0)
        }

        private fun tell(signal: Signal) = phones.forEach { it.hear(signal, rules, trusted, now) }

        private fun pass(minutes: Int) = repeat(minutes) {
            now += 60
            tell(Signal.Tick)
        }

        /** The band says how it is some seconds after it is connected, or nothing for [silent] minutes. */
        private fun back(silent: Int) {
            linked = true
            tell(Signal.Linked)
            pass(silent)
            now += 4
            told = true
            tell(Signal.Band(asleep, worn))
            tell(Signal.Workout(training))
        }

        private fun lost() {
            if (linked) heardAt = now
            if (told) ran = training
            linked = false
            told = false
        }

        fun live(step: Step): String? {
            when (step.act) {
                Act.WAIT -> pass(step.minutes)
                Act.DOZE -> {
                    now += step.minutes * 60L * 4
                    tell(Signal.Tick)
                }
                Act.SLEEP -> {
                    asleep = !asleep
                    if (told) tell(Signal.Band(asleep, null))
                }
                Act.WRIST -> {
                    worn = !worn
                    if (told) tell(Signal.Band(null, worn))
                }
                Act.WORKOUT -> {
                    training = !training
                    if (told) tell(Signal.Workout(training))
                }
                Act.HEART -> if (told) repeat(step.minutes) {
                    now += 30
                    if (step.pick % 4 == 0) steps += 15
                    tell(Signal.Heart(if (step.pick % 3 == 0) 80 else 112 + step.pick % 5, steps))
                }
                Act.MEETING -> {
                    val from = now + (step.pick % 120 - 40) * 60L
                    meetings = if (step.pick % 5 == 0) meetings.drop(1) else (meetings + Meeting(from, from + (10 + step.minutes) * 60L)).takeLast(4)
                    tell(Signal.Meetings(meetings))
                }
                Act.SWITCH -> {
                    val i = step.pick % rules.size
                    rules[i] = rules[i].copy(enabled = !rules[i].enabled)
                    tell(Signal.Tick)
                }
                Act.CHANGE -> {
                    val i = rules.indexOfFirst { it.id == if (step.pick % 2 == 0) "meeting" else "heart" }
                    rules[i] = rules[i].copy(trigger = if (step.pick % 2 == 0) Trigger.BeforeMeeting(step.minutes) else Trigger.HeartHigh(105 + step.pick % 10, 1 + step.minutes % 6))
                    tell(Signal.Tick)
                }
                Act.TRUST -> {
                    val kind = Trigger.Kind.entries[step.pick % 2]
                    trusted = if (kind in trusted) trusted - kind else trusted + kind
                }
                Act.LINK -> if (linked) {
                    lost()
                    tell(Signal.Unlinked)
                } else {
                    back(silent = step.pick % 8)
                }
                Act.CLOSED -> closed(step)
            }
            return wrong()
        }

        /** From one minute to a day and a half. What the wearer does meanwhile nobody hears. */
        private fun closed(step: Step) {
            val gap = if (step.pick % 3 == 0) step.minutes * 60L * 36 else step.minutes * 60L
            phones.filterNot { it.closes }.forEach { if (linked) it.hear(Signal.Unlinked, rules, trusted, now) }
            lost()
            if (step.pick and 1 != 0) asleep = !asleep
            if (step.pick and 2 != 0) training = !training
            if (step.pick and 12 == 12) worn = !worn
            now += gap
            phones.filter { it.closes }.forEach { it.start(rules) }
            tell(Signal.Tick)
            tell(Signal.Meetings(meetings))
            // After ten minutes out of reach the app holds a workout for ended.
            if (!ran || now - heardAt >= 600) {
                ran = false
                tell(Signal.Workout(false))
            }
            if (step.pick % 7 != 0) back(silent = if (step.pick % 5 == 0) 7 else 0)
        }

        private fun wrong(): String? {
            val (open, closed) = phones
            if (open.log != closed.log) return "they told different things"
            if (open.opened != closed.opened) return "they opened different screens: ${open.opened} against ${closed.opened}"
            if (open.state != closed.state) return "they know different things"
            if (!told) return null
            return rules.firstOrNull { rule -> truth(rule)?.let { it && rule.enabled && rule.id !in open.state.spent } == !(rule.id in open.state.active) }
                ?.let { "${it.id} is ${if (it.id in open.state.active) "on" else "off"} against the truth" }
        }

        /** Whether what the rule waits for is so. Null for the heart, which only the last minutes tell. */
        private fun truth(rule: AutomationRule): Boolean? = when (val t = rule.trigger) {
            Trigger.FellAsleep -> asleep && worn
            Trigger.TookOff -> !worn
            Trigger.WorkoutStarted -> training
            is Trigger.BeforeMeeting -> meetings.any { it.end > now && it.start - t.minutes * 60L <= now }
            is Trigger.HeartHigh -> null
        }

        fun told() = phones.joinToString(" | ") { it.told() } + " now=$now"
    }

    private fun drawn(seed: Int, acts: Int): List<Step> {
        val draw = Random(seed)
        val bag = Act.entries.flatMap { act -> List(act.weight) { act } }
        return List(acts) { Step(bag.random(draw), 1 + draw.nextInt(60), draw.nextInt(1_000)) }
    }

    /** What went wrong at which step, and what the phones had to say. */
    private fun play(steps: List<Step>): String? {
        val life = Life()
        steps.forEachIndexed { i, step -> life.live(step)?.let { return "$it at $i, $step: ${life.told()}" } }
        return null
    }

    /** The life with fewer acts, until none can be left out. */
    private fun shortest(steps: List<Step>): List<Step> =
        steps.indices.reversed().map { i -> steps.filterIndexed { at, _ -> at != i } }.firstOrNull { play(it) != null }?.let(::shortest) ?: steps

    @Test
    fun `closed by Android or only out of reach the rules do the same`() {
        val failed = (1..1_000).filter { play(drawn(it, 120)) != null }
        assertNull(
            failed.firstOrNull()?.let { seed ->
                val steps = shortest(drawn(seed, 120))
                "${failed.size} lives: ${failed.take(12)}\nseed $seed: ${play(steps)}\n" + steps.joinToString("\n") { "  $it" }
            },
        )
    }

    private companion object {
        /** 2026-12-16, 10:00 in São Paulo. */
        const val START = 1_797_426_000L
    }
}
