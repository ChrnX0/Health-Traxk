package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.UsageRecord
import club.touchtech.openmemeband.protocol.features.UsageRecord.Line

/** What the lines of a band's [UsageRecord] mean. */
public object BandUse {
    /** Why the screen came on. */
    public enum class Cause { WRIST, TOUCH, PHONE, CALL, ALARM, REMINDER, HEALTH, WORKOUT, BATTERY, OTHER }

    /** What [cause] had of the time the screen was lit, and how many times it was the one that lit it. */
    public data class Share(val cause: Cause, val seconds: Long, val times: Int)

    /** A stretch of the record: how long the screen was lit, how many times it came on and why. [alwaysOn] seconds went by with the dim one. */
    public data class Screen(val seconds: Long, val times: Int, val shares: List<Share>, val alwaysOn: Long)

    /** In Unix seconds, and in percent. A [full] one ends when it got to 100, however long the band stayed on the charger. */
    public data class Charge(val start: Long, val end: Long, val from: Int, val to: Int, val full: Boolean)

    public enum class Power { OFF, EMPTY, RESTART }

    public data class PowerEvent(val at: Long, val power: Power)

    /**
     * The screen in [from] until [to], in Unix seconds. The band notes the same light more than once, as when a
     * call opens a page over a lit screen: only what a line adds counts for its cause, and only a light that
     * began in the dark counts as a time.
     */
    public fun screen(lines: List<Line>, from: Long, to: Long): Screen {
        val seconds = LongArray(Cause.entries.size)
        val times = IntArray(Cause.entries.size)
        var began = Long.MIN_VALUE
        var dark = Long.MIN_VALUE
        for (line in lines.sortedBy { it.at }) {
            val cause = causeOf(line) ?: continue
            val end = line.at + line.seconds
            if (line.at >= dark && line.at != began) {
                began = line.at
                if (line.at in from until to) times[cause.ordinal]++
            }
            seconds[cause.ordinal] += inside(maxOf(line.at, dark), end, from, to)
            dark = maxOf(dark, end)
        }
        val shares = Cause.entries.map { Share(it, seconds[it.ordinal], times[it.ordinal]) }
            .filter { it.seconds > 0 || it.times > 0 }
            .sortedWith(longestFirst)
        val alwaysOn = lines.filter { it.type == SCREEN && it.code == ALWAYS_ON }.sumOf { inside(it.at, it.at + it.seconds, from, to) }
        return Screen(seconds.sum(), times.sum(), shares, alwaysOn)
    }

    /** All of [days] as one. */
    public fun total(days: List<Screen>): Screen {
        val shares = days.flatMap { it.shares }.groupBy { it.cause }.map { (cause, all) -> Share(cause, all.sumOf { it.seconds }, all.sumOf { it.times }) }
        return Screen(days.sumOf { it.seconds }, days.sumOf { it.times }, shares.sortedWith(longestFirst), days.sumOf { it.alwaysOn })
    }

    /**
     * Some whole days, and [today], the one that goes on after them: it is told up to [until], the last thing that the band noted. [days] and
     * [worn], the seconds on the wrist, have null for a day that the record doesn't cover whole. [off] are the times off the wrist, newest
     * first; with [offAtLast] the first of them hadn't ended.
     */
    public data class Summary(
        val days: List<Screen?>,
        val today: Screen,
        val until: Long?,
        val worn: List<Long?>,
        val off: List<WearLog.Span>,
        val offAtLast: Boolean,
    )

    /**
     * What [lines] tell of the days between two of [bounds], and of the time since the last of them. [changes] go further back: they
     * tell whether the band was being worn when [lines] begin.
     */
    public fun summary(lines: List<Line>, bounds: List<Long>, changes: List<Line> = emptyList()): Summary {
        val first = lines.minOfOrNull { it.at } ?: Long.MAX_VALUE
        val last = lines.maxOfOrNull { it.at } ?: Long.MIN_VALUE
        val until = lines.maxOfOrNull { it.at + it.seconds }
        val log = worn(changes.filter { it.at < first } + lines, wholeFrom = first)
        val lost = lost(lines, log)
        val days = bounds.zipWithNext { from, to ->
            val whole = first < from && last >= to && lines.any { it.at in from until to } && lost.none { it.start < to && it.end > from }
            if (whole) screen(lines, from, to) else null
        }
        val off = WearLog.offSpans(log, bounds.first(), until ?: bounds.first()).asReversed()
        return Summary(
            days = days,
            today = screen(lines, bounds.last(), Long.MAX_VALUE),
            until = until,
            worn = bounds.zipWithNext().mapIndexed { i, (from, to) -> if (days[i] == null) null else WearLog.wornSeconds(log, from, to) },
            off = off,
            offAtLast = off.firstOrNull()?.end == until && log.lastOrNull()?.event == WearLog.Event.OFF,
        )
    }

