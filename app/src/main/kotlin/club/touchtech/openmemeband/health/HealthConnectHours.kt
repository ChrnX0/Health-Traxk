package club.touchtech.openmemeband.health

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.SessionStretches
import club.touchtech.openmemeband.protocol.activity.WorkoutField
import club.touchtech.openmemeband.protocol.data.SessionOverlap
import club.touchtech.openmemeband.protocol.data.Span
import java.time.LocalDate
import kotlin.reflect.KClass

/**
 * What the band counted and the pulse it read in the hours from [from] to [to], both on the hour, as Health Connect gets them.
 *
 * Whoever asks there for a stretch of time is given of each record the part that its time inside is worth. So nothing runs over the
 * beginning or the end of a workout ([SessionStretches]), and another app finds for a workout what the workout's page says here.
 * Nothing runs over a whole hour either: any hours can be sent again, and held against what is there, by themselves.
 */
internal class HealthConnectHours(
    private val store: HealthStore,
    private val from: Long,
    private val to: Long,
    /** The starts of the workouts another app has. Null to cut at none. */
    leftOut: Set<Long>?,
) {
    val minutes: List<HealthStore.Minute> = store.minutes(from, to)

    /** Those of the days around too, which the calories are shared out by. What came from another app's file isn't the band's to report. */
    private val workouts = if (leftOut == null) emptyList() else {
        store.workoutsIn(from - DAY, to + DAY).filter { !it.fromFile && it.start !in leftOut && it.end > it.start }
    }

    /** Steps, distance and active calories. */
    val stretches: List<SessionStretches.Stretch> by lazy {
        val around = store.minutes(
            minOf(from - DAY, workouts.minOfOrNull { it.start - 59 } ?: from),
            maxOf(to + DAY, workouts.maxOfOrNull { it.end } ?: to),
        )
        val parts = SessionStretches.split(
            around.map { SessionStretches.Minute(it.time, it.steps, it.distance?.toDouble(), it.activeKcal?.toDouble()) },
            workouts.map { w ->
                val kcal = store.workoutFields(w.start)[WorkoutField.ACTIVE_KCAL]?.takeIf { it > 0 }
                SessionStretches.Session(w.start, w.end, w.steps, w.shownDistance()?.toDouble(), kcal)
            },
        )
        val shares = HashMap<Long, Double>()
        parts.filter { it.start in from until to }.map { part ->
            if (part.kcalTold) return@map part
            val tz = zone(part)
            val date = Math.floorDiv(part.start + tz, DAY)
            val midnight = date * DAY - tz
            val share = shares.getOrPut(midnight) {
                val shown = shownKcal(LocalDate.ofEpochDay(date), midnight) ?: return@getOrPut 1.0
                SessionStretches.kcalShare(shown.toDouble(), parts.filter { it.start in midnight until midnight + DAY })
            }
            part.copy(kcal = part.kcal * share)
        }
    }

    /** The pulse a workout came with, for each that has one. */
    val workoutPulse: Map<HealthStore.Workout, List<HealthStore.Sample>> by lazy {
        workouts.filter { it.start < to && it.end > from }
            .associateWith { w -> store.samples(w.start).filter { it.time in w.start until w.end && it.time in from until to && it.hr in PULSE } }
            .filterValues { it.isNotEmpty() }
    }

    /** The minutes with a pulse, but for those a workout tells of itself. */
    val minutePulse: List<HealthStore.Minute> by lazy {
        val told = workoutPulse.values.flatMapTo(HashSet()) { readings -> readings.map { it.time / 60 } }
        minutes.filter { m -> m.hr in PULSE && !(m.time / 60 in told && workoutPulse.keys.any { m.time in it.start until it.end }) }
    }

    /** The time zone the band was in, in seconds. */
    fun zone(part: SessionStretches.Stretch): Int = minuteFrom(part.start - 59)?.takeIf { it.time < part.end }?.tz
        ?: workouts.firstOrNull { it.start < part.end && it.end > part.start }?.tz ?: 0

    /**
     * Of what Health Connect has of these hours ([there]), what has no place there now that they are [made] like this: a quarter of an
     * hour from before a workout in it was known, or a part of a workout deleted since. What the app knows nothing of stays: after a
     * reinstall Health Connect can be the only place that still has it.
     */
    fun misplaced(there: List<Amount>, made: List<Amount>): List<Amount> {
        val names = made.mapTo(HashSet()) { it.id }
        val now = made.groupBy { it.type }
        return there.filter { old ->
            val known = minuteFrom(old.span.start - 59)?.let { it.time <= old.span.start } == true
            old.id !in names && (known || now[old.type].orEmpty().any { SessionOverlap.shared(it.span, old.span) > 0 })
        }
    }

    /** The first minute at or after [time]. */
    private fun minuteFrom(time: Long) = minutes.binarySearchBy(time) { it.time }.let { minutes.getOrNull(if (it < 0) -it - 1 else it) }

    private fun shownKcal(date: LocalDate, midnight: Long): Int? {
        val day = store.aggregate(midnight, midnight + DAY)
        // By its date, as every screen has it: the summary keeps the midnight of the place the band was set to.
        val summary = store.summary(date)
        return DailyTotals.resolve(day.steps, day.activeKcal, day.activeKcalFloor, summary?.toSummaryCounters()).activeKcal
    }

    /** A record of this app of what [HealthConnectHours] makes. */
    class Amount(val type: KClass<out Record>, val id: String, val span: Span) {
        companion object {
            /** The types, and what the names of our records of each begin with. */
            val NAMES: Map<KClass<out Record>, String> = mapOf(
                StepsRecord::class to "steps",
                DistanceRecord::class to "dist",
                ActiveCaloriesBurnedRecord::class to "kcal",
                HeartRateRecord::class to "hr",
            )

            /** Null for any other record, such as a pulse the user measured. */
            fun of(record: Record): Amount? {
                val (start, end) = when (record) {
                    is StepsRecord -> record.startTime to record.endTime
                    is DistanceRecord -> record.startTime to record.endTime
                    is ActiveCaloriesBurnedRecord -> record.startTime to record.endTime
                    is HeartRateRecord -> record.startTime to record.endTime
                    else -> return null
                }
                val id = record.metadata.clientRecordId?.takeIf { it.startsWith("health-traxk-${NAMES[record::class]}-") } ?: return null
                return Amount(record::class, id, Span(start.epochSecond, end.epochSecond))
            }
        }
    }

    private companion object {
        const val DAY = 86_400L
        val PULSE = 1..300
    }
}
