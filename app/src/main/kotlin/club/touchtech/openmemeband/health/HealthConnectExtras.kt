package club.touchtech.openmemeband.health

import androidx.health.connect.client.records.ActivityIntensityRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.ExerciseCompletionGoal
import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.PlannedExerciseBlock
import androidx.health.connect.client.records.PlannedExerciseSessionRecord
import androidx.health.connect.client.records.PlannedExerciseStep
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Pressure
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.TrainingPlan
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.data.Span
import java.text.Normalizer
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Turns what the app worked out (activity intensity) or the user noted (sets, plans, guided breathing) into
 * Health Connect records. Unlike the band's readings these can change or be deleted later, so each comes with a
 * [Made.hash] of what it says: the export sends only what differs from what is already there.
 */
internal object HealthConnectExtras {
    /**
     * Something to send under its [id], of what happened from [start] to [end]. The [record] is made only when it goes, for there can be years of them; with
     * null it can't go yet.
     */
    class Made(val id: String, val start: Long, val hash: Int, val end: Long = start, val record: () -> Record?)

    /** [minutes] are the ones that may be active, each with its time zone ([maybeActive]). */
    fun intensity(
        minutes: List<Pair<ActivityIntensity.Minute, Int>>,
        workouts: List<HealthStore.Workout>,
        maxHeartRate: Int?,
        meta: (String) -> Metadata,
    ): List<Made> {
        val zones = minutes.associate { (minute, tz) -> minute.time to tz }
        return ActivityIntensity.bouts(minutes.map { it.first }, workouts.map { Span(it.start, it.end) }, maxHeartRate).map { b ->
            val id = "intensity-${b.start}"
            // In a workout what a minute was is in the record after it, and that may be the only one here.
            val zone = offsetOf(zones[b.start] ?: zones.getValue(b.start + 60))
            val type = when (b.level) {
                ActivityIntensity.Level.MODERATE -> ActivityIntensityRecord.ACTIVITY_INTENSITY_TYPE_MODERATE
                ActivityIntensity.Level.VIGOROUS -> ActivityIntensityRecord.ACTIVITY_INTENSITY_TYPE_VIGOROUS
            }
            Made(id, b.start, listOf(b.end, b.level.name).hashCode()) {
                ActivityIntensityRecord(Instant.ofEpochSecond(b.start), zone, Instant.ofEpochSecond(b.end), zone, meta(id), type)
            }
        }
    }

    fun breathing(sessions: List<Wellbeing.Breathing>, zone: ZoneId, meta: (String) -> Metadata): List<Made> = sessions.filter { it.seconds > 0 }.map { b ->
        val id = "breath-${b.start}"
        val start = Instant.ofEpochSecond(b.start)
        val end = start.plusSeconds(b.seconds.toLong())
        Made(id, b.start, b.seconds) {
            MindfulnessSessionRecord(
                start, zone.rules.getOffset(start), end, zone.rules.getOffset(end), meta(id),
                MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_BREATHING,
            )
        }
    }

    /**
     * Sessions still planned or done, from [from] (epoch day) on. One without minutes isn't sent: Health Connect
     * asks for a length, and the app won't make one up. The user's note stays on the phone.
     */
    fun plans(sessions: List<TrainingPlan.Session>, from: Long, zone: ZoneId, meta: (String) -> Metadata): List<Made> =
        sessions.filter { it.day >= from && it.status != TrainingPlan.Status.SKIPPED && (it.minutes ?: 0) > 0 }.map { s ->
            val id = "plan-${s.id}"
            val sport = SportCodes.byCode(s.sport)
            val type = sport?.healthConnect ?: ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
            val length = Duration.ofMinutes((s.minutes ?: 0).toLong())
            val metres = s.distanceM?.takeIf { it > 0 }?.let { Length.meters(it.toDouble()) }
            val goal = if (metres != null) ExerciseCompletionGoal.DistanceAndDurationGoal(metres, length) else ExerciseCompletionGoal.DurationGoal(length)
            val step = PlannedExerciseStep(
                ExerciseSegment.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT, PlannedExerciseStep.EXERCISE_PHASE_ACTIVE, goal, performanceTargets = emptyList(),
            )
            val blocks = listOf(PlannedExerciseBlock(repetitions = 1, steps = listOf(step)))
            val date = LocalDate.ofEpochDay(s.day)
            val minute = s.minuteOfDay
            Made(id, date.atStartOfDay(ZoneOffset.UTC).toEpochSecond(), listOf(s.day, minute, s.sport, s.minutes, s.distanceM).hashCode()) {
                if (minute == null) {
                    PlannedExerciseSessionRecord(meta(id), date, length, blocks, type, sport?.name)
                } else {
                    val start = date.atStartOfDay().plusMinutes(minute.toLong()).atZone(zone)
                    val end = start.plus(length)
                    PlannedExerciseSessionRecord(start.toInstant(), start.offset, end.toInstant(), end.offset, meta(id), blocks, type, sport?.name)
                }
            }
        }