    /**
     * When it was put on and taken off, to the second. The band notes only the changes, so how it was before the first one is known from
     * that one: since the record began, or since the band was turned on again. Where it was while turned off nobody knows, nor after the
     * last line before a change that comes twice: the one between them was lost. From [wholeFrom] on, [lines] are everything that the band
     * noted and not only the changes: a long silence with the band on the wrist also means that some were lost.
     */
    public fun worn(lines: List<Line>, wholeFrom: Long = Long.MAX_VALUE): List<WearLog.Entry> {
        val log = ArrayList<WearLog.Entry>()
        var known = false
        var since: Long? = null
        val sorted = lines.sortedBy { it.at }
        val silences = silences(sorted.filter { it.at >= wholeFrom }).associateByTo(HashMap()) { it.end }
        for ((i, line) in sorted.withIndex()) {
            val silence = silences.remove(line.at)
            if (silence != null && known && log.last().event == WearLog.Event.ON) {
                log += WearLog.Entry(silence.start, WearLog.Event.UNKNOWN)
                known = false
                since = null
            }
            if (powerOf(line) != null) {
                if (known) log += WearLog.Entry(line.at, WearLog.Event.UNKNOWN)
                known = false
                since = null
                continue
            }
            val from = since ?: line.at.also { since = it }
            val (event, before) = when {
                line.type != SCREEN -> continue
                line.code == PUT_ON -> WearLog.Event.ON to WearLog.Event.OFF
                line.code == TAKEN_OFF -> WearLog.Event.OFF to WearLog.Event.ON
                else -> continue
            }
            if (!known && from < line.at) log += WearLog.Entry(from, before)
            if (known && log.last().event == event) log += WearLog.Entry(sorted[i - 1].at, WearLog.Event.UNKNOWN)
            log += WearLog.Entry(line.at, event)
            known = true
        }
        return log
    }

    /**
     * The times off the wrist in [from] until [to], a night, by the [log] of [worn]. The band can't have been off while it recorded the
     * person [asleep]: there the note that it was put back on never came, and that time is left out.
     */
    public fun offAtNight(log: List<WearLog.Entry>, from: Long, to: Long, asleep: List<WearLog.Span>): List<WearLog.Span> =
        WearLog.offSpans(log, from, to).filter { off -> asleep.sumOf { inside(it.start, it.end, off.start, off.end) } <= UNSURE_S }

    /**
     * Where [lines] that the band noted never came. It lets go of its oldest file when it has too many, and gives each only once: another
     * phone may have taken it, or a backup may be older than it. Off the wrist or turned off, though, a band has nothing to note.
     */
    private fun lost(lines: List<Line>, log: List<WearLog.Entry>): List<WearLog.Span> {
        val sorted = lines.sortedBy { it.at }
        return silences(sorted).filterNot { silence ->
            val last = powerOf(sorted.last { it.at <= silence.start })
            last == Power.OFF || last == Power.EMPTY || log.lastOrNull { it.at <= silence.start }?.event == WearLog.Event.OFF
        }
    }

    /** The stretches in which nothing was noted for so long that a band on a wrist would have lit its screen. */
    private fun silences(sorted: List<Line>): List<WearLog.Span> {
        val silences = ArrayList<WearLog.Span>()
        var noted: Long? = null
        for (line in sorted) {
            noted?.let { if (line.at - it >= SILENCE_S) silences += WearLog.Span(it, line.at) }
            noted = maxOf(noted ?: line.at, line.at + line.seconds)
        }
        return silences
    }

    /** Oldest first. One that goes on where the last one stopped is the same: the charger holds the band by magnets, and it slips. */
    public fun charges(lines: List<Line>): List<Charge> {
        val charges = ArrayList<Charge>()
        for (next in lines.mapNotNull(::charge).sortedBy { it.start }) {
            val last = charges.lastOrNull()
            if (last != null && next.start - last.end <= PAUSE_S && next.from >= last.to - 1) {
                charges[charges.lastIndex] = Charge(last.start, next.end, last.from, maxOf(last.to, next.to), last.full || next.full)
            } else {
                charges += next
            }
        }
        return charges
    }

