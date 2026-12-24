package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.PersonalRange

/**
 * Local alerts about a run of unusual days compared with the user's own usual. One odd day is noise, so a
 * pattern counts only after it repeats, and each run of days is told once.
 */
public object PersonalAlerts {
    public enum class Kind { RESTING_HR_UP, HRV_DOWN, SHORT_SLEEP }

    /** Days in a row before a pattern counts; the choices offered. */
    public val DAY_CHOICES: List<Int> = listOf(2, 3, 5)

    /** A day has to be this many spreads from the usual. One such day is common, some in a row aren't. */
    private const val FAR = 1.0

    /** A resting heart rate has to be this far over the usual, however steady the user is. */
    public const val MIN_RESTING_RISE: Double = 3.0

    /** A night has to be this much shorter than the usual, however steady the user is. */
    public const val SHORT_BY_MINUTES: Int = 60

    /** One day's answer: unusual, usual, or null without enough data to tell. */
    public fun restingUp(value: Int?, usual: PersonalRange?): Boolean? =
        if (value == null || usual == null) null else usual.deviation(value.toDouble()) >= FAR && value - usual.typical.value >= MIN_RESTING_RISE

    public fun hrvDown(value: Double?, usual: PersonalRange?): Boolean? =
        if (value == null || usual == null) null else usual.deviation(value) <= -FAR

    public fun shortSleep(minutes: Int?, usual: PersonalRange?): Boolean? =
        if (minutes == null || usual == null) null else usual.deviation(minutes.toDouble()) <= -FAR && usual.typical.value - minutes >= SHORT_BY_MINUTES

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
