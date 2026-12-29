package club.touchtech.openmemeband.protocol.ask

import kotlin.math.abs

/**
 * Reads a mistyped word as the one that was meant, where only one can be.
 *
 * Only slips that fingers or ears make are followed: a letter left out, two that changed places, the key beside the right one, a letter that sounds like it. By
 * that "dromi" is "dormi", while "carro" is no "corro", though it is as near.
 */
internal object Typos {
    /** Shorter words have too many others beside them. */
    private const val SHORTEST = 4

    /** From so many letters on any slip is followed. Shorter words are only mended where two letters changed places or one came twice. */
    private const val PLAIN = 6

    /** From so many letters on a second slip is followed too. */
    private const val LONG = 10

    private val KEYS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")

    /** Letters that people take for one another, in the languages the questions are in. */
    private val ALIKE = "sz sc sx xz ck cq gj iy ei ou mn vw uw lu ae".split(' ').map { it.toSet() }.toSet()

    /** The word of [known] that [word] was meant to be. Null where it is one itself or a [real] one that just isn't known here, and where none or more than one lies as near. */
    fun fix(word: String, known: Set<String>, real: Set<String> = emptySet()): String? {
        if (word in known || word in real || word.length < SHORTEST) return null
        val most = if (word.length >= LONG) 2 else 1
        val any = word.length >= PLAIN
        var least = most + 1
        var found: String? = null
        for (other in known) {
            // Nobody misses the first letter.
            if (other.length < SHORTEST || other[0] != word[0] || abs(other.length - word.length) > most) continue
            val slips = slips(word, other, least, any)
            if (slips < least) {
                least = slips
                found = other
            } else if (slips == least && slips <= most) {
                found = null
            }
        }
        return found
    }

    /** How many slips lead from [meant] to [typed], up to [most]. Unless [any] is followed, only those that leave the letters as they are count. */
    fun slips(typed: String, meant: String, most: Int, any: Boolean = true): Int {
        val rows = Array(typed.length + 1) { IntArray(meant.length + 1) { NEVER } }
        rows[0][0] = 0
        for (i in 0..typed.length) {
            for (j in 0..meant.length) {
                val at = rows[i][j]
                if (at >= NEVER) continue
                fun reach(row: Int, column: Int, cost: Int) {
                    if (at + cost < rows[row][column]) rows[row][column] = at + cost
                }
                if (any && j < meant.length) reach(i, j + 1, 1)
                if (i < typed.length && (typed[i] == typed.getOrNull(i - 1) || any && extra(typed, i))) reach(i + 1, j, 1)
                if (i < typed.length && j < meant.length) {
                    if (typed[i] == meant[j]) reach(i + 1, j + 1, 0) else if (any && near(typed[i], meant[j])) reach(i + 1, j + 1, 1)
                }
                if (i + 1 < typed.length && j + 1 < meant.length && typed[i] == meant[j + 1] && typed[i + 1] == meant[j]) reach(i + 2, j + 2, 1)
            }
        }
        return minOf(rows[typed.length][meant.length], most + 1)
    }

    /** Whether the letter at [i] can have slipped in: a key hit together with the one beside it. */
    private fun extra(typed: String, i: Int): Boolean = listOfNotNull(typed.getOrNull(i - 1), typed.getOrNull(i + 1)).any { beside(it, typed[i]) }

    private fun near(one: Char, other: Char): Boolean = beside(one, other) || setOf(one, other) in ALIKE

    private fun beside(one: Char, other: Char): Boolean {
        val row = KEYS.indexOfFirst { one in it }
        val next = KEYS.indexOfFirst { other in it }
        if (row < 0 || next < 0) return false
        val (at, to) = KEYS[row].indexOf(one) to KEYS[next].indexOf(other)
        // Each row stands half a key to the right of the one above it.
        return if (row == next) abs(at - to) == 1 else abs(row - next) == 1 && (if (row < next) at - to else to - at) in 0..1
    }

    private const val NEVER = 1_000
}
