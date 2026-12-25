package club.touchtech.openmemeband.protocol.activity

/** The minutes of each stage of a night, null where nothing tells them. */
public data class SleepStageMinutes(val deep: Int?, val light: Int?, val rem: Int?, val awake: Int?) {
    /** Asleep in all. Null unless every stage of it is known; none of one is fine. */
    public val asleep: Int?
        get() {
            val stages = listOf(deep, light, rem).map { it?.takeIf { minutes -> minutes >= 0 } ?: return null }
            return stages.sum().takeIf { it > 0 }
        }

    public fun of(stage: SleepStage): Int? = when (stage) {
        SleepStage.DEEP -> deep
        SleepStage.LIGHT -> light
        SleepStage.REM -> rem
        SleepStage.AWAKE -> awake
        else -> null
    }
}

public data class SleepStageAverages(val deep: Int, val light: Int, val rem: Int, val awake: Int, val nights: Int) {
    /** The average night. */
    public val each: SleepStageMinutes get() = SleepStageMinutes(deep, light, rem, awake)

    public companion object {
        /** Compare stages only across the same complete, nonnegative nights. */
        public fun from(nights: List<SleepStageMinutes>): SleepStageAverages? {
            val complete = nights.filter { row ->
                listOf(row.deep, row.light, row.rem, row.awake).all { it != null && it >= 0 }
            }
            if (complete.isEmpty()) return null
            fun average(value: (SleepStageMinutes) -> Int?): Int =
                Math.round(complete.sumOf { value(it)!!.toLong() }.toDouble() / complete.size).toInt()
            return SleepStageAverages(average { it.deep }, average { it.light }, average { it.rem }, average { it.awake }, complete.size)
        }
    }
}
