package club.touchtech.openmemeband.ui.alerts

import club.touchtech.openmemeband.protocol.features.Vibration
import club.touchtech.openmemeband.protocol.features.VibrationSegment
import club.touchtech.openmemeband.protocol.features.VibrationStrength

/**
 * A rhythm being made: stretches held on the pad or added with the buttons. Each change gives a new
 * draft. Times are in milliseconds, from any clock that only goes forward.
 */
internal data class RhythmDraft(
    val segments: List<VibrationSegment> = emptyList(),
    private val hold: Hold? = null,
    /** When the last hold ended; null when the last stretch came from a button. */
    private val endedAt: Long? = null,
) {
    /** A finger down since [since]; [gap] is the pause that comes before it. */
    internal data class Hold(val strength: VibrationStrength, val since: Long, val gap: Int)

    /** The strength being held now. */
    val held: VibrationStrength? get() = hold?.strength
    val totalMs: Int get() = segments.sumOf { it.ms }
    private val room: Int get() = Vibration.MAX_TOTAL_MS - totalMs

    /** No room for another stretch and the pause before it. */
    val full: Boolean get() = room < 2 * STEP_MS || segments.size > Vibration.MAX_SEGMENTS - 2

    /** The finger went down on [strength], or slid to it, which goes on without a pause. */
    fun press(strength: VibrationStrength, at: Long): RhythmDraft {
        if (hold?.strength == strength) return this
        val so = release(at)
        if (so.full) return so
        val gap = when {
            hold != null || so.segments.lastOrNull()?.strength == null -> 0
            endedAt == null -> GAP_MS
            else -> snap(at - endedAt).coerceAtMost(MAX_PAUSE_MS)
        }
        return so.copy(hold = Hold(strength, at, gap))
    }

    fun release(at: Long): RhythmDraft = if (hold == null) this else RhythmDraft(at(at), endedAt = at)

    /** What there is at [now], with the stretch being held. */
    fun at(now: Long): List<VibrationSegment> {
        val h = hold ?: return segments
        val gap = h.gap.coerceAtMost(room - STEP_MS)
        val ms = snap(now - h.since).coerceAtMost(minOf(Vibration.MAX_SEGMENT_MS, room - gap))
        return segments + listOfNotNull(VibrationSegment(gap, null).takeIf { gap > 0 }) + VibrationSegment(ms, h.strength)
    }

    /** Adds a stretch of [ms], or a pause when [strength] is null, for whoever would rather not time it by hand. */
    fun add(ms: Int, strength: VibrationStrength?): RhythmDraft {
        val last = segments.lastOrNull()
        val next = when {
            strength != null && last?.strength != null -> segments + VibrationSegment(GAP_MS, null) + VibrationSegment(ms, strength)
            strength != null -> segments + VibrationSegment(ms, strength)
            last == null -> return this
            last.strength == null -> segments.dropLast(1) + VibrationSegment((last.ms + ms).coerceAtMost(Vibration.MAX_SEGMENT_MS), null)
            else -> segments + VibrationSegment(ms, null)
        }
        return if (next.size <= Vibration.MAX_SEGMENTS && next.sumOf { it.ms } <= Vibration.MAX_TOTAL_MS) RhythmDraft(next) else this
    }

    /** Takes back the last stretch with the pause before it, or the pause alone when the rhythm ends in one. */
    fun withoutLast(): RhythmDraft {
        val rest = segments.dropLast(1)
        return RhythmDraft(if (segments.lastOrNull()?.strength == null) rest else rest.dropLastWhile { it.strength == null })
    }

    /** Pairs of milliseconds and strength, -1 for a pause; a hold under way is left out. */
    fun toNumbers(): List<Int> = segments.flatMap { listOf(it.ms, it.strength?.ordinal ?: -1) }

    companion object {
        /** Finer than this can't be felt, and a finger isn't that exact. */
        private const val STEP_MS = 50

        /** Between two stretches from the buttons. */
        private const val GAP_MS = 150

        /** A longer wait between two holds is someone thinking, not a pause. */
        private const val MAX_PAUSE_MS = 2_000

        fun of(numbers: List<Int>) = RhythmDraft(numbers.chunked(2) { (ms, strength) -> VibrationSegment(ms, VibrationStrength.entries.getOrNull(strength)) })

        private fun snap(ms: Long): Int = ((ms + STEP_MS / 2) / STEP_MS * STEP_MS).coerceIn(STEP_MS.toLong(), Int.MAX_VALUE.toLong()).toInt()
    }
}
