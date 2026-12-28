package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepStageAverages
import club.touchtech.openmemeband.protocol.activity.SleepStageMinutes
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.data.Span
import java.time.LocalDate
import java.time.ZoneId

/** Everything the discoveries read, one value per signal and waking day. */
public data class NightHistory(
    val readings: Map<NightMetric, List<Reading>>,
    val sleeps: List<SleepConstancy.Sleep>,
    /** What somebody told of each waking day: whether it had each thing the diary or a life mode has a name for. What is missing here is unknown, not "without". */
    val tags: Map<Long, Map<String, Boolean>>,
    val markers: List<ChangeDay.Marker>,
    /** Days the user said weren't ordinary (ill, away, on another shift). They say nothing of what is usual. */
    val unusual: Set<Long> = emptySet(),
    /** Which days are worked, for what the time to get up decides. Without it every day is alike. */
    val calendar: WorkCalendar? = null,
    /** How long each stage lasted, by waking day. */
    val stages: Map<Long, SleepStageMinutes> = emptyMap(),
) {
    /** The newest day with something measured during the sleep itself. */
    val lastNight: Long? get() = readings.filterKeys { it != NightMetric.RESTING_HR }.values.flatten().maxOfOrNull { it.day }

    /** Only what happened on or after [day]. */
    public fun since(day: Long): NightHistory = NightHistory(
        readings.mapValues { (_, nights) -> nights.filter { it.day >= day } },
        sleeps.filter { Math.floorDiv(it.end + it.tzOffsetSeconds, DAY_S) >= day },
        tags.filterKeys { it >= day },
        markers.filter { it.day >= day },
        unusual.filterTo(HashSet()) { it >= day },
        calendar,
        stages.filterKeys { it >= day },
    )

    public fun reading(metric: NightMetric, day: Long): Reading? = readings[metric]?.lastOrNull { it.day == day }

    /** What was usual on the morning of [day], with or without a reading on it; null with too few nights. The same for every screen, score and notice. */
    public fun usual(metric: NightMetric, day: Long): PersonalRange? = PersonalRange.before(metric, readings[metric].orEmpty(), day, source(metric, day), unusual, calendar)

    /**
     * What is usual for the average of the nights there are from [first] to [last], as it was known on the morning of [first]. Each time asleep is
     * held against the nights before a day like its own, so a week half gone isn't short for having had no day off yet. Null without a night, with too
     * few before them, or when they come from more than one source.
     */
    public fun usualAverage(metric: NightMetric, first: Long, last: Long): PersonalRange? {
        val all = readings[metric].orEmpty()
        val nights = all.filter { it.day in first..last }.usable()
        if (nights.isEmpty() || metric != NightMetric.SLEEP_MINUTES && nights.distinctBy { it.source }.size > 1) return null
        val kinds = nights.map { calendar?.kind(LocalDate.ofEpochDay(it.day)) }
        val usual = kinds.distinct().associateWith { PersonalRange.before(metric, all, first, nights.first().source, unusual, calendar, it) ?: return null }
        return PersonalRange.ofAverage(kinds.map(usual::getValue))
    }

    /** The nights behind [usual], from the source that measured last. */
    public fun counted(metric: NightMetric, day: Long): List<Reading> = PersonalRange.counted(metric, readings[metric].orEmpty(), day, source(metric, day), unusual, calendar)

    /** The stages of the night that ended on [day], beside what is usual in one as long. Null without a night. */
    public fun stagesOf(day: Long): NightStages? = stages[day]?.let { NightStages(it, StageRanges.before(stages, day, it, unusual)) }

    /**
     * The average of the stages over the nights from [first] to [last], beside what was usual for one on the morning of [first]. Null without a night
     * whose stages are all known: only those count.
     */
    public fun averageStages(first: Long, last: Long): AverageStages? = SleepStageAverages.from(stages.filterKeys { it in first..last }.values.toList())
        ?.let { AverageStages(it, StageRanges.ofAverage(stages, first, it, unusual)) }

    private fun source(metric: NightMetric, day: Long): String? = readings[metric].orEmpty().filter { it.day <= day }.maxByOrNull { it.day }?.source

    /** The signals of one waking day, only from the same source as [like] has for each signal. */
    internal fun night(day: Long, like: Map<NightMetric, String?>): NightSignature.Night = NightSignature.Night(
        day,
        like.mapNotNull { (metric, source) ->
            readings[metric]?.firstOrNull { it.day == day && it.source == source }?.let { metric to it.value }
        }.toMap(),
        tags[day].orEmpty(),
    )

    /** A sleep as it was stored. [awake] are the stretches inside it spent awake. */
    public data class RecordedSleep(
        val start: Long,
        val end: Long,
        val tzOffsetSeconds: Int,
        val nap: Boolean,
        val asleepMinutes: Int?,
        val spo2: Int?,
        val source: String,
        val awake: List<Span> = emptyList(),
    )

    /** A value worked out over the sleep from [start] to [end]. */
    public data class Measured(val start: Long, val end: Long, val value: Double, val source: String)

    public companion object {
        private const val DAY_S = 86_400L

        /**
         * Naps are left out of the nightly values, and second stretches count only for the length; both are kept for constancy. HRV and breathing
         * go to the main sleep they overlap the most. [versionsLastSeen] has, for each band and firmware version,
         * the last day it answered: every one but the newest was replaced around then.
         */
        public fun of(
            sleeps: List<RecordedSleep>,
            hrv: List<Measured>,
            breathing: List<Measured>,
            resting: List<Reading>,
            tags: Map<Long, Map<String, Boolean>>,
            versionsLastSeen: List<Long>,
            zone: ZoneId,
        ): NightHistory {
            val days = SleepDays.group(sleeps.map { SleepDays.Entry(it, it.start, it.end, it.asleepMinutes ?: ((it.end - it.start) / 60).toInt(), it.nap) }, zone)
                .filter { !it.main.nap }
            val nights = days.map { it.date.toEpochDay() to it.main }
            fun during(values: List<Measured>) = nights.mapNotNull { (day, sleep) ->
                SleepDays.during(sleep.start, sleep.end, values, { it.start }, { it.end })?.let { Reading(day, it.value, it.source) }
            }
            return NightHistory(
                mapOf(
                    NightMetric.RESTING_HR to resting.sortedBy { it.day },
                    NightMetric.HRV to during(hrv),
                    NightMetric.SPO2 to nights.mapNotNull { (day, s) -> s.spo2?.takeIf { it > 0 }?.let { Reading(day, it.toDouble(), s.source) } },
                    NightMetric.BREATHING to during(breathing),
                    NightMetric.SLEEP_MINUTES to days.filter { (it.main.asleepMinutes ?: 0) > 0 }.map { d ->
                        // A night slept in two stretches is as long as both.
                        val night = SleepDays.stretches(d.main, d.extras.filter { !it.nap }, { it.start }, { it.end })
                        Reading(d.date.toEpochDay(), night.sumOf { it.asleepMinutes ?: 0 }.toDouble(), d.main.source)
                    },
                ),
                sleeps.map { SleepConstancy.Sleep(it.start, it.end, it.tzOffsetSeconds, it.nap, it.awake) },
                tags,
                versionsLastSeen.sorted().dropLast(1).distinct().map { ChangeDay.Marker(it, ChangeDay.Cause.FIRMWARE) },
            )
        }
    }
}
