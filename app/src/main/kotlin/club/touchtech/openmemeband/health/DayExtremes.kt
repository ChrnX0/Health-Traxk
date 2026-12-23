package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.Extreme

/** The highest and the lowest of a day, from its readings and from the band's own summary of it. Null where neither has one. */
data class DayExtremes(
    val highestHr: Extreme? = null,
    val lowestHr: Extreme? = null,
    val lowestSpo2: Extreme? = null,
    val highestStress: Extreme? = null,
    val lowestStress: Extreme? = null,
) {
    companion object {
        /** Each reading is a second of the day, which began at [start] and has [daySeconds], and a value. */
        fun of(
            heart: List<Pair<Int, Int>>, oxygen: List<Pair<Int, Int>>, stress: List<Pair<Int, Int>>,
            summary: HealthStore.Summary?, start: Long, daySeconds: Int,
        ): DayExtremes {
            fun said(value: Int?, time: Long?) = value?.let { v -> Extreme(v, time?.minus(start)?.takeIf { it in 0 until daySeconds }?.toInt()) }
            return DayExtremes(
                highestHr = Extreme.highest(heart, said(summary?.maxHr, summary?.maxHrTime)),
                lowestHr = Extreme.lowest(heart, said(summary?.minHr, summary?.minHrTime)),
                lowestSpo2 = Extreme.lowest(oxygen, said(summary?.minSpo2, summary?.minSpo2Time)),
                highestStress = Extreme.highest(stress, said(summary?.maxStress, null)),
                lowestStress = Extreme.lowest(stress, said(summary?.minStress, null)),
            )
        }
    }
}
