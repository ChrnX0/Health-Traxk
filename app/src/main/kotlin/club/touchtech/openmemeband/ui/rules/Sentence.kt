package club.touchtech.openmemeband.ui.rules

/** The words of a rule's sentence that can be tapped, by what they change. */
internal enum class Slot { TRIGGER, LEAD, BPM, STILL, ACTION }

/** A stretch of a sentence. [slot] is null for the words that stay as they are. */
internal data class Piece(val text: String, val slot: Slot? = null)

/**
 * Cuts a translated sentence at its tappable words. The template is formatted with [marks] in place of
 * the words, so each language keeps its own order and nothing the user typed goes through the formatter.
 */
internal object Sentence {
    /** Characters of Unicode's private area: no translation has them. */
    private const val FIRST_MARK = '\uE000'

    fun marks(count: Int): Array<String> = Array(count) { (FIRST_MARK + it).toString() }

    fun pieces(marked: String, words: List<Pair<Slot, String>>): List<Piece> = buildList {
        var from = 0
        marked.forEachIndexed { i, char ->
            val (slot, word) = words.getOrNull(char - FIRST_MARK) ?: return@forEachIndexed
            if (i > from) add(Piece(marked.substring(from, i)))
            add(Piece(word, slot))
            from = i + 1
        }
        if (from < marked.length) add(Piece(marked.substring(from)))
    }
}
