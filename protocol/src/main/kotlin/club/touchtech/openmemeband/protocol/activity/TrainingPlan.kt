package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/** Planned training sessions and how they compare with what was recorded (ideas 059 and 060). */
public object TrainingPlan {
    public enum class Status {
        /** Still open: it counts as done as soon as a matching workout is recorded. */
        OPEN,

        /** The user marked it done, with or without a recorded workout. */
        DONE,
        SKIPPED,
    }

    public data class Session(
        public val id: String,
        /** `LocalDate.toEpochDay()` of the day it is planned for. */
        public val day: Long,
        public val minuteOfDay: Int?,
        public val sport: Int,
        public val minutes: Int?,
        public val distanceM: Int?,
        public val note: String = "",
        public val status: Status = Status.OPEN,
        /** Start of the workout the user picked for it. */
        public val workout: Long? = null,
    )

    /** A recorded workout, with the local day and minute it started. */
    public data class Recorded(
        public val start: Long,
        public val day: Long,
        public val minuteOfDay: Int,
        public val sport: Int,
        public val seconds: Int,
        public val distanceM: Int?,
    )

    /** What the user aims for each week; null means no goal. */
    public data class Goals(public val weeklyMinutes: Int? = null, public val restDays: Int? = null)

    /**
     * Which recorded workout belongs to each session, by session id. The user's own choice comes first; an
     * open session then takes a workout of the same sport on the same day, the nearest in time. A workout
     * is never used twice, and a skipped session gets none.
     */
    public fun match(sessions: List<Session>, recorded: List<Recorded>): Map<String, Recorded> {
        val out = LinkedHashMap<String, Recorded>()
        val free = recorded.associateBy { it.start }.toMutableMap()
        sessions.filter { it.status != Status.SKIPPED }.forEach { s -> s.workout?.let { free.remove(it) }?.let { out[s.id] = it } }
        sessions.filter { it.status == Status.OPEN && it.workout == null }.sortedWith(compareBy({ it.day }, { it.minuteOfDay ?: -1 })).forEach { s ->
            val candidates = free.values.filter { it.day == s.day && it.sport == s.sport }
            val at = s.minuteOfDay
            val best = if (at == null) candidates.minByOrNull { it.start } else candidates.minByOrNull { abs(it.minuteOfDay - at) }
            if (best != null) {
                free.remove(best.start)
                out[s.id] = best
            }
        }
        return out
    }

    /** One week, Monday first: what was planned and what was recorded. */
    public data class Week(
        public val monday: Long,
        public val plannedMinutes: Int,
        public val recordedMinutes: Int,
        public val workouts: Int,
        /** Days up to today without a recorded workout. */
        public val restDays: Int,
        /** Mean recorded minutes of the [PAST_WEEKS] weeks before, or null when the history doesn't reach that far. */
        public val usualMinutes: Int?,
    )

    public const val PAST_WEEKS: Int = 4

    /** The Monday of the week [day] is in. Epoch day 0 was a Thursday. */
    public fun mondayOf(day: Long): Long = day - Math.floorMod(day + 3, 7L)

    public fun week(monday: Long, today: Long, sessions: List<Session>, recorded: List<Recorded>): Week {
        fun minutes(from: Long) = recorded.filter { it.day in from..from + 6 }.sumOf { it.seconds } / 60
        val inWeek = recorded.filter { it.day in monday..monday + 6 }
        val trained = inWeek.map { it.day }.toSet()
        val since = recorded.minOfOrNull { it.day }
        return Week(
            monday = monday,
            plannedMinutes = sessions.filter { it.day in monday..monday + 6 && it.status != Status.SKIPPED }.sumOf { it.minutes ?: 0 },
            recordedMinutes = minutes(monday),
            workouts = inWeek.size,
            restDays = (monday..minOf(monday + 6, today)).count { it !in trained },
            usualMinutes = if (since != null && since <= monday - 7 * PAST_WEEKS + 6) {
                (1..PAST_WEEKS).sumOf { minutes(monday - 7L * it) } / PAST_WEEKS
            } else {
                null
            },
        )
    }

    /** [session] on the same weekday for [weeks] weeks, itself included; [newId] names each one. */
    public fun repeated(session: Session, weeks: Int, newId: () -> String): List<Session> =
        List(weeks.coerceIn(1, 26)) { i -> session.copy(id = if (i == 0) session.id else newId(), day = session.day + 7L * i) }
}
