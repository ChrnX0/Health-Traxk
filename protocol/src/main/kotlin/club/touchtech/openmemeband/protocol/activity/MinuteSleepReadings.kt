package club.touchtech.openmemeband.protocol.activity

/** The night's readings taken from the all-day minutes, for a night whose sleep file has none or only a few. */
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

    /**
     * The sleep file's readings, unless they cover less than half as much of the night as the [minutes] do.
     * Compared in stretches of ten minutes, so a denser series doesn't win just by measuring more often.
     */
    public fun fuller(file: SleepReadingSeries?, minutes: SleepReadingSeries?, start: Long, end: Long): SleepReadingSeries? {
        if (file == null || minutes == null) return file ?: minutes
        fun covered(series: SleepReadingSeries) =
            series.samples.filter { it.time in start until end }.map { (it.time - start) / STRETCH_S }.distinct().size
        return if (covered(file) * 2 < covered(minutes)) minutes else file
    }

    private const val STRETCH_S = 600L
}
