package club.touchtech.openmemeband.protocol.rules

/** "Did this happen a moment ago?" for wall-clock stamps, which can end up in the future when the phone's clock is set back. */
public object Elapsed {
    /** True when [last] is less than [span] before [now]. A stamp in the future says nothing, so it counts as long ago. */
    public fun within(now: Long, last: Long, span: Long): Boolean = now - last in 0 until span

    /** How much of [span] since [last] is left at [now], never more than [span]. */
    public fun left(now: Long, last: Long, span: Long): Long = if (within(now, last, span)) span - (now - last) else 0L
}
