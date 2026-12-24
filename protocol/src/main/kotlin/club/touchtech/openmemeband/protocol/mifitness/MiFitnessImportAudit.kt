package club.touchtech.openmemeband.protocol.mifitness

/**
 * Pure dry-run audit & preview aggregator for Mi Fitness exports (roadmap item 018).
 *
 * Tracks valid, pending (new / filling missing fields), duplicate, and incompatible records
 * without mutating local storage or exposing record values.
 */
public object MiFitnessImportAudit {
    public const val MINUTE_STEPS: Int = 1 shl 0
    public const val MINUTE_DISTANCE: Int = 1 shl 1
    public const val MINUTE_KCAL: Int = 1 shl 2
    public const val MINUTE_HR: Int = 1 shl 3
    public const val MINUTE_SPO2: Int = 1 shl 4
    public const val MINUTE_STRESS: Int = 1 shl 5

    public const val SUMMARY_STEPS: Int = 1 shl 0
    public const val SUMMARY_KCAL: Int = 1 shl 1
    public const val SUMMARY_HR: Int = 1 shl 2
    public const val SUMMARY_STRESS: Int = 1 shl 3
    public const val SUMMARY_SPO2: Int = 1 shl 4
    public const val SUMMARY_STAND: Int = 1 shl 5
    public const val SUMMARY_LOAD: Int = 1 shl 6
    public const val SUMMARY_VITALITY: Int = 1 shl 7

    public fun minuteFieldMask(r: ExportRecord.Minute): Int {
        var mask = 0
        if (r.steps != null) mask = mask or MINUTE_STEPS
        if (r.distanceM != null) mask = mask or MINUTE_DISTANCE
        if (r.kcal != null) mask = mask or MINUTE_KCAL
        if (r.heartRate != null) mask = mask or MINUTE_HR
        if (r.spo2 != null) mask = mask or MINUTE_SPO2
        if (r.stress != null) mask = mask or MINUTE_STRESS
        return mask
    }

    public fun summaryFieldMask(r: ExportRecord.Daily): Int {
        var mask = 0
        if (r.steps != null) mask = mask or SUMMARY_STEPS
        if (r.kcal != null) mask = mask or SUMMARY_KCAL
        if (r.restingHr != null || r.avgHr != null || r.minHr != null || r.maxHr != null) mask = mask or SUMMARY_HR
        if (r.avgStress != null || r.minStress != null || r.maxStress != null) mask = mask or SUMMARY_STRESS
        if (r.avgSpo2 != null || r.minSpo2 != null || r.maxSpo2 != null) mask = mask or SUMMARY_SPO2
        if (r.standHours != null) mask = mask or SUMMARY_STAND
        if (r.loadDay != null || r.loadWeek != null || r.loadLevel != null) mask = mask or SUMMARY_LOAD
        if (r.vitalityTotal != null || r.vitalityLow != null || r.vitalityMedium != null || r.vitalityHigh != null ||
            r.vitalitySuggestedType != null || r.vitalitySuggestedMin != null
        ) {
            mask = mask or SUMMARY_VITALITY
        }
        return mask
    }

    public enum class Category {
        MINUTES,
        DAILY_SUMMARIES,
        SLEEP,
        SLEEP_SCORES,
        WORKOUTS,
        MANUAL,
        VO2_MAX,
    }

    public data class CategoryCount(
        public val category: Category,
        public val pending: Int,
        public val duplicate: Int,
    ) {
        public val valid: Int get() = pending + duplicate
    }

    public data class Report(
        public val tablesFound: Int,
        public val ignoredFiles: Int,
        public val totalRows: Int,
        public val validRecords: Int,
        public val pendingRecords: Int,
        public val duplicateRecords: Int,
        public val incompatibleRecords: Int,
        public val categories: List<CategoryCount>,
        public val unknownKeyCounts: Map<String, Int>,
    ) {
        public val hasPending: Boolean get() = pendingRecords > 0
    }

    /** The counts of a minute or a day. An import keeps the larger one, so a stored count can still grow. */
    public data class Counts(
        public val steps: Int? = null,
        public val distanceM: Int? = null,
        public val kcal: Int? = null,
    ) {
        internal fun largest(other: Counts): Counts =
            Counts(max(steps, other.steps), max(distanceM, other.distanceM), max(kcal, other.kcal))

        private fun max(a: Int?, b: Int?): Int? = listOfNotNull(a, b).maxOrNull()
    }

