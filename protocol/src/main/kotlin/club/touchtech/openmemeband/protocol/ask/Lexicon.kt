package club.touchtech.openmemeband.protocol.ask

import java.time.DayOfWeek
import java.time.LocalDate

/** What is needed to tell which days somebody means. */
public data class AskNow(
    val today: LocalDate,
    /** The day a week begins on where the user lives. */
    val firstDay: DayOfWeek = DayOfWeek.SUNDAY,
    /** Whether 12/10 is the tenth of December. */
    val monthFirst: Boolean = false,
)

/** What a pattern found in the words it matched: the values of its slots, in their order, and the tense of its verb. */
internal class Found(val now: AskNow, val values: List<Any>, val tense: Tense?) {
    val calendar: Calendar get() = Calendar(now)
    inline fun <reified T> at(index: Int): T = values[index] as T
    inline fun <reified T> maybe(): T? = values.firstNotNullOfOrNull { it as? T }
}

/**
 * The words of a language, and what they can mean.
 *
 * It is filled with patterns, several at once with ";" between them. In one, "[x]" may be there or not, "(a|b)" is one of the two, "{dormir}" is any form of a
 * verb that was told before, and "@month" is a slot: something with a value of its own. All words are written small and without accents.
 *
 * A pattern is kept as it is written, as places with ways between them, and not as every row of words that it stands for: those are half a million in a language, and took 160 MB.
 */
internal class Lexicon : Words {
    /** A place in the patterns: the ways on from it, and what was said when it is the last one. */
    private class Place(val ways: List<Way>, val makers: List<Found.() -> Any?> = emptyList())

    /** One step on: a word, or the name of a slot or of a verb. */
    private class Way(val word: String, val kind: Kind, val to: Place)

    private enum class Kind { WORD, VERB, SLOT }

    /** What a slot takes from the [Token]s from a place on: where each way ends, and its value. */
    fun interface Slot {
        fun match(words: List<Token>, at: Int, now: AskNow): List<Pair<Int, Any>>
    }

    /** One form of the [verb]. */
    private class Form(val verb: String, val tense: Tense?)

    /** The ways that patterns begin with, by their word and in the order in which they were told. */
    private val first = Kind.entries.associateWith { LinkedHashMap<String, ArrayList<Way>>() }
    private val slots = HashMap<String, Slot>()
    private val verbs = HashSet<String>()
    private val forms = HashMap<String, MutableList<Form>>()

    override val known = HashSet<String>()

    /** The forms of a verb. Those of [other] say nothing of when. */
    fun forms(name: String, present: String = "", past: String = "", other: String = "") {
        verbs += name
        for ((words, tense) in listOf(present to Tense.PRESENT, past to Tense.PAST, other to null)) {
            words.split(' ').filter { it.isNotEmpty() }.forEach { word ->
                known += word
                forms.getOrPut(word, ::ArrayList) += Form(name, tense)
            }
        }
    }

    fun slot(name: String, slot: Slot) {
        slots[name] = slot
    }

    /** A slot whose values are told by patterns of their own. */
    fun slot(name: String, fill: Lexicon.() -> Unit) {
        val inner = Lexicon()
        inner.slots.putAll(slots)
        inner.verbs += verbs
        inner.forms.putAll(forms)
        inner.fill()
        known += inner.known
        slots[name] = Slot { words, at, now -> inner.match(words, at, now) }
    }

    /** All of the [patterns] mean what [make] makes of them. */
    fun say(patterns: String, make: Found.() -> Any?) {
        val end = Place(emptyList(), listOf(make))
        patterns.split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { pattern ->
            for (way in Pattern(pattern).whole().before(end).ways) first.getValue(way.kind).getOrPut(way.word, ::ArrayList) += way
        }
    }

    fun say(sense: Any, patterns: String): Unit = say(patterns) { sense }

    override fun match(words: List<Token>, at: Int, now: AskNow): List<Pair<Int, Any>> = buildList {
        // All the places that the same steps lead to are gone on from together: first by a word as it is, then by verbs, then by slots.
        fun walk(ways: (Kind) -> Map<String, List<Way>>, place: Int, values: List<Any>, tense: Tense?) {
            if (place == words.size) return
            fun on(by: List<Way>, to: Int, values: List<Any>, tense: Tense?) {
                for (way in by) for (make in way.to.makers) Found(now, values, tense).make()?.let { add(to to it) }
                val next = by.flatMap { it.to.ways }
                if (next.isNotEmpty()) walk({ kind -> next.filter { it.kind == kind }.groupBy { it.word } }, to, values, tense)
            }
            val word = words[place].word
            ways(Kind.WORD)[word]?.let { on(it, place + 1, values, tense) }
            forms[word]?.let { all -> ways(Kind.VERB).let { by -> all.forEach { form -> by[form.verb]?.let { on(it, place + 1, values, tense ?: form.tense) } } } }
            for ((name, by) in ways(Kind.SLOT)) for ((end, value) in slots.getValue(name).match(words, place, now)) on(by, end, values + value, tense)
        }
        walk(first::getValue, at, emptyList(), null)
    }

    /** A piece of a pattern: where it begins, once told what comes after it. */
    private fun interface Piece {
        fun before(end: Place): Place
    }

    /** Reads one pattern from its beginning. It is put together from its end. */
    private inner class Pattern(private val text: String) {
        private var at = 0

        fun whole(): Piece = options().also { require(at == text.length) { "Cannot read the pattern: $text" } }

        /** Up to the end, or to what closes this part. */
        private fun options(): Piece {
            val all = ArrayList<Piece>()
            while (true) {
                all += row()
                if (at < text.length && text[at] == '|') at++ else return all.singleOrNull() ?: Piece { end -> any(all.map { it.before(end) }) }
            }
        }

        private fun row(): Piece {
            val all = ArrayList<Piece>()
            while (at < text.length && text[at] !in "|)]") {
                when (text[at]) {
                    ' ' -> at++
                    '(' -> all += inside(')')
                    '[' -> inside(']').let { piece -> all += Piece { end -> any(listOf(piece.before(end), end)) } }
                    '{' -> {
                        val name = text.substring(at + 1, text.indexOf('}', at))
                        require(name in verbs) { "No such verb: $name" }
                        at += name.length + 2
                        all += step(name, Kind.VERB)
                    }
                    else -> {
                        val start = at
                        while (at < text.length && text[at] !in " |()[]{}") at++
                        val word = text.substring(start, at)
                        val slot = word.startsWith('@')
                        if (slot) require(word in slots) { "No such slot: $word" } else known += word
                        all += step(word, if (slot) Kind.SLOT else Kind.WORD)
                    }
                }
            }
            return Piece { end -> all.foldRight(end) { piece, next -> piece.before(next) } }
        }

        private fun inside(end: Char): Piece {
            at++
            return options().also {
                require(at < text.length && text[at] == end) { "Not closed: $text" }
                at++
            }
        }

        private fun step(word: String, kind: Kind) = Piece { end -> Place(listOf(Way(word, kind, end))) }

        /** Any of these ways. */
        private fun any(places: List<Place>) = Place(places.flatMap { it.ways }, places.flatMap { it.makers })
    }
}