    private fun charge(line: Line): Charge? {
        if (line.type != EVENT || line.code != CHARGE) return null
        val said = numbers(line)
        val from = said.getOrNull(0)?.takeIf { it in 0..100 } ?: return null
        val to = said.getOrNull(2)?.takeIf { it in 0..100 } ?: return null
        return Charge(line.at, line.at + line.seconds, from, to, full = said[1] == GOT_FULL)
    }

    /** The seconds from the start of one of [charges] to the next, on average. Null with fewer than two. */
    public fun chargedEvery(charges: List<Charge>): Long? =
        if (charges.size < 2) null else (charges.last().start - charges.first().start) / (charges.size - 1)

    /** Oldest first. */
    public fun power(lines: List<Line>): List<PowerEvent> =
        lines.mapNotNull { line -> powerOf(line)?.let { PowerEvent(line.at, it) } }.sortedBy { it.at }

    /** What [line] is about, for whoever reads it by itself. Null when nobody knows. */
    public fun word(line: Line): String? = when {
        line.type == UsageRecord.UNREAD -> "unread"
        line.type == UsageRecord.APP -> "app"
        line.type == SCREEN && line.code == PUT_ON -> "put_on"
        line.type == SCREEN && line.code == TAKEN_OFF -> "taken_off"
        line.type == SCREEN && line.code == ALWAYS_ON -> "screen_always_on"
        line.type == SCREEN -> causeOf(line)?.let { "screen_${it.name.lowercase()}" }
        line.type == EVENT && line.code == CHARGE -> "charge"
        else -> when (powerOf(line)) {
            Power.OFF -> "turned_off"
            Power.EMPTY -> "ran_out"
            Power.RESTART -> "restarted"
            null -> null
        }
    }

    /** Whether [line] says when the band was put on or taken off, charged or turned off. Few do: most tell of the screen. */
    public fun isChange(line: Line): Boolean = when (line.type) {
        SCREEN -> line.code == PUT_ON || line.code == TAKEN_OFF
        EVENT -> line.code == CHARGE || line.code == POWER
        else -> false
    }

    private fun powerOf(line: Line): Power? {
        if (line.type != EVENT || line.code != POWER) return null
        val said = numbers(line)
        return when (said.firstOrNull()) {
            1 -> if (said.getOrNull(1) == RAN_OUT) Power.EMPTY else Power.OFF
            2 -> Power.RESTART
            else -> null
        }
    }

    private fun causeOf(line: Line): Cause? = if (line.type != SCREEN) null else when (line.code.toIntOrNull()) {
        5 -> Cause.WRIST
        // A double tap, a key, a finger that slides up.
        1, 2, 3, 4, 29 -> Cause.TOUCH
        7 -> Cause.PHONE
        11 -> Cause.CALL
        9 -> Cause.ALARM
        // Calendar, timer, to-do.
        10, 12, 27 -> Cause.REMINDER
        // Its own alerts, and those to move and of a goal reached.
        8, 20 -> Cause.HEALTH
        6, 23 -> Cause.WORKOUT
        // On the charger, and running out.
        15, 19 -> Cause.BATTERY
        // A new watch face, being looked for, NFC, brightness, an update.
        13, 14, 16, 21, 24, 25, 26, 28 -> Cause.OTHER
        else -> null
    }

    private fun numbers(line: Line): List<Int?> = line.rest.split(',').map { it.toIntOrNull() }

    private fun inside(start: Long, end: Long, from: Long, to: Long): Long = (minOf(end, to) - maxOf(start, from)).coerceAtLeast(0L)

    private val longestFirst = compareByDescending<Share> { it.seconds }.thenByDescending { it.times }.thenBy { it.cause }

    private const val SCREEN = 1
    private const val PUT_ON = "17"
    private const val TAKEN_OFF = "18"
    private const val ALWAYS_ON = "22"
    private const val EVENT = 3
    private const val CHARGE = "3"
    private const val GOT_FULL = 2

    /** The band goes on with the sleep for the 5 minutes that it takes to be sure that it is off the wrist. This gives it as many more. */
    private const val UNSURE_S = 600L

    /** Longer than a night with the morning after it. */
    private const val SILENCE_S = 18 * 3_600L

    /** Longer off the charger is a charge of its own. */
    private const val PAUSE_S = 3_600L
    private const val POWER = "15"
    private const val RAN_OUT = 2
}
