package club.touchtech.openmemeband.protocol.sound

import club.touchtech.openmemeband.protocol.data.Span

/** A sound of the night from [start] to [end], in Unix milliseconds. At its loudest it was [over] dB above the quiet of the room. */
public data class NightSound(val kind: SoundKind, val start: Long, val end: Long, val over: Int, val source: NoiseSource? = null)

/** A time of snoring, from the start of the first of its [snores] to the end of the last, in Unix milliseconds, the loudest [over] dB above the quiet. */
public data class SnoringStretch(val start: Long, val end: Long, val snores: Int, val over: Int)

/** For how long the microphone [heard] in some hours of a night, and how much of that was snoring, both in milliseconds. */
public data class SnoredIn(val heard: Long, val snored: Long)

/**
 * What was heard in [minutes] one after the other, the oldest first: of a night, or of a part of it. The minutes are told one by one, so here a sound that
 * went on over the end of one is a single one again. With [hours] (Unix seconds), as those of the sleep, only what was heard in them counts, and a sound
 * belongs to where its middle is.
 */
public class SoundNight(private val minutes: List<HeardMinute>, private val hours: Span? = null) {
    /** Every sound, by when it began. */
    public val sounds: List<NightSound> = SoundKind.entries.flatMap(::whole)
        .filter { sound -> hours == null || (sound.start + sound.end) / 2 in hours.start * 1000 until hours.end * 1000 }.sortedBy { it.start }

    public val snores: List<NightSound> = of(SoundKind.SNORE)
    public val coughs: List<NightSound> = of(SoundKind.COUGH)
    public val voices: List<NightSound> = of(SoundKind.VOICE)

    /** The noises that are loud, or whose source is known. The others are what any room creaks and rustles, and tell nobody anything. */
    public val noises: List<NightSound> = of(SoundKind.NOISE).filter { it.source != null || it.over >= LOUD_DB }

    /**
     * The times of snoring. Whoever snores does it at almost each breath, so a snore goes with the one before it when no more than [APART_MS] went by
     * between them: a breath or two without. One or two snores by themselves are none.
     */
    public val snoring: List<SnoringStretch> = buildList<SnoringStretch> {
        for (snore in snores) {
            val last = lastOrNull()
            if (last != null && snore.start - last.end <= APART_MS) {
                set(lastIndex, SnoringStretch(last.start, maxOf(last.end, snore.end), last.snores + 1, maxOf(last.over, snore.over)))
            } else {
                add(SnoringStretch(snore.start, snore.end, 1, snore.over))
            }
        }
    }.filter { it.snores >= FEWEST }

    /** For how long the microphone heard anything at all, in milliseconds. */
    public val heard: Long = minutes.sumOf { heardIn(it, listOf(ALWAYS)) }

    /** How long the snoring went on, in milliseconds. */
    public val snored: Long = snoring.sumOf { it.end - it.start }

    /** The same of no more than [spans] of these hours (Unix seconds), none of which overlaps another: of one stage of the sleep, or while a mask was on. */
    public fun during(spans: List<Span>): SnoredIn = SnoredIn(
        minutes.sumOf { heardIn(it, spans) },
        snoring.sumOf { stretch -> spans.sumOf { shared(stretch.start, stretch.end, it.start * 1000, it.end * 1000) } },
    )

    /** For how long [minute] was heard in [spans] and in the [hours]. Nobody knows which of its seconds weren't, so each part of it has its share of them. */
    private fun heardIn(minute: HeardMinute, spans: List<Span>): Long = spans.sumOf { span ->
        val from = maxOf(span.start, hours?.start ?: span.start)
        val to = minOf(span.end, hours?.end ?: span.end)
        shared(minute.at, minute.at + HeardMinute.SECONDS, from, to) * 1000 * minute.heard / HeardMinute.QUARTERS
    }

    /** Whether the microphone gave sound for most of the minute that [time] (Unix seconds) falls in. */
    internal fun hears(time: Long): Boolean = minutes.any { time - it.at in 0 until HeardMinute.SECONDS && it.heard * 2 >= HeardMinute.QUARTERS }

    private fun shared(start: Long, end: Long, from: Long, to: Long) = (minOf(end, to) - maxOf(start, from)).coerceAtLeast(0)

    private fun of(kind: SoundKind) = sounds.filter { it.kind == kind }

    private fun whole(kind: SoundKind): List<NightSound> {
        val whole = mutableListOf<NightSound>()
        for (minute in minutes) for (sound in minute.sounds) {
            if (sound.kind != kind) continue
            val start = minute.at * 1000 + sound.cell * CELL_MS - CELL_MS / 2
            val end = start + sound.cells * CELL_MS
            val last = whole.lastOrNull()
            // Within a minute what belongs together is already one. Here only what the end of a minute cut in two is joined.
            if (last != null && last.end < minute.at * 1000 && start - last.end <= joined(kind) && same(last.source, sound.source)) {
                whole[whole.lastIndex] = NightSound(kind, last.start, end, maxOf(last.over, sound.over), last.source ?: sound.source)
            } else {
                whole += NightSound(kind, start, end, sound.over, sound.source)
            }
        }
        return whole
    }

    private fun same(before: NoiseSource?, now: NoiseSource?) = before == null || now == null || before == now

    /** The longest hole in a sound of this kind, as [SoundRuns] has it, and the sixth of a second at the end of a minute that nobody looks at. */
    private fun joined(kind: SoundKind) = SoundRuns.gap(kind) * CELL_MS + CELL_MS / 2

    internal companion object {
        /** From one moment of a minute to the next. */
        const val CELL_MS: Long = 320
        const val APART_MS: Long = 12_000
        const val FEWEST: Int = 3

        /** From here on a noise without a name counts. Half of those heard over sleepers in a hospital were louder than 19 dB over the quiet, a quarter under 11. */
        const val LOUD_DB: Int = 15

        private val ALWAYS = Span(Long.MIN_VALUE / 2, Long.MAX_VALUE / 2)
    }
}
