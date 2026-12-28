package club.touchtech.openmemeband.protocol.rules

import java.text.Normalizer

/**
 * Runs the user's rules. Pure: the app feeds it what happens as a [Signal] and carries out the [Step] it
 * gets back, so every case is tested without a phone or a band. Times are Unix seconds.
 *
 * A trigger outside `trusted` (one not yet seen arriving from this band, see [TriggerTrial]) is written
 * to the log and changes nothing. When in doubt a filter is let go: a notification too many on the band
 * is better than a missed one.
 */
public object AutomationEngine {
    public sealed interface Signal {
        /** Time passing. Send one every minute or so while a rule is on. */
        public data object Tick : Signal

        /** The band logged in. Its state is unknown until it says so. */
        public data object Linked : Signal
        public data object Unlinked : Signal

        /** What the band said about itself; null for what it left out. */
        public data class Band(val asleep: Boolean?, val worn: Boolean?) : Signal
        public data class Workout(val running: Boolean) : Signal

        /** A live reading, with the day's steps so far. */
        public data class Heart(val bpm: Int, val steps: Int?) : Signal

        /** Every timed calendar event around now, replacing the ones before. */
        public data class Meetings(val list: List<Meeting>) : Signal
    }

    public data class Meeting(val start: Long, val end: Long)

    /** A rule whose trigger is true. [acting] is false when it's only being written down. */
    public data class Active(val trigger: Trigger, val since: Long, val acting: Boolean, val unknownSince: Long? = null)

    /** A heart above a rule's limit, still, from [since] until [last]. */
    public data class HeartRun(val since: Long, val steps: Int, val last: Long)

    public data class State(
        val now: Long = 0,
        val linked: Boolean = false,
        val asleep: Boolean? = null,
        val worn: Boolean? = null,
        val training: Boolean? = null,
        val beat: Pair<Long, Int>? = null,
        val runs: Map<String, HeartRun> = emptyMap(),
        /** Null until the calendar is read. */
        val meetings: List<Meeting>? = null,
        val active: Map<String, Active> = emptyMap(),
        /** Rules let go because they ran too long; they wait for their trigger to stop being true. */
        val spent: Set<String> = emptySet(),
        val lastStart: Map<String, Long> = emptyMap(),
    )

    /** [open]: a screen a rule asks for now. */
    public data class Opening(val ruleId: String, val screen: Screen)
    public data class Step(val state: State, val log: List<AutomationLog.Entry>, val open: List<Opening>)

    /**
     * The state to start from after the app restarts, as its [log] and the rules then [spent] left it. A rule that was on still is:
     * Android closes the app in the middle of a night, and what it was waiting for goes on. As out of reach, nobody knows until the
     * band is heard again.
     */
    public fun resume(log: List<AutomationLog.Entry>, rules: List<AutomationRule>, spent: Set<String>): State {
        val triggers = rules.associate { it.id to it.trigger }
        val active = LinkedHashMap<String, Active>()
        log.forEach { entry ->
            if (entry.event.ends) active -= entry.ruleId
            if (entry.event.starts) triggers[entry.ruleId]?.let { active[entry.ruleId] = Active(it, entry.at, acting = entry.event == AutomationLog.Event.ACTED) }
        }
        val lastStart = log.filter { it.event.starts }.groupBy { it.ruleId }.mapValues { (_, list) -> list.maxOf { it.at } }
        return State(active = active, spent = spent, lastStart = lastStart)
    }

    public fun step(before: State, rules: List<AutomationRule>, trusted: Set<Trigger.Kind>, signal: Signal, now: Long): Step {
        val on = rules.filter { it.enabled }
        val seen = take(before.copy(now = now), on, signal)
        val byId = on.associateBy { it.id }
        val log = ArrayList<AutomationLog.Entry>()
        val open = ArrayList<Opening>()
        val active = LinkedHashMap<String, Active>()
        val spent = seen.spent.filterTo(HashSet()) { it in byId }
        val lastStart = HashMap(seen.lastStart)

        seen.active.forEach { (id, was) ->
            if (byId[id]?.trigger != was.trigger) {
                log += AutomationLog.Entry(id, now, AutomationLog.Event.ENDED)
            } else {
                active[id] = was.copy(since = minOf(was.since, now), unknownSince = was.unknownSince?.let { minOf(it, now) })
            }
        }
        on.forEach { rule ->
            val id = rule.id
            val running = active[id]
            val holds = holds(seen, rule, running != null)
            if (holds == false) spent -= id
            if (running == null) {
                if (holds != true || id in spent) return@forEach
                val acting = rule.trigger.kind in trusted
                active[id] = Active(rule.trigger, now, acting)
                lastStart[id] = now
                log += AutomationLog.Entry(id, now, if (acting) AutomationLog.Event.ACTED else AutomationLog.Event.WATCHED)
                if (acting && rule.action is Action.Open) open += Opening(id, rule.action.screen)
                return@forEach
            }
            // Out of reach, nothing goes to the band anyway: wait for its next reading before deciding.
            val unknownSince = if (holds == null && seen.linked) running.unknownSince ?: now else null
            val end = when {
                holds == false -> AutomationLog.Entry(id, now, AutomationLog.Event.ENDED)
                unknownSince != null && now - unknownSince > UNKNOWN_SECONDS -> AutomationLog.Entry(id, now, AutomationLog.Event.LOST)
                // Dated when its time was up: with the app closed or the phone asleep, nobody looked then.
                now - running.since > longest(rule.trigger) -> AutomationLog.Entry(id, running.since + longest(rule.trigger), AutomationLog.Event.LOST).also { spent += id }
                else -> null
            }
            if (end == null) {
                active[id] = running.copy(unknownSince = unknownSince)
            } else {
                active -= id
                log += end
            }
        }
        return Step(seen.copy(active = active, spent = spent, lastStart = lastStart), log, open)
    }

