package club.touchtech.openmemeband.protocol.overview

/**
 * What an AI wrote about the day's portrait, held against what the app itself worked out. The portrait is a list of items; each message names the one it is
 * about, and may only use numbers that are written in that item. Words are not checked: a unit or a direction said wrong passes, which is why the page shows
 * the item under its message.
 */
public object Judged {
    public const val MOST: Int = 3

    /** [item] counts from 1, as the portrait numbers them. */
    public data class Message(val item: Int, val text: String, val why: String, val tip: String)

    /** [refused] is how many didn't hold and are not shown. */
    public data class Kept(val messages: List<Message>, val refused: Int)

    /** Whole numbers as written, with their decimals. The digit of a name such as SpO2 or VO2 is not one. */
    private val number = Regex("(?<!\\p{L}{2})(?<!\\d)\\d+(?:[.,]\\d+)*")

    public fun numbers(text: String): Set<String> = number.findAll(text).mapTo(HashSet()) { it.value }

    public fun check(items: List<String>, said: List<Message>): Kept {
        val kept = mutableListOf<Message>()
        var refused = 0
        for (message in said) {
            val item = items.getOrNull(message.item - 1)
            val holds = item != null && message.text.isNotBlank() && message.why.isNotBlank() && kept.none { it.item == message.item } &&
                numbers(item).containsAll(numbers("${message.text}\n${message.why}\n${message.tip}"))
            if (!holds) refused++ else if (kept.size < MOST) kept += message
        }
        return Kept(kept, refused)
    }
}
