package club.touchtech.openmemeband.protocol.activity

public data class SleepStageMinutes(val deep: Int?, val light: Int?, val rem: Int?, val awake: Int?)
public data class SleepStageAverages(val deep: Int, val light: Int, val rem: Int, val awake: Int, val nights: Int) {
    public companion object {
        /** Compare stages only across the same complete, nonnegative nights. */
        public fun from(nights: List<SleepStageMinutes>): SleepStageAverages? {
            val complete = nights.filter { row ->
                listOf(row.deep, row.light, row.rem, row.awake).all { it != null && it >= 0 }
            }
            if (complete.isEmpty()) return null
            fun average(value: (SleepStageMinutes) -> Int?): Int =
                kotlin.math.round(complete.sumOf { value(it)!!.toLong() }.toDouble() / complete.size).toInt()
            return SleepStageAverages(average { it.deep }, average { it.light }, average { it.rem }, average { it.awake }, complete.size)
        }
    }
}
