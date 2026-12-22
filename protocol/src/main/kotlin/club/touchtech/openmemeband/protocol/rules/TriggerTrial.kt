package club.touchtech.openmemeband.protocol.rules

import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.protocol.activity.WearLog.Entry
import club.touchtech.openmemeband.protocol.activity.WearLog.Event
import club.touchtech.openmemeband.protocol.activity.WearLog.Span
import club.touchtech.openmemeband.protocol.data.BatteryDrain

/**
 * Whether "asleep" and "off the wrist" really arrive from this band, and on time. What the band said live
 * is checked against something it can't get wrong the same way: the night it recorded, or its charger.
 * Rules on these triggers only act once [Result.trusted]. Times are Unix seconds.
 */
public object TriggerTrial {
    public enum class Outcome {
        SEEN,

        /** The band was connected and didn't say it, or said it too late. */
        SILENT,

        /** It said "asleep" and never took it back. */
        STUCK,

        /** Not connected at the time: says nothing about the band. */
        OUT_OF_REACH,
    }

    public data class Case(val at: Long, val outcome: Outcome, val delaySeconds: Long? = null)

    /** [falseAlarms]: times the band said it and the check says otherwise. */
    public data class Result(val cases: List<Case>, val falseAlarms: Int) {
        val seen: Int get() = cases.count { it.outcome == Outcome.SEEN }
        val medianDelaySeconds: Long? get() = cases.mapNotNull { it.delaySeconds }.sorted().let { it.getOrNull(it.size / 2) }

        /** At least [ENOUGH] right, and at most one wrong in five, of each kind of mistake. */
        val trusted: Boolean
            get() {
                val missed = cases.count { it.outcome == Outcome.SILENT || it.outcome == Outcome.STUCK }
                return seen >= ENOUGH && missed * 5 <= seen + missed && falseAlarms * 5 <= seen + falseAlarms
            }
    }

    public const val ENOUGH: Int = 3

    /**
     * [said]: the "asleep" log, ON for asleep and OFF for awake. [worn]: the wear log, which also tells
     * when the band was in reach. [sleeps]: nights and naps as recorded.
     */
    public fun asleep(said: List<Entry>, worn: List<Entry>, sleeps: List<Span>): Result {
        val recent = sleeps.sortedBy { it.start }.takeLast(RECENT)
        if (recent.isEmpty()) return Result(emptyList(), 0)
        fun heard(from: Long) = WearLog.knownSeconds(worn, from, from + MARGIN) >= MARGIN / 2
        val starts = said.filter { it.event == Event.ON }.map { it.at }
        val cases = recent.map { night ->
            val first = starts.filter { it in night.start - MARGIN..night.start + MARGIN }.minOrNull()
            val outcome = when {
                !heard(night.start) -> Outcome.OUT_OF_REACH
                first == null || !mostlyOn(said, night.start + MARGIN, night.end) -> Outcome.SILENT
                !heard(night.end) -> Outcome.OUT_OF_REACH
                stateAt(said, night.end + MARGIN) == Event.ON -> Outcome.STUCK
                else -> Outcome.SEEN
            }
            Case(night.start, outcome, first?.takeIf { outcome == Outcome.SEEN }?.let { it - night.start })
        }
        // After the last recorded night there may be one not synced yet.
        val judged = recent.first().start - MARGIN..recent.last().end
        val falseAlarms = starts.count { at -> at in judged && recent.none { at in it.start - MARGIN..it.end + MARGIN } }
        return Result(cases, falseAlarms)
    }

    /** [charging]: when the band went on its charger, which it can't do on the wrist. [heartAt]: when it read a heart. */
    public fun takenOff(worn: List<Entry>, charging: List<Long>, heartAt: List<Long>): Result {
        val recent = charging.sorted().takeLast(RECENT)
        val cases = recent.map { at ->
            Case(
                at,
                when (stateAt(worn, at + CHARGER_MARGIN)) {
                    Event.OFF -> Outcome.SEEN
                    Event.ON -> Outcome.SILENT
                    Event.UNKNOWN, null -> Outcome.OUT_OF_REACH
                },
            )
        }
        val from = recent.firstOrNull() ?: return Result(cases, 0)
        // Each span is closed by the entry after it; one still open has no end to check.
        val falseAlarms = WearLog.offSpans(worn, from - DAY, worn.maxOfOrNull { it.at } ?: from).count { span ->
            heartAt.count { it > span.start + EDGE && it < span.end - EDGE } >= 2
        }
        return Result(cases, falseAlarms)
    }

    /** When the band went on its charger, in Unix seconds, from its battery log (which is in milliseconds). */
    public fun chargerStarts(battery: List<BatteryDrain.Sample>): List<Long> =
        battery.zipWithNext { a, b -> (b.at / 1000).takeIf { !a.charging && b.charging } }.filterNotNull()

    private fun stateAt(log: List<Entry>, at: Long): Event? = log.filter { it.at <= at }.maxByOrNull { it.at }?.event

    /** Whether at least half of what was heard between two times said ON. True when nothing was heard. */
    private fun mostlyOn(log: List<Entry>, from: Long, to: Long): Boolean {
        val on = log.map { if (it.event == Event.ON) it else it.copy(event = Event.UNKNOWN) }
        return WearLog.knownSeconds(on, from, to) * 2 >= WearLog.knownSeconds(log, from, to)
    }

    private const val RECENT = 14
    private const val DAY = 86_400L
    private const val MARGIN = 3_600L
    private const val CHARGER_MARGIN = 120L

    /** A reading this close to the edge of a span may belong to the wrist. */
    private const val EDGE = 60L
}
