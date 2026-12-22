package club.touchtech.openmemeband.protocol.activity

/**
 * A night's stages squeezed into a few letters, one per column, for the Traxk band app
 * (bandapp/README.md): a awake, r REM, l light, d deep, s asleep without a stage, - no reading.
 */
public object NightStrip {
    /** What the band draws at 4 px a column. */
    public const val COLUMNS: Int = 46

    /** Each column takes the stage that fills most of it, or a gap when most of it has no reading. */
    public fun of(start: Long, end: Long, stages: List<SleepSegment>, columns: Int = COLUMNS): String {
        if (end <= start || columns <= 0 || stages.isEmpty()) return ""
        val length = (end - start).toDouble() / columns
        return (0 until columns).joinToString("") { i ->
            val from = start + i * length
            val to = from + length
            val seconds = HashMap<Char, Double>()
            for (s in stages) {
                val overlap = minOf(s.end.toDouble(), to) - maxOf(s.start.toDouble(), from)
                if (overlap > 0) seconds.merge(letter(s.stage), overlap, Double::plus)
            }
            val best = seconds.maxByOrNull { it.value }
            if (best == null || seconds.values.sum() < length / 2) "-" else best.key.toString()
        }
    }

    private fun letter(stage: SleepStage): Char = when (stage) {
        SleepStage.AWAKE, SleepStage.OUT_OF_BED -> 'a'
        SleepStage.REM -> 'r'
        SleepStage.LIGHT -> 'l'
        SleepStage.DEEP -> 'd'
        SleepStage.SLEEPING -> 's'
    }
}
