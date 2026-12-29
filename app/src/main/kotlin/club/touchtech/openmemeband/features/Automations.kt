package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.JsonFile
import club.touchtech.openmemeband.health.objects
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.AutomationEngine
import club.touchtech.openmemeband.protocol.rules.AutomationEngine.Meeting
import club.touchtech.openmemeband.protocol.rules.AutomationEngine.Signal
import club.touchtech.openmemeband.protocol.rules.AutomationLog
import club.touchtech.openmemeband.protocol.rules.AutomationProof
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Screen
import club.touchtech.openmemeband.protocol.rules.Trigger
import club.touchtech.openmemeband.protocol.rules.TriggerTrial
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** How well this band tells the two triggers it has to prove. */
data class TriggerTrials(val asleep: TriggerTrial.Result, val takenOff: TriggerTrial.Result) {
    fun of(kind: Trigger.Kind): TriggerTrial.Result? = when (kind) {
        Trigger.Kind.FELL_ASLEEP -> asleep
        Trigger.Kind.TOOK_OFF -> takenOff
        else -> null
    }
}

/**
 * Runs the user's rules ([AutomationEngine]): keeps them and their log on the phone, passes on what
 * happens, and answers whether a notification or call may go to the band. Nothing here writes to the
 * band. Logs kinds of rules only, never names.
 */
