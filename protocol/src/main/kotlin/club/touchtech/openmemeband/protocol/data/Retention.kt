package club.touchtech.openmemeband.protocol.data

import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Rules for how long the phone keeps what it can do without. Everything is kept unless the user sets a period. */
public object Retention {
    public enum class Kind { DIAGNOSTICS, ASSISTANT, EXPORTS, RAW_FILES }

    /** The periods offered, in days; 0 keeps everything. Raw files start higher: re-reading needs them. */
    public fun options(kind: Kind): List<Int> = if (kind == Kind.RAW_FILES) listOf(0, 180, 365, 730) else listOf(0, 7, 30, 90)

    /** The period to apply for a stored value; anything that isn't on offer keeps everything. */
    public fun days(kind: Kind, stored: Int): Int = stored.takeIf { it in options(kind) } ?: 0

    /** The oldest moment kept, in ms, or null to keep everything. */
    public fun cutoff(days: Int, now: Long): Long? = if (days <= 0) null else now - days * 86_400_000L

    /**
     * [log] without the lines dated before [oldest]. A line without a date belongs to the dated line above
     * it (a stack trace); undated lines at the top are kept, since their age isn't known.
     */
    public fun pruneLog(log: String, oldest: LocalDate): String {
        var keep = true
        return log.lineSequence().filter { line ->
            dateOf(line)?.let { keep = it >= oldest }
            keep
        }.joinToString("\n")
    }

    private fun dateOf(line: String): LocalDate? {
        if (line.length < 11 || line[4] != '-' || line[10] != ' ') return null
        return try {
            LocalDate.parse(line.substring(0, 10))
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
