package club.touchtech.openmemeband.protocol.activity

/** Indices of consecutive visible points outside both endpoint zones. */
public object RoutePrivacy {
    public fun segments(count: Int, radiusMetres: Double, distance: (Int, Int) -> Double): List<IntRange> =
        buildList {
            var start: Int? = null
            for (index in 0 until count) {
                val visible = distance(index, 0) > radiusMetres && distance(index, count - 1) > radiusMetres
                if (visible && start == null) {
                    start = index
                } else if (!visible && start != null) {
                    add(start until index)
                    start = null
                }
            }
            start?.let { add(it until count) }
        }
}