    /** Under which name one of the [measured] goes. */
    fun id(row: ExternalRow): String = "${row.kind}-${row.uid}"

    /**
     * What the person's own scale or monitor measured of one kind, or the person typed. Its other numbers and the monitor's warnings have no place there. A device whose clock is
     * ahead tells of hours yet to come, which Health Connect refuses: those wait until it is [now] that late.
     */
    fun measured(rows: List<ExternalRow>, now: Long, meta: (String) -> Metadata): List<Made> = rows.map { row ->
        val id = id(row)
        Made(id, row.start, listOf(row.start, row.tz, row.value, row.value2).hashCode()) {
            val at = Instant.ofEpochSecond(row.start)
            val zone = row.tz?.let(::offsetOf)
            if (row.start > now) null else when (row.kind) {
                "weight" -> WeightRecord(at, zone, Mass.kilograms(row.value), meta(id))
                "height" -> HeightRecord(at, zone, Length.meters(row.value / 100), meta(id))
                "body_fat" -> BodyFatRecord(at, zone, Percentage(row.value), meta(id))
                "bmr" -> BasalMetabolicRateRecord(at, zone, Power.kilocaloriesPerDay(row.value), meta(id))
                "pressure" -> BloodPressureRecord(at, zone, meta(id), Pressure.millimetersOfMercury(row.value), Pressure.millimetersOfMercury(row.value2 ?: 0.0))
                else -> error(row.kind)
            }
        }
    }

    /** A noted set with its place in its exercise, which counts those that aren't sent. */
    data class NotedSet(val exercise: String, val index: Int, val set: StrengthLog.Entry)

    /** Every set of [sessions], to find those of a workout without going through years of them for each one. */
    class NotedSets(sessions: List<StrengthLog.Session>) {
        private val byTime = sessions.flatMap(::sets).withIndex().sortedBy { it.value.set.at }

        /** The sets noted during [w], or just after it was ended on the band, in the order they are written down in, which [noted] counts. Guessed times are left out. */
        fun during(w: HealthStore.Workout): List<NotedSet> {
            val first = byTime.binarySearch { if (it.value.set.at <= w.start) -1 else 1 }.inv()
            return byTime.subList(first, byTime.size).takeWhile { it.value.set.at <= w.end + StrengthLog.AFTER_END_S }.sortedBy { it.index }.map { it.value }
        }
    }

    /** Those of [session] that can be sent: Health Connect asks when each was done, and of one written down once the session was over nobody knows. */
    fun sets(session: StrengthLog.Session): List<NotedSet> = if (session.estimated) emptyList() else {
        session.exercises.flatMap { e -> e.sets.mapIndexed { i, s -> NotedSet(e.name, i, s) } }.filter { it.set.timed }
    }

    fun withoutLoads(session: StrengthLog.Session): StrengthLog.Session =
        session.copy(exercises = session.exercises.map { e -> e.copy(sets = e.sets.map { it.copy(kg = null) }) })

    /**
     * Sets as segments of a session from [start] to [end]. The phone only knows when a set was noted, so a segment
     * is the time since the set before, rest included, and at most [LONGEST_SET_S].
     */
    fun segments(start: Long, end: Long, exerciseType: Int, sets: List<NotedSet>): List<ExerciseSegment> {
        var from = start
        return sets.sortedBy { it.set.at }.mapNotNull { s ->
            val until = minOf(s.set.at, end)
            val since = maxOf(from, until - LONGEST_SET_S)
            val type = segmentType(s.exercise)
            if (since >= until || !ExerciseSegment.isSegmentTypeCompatibleWithSessionType(type, exerciseType)) return@mapNotNull null
            from = until
            ExerciseSegment(
                Instant.ofEpochSecond(since), Instant.ofEpochSecond(until), type, s.set.reps.coerceAtLeast(0),
                weight = s.set.kg?.takeIf { it >= 0 }?.let(Mass::kilograms), setIndex = s.index,
            )
        }
    }