    /** The rules now deciding who reaches the band, as they read in [rules] at this moment. */
    public fun filters(state: State, rules: List<AutomationRule>): List<AutomationRule> = rules.filter { rule ->
        val running = state.active[rule.id]
        rule.enabled && rule.action is Action.LetThrough && running?.acting == true && running.trigger == rule.trigger
    }

    /**
     * Whether a [call] or a notification from [name] (the contact, or the notification's title) goes to
     * the band. Every filter must agree. Names match by whole words, ignoring case and accents.
     * [nameKnown] false: the app isn't allowed to learn who it is, so a rule about people can't hold it back.
     */
    public fun lets(filters: List<AutomationRule>, call: Boolean, name: String?, nameKnown: Boolean = true): Boolean = filters.all { rule ->
        when ((rule.action as? Action.LetThrough)?.who) {
            null -> true
            Audience.NOBODY -> false
            Audience.CALLS -> call
            Audience.PEOPLE -> !nameKnown ||
                name != null && words(name).let { said -> rule.people.any { p -> words(p).let { it.isNotEmpty() && said.containsRun(it) } } }
        }
    }

    /** When a running rule will stop by itself, or null when only the band can tell. */
    public fun until(state: State, rule: AutomationRule): Long? {
        val trigger = rule.trigger as? Trigger.BeforeMeeting ?: return null
        return if (rule.id in state.active) stretchEnd(state, trigger) else null
    }

    private fun take(s: State, rules: List<AutomationRule>, signal: Signal): State = when (signal) {
        Signal.Tick -> s
        Signal.Linked -> s.copy(linked = true)
        Signal.Unlinked -> s.copy(linked = false, asleep = null, worn = null, training = null, beat = null, runs = emptyMap())
        is Signal.Band -> s.copy(linked = true, asleep = signal.asleep ?: s.asleep, worn = signal.worn ?: s.worn)
        is Signal.Workout -> s.copy(training = signal.running, runs = if (signal.running) emptyMap() else s.runs)
        is Signal.Meetings -> s.copy(meetings = signal.list)
        is Signal.Heart -> s.copy(
            beat = s.now to signal.bpm,
            runs = rules.mapNotNull { rule ->
                val trigger = rule.trigger as? Trigger.HeartHigh ?: return@mapNotNull null
                val steps = signal.steps ?: return@mapNotNull null
                if (signal.bpm < trigger.bpm || s.training == true) return@mapNotNull null
                val run = s.runs[rule.id]?.takeIf { s.now - it.last in 0..HEART_GAP_SECONDS && steps - it.steps in 0..STILL_STEPS }
                rule.id to (run?.copy(last = s.now) ?: HeartRun(s.now, steps, s.now))
            }.toMap(),
        )
    }

    /** Whether the rule's trigger is true now; null when nobody knows. */
    private fun holds(s: State, rule: AutomationRule, running: Boolean): Boolean? = when (val t = rule.trigger) {
        // A band off the wrist can't tell sleep.
        Trigger.FellAsleep -> if (s.worn == false) false else s.asleep
        Trigger.TookOff -> s.worn?.not()
        Trigger.WorkoutStarted -> s.training
        is Trigger.BeforeMeeting -> s.meetings?.let { stretchEnd(s, t) != null }
        is Trigger.HeartHigh -> {
            val bpm = s.beat?.takeIf { s.now - it.first in 0..HEART_GAP_SECONDS }?.second
            when {
                s.training == true -> false
                bpm == null -> null
                running -> bpm >= t.bpm
                else -> s.runs[rule.id].let { it != null && it.last - it.since >= t.minutes * 60L } &&
                    s.lastStart[rule.id].let { it == null || !Elapsed.within(s.now, it, HEART_REST_SECONDS) }
            }
        }
    }

    /** The end of the meetings now on (with their lead time), joined when one runs into the next. */
    private fun stretchEnd(s: State, trigger: Trigger.BeforeMeeting): Long? {
        var end: Long? = null
        s.meetings.orEmpty().filter { it.end > s.now }.sortedBy { it.start }.forEach { m ->
            if (m.start - trigger.minutes * 60L <= (end ?: s.now)) end = maxOf(end ?: m.end, m.end)
        }
        return end
    }

    /** Longer than this, the end was missed. */
    private fun longest(trigger: Trigger): Long = when (trigger) {
        Trigger.FellAsleep -> 14 * HOUR
        Trigger.TookOff -> 24 * HOUR
        Trigger.WorkoutStarted -> 6 * HOUR
        is Trigger.BeforeMeeting -> Long.MAX_VALUE
        is Trigger.HeartHigh -> HOUR
    }

    private fun words(text: String): List<String> =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase().split(NOT_WORD).filter { it.isNotEmpty() }

    private fun List<String>.containsRun(part: List<String>) = windowed(part.size).any { it == part }

    private val MARKS = Regex("\\p{M}+")
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
    private const val HOUR = 3_600L

    /** Connected but silent for this long: what the rule was waiting on is no longer known. */
    private const val UNKNOWN_SECONDS = 300L
    private const val HEART_GAP_SECONDS = 120L
    private const val STILL_STEPS = 20
    private const val HEART_REST_SECONDS = 1_800L
}
