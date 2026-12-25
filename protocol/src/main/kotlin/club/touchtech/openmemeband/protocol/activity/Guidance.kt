package club.touchtech.openmemeband.protocol.activity

import java.time.DayOfWeek

/** What the user wants from each kind of guidance: which topics, how often and in what tone. */
public object Guidance {
    public enum class Topic { DURATION, BEDTIME, COVERAGE }

    /** [CHANGES]: only on mornings with something out of the usual. */
    public enum class Frequency { DAILY, WEEKDAYS, CHANGES }

    public enum class Tone { NEUTRAL, SHORT, ENCOURAGING, DETAILED }

    public data class Morning(
        val topics: Set<Topic> = Topic.entries.toSet(),
        val frequency: Frequency = Frequency.DAILY,
        /** Only the first line that matters. */
        val short: Boolean = false,
    )

    public fun topicOf(kind: MorningSummary.Kind): Topic = when (kind) {
        MorningSummary.Kind.SLEEP_SHORT, MorningSummary.Kind.SLEEP_LONG, MorningSummary.Kind.SLEEP_ON_TARGET,
        MorningSummary.Kind.SLEEP_MEASURED, MorningSummary.Kind.SLEEP_MISSING -> Topic.DURATION
        MorningSummary.Kind.BEDTIME_LATE, MorningSummary.Kind.BEDTIME_EARLY, MorningSummary.Kind.BEDTIME_CLOSE -> Topic.BEDTIME
        MorningSummary.Kind.COVERAGE_LOW, MorningSummary.Kind.COVERAGE_GOOD -> Topic.COVERAGE
    }

    public fun isChange(kind: MorningSummary.Kind): Boolean = when (kind) {
        MorningSummary.Kind.SLEEP_ON_TARGET, MorningSummary.Kind.SLEEP_MEASURED, MorningSummary.Kind.BEDTIME_CLOSE, MorningSummary.Kind.COVERAGE_GOOD -> false
        else -> true
    }

    /** The lines to show on [day], or null when nothing should be shown at all. */
    public fun morning(
        observations: List<MorningSummary.Observation>,
        prefs: Morning,
        day: DayOfWeek,
    ): List<MorningSummary.Observation>? {
        if (prefs.frequency == Frequency.WEEKDAYS && day >= DayOfWeek.SATURDAY) return null
        val wanted = observations.filter { topicOf(it.kind) in prefs.topics }
        if (prefs.frequency == Frequency.CHANGES && wanted.none { isChange(it.kind) }) return null
        if (!prefs.short) return wanted
        return listOfNotNull(wanted.firstOrNull { isChange(it.kind) } ?: wanted.firstOrNull())
    }
}