    /** Whether any count in [new] is above the one already [known]. */
    private fun raises(new: Counts, known: Counts): Boolean =
        listOf(new.steps to known.steps, new.distanceM to known.distanceM, new.kcal to known.kcal)
            .any { (a, b) -> a != null && b != null && a > b }

    public interface ExistingLookup {
        public fun minuteFieldMask(time: Long): Int
        public fun minuteCounts(time: Long): Counts
        public fun summaryFieldMask(dayStart: Long): Int
        public fun summaryCounts(dayStart: Long): Counts
        public fun hasManual(time: Long, kindOrdinal: Int): Boolean
        public fun hasVo2Max(time: Long): Boolean
        public fun hasOverlappingWorkout(start: Long, end: Long): Boolean
        public fun hasCoveredSleep(start: Long, end: Long): Boolean

        /** `true` if sleep exists and has a score, `false` if sleep exists without score, `null` if missing. */
        public fun sleepScoreState(bedtime: Long): Boolean?
    }

    /**
     * What is known of each minute: the fields it has and its largest counts. A file has years of minutes, so a day is an array or two:
     * a map with an entry for each minute took 60 MB a year.
     */
    private class Minutes {
        private val fields = HashMap<Long, ByteArray>()

        /** Steps, distance and energy of each minute one after the other, [NONE] for the ones not known. Only for days with any. */
        private val counts = HashMap<Long, IntArray>()

        operator fun get(time: Long): Pair<Int, Counts>? {
            val (day, minute) = place(time)
            val mask = fields[day]?.get(minute)?.toInt()?.takeIf { it != 0 } ?: return null
            val ofDay = counts[day]
            fun count(i: Int) = ofDay?.get(minute * 3 + i)?.takeIf { it != NONE }
            return mask to Counts(count(0), count(1), count(2))
        }

        operator fun set(time: Long, known: Pair<Int, Counts>) {
            val (day, minute) = place(time)
            fields.getOrPut(day) { ByteArray(PER_DAY) }[minute] = known.first.toByte()
            listOf(known.second.steps, known.second.distanceM, known.second.kcal).forEachIndexed { i, count ->
                if (count != null) counts.getOrPut(day) { IntArray(3 * PER_DAY) { NONE } }[minute * 3 + i] = count
            }
        }

        private fun place(time: Long) = time.floorDiv(86_400L) to time.mod(86_400L).toInt() / 60

        private companion object {
            const val PER_DAY = 1_440
            const val NONE = Int.MIN_VALUE
        }
    }

