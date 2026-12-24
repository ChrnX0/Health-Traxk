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

    /** A [value] that no workout had reached, and when the one that did began. */
    public data class Mark(val value: Int, val start: Long)

    /** One record with the ones before it, in the order they were set. The first of [marks] beat nothing: it is only where it began. */
    public data class Progress(
        val kind: Kind,
        val marks: List<Mark>,
        /** How many workouts of the sport have this measure. */
        val measured: Int,
    ) {
        /** The one that nobody has beaten yet. */
        public val standing: Mark get() = marks.last()

        /** The one that [standing] beat. */
        public val before: Mark? get() = marks.getOrNull(marks.size - 2)
    }

    /** A record of a workout: [value] beat the one [before], and held until the [next]. It is the best of [measured] workouts, or was. */
    public data class Taken(val kind: Kind, val value: Int, val before: Mark?, val next: Mark?, val measured: Int)

    /** The [records] of the sport with this [code], over all its [workouts]. */
    public data class Sport(val code: Int, val workouts: Int, val records: List<Progress>) {
        /** The records that the workout begun at [start] took. The first workout of all took none, but holds each for as long as nobody beats it. */
        public fun takenBy(start: Long): List<Taken> = records.mapNotNull { r ->
            val at = r.marks.indexOfFirst { it.start == start }
            if (at < 0) return@mapNotNull null
            Taken(r.kind, r.marks[at].value, r.marks.getOrNull(at - 1), r.marks.getOrNull(at + 1), r.measured)
                .takeIf { it.before != null || it.next == null }
        }
    }

    /** When the last workout to beat a record began. */
    public fun latest(sports: List<Sport>): Long? = sports.flatMap { it.records }.filter { it.before != null }.maxOfOrNull { it.standing.start }

    /** The records of each sport. The one done most comes first, and of two done as often the one done last. */
    public fun of(entries: List<Entry>): List<Sport> = entries.groupBy { it.sport }.toList()
        .sortedWith(compareByDescending<Pair<Int, List<Entry>>> { (_, of) -> of.size }.thenByDescending { (_, of) -> of.maxOf { it.start } })
        .map { (code, of) ->
            val inOrder = of.sortedBy { it.start }
            Sport(code, of.size, Kind.entries.mapNotNull { progress(it, inOrder) })
        }

    private fun progress(kind: Kind, entries: List<Entry>): Progress? {
        val measured = entries.mapNotNull { e -> measure(kind, e)?.let { Mark(it, e.start) } }
        val marks = mutableListOf<Mark>()
        measured.forEach { if (marks.isEmpty() || kind.told(it.value) > kind.told(marks.last().value)) marks += it }
        return if (marks.isEmpty()) null else Progress(kind, marks, measured.size)
    }

    private fun measure(kind: Kind, e: Entry): Int? = when (kind) {
        Kind.DURATION -> e.seconds
        // The seconds are whole ones, so the last of them may not be over.
        Kind.DISTANCE -> e.metres?.takeIf { it > 0 && e.seconds + 1 > quickest(it, e.onFoot) }
        Kind.CLIMB -> e.climbed?.takeIf { it <= e.seconds * STEEPEST }
    }?.takeIf { kind.told(it) > 0 }

    /** The least seconds that anyone has needed for [metres]: with less, the distance was measured wrong. */
    private fun quickest(metres: Int, onFoot: Boolean): Double {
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
