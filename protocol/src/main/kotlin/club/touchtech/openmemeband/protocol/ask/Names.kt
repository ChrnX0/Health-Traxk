package club.touchtech.openmemeband.protocol.ask

import java.time.LocalDate

/** The names that only who answers knows, each with the key to tell it by: the [sports] that no word here stands for, and what the user notes in the diary in words of their own. */
public class AskNames(public val sports: Map<String, String> = emptyMap(), public val tags: Map<String, String> = emptyMap())

/** The words of a language, and what they can mean. */
internal interface Words {
    /** Every word there is, which a mistyped one is held against. */
    val known: Set<String>

    /** All that the words from [at] on can be: where each ends, and what it means. */
    fun match(words: List<Token>, at: Int, now: AskNow): List<Pair<Int, Any>>
}

/** The words of a language and some [names] beside them. */
internal class Named(private val base: Words, names: AskNames) : Words {
    private class Name(val words: List<String>, val sense: Sense)

    private val own = names.tags.values.toSet()
    private val all = buildList {
        for ((name, key) in names.tags) words(name)?.let { add(Name(it, Sense.Tag(key))) }
        // "Go" is a game, and what one does to bed: what the language has a word for keeps it.
        for ((name, key) in names.sports) words(name)?.takeUnless(::known)?.let { add(Name(it, Sense.Sport(key))) }
    }.groupBy { it.words.first() }

    override val known: Set<String> = base.known + all.values.flatten().flatMap { it.words }

    override fun match(words: List<Token>, at: Int, now: AskNow): List<Pair<Int, Any>> =
        all[words[at].word].orEmpty().filter { name -> at + name.words.size <= words.size && name.words.indices.all { words[at + it].word == name.words[it] } }
            .map { at + it.words.size to it.sense } + base.match(words, at, now)

    /** As a question would have it, and only what has a letter. */
    private fun words(name: String): List<String>? = Tokens.of(name).map { it.word }.takeIf { all -> all.any { word -> word.any(Char::isLetter) } }

    private fun known(name: List<String>): Boolean = base.match(name.map { Token(it, it) }, 0, AskNow(LocalDate.EPOCH)).any { it.first == name.size }

    /**
     * What the user called something in the diary is that and nothing else of the diary. Where the same words also say something that is measured it is only that after a word like "com"
     * or "nos dias de": "quanto tempo de meditação" asks for the minutes, and "durmo melhor com meditação" for the days that were noted so.
     */
    fun settle(chunks: List<Chunk>) {
        for ((i, chunk) in chunks.withIndex()) {
            val tag = chunk.senses.firstOrNull { it is Sense.Tag && it.key in own } ?: continue
            // "Tomei o remédio?" asks for no advice of somebody who writes it down every day.
            val others = chunk.senses.filter { it !is Sense.Tag && it !is Sense.No }
            if (others.isEmpty() || chunks.getOrNull(i - 1)?.any(Cue.IF, Cue.WITH, Cue.WITHOUT, Cue.AFTER) == true) chunk.means(tag) else chunk.means(*others.toTypedArray())
        }
    }
}
