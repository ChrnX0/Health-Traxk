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

    /** The screen of each day between two of [bounds], oldest first. Null for one that the record doesn't cover whole. */
    public fun days(lines: List<Line>, bounds: List<Long>): List<Screen?> {
        val first = lines.minOfOrNull { it.at }
        val last = lines.maxOfOrNull { it.at }
        return bounds.zipWithNext { from, to ->
            val covered = first != null && last != null && first < from && last >= to && lines.any { it.at in from until to }
            if (covered) screen(lines, from, to) else null
        }
    }

    /** All of [days] as one. */
    public fun total(days: List<Screen>): Screen {
        val shares = days.flatMap { it.shares }.groupBy { it.cause }.map { (cause, all) -> Share(cause, all.sumOf { it.seconds }, all.sumOf { it.times }) }
        return Screen(days.sumOf { it.seconds }, days.sumOf { it.times }, shares.sortedWith(longestFirst), days.sumOf { it.alwaysOn })
    }

    /**
     * When it was put on and taken off, to the second. The band notes only the changes, so how it was before the first one is known from
     * that one: since the record began, or since the band was turned on again. Where it was while turned off nobody knows.
     */
    public fun worn(lines: List<Line>): List<WearLog.Entry> {
        val log = ArrayList<WearLog.Entry>()
        var known = false
        var since: Long? = null
        for (line in lines.sortedBy { it.at }) {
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
            if (!known || log.last().event != event) log += WearLog.Entry(line.at, event)
            known = true
        }
        return log
    }

    /** Oldest first. */
    public fun charges(lines: List<Line>): List<Charge> = lines.mapNotNull { line ->
        if (line.type != EVENT || line.code != CHARGE) return@mapNotNull null
        val said = numbers(line)
        val from = said.getOrNull(0)?.takeIf { it in 0..100 } ?: return@mapNotNull null
        val to = said.getOrNull(2)?.takeIf { it in 0..100 } ?: return@mapNotNull null
        Charge(line.at, line.at + line.seconds, from, to, full = said[1] == GOT_FULL)
    }.sortedBy { it.start }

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
    private const val POWER = "15"
    private const val RAN_OUT = 2
}
