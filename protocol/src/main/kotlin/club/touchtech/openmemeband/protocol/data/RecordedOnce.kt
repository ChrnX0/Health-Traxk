package club.touchtech.openmemeband.protocol.data

/**
 * How much of each record of one app is time that no better record of it has already told. An app can leave the same night
 * in Health Connect more than once, each copy with its own id; added up, they make a day of more hours than it has.
 */
public object RecordedOnce {
    /**
     * For each of the [spans], the part of it from 0 to 1 that counts. The better record is counted whole and another only for
     * the time outside it: the [detailed] before the ones without detail, then the longer.
     */
    public fun shares(spans: List<Span>, detailed: List<Boolean>): DoubleArray {
        val shares = DoubleArray(spans.size)
        val cluster = ArrayList<Int>()
        var until = Long.MIN_VALUE
        // Only records that reach one another can take time from each other.
        fun count() {
            val covered = ArrayList<Span>()
            cluster.sortedWith(compareByDescending<Int> { detailed[it] }.thenByDescending { spans[it].seconds }.thenBy { spans[it].start }).forEach { i ->
                val span = spans[i]
                if (span.seconds == 0L) return@forEach
                val taken = covered.sumOf { SessionOverlap.shared(span, it) }
                shares[i] = (span.seconds - taken).toDouble() / span.seconds
                // What is covered stays in pieces that don't overlap, so no second is taken twice.
                val touching = covered.filter { it.start <= span.end && it.end >= span.start }
                covered.removeAll(touching)
                covered.add(Span(minOf(span.start, touching.minOfOrNull { it.start } ?: span.start), maxOf(span.end, touching.maxOfOrNull { it.end } ?: span.end)))
            }
            cluster.clear()
        }
        spans.indices.sortedBy { spans[it].start }.forEach { i ->
            if (spans[i].start >= until) count()
            cluster.add(i)
            until = maxOf(until, spans[i].end)
        }
        count()
        return shares
    }
}
