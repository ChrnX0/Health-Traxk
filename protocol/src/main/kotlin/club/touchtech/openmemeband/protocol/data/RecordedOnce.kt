package club.touchtech.openmemeband.protocol.data

/**
 * How much of each record of one app is time that no better record of it has already told. An app can leave the same night
 * in Health Connect more than once, each copy with its own id; added up, they make a day of more hours than it has.
 */
public object RecordedOnce {
    /**
     * For each of the [spans], the part of it from 0 to 1 that counts. The better record is counted whole and another only for
     * the time outside it: the [detailed] before the ones without detail, then the longer. Of two that tie, the first of the list:
     * whoever has different amounts in them gives them in an order that doesn't depend on how they were read.
     */
    public fun shares(spans: List<Span>, detailed: List<Boolean>): DoubleArray {
        val parts = parts(spans, detailed)
        return DoubleArray(spans.size) { i -> if (spans[i].seconds == 0L) 0.0 else parts[i].sumOf { it.seconds }.toDouble() / spans[i].seconds }
    }

    /** The same as the stretches themselves, for whoever needs to know when: of each of the [spans], those that count, oldest first. */
    public fun parts(spans: List<Span>, detailed: List<Boolean>): List<List<Span>> {
        val parts = MutableList(spans.size) { emptyList<Span>() }
        val cluster = ArrayList<Int>()
        var until = Long.MIN_VALUE
        // Only records that reach one another can take time from each other.
        fun count() {
            val covered = ArrayList<Span>()
            cluster.sortedWith(compareByDescending<Int> { detailed[it] }.thenByDescending { spans[it].seconds }.thenBy { spans[it].start }).forEach { i ->
                val span = spans[i]
                if (span.seconds == 0L) return@forEach
                // What is covered stays in pieces that don't overlap, so no second is taken twice.
                val touching = covered.filter { it.start <= span.end && it.end >= span.start }.sortedBy { it.start }
                val left = ArrayList<Span>()
                var at = span.start
                touching.forEach {
                    if (it.start > at) left.add(Span(at, it.start))
                    at = maxOf(at, it.end)
                }
                if (at < span.end) left.add(Span(at, span.end))
                parts[i] = left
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
        return parts
    }
}
