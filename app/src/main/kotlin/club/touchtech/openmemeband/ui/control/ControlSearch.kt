package club.touchtech.openmemeband.ui.control

import java.text.Normalizer
import java.util.Locale

/** What the search looks at for one setting: its name, and the other words people use for it. */
internal data class SearchText(val title: String, val words: String)

/**
 * The search box of the Control tab. Accents and capitals don't count, words can be half typed,
 * and every word typed has to be found. Settings whose own name matches come first.
 */
internal object ControlSearch {
    fun <T> find(query: String, items: List<T>, text: (T) -> SearchText): List<T> {
        val typed = words(query).let { all -> all.filter { it !in SMALL_WORDS }.ifEmpty { all } }
        if (typed.isEmpty()) return emptyList()
        return items.mapNotNull { item ->
            val t = text(item)
            val title = words(t.title)
            val rest = words(t.words)
            val scores = typed.map { word -> maxOf(score(word, title) * TITLE_WEIGHT, score(word, rest)) }
            if (scores.any { it == 0 }) null else item to scores.sum()
        }.sortedByDescending { it.second }.map { it.first } // stable: ties keep the catalogue's order
    }

    /** 3 for the whole word, 2 for its start, 1 for a word of the same family ("vibrar", "vibração"), 0 for none. */
    private fun score(typed: String, words: List<String>): Int = words.maxOfOrNull { word ->
        when {
            word == typed -> 3
            word.startsWith(typed) -> 2
            typed.length >= FAMILY_MIN && word.commonPrefixWith(typed).length >= maxOf(FAMILY_MIN, typed.length - 3) -> 1
            else -> 0
        }
    } ?: 0

    internal fun words(text: String): List<String> =
        Normalizer.normalize(text, Normalizer.Form.NFKD).replace(MARKS, "").lowercase(Locale.ROOT).split(BREAKS).filter { it.isNotEmpty() }

    private val MARKS = Regex("\\p{Mn}+")
    private val BREAKS = Regex("[^\\p{L}\\p{N}]+")
    private val SMALL_WORDS = setOf("a", "o", "as", "os", "de", "da", "do", "das", "dos", "e", "em", "na", "no", "um", "uma", "ao", "the", "of", "to", "in", "on", "my", "meu", "minha")
    private const val FAMILY_MIN = 5
    private const val TITLE_WEIGHT = 4
}
