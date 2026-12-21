package club.touchtech.openmemeband.protocol.activity

/**
 * Local alerts about a run of unusual days compared with the user's own usual. One odd day is noise, so a
 * pattern counts only after it repeats, and each run of days is told once.
 */
public object PersonalAlerts {
    public enum class Kind { RESTING_HR_UP, HRV_DOWN, SHORT_SLEEP }

    /** Days in a row before a pattern counts; the choices offered. */
    public val DAY_CHOICES: List<Int> = listOf(2, 3, 5)

    /** A resting heart rate has to be this far over the mean, however steady the user usually is. */
    public const val MIN_RESTING_RISE: Double = 3.0

    /** A night this much shorter than the usual is short. */
    public const val SHORT_BY_MINUTES: Int = 60

    /** One day's answer: unusual, usual, or null without enough data to tell. */
    public fun restingUp(value: Int?, baseline: Readiness.RestingBaseline?): Boolean? {
        if (value == null || baseline == null) return null
        return value - baseline.mean >= maxOf(baseline.sd, MIN_RESTING_RISE)
    }

    public fun hrvDown(value: Double?, baseline: NightlyHrv.Baseline?): Boolean? =
        if (value == null || baseline == null) null else value < baseline.low

    public fun shortSleep(minutes: Int?, usualMinutes: Int?): Boolean? =
        if (minutes == null || usualMinutes == null) null else usualMinutes - minutes >= SHORT_BY_MINUTES

    /**
     * How many unusual days end the list ([days] oldest first, the last one today). Today has to be one of
     * them. A single day without data doesn't break the run, but doesn't count either; two do.
     */
    public fun run(days: List<Boolean?>): Int {
        if (days.lastOrNull() != true) return 0
        var count = 0
        var missing = 0
        for (day in days.asReversed()) {
            when (day) {
                true -> {
                    count++
                    missing = 0
                }
                null -> if (++missing > 1) return count
                false -> return count
            }
        }
        return count
    }

    /**
     * Whether to tell the user today: the pattern has [needed] days, and it wasn't told during this same run
     * ([toldDay] is the epoch day of the last time, [today] the current one).
     */
    public fun due(days: List<Boolean?>, needed: Int, toldDay: Long?, today: Long): Boolean {
        if (run(days) < needed) return false
        if (toldDay == null || toldDay > today) return true
        // Told before: only again once a usual day came in between.
        return days.takeLast((today - toldDay).coerceIn(0, days.size.toLong()).toInt()).any { it == false }
    }

    /** Minutes from [now] until the quiet hours [from]–[until] end (minutes of the day), or null outside them. */
    public fun quietFor(now: Int, from: Int, until: Int): Int? {
        if (from == until) return null
        val inside = if (from < until) now in from until until else now >= from || now < until
        return if (inside) Math.floorMod(until - now, 24 * 60) else null
    }
}
