package club.touchtech.openmemeband.protocol.activity

/**
 * How much a number deserves to be believed, in one scale for every metric: how much of the time it speaks
 * for was measured, and from how many readings. It judges the data, never the person: a bad night well
 * measured is [Grade.GOOD].
 *
 * The limits are choices of this app, not findings, and [SleepConfidence] keeps its own for sleep stages.
 */
public data class MetricQuality(
    public val grade: Grade,
    /** Readings, or nights, the number was made from. */
    public val used: Int,
    /** How much of the period was measured, 0–100. */
    public val coveragePercent: Int,
) {
    /** With [NOT_ENOUGH] the screen shows no number at all. */
    public enum class Grade { GOOD, FAIR, WEAK, NOT_ENOUGH }

    /** Whether the number may be shown. */
    public val usable: Boolean get() = grade != Grade.NOT_ENOUGH

    public companion object {
        public const val GOOD_FROM: Int = 80
        public const val FAIR_FROM: Int = 50
        public const val WEAK_FROM: Int = 20

        /** For a share of time measured. Fewer than [minimum] readings is never enough, however well spread. */
        public fun of(coveragePercent: Int, used: Int, minimum: Int = 1): MetricQuality {
            val percent = coveragePercent.coerceIn(0, 100)
            val grade = when {
                used < minimum || percent < WEAK_FROM -> Grade.NOT_ENOUGH
                percent >= GOOD_FROM -> Grade.GOOD
                percent >= FAIR_FROM -> Grade.FAIR
                else -> Grade.WEAK
            }
            return MetricQuality(grade, used, percent)
        }

        /** For a number made of whole days or nights: [known] out of the [wanted] it looks back on. */
        public fun ofDays(known: Int, wanted: Int, minimum: Int): MetricQuality =
            of(if (wanted <= 0) 0 else known * 100 / wanted, known, minimum)

        /**
         * For readings at [times] (Unix s) between [from] and [to]. The period is cut in stretches of
         * [stretchSeconds] and the ones with a reading count, so measuring more often than that adds nothing.
         * [open] is for a period that goes on, such as today: the stretch under way isn't missing before its first reading.
         */
        public fun ofReadings(times: List<Long>, from: Long, to: Long, stretchSeconds: Int = 600, minimum: Int = 3, open: Boolean = false): MetricQuality {
            require(stretchSeconds > 0)
            if (to <= from) return MetricQuality(Grade.NOT_ENOUGH, 0, 0)
            val inside = times.filter { it in from until to }.distinct()
            val covered = inside.map { (it - from) / stretchSeconds }.distinct()
            val over = (to - from) / stretchSeconds
            val stretches = if (open && over !in covered) over else (to - from - 1) / stretchSeconds + 1
            return of(if (stretches == 0L) 0 else (covered.size * 100 / stretches).toInt(), inside.size, minimum)
        }

        /** A number made from several others is as good as the weakest of them. Null for an empty list. */
        public fun weakest(parts: List<MetricQuality>): MetricQuality? = parts.maxByOrNull { it.grade }
    }
}
