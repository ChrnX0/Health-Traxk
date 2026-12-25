package club.touchtech.openmemeband.protocol.activity

/** A [value], and when the workout that reached it began. */
public data class RecordMark(val value: Int, val start: Long)

/** The record of a [kind] with the ones before it, in the order they were set. The first of [marks] beat nothing: it is only where it began. */
public data class RecordProgress<K>(
    val kind: K,
    val marks: List<RecordMark>,
    /** How many workouts have this measure. */
    val measured: Int,
) {
    /** The one that nothing has beaten yet. */
    public val standing: RecordMark get() = marks.last()

    /** The one that [standing] beat. */
    public val before: RecordMark? get() = marks.getOrNull(marks.size - 2)

    /** What the workout begun at [start] took. The first of all took nothing, but holds it for as long as nothing beats it. */
    public fun takenBy(start: Long): RecordTaken<K>? {
        val at = marks.indexOfFirst { it.start == start }
        if (at < 0) return null
        return RecordTaken(kind, marks[at].value, marks.getOrNull(at - 1), marks.getOrNull(at + 1), measured).takeIf { it.before != null || it.next == null }
    }

    internal companion object {
        /** Over [values], from the oldest to the newest; null with none. Only one that reads higher than all before it, the way it is [told], is a record. */
        fun <K> of(kind: K, values: List<RecordMark>, told: (Int) -> Int): RecordProgress<K>? {
            val marks = mutableListOf<RecordMark>()
            values.forEach { if (marks.isEmpty() || told(it.value) > told(marks.last().value)) marks += it }
            return if (marks.isEmpty()) null else RecordProgress(kind, marks, values.size)
        }
    }
}

/** A record of a workout: [value] beat the one [before], and held until the [next]. It is the best of [measured] workouts, or was. */
public data class RecordTaken<K>(val kind: K, val value: Int, val before: RecordMark?, val next: RecordMark?, val measured: Int)

/** When the last workout to beat one of these records began; null when none was ever beaten. */
public fun <K> List<RecordProgress<K>>.latest(): Long? = filter { it.before != null }.maxOfOrNull { it.standing.start }
