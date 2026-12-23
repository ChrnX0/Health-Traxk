package club.touchtech.openmemeband.protocol.activity

/** The highest or the lowest reading of a day. [second] counts from midnight and is null when nobody said when it was. */
public data class Extreme(val value: Int, val second: Int?) {
    public companion object {
        /**
         * The highest of a day's [readings], each a second of the day and a value, and of what the band's own summary of
         * it says. The [band] also counts the hours whose minutes never arrived, and the readings may be newer than it.
         */
        public fun highest(readings: List<Pair<Int, Int>>, band: Extreme?): Extreme? = pick(readings.maxByOrNull { it.second }, band) { it.value }

        /** The lowest one, as [highest]. */
        public fun lowest(readings: List<Pair<Int, Int>>, band: Extreme?): Extreme? = pick(readings.minByOrNull { it.second }, band) { -it.value }

        private fun pick(reading: Pair<Int, Int>?, band: Extreme?, rank: (Extreme) -> Int): Extreme? {
            val read = reading?.let { (second, value) -> Extreme(value, second) }
            val said = band?.takeIf { it.value > 0 }
            return when {
                read == null || said == null -> said ?: read
                read.value == said.value -> if (said.second != null) said else read
                else -> listOf(read, said).maxBy(rank)
            }
        }
    }
}
