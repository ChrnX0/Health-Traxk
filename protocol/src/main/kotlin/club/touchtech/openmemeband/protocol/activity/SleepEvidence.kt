package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt

/** Describes the coverage of recorded data without assigning values to gaps. */
public data class SleepEvidence(
    val sessionSeconds: Long,
    val stagedSeconds: Long,
    val unstagedSeconds: Long,
    val awakenings: Int,
    val outOfBed: Int,
    val heartRate: ReadingEvidence?,
    val oxygen: ReadingEvidence?,
    val heartRateByStage: List<StageHeartRate>,
) {
    public data class ReadingEvidence(
        val count: Int,
        val occupiedSlots: Int,
        val expectedSlots: Long,
        val intervalSeconds: Int,
    ) {
        public val percent: Int get() = (100.0 * occupiedSlots / expectedSlots).roundToInt()
    }

    public data class StageHeartRate(val stage: SleepStage, val medianBpm: Double, val samples: Int)

    public val stagedPercent: Int get() = percent(stagedSeconds)

    private fun percent(seconds: Long): Int =
        if (sessionSeconds <= 0L) 0 else (100.0 * seconds / sessionSeconds).roundToInt()

    public companion object {
        private val SLEEP_STAGES = setOf(SleepStage.DEEP, SleepStage.LIGHT, SleepStage.REM)

        public fun of(start: Long, end: Long, stages: List<SleepSegment>, readings: SleepReadings?): SleepEvidence {
            val duration = (end - start).coerceAtLeast(0)
            var cursor = start
            val defined = buildList {
                for (segment in stages.sortedBy { it.start }) {
                    val from = maxOf(start, cursor, segment.start)
                    val to = minOf(end, segment.end)
                    if (to <= from) continue
                    add(SleepSegment(from, to, segment.stage))
                    cursor = to
                }
            }
            val stageSeconds = defined.sumOf { it.end - it.start }
            val distinct = defined.fold(mutableListOf<SleepSegment>()) { merged, segment ->
                val last = merged.lastOrNull()
                if (last != null && last.end == segment.start && last.stage == segment.stage) {
                    merged[merged.lastIndex] = last.copy(end = segment.end)
                } else {
                    merged.add(segment)
                }
                merged
            }
            return SleepEvidence(
                duration, stageSeconds, duration - stageSeconds,
                distinct.count { it.stage == SleepStage.AWAKE },
                distinct.count { it.stage == SleepStage.OUT_OF_BED },
                readings?.heartRate?.coverage(start, end),
                readings?.oxygen?.coverage(start, end),
                readings?.heartRate?.let { heartRateByStage(start, end, distinct, it) }.orEmpty(),
            )
        }

        private fun SleepReadingSeries.coverage(start: Long, end: Long): ReadingEvidence? {
            if (intervalSeconds <= 0 || end <= start) return null
            val duration = end - start
            val slots = (duration - 1) / intervalSeconds + 1
            val observed = samples.asSequence().filter { it.time in start until end }.distinctBy { it.time }.toList()
            return ReadingEvidence(
                observed.size,
                observed.distinctBy { (it.time - start) / intervalSeconds }.size,
                slots, intervalSeconds,
            )
        }

        private fun heartRateByStage(
            start: Long, end: Long, stages: List<SleepSegment>, series: SleepReadingSeries,
        ): List<StageHeartRate> {
            val valuesByStage = mutableMapOf<SleepStage, MutableList<Int>>()
            var stageIndex = 0
            val samples = series.samples.asSequence().filter { it.time in start until end }.sortedBy { it.time }.distinctBy { it.time }
            for (sample in samples) {
                while (stages.getOrNull(stageIndex)?.let { sample.time >= it.end } == true) stageIndex++
                val segment = stages.getOrNull(stageIndex) ?: break
                if (sample.time < segment.start || segment.stage !in SLEEP_STAGES) continue
                valuesByStage.getOrPut(segment.stage, ::mutableListOf).add(sample.value)
            }
            return SLEEP_STAGES.mapNotNull { stage ->
                val values = valuesByStage[stage]?.sorted() ?: return@mapNotNull null
                val middle = values.lastIndex / 2
                val median = (values[middle] + values[values.size / 2]) / 2.0
                StageHeartRate(stage, median, values.size)
            }
        }
    }
}
