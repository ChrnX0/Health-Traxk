package club.touchtech.openmemeband.protocol.activity

/** A personal reference calculated only from previously recorded nights with stage totals. */
public data class SleepBaseline(val medianMinutes: Int, val nights: Int) {
    public companion object {
        public fun from(recordedMinutes: List<Int?>): SleepBaseline? {
            val usable = recordedMinutes.filterNotNull().filter { it > 0 }.sorted()
            if (usable.size < 3) return null
            val middle = usable.size / 2
            val median = if (usable.size % 2 == 0) (usable[middle - 1] + usable[middle]) / 2 else usable[middle]
            return SleepBaseline(median, usable.size)
        }
    }
}
