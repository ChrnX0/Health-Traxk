package club.touchtech.openmemeband.protocol.mifitness

import club.touchtech.openmemeband.protocol.activity.SleepOverlap
import club.touchtech.openmemeband.protocol.activity.SleepSession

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

    /** The figures of a day. An import fills in each one that is missing, so having one says nothing of another. */
    public enum class DayField {
        STEPS,
        KCAL,
        RESTING_HR,
        AVG_HR,
        MIN_HR,
        MAX_HR,
        AVG_STRESS,
        MIN_STRESS,
        MAX_STRESS,
        AVG_SPO2,
        MIN_SPO2,
        MAX_SPO2,
        STANDING,
        LOAD_DAY,
        LOAD_WEEK,
        LOAD_LEVEL,
        VITALITY_TOTAL,
        VITALITY_LOW,
        VITALITY_MEDIUM,
        VITALITY_HIGH,
        VITALITY_TODAY,
        VITALITY_SUGGESTED_TYPE,
        VITALITY_SUGGESTED_MIN,
        ;

        public val bit: Int get() = 1 shl ordinal
    }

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

    public fun summaryFieldMask(r: ExportRecord.Daily): Int =
        DayField.entries.fold(0) { mask, field -> if (r.figure(field) == null) mask else mask or field.bit }

    private fun ExportRecord.Daily.figure(field: DayField): Int? = when (field) {
        DayField.STEPS -> steps
        DayField.KCAL -> kcal
        DayField.RESTING_HR -> restingHr
        DayField.AVG_HR -> avgHr
        DayField.MIN_HR -> minHr
        DayField.MAX_HR -> maxHr
        DayField.AVG_STRESS -> avgStress
        DayField.MIN_STRESS -> minStress
        DayField.MAX_STRESS -> maxStress
        DayField.AVG_SPO2 -> avgSpo2
        DayField.MIN_SPO2 -> minSpo2
        DayField.MAX_SPO2 -> maxSpo2
        DayField.STANDING -> standHours
        DayField.LOAD_DAY -> loadDay
        DayField.LOAD_WEEK -> loadWeek
        DayField.LOAD_LEVEL -> loadLevel
        DayField.VITALITY_TOTAL -> vitalityTotal
        DayField.VITALITY_LOW -> vitalityLow
        DayField.VITALITY_MEDIUM -> vitalityMedium
        DayField.VITALITY_HIGH -> vitalityHigh
        DayField.VITALITY_TODAY -> vitalityLow ?: vitalityMedium ?: vitalityHigh // An import adds the three up.
        DayField.VITALITY_SUGGESTED_TYPE -> vitalitySuggestedType
        DayField.VITALITY_SUGGESTED_MIN -> vitalitySuggestedMin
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

        /** The sleeps that are here, and whether each has a score. */
        public fun sleeps(): Map<SleepOverlap.Session, Boolean>

        /** Whether it was here and the user deleted it: that stays out. */
        public fun isDeletedWorkout(start: Long, end: Long): Boolean
        public fun isDeletedSleep(start: Long, end: Long): Boolean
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

        private val pendingByCategory = IntArray(Category.entries.size)
        private val duplicateByCategory = IntArray(Category.entries.size)
        private var deletedRecords = 0

        private val pendingMinutes = Minutes()
        private val pendingSummaries = HashMap<Long, Pair<Int, Counts>>()
        private val pendingManual = HashSet<Pair<Long, Int>>()
        private val pendingVo2 = HashSet<Long>()
        private val pendingWorkouts = ArrayList<Pair<Long, Long>>()

        // Looked at once all files are read, as the import does: a score can come ahead of its night, and one night in several rows.
        private val sleeps = ArrayList<SleepSession>()
        private val sleepScores = ArrayList<Long>()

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
                    } else if (existing.isDeletedWorkout(record.start, record.end)) {
                        deletedRecords++
                    } else {
                        pendingByCategory[Category.WORKOUTS.ordinal]++
                        pendingWorkouts += record.start to record.end
                    }
                }

                is ExportRecord.Sleep -> sleeps += record.session

                is ExportRecord.SleepScore -> sleepScores += record.bedtime
            }
        }

        /** Each sleep of the files against those there by then, the best record of a time first; then the scores. Returns the scores of no night. */
        private fun countSleeps(): Int {
            val there = existing.sleeps().toMutableMap()
            val left = ArrayList<SleepSession>()
            for ((sleep, session) in sleeps.map { it to MiFitnessExport.overlapOf(it) }.sortedWith(compareBy(SleepOverlap.bestFirst) { it.second })) {
                val replaced = SleepOverlap.replacedBy(session, there.keys)
                if (replaced == null) {
                    left += sleep
                } else if (existing.isDeletedSleep(sleep.start, sleep.end)) {
                    deletedRecords++
                } else {
                    pendingByCategory[Category.SLEEP.ordinal]++
                    val hasScore = sleep.score != null || replaced.any { it.start == sleep.start && there[it] == true }
                    there -= replaced.toSet()
                    there[session] = hasScore
                }
            }
            val scored = there.entries.associateTo(HashMap()) { it.key.start to it.value }
            fun gains(start: Long) = scored.replace(start, false, true)
            for (sleep in left) {
                val counts = if (sleep.score != null && gains(sleep.start)) pendingByCategory else duplicateByCategory
                counts[Category.SLEEP.ordinal]++
            }
            val (known, unmatched) = sleepScores.partition { it in scored }
            for (start in known) (if (gains(start)) pendingByCategory else duplicateByCategory)[Category.SLEEP_SCORES.ordinal]++
            return unmatched.size
        }

        public fun build(stats: MiFitnessExport.Stats): Report {
            val unmatchedScores = countSleeps()
            val categories = Category.entries.mapNotNull { cat ->
                val p = pendingByCategory[cat.ordinal]
                val d = duplicateByCategory[cat.ordinal]
                if (p + d > 0) CategoryCount(cat, pending = p, duplicate = d) else null
            }
            val pendingRecords = categories.sumOf { it.pending }
            val duplicateRecords = categories.sumOf { it.duplicate }
            val incompatibleRecords = stats.badRows + stats.dropped + stats.unknownKeys.values.sum() + emptyRecords + unmatchedScores + deletedRecords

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
