package club.touchtech.openmemeband.protocol.activity

/**
 * Computes median heart rate per sleep stage where stage intervals and timestamped HR samples overlap.
 * Idea 031: Frequency by sleep stage with explicit sample count provenance.
 */
public object SleepStageHeartRate {
    public data class StageSpan(val start: Long, val end: Long, val stage: SleepStage)

    public data class StageStat(
        val stage: SleepStage,
        val medianBpm: Int,
        val sampleCount: Int,
    )

    public fun compute(
        stages: List<StageSpan>,
        heartRateSamples: List<SleepReading>,
    ): List<StageStat> {
        if (stages.isEmpty() || heartRateSamples.isEmpty()) return emptyList()
        val buckets = linkedMapOf<SleepStage, MutableList<Int>>()
        val orderedStages = stages.sortedBy { it.start }
        for (sample in heartRateSamples) {
            if (sample.value <= 0) continue
            val match = orderedStages.firstOrNull { sample.time >= it.start && sample.time < it.end } ?: continue
            buckets.getOrPut(match.stage) { mutableListOf() }.add(sample.value)
        }
        val displayOrder = listOf(SleepStage.DEEP, SleepStage.LIGHT, SleepStage.REM, SleepStage.AWAKE, SleepStage.SLEEPING)
        return displayOrder.mapNotNull { stage ->
            val values = buckets[stage]?.takeIf { it.isNotEmpty() }?.sorted() ?: return@mapNotNull null
            val mid = values.size / 2
            val median = if (values.size % 2 == 0) (values[mid - 1] + values[mid]) / 2 else values[mid]
            StageStat(stage = stage, medianBpm = median, sampleCount = values.size)
        }
    }
}
