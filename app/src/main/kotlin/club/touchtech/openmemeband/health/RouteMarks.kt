package club.touchtech.openmemeband.health

/** Where each kilometre of a route began and ended, for the splits on screen and the laps in Health Connect. */
internal object RouteMarks {
    /** Unix seconds; a mark falls between two points, so they have a fraction. */
    data class Mark(val from: Double, val to: Double, val metres: Double)

    /** Whole kilometres, then what was left if it is worth showing. Empty for a route under one kilometre. */
    fun kilometres(route: List<HealthStore.Point>): List<Mark> {
        if (route.size < 2) return emptyList()
        val out = mutableListOf<Mark>()
        var total = 0.0
        var from = route.first().time.toDouble()
        var next = KM
        for (i in 1 until route.size) {
            val a = route[i - 1]
            val b = route[i]
            val d = RouteExport.metres(a, b)
            if (d <= 0) continue
            while (total + d >= next) {
                val at = a.time + (next - total) / d * (b.time - a.time)
                out += Mark(from, at, KM)
                from = at
                next += KM
            }
            total += d
        }
        val rest = total - (next - KM)
        val end = route.last().time.toDouble()
        if (out.isNotEmpty() && rest >= SHORTEST && end > from) out += Mark(from, end, rest)
        return out
    }

    private const val KM = 1000.0
    private const val SHORTEST = 50.0
}
