package club.touchtech.openmemeband.protocol.features

/** At most [max] characters, without cutting an emoji in half: half of one reaches the band as "?". */
public fun String.clip(max: Int): String = when {
    length <= max -> this
    max > 0 && this[max - 1].isHighSurrogate() -> take(max - 1)
    else -> take(max)
}

/**
 * The words that this begins with, in at most [max] characters, each of them whole. Where a long word leaves too little of that, it ends
 * before another mark, as the address of a site does before a dot, or is cut where it has to be.
 */
public fun String.clipWords(max: Int): String {
    if (length <= max) return this
    // With the character that comes next, which tells whether a word ends right at the limit.
    val start = take(max + 1)
    fun last(mark: (Char) -> Boolean): Int? = start.indexOfLast(mark).takeIf { it > max / 2 }
    val end = last(Char::isWhitespace) ?: last { it in MARKS } ?: 0
    return take(end).trimEnd { it.isWhitespace() || it in MARKS }.ifEmpty { clip(max) }
}

/** What may stand between two words, and says nothing at the end of a text that was cut. */
private const val MARKS = ".,;:-–—/@_·"
