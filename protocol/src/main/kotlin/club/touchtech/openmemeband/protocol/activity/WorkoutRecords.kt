package club.touchtech.openmemeband.protocol.activity

import kotlin.math.ln
import kotlin.math.pow

/** The furthest, the longest and the highest workout of each sport, and how each of these records went up. */
public object WorkoutRecords {
    /** A distance and a climb are in metres, a duration is in seconds. */
    public enum class Kind {
        DISTANCE,
        DURATION,
        CLIMB;

        /** [value] as the pages tell it, in tenths of a kilometre and in whole minutes: two that read the same are no better than each other. */
        internal fun told(value: Int): Int = when (this) {
            DISTANCE -> (value + 50) / 100
            DURATION -> value / 60
            CLIMB -> value
        }
    }

    /** One workout, with the numbers its page shows. What nobody measured, or what says nothing about the [sport], is null. */
    public data class Entry(
        val start: Long,
        val sport: Int,
        val seconds: Int,
        val metres: Int?,
        val climbed: Int?,
        val onFoot: Boolean,
    )

    /** The [records] of the sport with this [code], over all its [workouts]. */
    public data class Sport(val code: Int, val workouts: Int, val records: List<RecordProgress<Kind>>) {
        /** The records that the workout begun at [start] took. */
        public fun takenBy(start: Long): List<RecordTaken<Kind>> = records.mapNotNull { it.takenBy(start) }
    }

    /** The records of each sport. The one done most comes first, and of two done as often the one done last. */
    public fun of(entries: List<Entry>): List<Sport> = entries.groupBy { it.sport }.toList()
        .sortedWith(compareByDescending<Pair<Int, List<Entry>>> { (_, of) -> of.size }.thenByDescending { (_, of) -> of.maxOf { it.start } })
        .map { (code, of) ->
            val inOrder = of.sortedBy { it.start }
            Sport(code, of.size, Kind.entries.mapNotNull { kind -> RecordProgress.of(kind, inOrder.mapNotNull { e -> measure(kind, e)?.let { RecordMark(it, e.start) } }, kind::told) })
        }

    private fun measure(kind: Kind, e: Entry): Int? = when (kind) {
        Kind.DURATION -> e.seconds
        Kind.DISTANCE -> e.metres
        Kind.CLIMB -> e.climbed
    }?.takeIf { possible(kind, it, e.seconds, e.onFoot) }

    /** Whether [value] is worth a place among the records of a workout of so many [seconds]: with more than anyone has ever done, it was measured wrong. */
    internal fun possible(kind: Kind, value: Int, seconds: Int, onFoot: Boolean): Boolean = kind.told(value) > 0 && when (kind) {
        Kind.DURATION -> true
        // The seconds are whole ones, so the last of them may not be over.
        Kind.DISTANCE -> seconds + 1 > quickest(value.toDouble(), onFoot)
        Kind.CLIMB -> value <= seconds * STEEPEST
    }

    /** The least seconds that anyone has needed for [metres]: with less, the distance was measured wrong. */
    internal fun quickest(metres: Double, onFoot: Boolean): Double {
        if (!onFoot) return metres / FASTEST
        val next = RUN.indexOfFirst { it.first >= metres }.let { if (it < 0) RUN.lastIndex else maxOf(it, 1) }
        val (shorter, itsTime) = RUN[next - 1]
        val (longer, time) = RUN[next]
        // Between two distances the record grows as a power of the distance.
        return itsTime * (metres / shorter).pow(ln(time / itsTime) / ln(longer / shorter))
    }

    /** Metres a second, on average over a whole workout, that nobody passes on wheels, on water or on snow. */
    private const val FASTEST = 20.0

    /** Metres climbed a second. The fastest that anyone climbed a kilometre is 27:21, which is 0.61. */
    private const val STEEPEST = 0.7

    /** The fastest that anyone had run each distance by December 2026: metres and seconds. */
    private val RUN = listOf(
        100.0 to 9.58, 200.0 to 19.19, 400.0 to 43.03, 800.0 to 100.91, 1_000.0 to 131.83, 1_500.0 to 206.0, 3_000.0 to 437.55, 5_000.0 to 755.36,
        10_000.0 to 1_571.0, 21_097.5 to 3_402.0, 42_195.0 to 7_170.0, 50_000.0 to 9_523.0, 100_000.0 to 21_560.0,
    )
}
