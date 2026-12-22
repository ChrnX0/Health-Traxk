package club.touchtech.openmemeband.protocol.activity

/** The night's readings taken from the all-day minutes, for a night with no sleep file to read them from. */
public object MinuteSleepReadings {
    /**
     * [values] as (Unix s, value) inside [start] until [end]; null when none. The interval is the usual
     * distance between them, since the band may measure every minute or every ten.
     */
    public fun series(values: List<Pair<Long, Int?>>, start: Long, end: Long): SleepReadingSeries? {
        val samples = values.mapNotNull { (time, value) -> value?.takeIf { it > 0 && time in start until end }?.let { SleepReading(time, it) } }
            .distinctBy { it.time }.sortedBy { it.time }
        if (samples.isEmpty()) return null
        val gaps = samples.zipWithNext { a, b -> (b.time - a.time).toInt() }.sorted()
        return SleepReadingSeries((gaps.getOrNull(gaps.size / 2) ?: 60).coerceIn(60, 3_600), samples)
    }
}