    public class Accumulator(
        private val existing: ExistingLookup,
        private val dayStartResolver: (Long) -> Long,
    ) {
        private var tablesFound = 0
        private var ignoredFiles = 0
        private var emptyRecords = 0
        private var unmatchedScores = 0

        private val pendingByCategory = IntArray(Category.entries.size)
        private val duplicateByCategory = IntArray(Category.entries.size)

        private val pendingMinutes = Minutes()
        private val pendingSummaries = HashMap<Long, Pair<Int, Counts>>()
        private val pendingManual = HashSet<Pair<Long, Int>>()
        private val pendingVo2 = HashSet<Long>()
        private val pendingWorkouts = ArrayList<Pair<Long, Long>>()
        private val pendingSleeps = ArrayList<Pair<Long, Long>>()
        private val pendingSleepNullScores = HashSet<Long>()
        private val pendingSleepScored = HashSet<Long>()
        private val seenSleepScores = ArrayList<Long>()

        public fun recordTableFound() {
            tablesFound++
        }

        public fun recordIgnoredFile() {
            ignoredFiles++
        }

        public fun inspect(record: ExportRecord) {
            when (record) {
                is ExportRecord.Minute -> {
                    val mask = minuteFieldMask(record)
                    if (mask == 0) {
                        emptyRecords++
                        return
                    }
                    val counts = Counts(record.steps, record.distanceM, record.kcal)
                    val known = pendingMinutes[record.time] ?: (existing.minuteFieldMask(record.time) to existing.minuteCounts(record.time))
                    if ((mask and known.first) == mask && !raises(counts, known.second)) {
                        duplicateByCategory[Category.MINUTES.ordinal]++
                    } else {
                        pendingByCategory[Category.MINUTES.ordinal]++
                        pendingMinutes[record.time] = (known.first or mask) to known.second.largest(counts)
                    }
                }

                is ExportRecord.Daily -> {
                    val mask = summaryFieldMask(record)
                    if (mask == 0) {
                        emptyRecords++
                        return
                    }
                    val dayStart = dayStartResolver(record.dayAnchor)
                    val counts = Counts(steps = record.steps, kcal = record.kcal)
                    val known = pendingSummaries[dayStart] ?: (existing.summaryFieldMask(dayStart) to existing.summaryCounts(dayStart))
                    if ((mask and known.first) == mask && !raises(counts, known.second)) {
                        duplicateByCategory[Category.DAILY_SUMMARIES.ordinal]++
                    } else {
                        pendingByCategory[Category.DAILY_SUMMARIES.ordinal]++
                        pendingSummaries[dayStart] = (known.first or mask) to known.second.largest(counts)
                    }
                }

                is ExportRecord.Manual -> {
                    val key = record.time to record.kind.ordinal
                    if (existing.hasManual(record.time, record.kind.ordinal) || !pendingManual.add(key)) {
                        duplicateByCategory[Category.MANUAL.ordinal]++
                    } else {
                        pendingByCategory[Category.MANUAL.ordinal]++
                    }
                }

                is ExportRecord.Vo2Max -> {
                    if (existing.hasVo2Max(record.time) || !pendingVo2.add(record.time)) {
                        duplicateByCategory[Category.VO2_MAX.ordinal]++
                    } else {
                        pendingByCategory[Category.VO2_MAX.ordinal]++
                    }
                }

                is ExportRecord.Workout -> {
                    val overlapsPending = pendingWorkouts.any { it.first < record.end && it.second > record.start }
                    if (existing.hasOverlappingWorkout(record.start, record.end) || overlapsPending) {
                        duplicateByCategory[Category.WORKOUTS.ordinal]++
                    } else {
                        pendingByCategory[Category.WORKOUTS.ordinal]++
                        pendingWorkouts += record.start to record.end
                    }
                }

                is ExportRecord.Sleep -> {
                    val s = record.session
                    val overlapsPending = pendingSleeps.any { it.first < s.end && it.second > s.start }
                    if (existing.hasCoveredSleep(s.start, s.end) || overlapsPending) {
                        duplicateByCategory[Category.SLEEP.ordinal]++
                    } else {
                        pendingByCategory[Category.SLEEP.ordinal]++
                        pendingSleeps += s.start to s.end
                        if (s.score == null) {
                            pendingSleepNullScores += s.start
                        } else {
                            pendingSleepScored += s.start
                        }
                    }
                }

                is ExportRecord.SleepScore -> {
                    // Defer score matching until all files are read so zip entry order never hides a matching sleep.
                    seenSleepScores += record.bedtime
                }
            }
        }

        public fun build(stats: MiFitnessExport.Stats): Report {
            val resolvedScored = HashSet(pendingSleepScored)
            for (bedtime in seenSleepScores) {
                val existingState = existing.sleepScoreState(bedtime)
                when {
                    existingState == true || bedtime in resolvedScored -> {
                        duplicateByCategory[Category.SLEEP_SCORES.ordinal]++
                    }
                    existingState == false || bedtime in pendingSleepNullScores -> {
                        pendingByCategory[Category.SLEEP_SCORES.ordinal]++
                        resolvedScored += bedtime
                    }
                    else -> {
                        unmatchedScores++
                    }
                }
            }

            val categories = Category.entries.mapNotNull { cat ->
                val p = pendingByCategory[cat.ordinal]
                val d = duplicateByCategory[cat.ordinal]
                if (p + d > 0) CategoryCount(cat, pending = p, duplicate = d) else null
            }
            val pendingRecords = categories.sumOf { it.pending }
            val duplicateRecords = categories.sumOf { it.duplicate }
            val incompatibleRecords = stats.badRows + stats.dropped + stats.unknownKeys.values.sum() + emptyRecords + unmatchedScores

            return Report(
                tablesFound = tablesFound,
                ignoredFiles = ignoredFiles,
                totalRows = stats.rows,
                validRecords = pendingRecords + duplicateRecords,
                pendingRecords = pendingRecords,
                duplicateRecords = duplicateRecords,
                incompatibleRecords = incompatibleRecords,
                categories = categories,
                unknownKeyCounts = stats.unknownKeys.toMap(),
            )
        }
    }
}
