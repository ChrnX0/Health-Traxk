package club.touchtech.openmemeband.protocol.ask

/** The words of a question told apart into what each of them, or some of them in a row, can mean. */
internal class Cover(val words: List<Token>, val chunks: List<Chunk>, /** The places of the words that mean nothing here. */ val unknown: List<Int>, val fixed: List<Pair<String, String>>) {
    /** How well a language fits: what it doesn't know weighs the most, and then what had to be read as another word. */
    val misfit: Int get() = unknown.size * 100 + fixed.size * 10

    companion object {
        private const val UNKNOWN = 10.0
        private const val CONTENT = 1.0

        /** A number together with its unit is worth more than the two apart. */
        private const val AMOUNT = 0.5
        private const val FILLER = 0.2

        /** The way through [typed] that leaves the fewest words out, with the fewest parts. */
        fun of(typed: List<Token>, language: Language, now: AskNow): Cover {
            val fixed = ArrayList<Pair<String, String>>()
            val words = typed.map { token ->
                val word = if (token.parts == null) Typos.fix(token.word, language.lexicon.known) else null
                if (word == null) token else Token(token.raw, word).also { fixed += token.raw to word }
            }
            val cost = DoubleArray(words.size + 1)
            val best = arrayOfNulls<Chunk>(words.size)
            for (at in words.indices.reversed()) {
                cost[at] = UNKNOWN + cost[at + 1]
                val ways = language.lexicon.match(words, at, now).groupBy({ it.first }, { it.second }).toSortedMap(reverseOrder())
                for ((to, found) in ways) {
                    val chunk = Chunk(at, to, found.flatMap { if (it is List<*>) it.filterIsInstance<Sense>() else listOf(it as Sense) }.distinct())
                    val own = if (chunk.filler) FILLER else if (chunk.the<Sense.Value>()?.unit != null) AMOUNT else CONTENT
                    if (own + cost[to] < cost[at] - 1e-9) {
                        cost[at] = own + cost[to]
                        best[at] = chunk
                    }
                }
            }
            val chunks = ArrayList<Chunk>()
            val unknown = ArrayList<Int>()
            var at = 0
            while (at < words.size) {
                val chunk = best[at]
                if (chunk == null) unknown += at++ else {
                    chunks += chunk
                    at = chunk.to
                }
            }
            language.settle(words, chunks)
            return Cover(words, chunks, unknown, fixed)
        }
    }
}

/** Reads a mistyped word as the one that was meant, where only one can be. */
internal object Typos {
    /** Shorter words have too many others beside them. */
    private const val SHORTEST = 4
    private const val LONG = 7

    /** The word of [known] that [word] was meant to be. Null where it is one itself, or where none or more than one lies as near. */
    fun fix(word: String, known: Set<String>): String? {
        if (word in known || word.length < SHORTEST) return null
        val most = if (word.length >= LONG) 2 else 1
        // Nobody misses the first letter.
        val near = known.filter { it.first() == word.first() && it.length >= SHORTEST && kotlin.math.abs(it.length - word.length) <= most }.groupBy { distance(word, it) }.filterKeys { it <= most }
        return near.minByOrNull { it.key }?.value?.singleOrNull()
    }

    /** How many letters are wrong, missing, too many, or changed places with the one beside them. */
    fun distance(one: String, other: String): Int {
        val rows = Array(one.length + 1) { IntArray(other.length + 1) }
        for (i in 0..one.length) rows[i][0] = i
        for (j in 0..other.length) rows[0][j] = j
        for (i in 1..one.length) for (j in 1..other.length) {
            val wrong = if (one[i - 1] == other[j - 1]) 0 else 1
            var least = minOf(rows[i - 1][j] + 1, rows[i][j - 1] + 1, rows[i - 1][j - 1] + wrong)
            if (i > 1 && j > 1 && one[i - 1] == other[j - 2] && one[i - 2] == other[j - 1]) least = minOf(least, rows[i - 2][j - 2] + 1)
            rows[i][j] = least
        }
        return rows[one.length][other.length]
    }
}