    /** The kilometres of the [route] of [w] as laps, none of them past its [end]. */
    fun laps(w: HealthStore.Workout, end: Long, route: List<HealthStore.Point>): List<ExerciseLap> {
        fun at(seconds: Double) = Instant.ofEpochMilli((seconds.coerceIn(w.start.toDouble(), end.toDouble()) * 1000).toLong())
        return w.way(route)?.kilometres().orEmpty().mapNotNull { m ->
            if (at(m.from) >= at(m.to)) null else ExerciseLap(at(m.from), at(m.to), Length.meters(m.metres))
        }
    }

    /** A strength session only the phone knows about: the band wasn't recording. Null with fewer than two timed sets. */
    fun strength(session: StrengthLog.Session, zone: ZoneId, meta: (String) -> Metadata): Made? {
        val sets = sets(session)
        val until = sets.maxOfOrNull { it.set.at } ?: return null
        if (sets.size < 2 || until - session.start !in 60..LONGEST_SESSION_S) return null
        val type = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        val id = "strength-${session.start}"
        val start = Instant.ofEpochSecond(session.start)
        val end = Instant.ofEpochSecond(until)
        val segments = segments(session.start, until, type, sets)
        return Made(id, session.start, noted(sets), until) {
            ExerciseSessionRecord(start, zone.rules.getOffset(start), end, zone.rules.getOffset(end), meta(id), type, segments = segments)
        }
    }

    /**
     * What the user's notes add to a workout, as one number to tell whether they changed. Without a [rating] it is the one of the versions that had none.
     * Each set counts by what is sent of it, written out here, so that what the app learns to keep of a set besides doesn't send years of workouts again.
     */
    fun noted(sets: List<NotedSet>, plan: String? = null, rating: Int? = null): Int {
        val each = sets.map { (exercise, index, set) ->
            val of = listOf(set.kg, set.at, set.estimated, set.warmUp, set.wrist).fold(set.reps) { all, one -> 31 * all + one.hashCode() }
            31 * (31 * exercise.hashCode() + index) + of
        }
        return (if (rating == null) listOf(each, plan) else listOf(each, plan, rating)).hashCode()
    }

    /**
     * Health Connect's name for an exercise the user typed in Portuguese or English; weight lifting when none fits.
     * The first match wins, so the more specific ones come first.
     */
    fun segmentType(name: String): Int {
        val plain = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD).replace(MARKS, "")
        return NAMES.firstOrNull { (words, _) -> words.any { it in plain } }?.second ?: ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING
    }

    private fun offsetOf(seconds: Int): ZoneOffset = ZoneOffset.ofTotalSeconds(seconds.coerceIn(-18 * 3600, 18 * 3600))

    private val MARKS = Regex("\\p{M}+")

    private val NAMES: List<Pair<List<String>, Int>> = listOf(
        listOf("levantamento terra", "deadlift", "stiff") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_DEADLIFT,
        listOf("leg press") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_PRESS,
        listOf("cadeira extensora", "leg extension") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_EXTENSION,
        listOf("flexora", "leg curl") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_CURL,
        listOf("elevacao de perna", "leg raise") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_RAISE,
        listOf("elevacao pelvica", "hip thrust") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_HIP_THRUST,
        listOf("elevacao lateral", "lateral raise") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LATERAL_RAISE,
        listOf("elevacao frontal", "front raise") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_FRONT_RAISE,
        listOf("agachamento", "squat") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT,
        listOf("afundo", "avanco", "lunge") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LUNGE,
        listOf("supino", "bench press") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS,
        listOf("desenvolvimento", "shoulder press") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_SHOULDER_PRESS,
        listOf("puxada", "pulldown", "pull down", "pull-down") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LAT_PULL_DOWN,
        listOf("barra fixa", "pull up", "pull-up", "chin up", "chin-up") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_PULL_UP,
        listOf("rosca", "biceps", "arm curl") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_ARM_CURL,
        listOf("prancha", "plank") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK,
        listOf("abdominal", "crunch") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_CRUNCH,
        listOf("burpee") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_BURPEE,
        listOf("kettlebell swing") to ExerciseSegment.EXERCISE_SEGMENT_TYPE_KETTLEBELL_SWING,
    )

    private const val LONGEST_SET_S = 180L
    private const val LONGEST_SESSION_S = 6 * 3600L
}