class Automations(
    private val context: Context,
    private val scope: CoroutineScope,
    /** Reads the trials; null while no band is known. */
    private val trials: () -> TriggerTrials?,
    /** Reads the calendar; null when it isn't allowed. */
    private val meetings: () -> List<Meeting>?,
    /** Offers a screen to the user; false when it couldn't. */
    private val offer: (AutomationRule, Screen) -> Boolean,
    /** One at a time, so files are written in order. */
    private val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    data class View(
        val rules: List<AutomationRule>,
        val log: List<AutomationLog.Entry>,
        val state: AutomationEngine.State,
        val trials: TriggerTrials?,
    )

    private val rulesFile = JsonFile("automation_rules.json")
    private val logFile = JsonFile("automation_log.json")

    /** The rules, what they did, and those that wait for the end of what they were about. */
    private class Kept(val rules: List<AutomationRule>, val log: List<AutomationLog.Entry>, val spent: Set<String>)

    /**
     * As the files had it when the app was opened, read by whoever asks first: [start], or [lets] for the message that Android
     * opened the app for. What [trials] reads takes longer, and that message can't wait for it.
     */
    private val kept by lazy {
        val log = logFile.read(context)
        Kept(
            AutomationRule.decode(rulesFile.read(context).toString()),
            log.objects("log") { o ->
                AutomationLog.Event.entries.firstOrNull { it.name == o.optString("event") }?.let { AutomationLog.Entry(o.getString("rule"), o.getLong("at"), it) }
            },
            log.optJSONArray("spent")?.let { list -> (0 until list.length()).mapTo(HashSet()) { list.optString(it) } }.orEmpty(),
        )
    }

    /** Kept apart from [view] so that what happens before the files are read isn't lost. */
    private var state = AutomationEngine.State()
    private var heldNotifications = 0
    private var heldCalls = 0

    private val _view = MutableStateFlow<View?>(null)

    /** Null until the files are read. */
    val view: StateFlow<View?> = _view.asStateFlow()

    fun start() {
        scope.launch(io) {
            loaded(View(kept.rules, kept.log, state, readTrials()))
            checkMeetings()
        }
        scope.launch {
            view.map { v -> v?.rules.orEmpty().any { it.enabled } }.distinctUntilChanged().collectLatest { on ->
                var minutes = 0
                while (on) {
                    delay(TICK_MS)
                    if (++minutes % MEETINGS_EVERY == 0) checkMeetings()
                    on(Signal.Tick)
                }
            }
        }
    }

    @Synchronized
    private fun loaded(view: View) {
        state = resumed()
        _view.value = view.copy(state = state)
        on(Signal.Tick)
    }

    /** What is known by now, with the rules as they were when the app was closed. */
    private fun resumed(): AutomationEngine.State {
        val left = AutomationEngine.resume(kept.log, kept.rules, kept.spent)
        return state.copy(active = left.active, spent = left.spent, lastStart = left.lastStart)
    }

    /** Something happened. */
    @Synchronized
    fun on(signal: Signal) {
        val before = _view.value
        val rules = before?.rules.orEmpty()
        // Live readings come every second; without a rule about them there is nothing to work out.
        if (signal is Signal.Heart && rules.none { it.enabled && it.trigger is Trigger.HeartHigh }) return
        val now = clock()
        val step = AutomationEngine.step(state, rules, trusted(before?.trials), signal, now)
        val spent = state.spent
        state = step.state
        if (before == null) return
        _view.value = before.copy(state = state)
        step.log.forEach { entry -> LogBook.i("Rule ${rules.firstOrNull { it.id == entry.ruleId }?.trigger?.kind ?: "changed"}: ${entry.event}") }
        if (step.log.isNotEmpty() || state.spent != spent) note(step.log)
        step.open.forEach { opening ->
            val rule = rules.first { it.id == opening.ruleId }
            scope.launch(io) {
                if (!runCatching { offer(rule, opening.screen) }.getOrDefault(false)) note(listOf(AutomationLog.Entry(rule.id, now, AutomationLog.Event.FAILED)))
            }
        }
    }

    /** Changes the rules from the latest ones. Does nothing until they are read. */
    @Synchronized
    fun edit(change: (List<AutomationRule>) -> List<AutomationRule>) {
        val before = _view.value ?: return
        val rules = change(before.rules)
        if (rules == before.rules) return
        _view.value = before.copy(rules = rules)
        scope.launch(io) {
            runCatching { rulesFile.edit(context) { it.put("rules", JSONObject(AutomationRule.encode(rules)).getJSONArray("rules")) } }
                .onFailure { LogBook.w("Rules not saved (${it.javaClass.simpleName})") }
        }
        on(Signal.Tick)
        checkMeetings()
    }

    /**
     * Whether a [call] or a notification titled [name] goes to the band now. [nameKnown]: false when
     * the app isn't allowed to see who calls. [counts]: false when it is asked over and over about the
     * same one, which isn't held once more each time.
     */
    @Synchronized
    fun lets(call: Boolean, name: String?, nameKnown: Boolean = true, counts: Boolean = true): Boolean {
        val read = _view.value
        val rules = read?.rules ?: kept.rules
        if (rules.none { it.enabled && it.action is Action.LetThrough }) return true
        val now = if (read != null) {
            on(Signal.Tick) // the minute tick stops while the phone sleeps
            state
        } else {
            // The app has just opened. What this finds is noted once all is read, in [loaded].
            AutomationEngine.step(resumed(), rules, trusted(null), Signal.Tick, clock()).state
        }
        val passes = AutomationEngine.lets(AutomationEngine.filters(now, rules), call, name, nameKnown)
        if (!passes && counts) if (call) heldCalls++ else heldNotifications++
        return passes
    }

    /** Looks again at how well the band tells its triggers: after a sync, a login, or when asked. */
    fun checkTrials() {
        scope.launch(io) {
            val found = readTrials()
            synchronized(this@Automations) { _view.value = _view.value?.copy(trials = found) }
        }
    }

    /** Reads the calendar again, if a rule needs it. */
    fun checkMeetings() {
        if (_view.value?.rules.orEmpty().none { it.enabled && it.trigger is Trigger.BeforeMeeting }) return
        scope.launch(io) {
            val found = runCatching { meetings() }.getOrElse {
                LogBook.w("Calendar read for rules failed (${it.javaClass.simpleName})")
                null
            }
            on(Signal.Meetings(found.orEmpty()))
        }
    }

    private fun readTrials(): TriggerTrials? = runCatching(trials).getOrElse {
        LogBook.w("Trigger check failed (${it.javaClass.simpleName})")
        null
    }

    private fun trusted(trials: TriggerTrials?): Set<Trigger.Kind> =
        Trigger.Kind.entries.filterTo(HashSet()) { it !in AutomationProof.NEEDS_TRIAL || trials?.of(it)?.trusted == true }

    @Synchronized
    private fun note(entries: List<AutomationLog.Entry>) {
        val before = _view.value ?: return
        val log = AutomationLog.trim(before.log + entries, clock())
        val spent = state.spent
        _view.value = before.copy(log = log)
        scope.launch(io) {
            runCatching {
                logFile.edit(context) { root ->
                    root.put("log", JSONArray(log.map { JSONObject().put("rule", it.ruleId).put("at", it.at).put("event", it.event.name) }))
                    root.put("spent", JSONArray(spent))
                }
            }.onFailure { LogBook.w("Rule log not saved (${it.javaClass.simpleName})") }
        }
    }

    fun report(): List<String> {
        val v = _view.value ?: return listOf("Rules: not read yet")
        fun trial(r: TriggerTrial.Result) = r.cases.groupingBy { it.outcome }.eachCount().entries.joinToString { "${it.key.name.lowercase()} ${it.value}" }
            .ifEmpty { "nothing" } + ", false alarms ${r.falseAlarms}, median delay ${r.medianDelaySeconds ?: "-"} s, trusted ${r.trusted}"
        return listOf(
            "Rules: ${v.rules.joinToString { "${it.trigger.kind}${if (it.enabled) "" else " (off)"}" }.ifEmpty { "none" }}; running: ${v.state.active.size}; " +
                "held since start: notifications $heldNotifications, calls $heldCalls (Android may tell of one twice); meetings known: ${v.state.meetings?.size ?: "not read"}",
            "Asleep signal: ${v.trials?.asleep?.let(::trial) ?: "not checked"}",
            "Off-wrist signal: ${v.trials?.takenOff?.let(::trial) ?: "not checked"}",
        )
    }

    private companion object {
        const val TICK_MS = 60_000L

        /** In minutes. Edits to the calendar are told at once; this is for the days going by. */
        const val MEETINGS_EVERY = 60
    }
}
