package club.touchtech.openmemeband.protocol.activity

public object TodayCardOrder {
    public val defaults: List<String> = listOf("sleep", "energy", "heart", "oxygen", "stress", "activity", "active", "light")

    /** Cards added after people had already saved an order, and the card each one belongs under. */
    private val addedLater = mapOf("energy" to "sleep", "active" to "activity", "light" to "active")

    /** Drops unknown and repeated cards. A missing one goes last, or beside its neighbour if it is newer than the saved order. */
    public fun normalize(order: List<String>): List<String> {
        val known = order.filter { it in defaults }.distinct()
        if (known.isEmpty()) return defaults
        val out = (known + defaults.filterNot { it in known || it in addedLater }).toMutableList()
        addedLater.forEach { (card, neighbour) -> if (card !in out) out.add(out.indexOf(neighbour) + 1, card) }
        return out
    }

    public fun move(order: List<String>, card: String, offset: Int): List<String> {
        val current = normalize(order).toMutableList()
        val from = current.indexOf(card)
        if (from < 0) return current
        val to = (from.toLong() + offset).coerceIn(0, current.lastIndex.toLong()).toInt()
        if (from != to) current.add(to, current.removeAt(from))
        return current
    }
}
