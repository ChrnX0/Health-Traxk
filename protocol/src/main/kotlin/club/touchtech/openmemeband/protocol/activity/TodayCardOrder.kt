package club.touchtech.openmemeband.protocol.activity

public object TodayCardOrder {
    public val defaults: List<String> = listOf("sleep", "heart", "oxygen", "stress", "activity")

    public fun normalize(order: List<String>): List<String> =
        order.filter { it in defaults }.distinct().let { known -> known + defaults.filterNot(known::contains) }

    public fun move(order: List<String>, card: String, offset: Int): List<String> {
        val current = normalize(order).toMutableList()
        val from = current.indexOf(card)
        if (from < 0) return current
        val to = (from.toLong() + offset).coerceIn(0, current.lastIndex.toLong()).toInt()
        if (from != to) current.add(to, current.removeAt(from))
        return current
    }
}
