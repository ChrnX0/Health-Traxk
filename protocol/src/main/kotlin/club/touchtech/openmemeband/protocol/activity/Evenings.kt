package club.touchtech.openmemeband.protocol.activity

/**
 * What can be told of a night that ended in the past from what was looked at while it was to come: whether an alarm ended it, and whether the
 * bedtime reminder was on. Neither is kept by the phone or the band, so it is only known of the nights looked at. Times are in seconds.
 */
public object Evenings {
    /** No alarm is set. */
    public const val NONE: Long = 0

    /** There is no telling: the phone shows another app's time first, or the band's alarms weren't read. */
    public const val UNKNOWN: Long = -1

    /** A look [at] the next alarm of the phone and of the band. */
    public data class Alarm(val at: Long, val phone: Long, val band: Long)

    /** A look [at] whether the reminder was on and could be shown. */
    public data class Reminder(val at: Long, val on: Boolean)

    /**
     * Whether an alarm ended the sleep from [bed] to [woke]; null when the [looks] can't tell, or when one rang and the sleep went on. An alarm counts when it was to ring from
     * [BEFORE] before waking to [AFTER] after it, and was still set at the last look before its time.
     */
    public fun wokeWith(looks: List<Alarm>, bed: Long, woke: Long): Boolean? {
        // Only what was seen before waking, and not long before: an alarm set since the last look would be missed.
        val recent = looks.filter { it.at in woke - RECENT..woke }.sortedBy { it.at }
        val window = woke - BEFORE..woke + AFTER
        fun rang(times: LongRange, of: (Alarm) -> Long) = recent.any { look ->
            val time = of(look)
            time in times && recent.none { it.at > look.at && it.at < time - SLACK && of(it) != time }
        }
        fun rang(times: LongRange) = rang(times) { it.phone } || rang(times) { it.band }
        if (rang(window)) return true
        // It rang in the night and they slept on: neither woken by it nor without one.
        if (rang(bed + 1..<window.first)) return null
        // To say that there was none, both devices have to have told, ahead of the hours in which it would have rung.
        val last = recent.lastOrNull { it.at <= window.first } ?: return null
        val none = listOf(last.phone, last.band).all { it == NONE || it > window.last }
        return if (none) false else null
    }

    /** Whether the reminder was on at [bed]; null before the first look. */
    public fun remindedAt(looks: List<Reminder>, bed: Long): Boolean? = looks.filter { it.at <= bed }.maxByOrNull { it.at }?.on

    /** Whether a look is to be kept: it says something else than the [last] one, or that one is getting old. */
    public fun worthKeeping(last: Alarm?, look: Alarm): Boolean =
        last == null || last.phone != look.phone || last.band != look.band || look.at - last.at >= KEEP_EVERY

    private const val RECENT = 18 * 3_600L
    private const val BEFORE = 30 * 60L
    private const val AFTER = 10 * 60L
    private const val SLACK = 60L
    private const val KEEP_EVERY = 3 * 3_600L
}
