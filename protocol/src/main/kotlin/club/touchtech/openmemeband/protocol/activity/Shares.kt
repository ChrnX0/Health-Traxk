package club.touchtech.openmemeband.protocol.activity

/** Percentages of a whole that still add up once each is written without decimals. */
public object Shares {
    /**
     * Each of [parts] as a whole percentage of [whole]. Rounding each by itself gives 99 or 101; here the
     * points left over by rounding down go to the parts that lost the most. Parts short of [whole] add up to
     * their own share of it.
     */
    public fun percents(parts: List<Int>, whole: Int = parts.sum()): List<Int> {
        val total = maxOf(whole, parts.sum())
        if (total <= 0) return parts.map { 0 }
        // What belongs to no part takes its turn with the rest, then is dropped.
        val all = parts + (total - parts.sum())
        val exact = all.map { it * 100.0 / total }
        val floor = exact.map { it.toInt() }.toMutableList()
        exact.indices.sortedByDescending { exact[it] - floor[it] }.take(100 - floor.sum()).forEach { floor[it]++ }
        return floor.dropLast(1)
    }
}
