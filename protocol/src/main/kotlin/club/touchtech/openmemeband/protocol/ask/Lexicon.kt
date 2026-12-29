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
 */
internal class Lexicon {
    private class Node {
        val words = HashMap<String, Node>()
        val slots = HashMap<String, Node>()
        val verbs = HashMap<String, Node>()
        val makers = ArrayList<Found.() -> Any?>()
    }

    /** What a slot takes from the [Token]s from a place on: where each way ends, and its value. */
    fun interface Slot {
        fun match(words: List<Token>, at: Int, now: AskNow): List<Pair<Int, Any>>
    }

    /** One word of a sequence, or the name of a slot or of a verb. */
    private class Step(val word: String, val kind: Kind = Kind.WORD) {
        enum class Kind { WORD, SLOT, VERB }
    }

    /** One form of the [verb]. */
    private class Form(val verb: String, val tense: Tense?)

    private val root = Node()
    private val slots = HashMap<String, Slot>()
    private val verbs = HashSet<String>()
    private val forms = HashMap<String, MutableList<Form>>()

    /** Every word there is, which a mistyped one is held against. */
    val known = HashSet<String>()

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
        patterns.split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { pattern ->
            for (steps in Patterns(pattern).all()) if (steps.isNotEmpty()) add(steps, make)
        }
    }

    fun say(sense: Any, patterns: String): Unit = say(patterns) { sense }

    private fun add(steps: List<Step>, make: Found.() -> Any?) {
        var node = root
        for (step in steps) {
            node = when (step.kind) {
                Step.Kind.SLOT -> {
                    require(step.word in slots) { "No such slot: ${step.word}" }
                    node.slots
                }
                Step.Kind.VERB -> {
                    require(step.word in verbs) { "No such verb: ${step.word}" }
                    node.verbs
                }
                Step.Kind.WORD -> {
                    known += step.word
                    node.words
                }
            }.getOrPut(step.word, ::Node)
        }
        node.makers += make
    }

    /** All that the words from [at] on can be: where each ends, and what it means. */
    fun match(words: List<Token>, at: Int, now: AskNow): List<Pair<Int, Any>> = buildList {
        fun walk(node: Node, place: Int, values: List<Any>, tense: Tense?) {
            if (place > at) for (make in node.makers) Found(now, values, tense).make()?.let { add(place to it) }
            if (place == words.size) return
            val word = words[place].word
            node.words[word]?.let { walk(it, place + 1, values, tense) }
            if (node.verbs.isNotEmpty()) forms[word]?.forEach { form -> node.verbs[form.verb]?.let { walk(it, place + 1, values, tense ?: form.tense) } }
            for ((name, next) in node.slots) for ((end, value) in slots.getValue(name).match(words, place, now)) walk(next, end, values + value, tense)
        }
        walk(root, at, emptyList(), null)
    }

    /** Reads one pattern into every row of words that it stands for. */
    private inner class Patterns(private val text: String) {
        private var at = 0

        fun all(): List<List<Step>> = options().also { require(at == text.length) { "Cannot read the pattern: $text" } }

        /** Up to the end, or to what closes this part. */
        private fun options(): List<List<Step>> {
            val all = ArrayList<List<Step>>()
            while (true) {
                all += row()
                if (at < text.length && text[at] == '|') at++ else return all
            }
        }

        private fun row(): List<List<Step>> {
            var rows = listOf(emptyList<Step>())
            while (at < text.length) {
                val next: List<List<Step>> = when (text[at]) {
                    ' ' -> { at++; continue }
                    '|', ')', ']' -> return rows
                    '(' -> inside(')')
                    '[' -> inside(']') + listOf(emptyList())
                    '{' -> {
                        val name = text.substring(at + 1, text.indexOf('}', at))
                        at += name.length + 2
                        listOf(listOf(Step(name, Step.Kind.VERB)))
                    }
                    else -> {
                        val start = at
                        while (at < text.length && text[at] !in " |()[]{}") at++
                        val word = text.substring(start, at)
                        listOf(listOf(Step(word, if (word.startsWith('@')) Step.Kind.SLOT else Step.Kind.WORD)))
                    }
                }
                rows = rows.flatMap { row -> next.map { row + it } }
            }
            return rows
        }

        private fun inside(end: Char): List<List<Step>> {
            at++
            return options().also {
                require(at < text.length && text[at] == end) { "Not closed: $text" }
                at++
            }
        }
    }
}
