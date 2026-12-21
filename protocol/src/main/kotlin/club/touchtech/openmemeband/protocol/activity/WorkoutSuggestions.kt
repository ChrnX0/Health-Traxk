package club.touchtech.openmemeband.protocol.activity

/**
 * Finds stretches of the all-day readings that look like a workout nobody recorded (idea 055).
 * It only suggests: the numbers below are rules of thumb, not a measurement of what the user did, so
 * the app shows why it noticed the stretch and adds nothing until the user confirms.
 */
public object WorkoutSuggestions {
    /** One all-day reading; the band writes about one a minute. Null means it didn't measure, never zero. */
    public data class Reading(
        public val time: Long,
        public val steps: Int?,
        public val heartRate: Int?,
        public val distanceM: Int?,
        public val activeKcal: Int?,
    )

    public enum class Kind { WALK, RUN, CARDIO }

    /** A likely workout, [start] to [end] (Unix s), and what the readings in it say. */
    public data class Suggestion(
        public val start: Long,
        public val end: Long,
        public val kind: Kind,
        /** Minutes that met the rule for [kind], of the [minutes] in the stretch. */
        public val activeMinutes: Int,
        public val steps: Int?,
        /** Median steps a minute over the walking or running minutes. */
        public val cadence: Int?,
        public val avgHeartRate: Int?,
        public val maxHeartRate: Int?,
        public val minHeartRate: Int?,
        public val heartRateReadings: Int,
        public val distanceM: Int?,
        public val activeKcal: Int?,
    ) {
        public val minutes: Int get() = ((end - start) / 60).toInt()
    }

    /** Steps a minute from which a minute counts as brisk walking, and as running. */
    public const val WALK_CADENCE: Int = 100
    public const val RUN_CADENCE: Int = 140

    /** Share of max heart rate from which a minute without steps counts as effort. */
    public const val EFFORT_SHARE: Double = 0.64

    private const val MIN_STEP_MINUTES = 10
    private const val MIN_EFFORT_MINUTES = 15
    private const val MAX_PAUSE_S = 3 * 60L

    /** A band set to measure only every few minutes leaves gaps between two high readings. */
    private const val MAX_READING_GAP_S = 5 * 60L
    private const val MIN_ACTIVE_SHARE = 0.7

    /**
     * Likely workouts in [readings], newest first. [busy] are times to leave out: recorded workouts and
     * sleep. Without [maxHeartRate] only steps are looked at.
     */
    public fun detect(readings: List<Reading>, busy: List<LongRange>, maxHeartRate: Int?): List<Suggestion> {
        val free = readings.sortedBy { it.time }.filter { r -> busy.none { it.first < r.time + 60 && r.time <= it.last } }
        val moving = stretches(free, MAX_PAUSE_S, busy) { (it.steps ?: 0) >= WALK_CADENCE }.mapNotNull { span ->
            val inside = free.filter { it.time in span }
            val active = inside.filter { (it.steps ?: 0) >= WALK_CADENCE }
            if (active.size < MIN_STEP_MINUTES || active.size < inside.size * MIN_ACTIVE_SHARE) return@mapNotNull null
            val cadence = median(active.mapNotNull { it.steps })
            summarise(span, inside, if (cadence >= RUN_CADENCE) Kind.RUN else Kind.WALK, active.size, cadence)
        }
        val floor = maxHeartRate?.takeIf { it > 0 }?.let { (it * EFFORT_SHARE).toInt() }
        val effort = if (floor == null) emptyList() else {
            stretches(free, MAX_READING_GAP_S, busy) { (it.heartRate ?: 0) >= floor }.mapNotNull { span ->
                val inside = free.filter { it.time in span }
                val measured = inside.filter { (it.heartRate ?: 0) > 0 }
                val high = measured.filter { it.heartRate!! >= floor }
                if ((span.last - span.first) / 60 < MIN_EFFORT_MINUTES || high.size < MIN_HIGH_READINGS) return@mapNotNull null
                if (high.size < measured.size * MIN_ACTIVE_SHARE) return@mapNotNull null
                summarise(span, inside, Kind.CARDIO, high.size, null)
            }
        }
        // A run raises the heart rate too: the steps say more about what it was, so they win.
        val rest = effort.filter { e -> moving.none { it.start < e.end && it.end > e.start } }
        return (moving + rest).sortedByDescending { it.start }
    }

    private const val MIN_HIGH_READINGS = 5

    /** Runs of readings that pass [active], joined over pauses up to [maxGapS]; each ends a minute after its last one. */
    private fun stretches(readings: List<Reading>, maxGapS: Long, busy: List<LongRange>, active: (Reading) -> Boolean): List<LongRange> {
        val out = mutableListOf<LongRange>()
        var from = 0L
        var last = -1L
        readings.filter(active).forEach { r ->
            val apart = last >= 0 && (r.time - last - 60 > maxGapS || busy.any { it.first < r.time && it.last > last })
            if (last < 0 || apart) {
                if (last >= 0) out += from..last + 60
                from = r.time
            }
            last = r.time
        }
        if (last >= 0) out += from..last + 60
        return out
    }

    private fun summarise(span: LongRange, all: List<Reading>, kind: Kind, active: Int, cadence: Int?): Suggestion {
        val inside = all.filter { it.time < span.last }
        val hr = inside.mapNotNull { r -> r.heartRate?.takeIf { it > 0 } }
        fun sum(of: (Reading) -> Int?) = inside.mapNotNull(of).takeIf { it.isNotEmpty() }?.sum()
        return Suggestion(
            start = span.first,
            end = span.last,
            kind = kind,
            activeMinutes = active,
            steps = sum { it.steps },
            cadence = cadence,
            avgHeartRate = hr.takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() },
            maxHeartRate = hr.maxOrNull(),
            minHeartRate = hr.minOrNull(),
            heartRateReadings = hr.size,
            distanceM = sum { it.distanceM },
            activeKcal = sum { it.activeKcal },
        )
    }

    private fun median(values: List<Int>): Int = values.sorted().let { it[it.size / 2] }
}
