package club.touchtech.openmemeband.protocol.discovery

/** What the Discoveries screen shows, apart from the changes of level ([ChangeDay]), which take much longer to work out. */
public data class DiscoveryReport(
    /** Days with at least one reading. */
    val nights: Int,
    val coverage: Map<NightMetric, Int>,
    val lastNight: Long?,
    /** The last [CONSTANCY_DAYS] days, and the same number before those. */
    val constancy: SleepConstancy?,
    val constancyBefore: SleepConstancy?,
    /** Signals with at least one reading. */
    val usual: List<Usual>,
    val sentinel: NightSentinel.Result,
    val alike: NightSignature.Result?,
    /** Signals last night has, and earlier nights with enough of the same ones to be compared. */
    val lastSignals: Int,
    val comparable: Int,
) {
    /** The newest reading of a signal against the nights before it. [range] is null with fewer than [PersonalRange.MIN_NIGHTS] of them. */
    public data class Usual(val metric: NightMetric, val newest: Reading, val range: PersonalRange?, val nightsBefore: Int)

    /** Whether the two constancy margins stay apart; when they touch, the difference could be chance. */
    val constancyMoved: Boolean get() {
        val now = constancy?.samePercent ?: return false
        val then = constancyBefore?.samePercent ?: return false
        return now.low > then.high || now.high < then.low
    }

    public companion object {
        public const val CONSTANCY_DAYS: Int = 30

        public fun of(history: NightHistory): DiscoveryReport {
            val readings = history.readings.mapValues { (_, nights) -> nights.usable().sortedBy { it.day } }
            val newestSleep = history.sleeps.maxOfOrNull { it.end }
            fun constancy(windowsBack: Int): SleepConstancy? {
                val to = (newestSleep ?: return null) - windowsBack * CONSTANCY_DAYS * DAY_S
                return SleepConstancy.of(history.sleeps.filter { it.end > to - CONSTANCY_DAYS * DAY_S && it.end <= to })
            }
            val last = history.lastNight
            val signals = readings.mapNotNull { (metric, nights) -> nights.lastOrNull { it.day == last }?.let { metric to it.source } }.toMap()
            val days = readings.values.flatten().mapTo(sortedSetOf()) { it.day }
            val nights = days.map { history.night(it, signals) }.filter { it.values.size >= NightSignature.MIN_SIGNALS }
            return DiscoveryReport(
                nights = days.size,
                coverage = readings.mapValues { it.value.size },
                lastNight = last,
                constancy = constancy(0),
                constancyBefore = constancy(1),
                usual = readings.mapNotNull { (metric, all) ->
                    // Resting heart rate also comes on days without a night. Beside last night's signals goes that morning's.
                    val newest = all.lastOrNull { last == null || it.day <= last } ?: return@mapNotNull null
                    val before = all.count { it.day < newest.day && it.day >= newest.day - PersonalRange.WINDOW_DAYS && it.source == newest.source }
                    Usual(metric, newest, PersonalRange.before(metric, all, newest.day, newest.source), before)
                },
                sentinel = NightSentinel.replay(readings),
                alike = nights.firstOrNull { it.day == last }?.let { NightSignature.of(it, nights) },
                lastSignals = signals.size,
                comparable = nights.count { it.day != last },
            )
        }

        private const val DAY_S = 86_400L
    }
}
