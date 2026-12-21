package club.touchtech.openmemeband.protocol.activity

public data class SourcedSleepSeries(val file: ActivityFileId, val series: SleepReadingSeries)
public data class SourcedSleepReadings(val heartRate: SourcedSleepSeries?, val oxygen: SourcedSleepSeries?) {
    public val readings: SleepReadings get() = SleepReadings(heartRate?.series, oxygen?.series)
}

/** Select each metric independently; do not merge or silently duplicate overlapping files. */
public object SleepReadingSources {
    public fun select(candidates: List<Pair<ActivityFileId, SleepReadings>>, start: Long, end: Long): SourcedSleepReadings {
        fun choose(series: (SleepReadings) -> SleepReadingSeries?): SourcedSleepSeries? {
            if (end <= start) return null
            return candidates.mapNotNull { (file, readings) ->
                val value = series(readings) ?: return@mapNotNull null
                if (value.intervalSeconds <= 0) return@mapNotNull null
                val points = value.samples.filter { it.time in start until end }.distinctBy { it.time }
                if (points.isEmpty()) return@mapNotNull null
                SourcedSleepSeries(file, value.copy(samples = points.sortedBy { it.time }))
            }.maxWithOrNull(compareBy<SourcedSleepSeries>({ item ->
                val interval = item.series.intervalSeconds
                val occupied = item.series.samples.map { (it.time - start) / interval }.distinct().size
                val slots = (end - start - 1) / interval + 1
                occupied.toDouble() / slots
            }, { it.series.samples.size }, { it.file.timestamp }, { it.file.version }, { it.file.key() }))
        }
        return SourcedSleepReadings(choose { it.heartRate }, choose { it.oxygen })
    }
}
