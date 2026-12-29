package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.discovery.reorder
import kotlin.random.Random

/**
 * Learns from "I don't agree with this number". The user says how the morning really felt; when what they say goes
 * along with one of the inputs more than chance would have it, this looks for the one shift of weight between two
 * inputs that would have come closest to them. It only ever proposes: the weights change when the user says yes.
 *
 * With four inputs there is nearly always some shift that fits a few mornings better, whatever was said: the first
 * rule, which asked for seven answers and a miss 15% smaller, made an offer to 48 to 75% of the people whose answers
 * were drawn by lot. So the best shift is held against the best ones for the same answers given on other mornings,
 * and only at the counts of [LOOKS]. Tried on real mornings of 31 people: docs/motor-de-descobertas.md.
 */
public object ReadinessFeedback {
    public enum class Felt { BETTER, SAME, WORSE }

    /** One answered morning: what each input was worth and how the user felt against the score. */
    public data class Answer(val day: Long, val parts: Map<Readiness.Factor, Int>, val felt: Felt)

    /** [weights] move [points] from one input to another. [disagreed] of [answers] mornings didn't match. */
    public data class Proposal(
        val from: Readiness.Factor,
        val to: Readiness.Factor,
        val points: Int,
        val weights: Map<Readiness.Factor, Int>,
        val disagreed: Int,
        val answers: Int,
    )

    /**
     * What came of the answers so far: the [offer] they bring, how many of them were [looked] at, on how many of those the score [agreed]
     * with how the user felt, and how many are still [missing] for the next look.
     */
    public data class Outcome(val offer: Proposal?, val looked: Int, val agreed: Int, val missing: Int)

    /**
     * How many answers there are each time they are looked at. Who looks every morning finds something by chance
     * sooner or later. After the last look the count starts again from none.
     */
    public val LOOKS: List<Int> = listOf(14, 28, 56, 112)
    public const val MIN_DISAGREED: Int = 4

    /** No input falls below this, so none is switched off by the back door. */
    public const val MIN_WEIGHT: Int = 5

    /** How much weight may move at once. */
    private val STEPS = listOf(10, 20)

    /** "Better" or "worse" is taken as this many points off: enough to matter, too few to chase one morning. */
    private const val OFF = 10.0

    /** The answers given on other mornings, and how many of these draws may fit as well: one in twenty people, over all the looks. */
    private const val DRAWS = 999
    private val ALLOWED = ((DRAWS + 1) * 0.05 / LOOKS.size).toInt() - 1

    /** Looks at [answers], all of them given about the score with [weights]. The same ones bring the same offer, also after others came in. */
    public fun look(answers: List<Answer>, weights: Map<Readiness.Factor, Int>): Outcome {
        val some = answers.filter { it.parts.size > 1 }.sortedBy { it.day }
        val offer = some.chunked(LOOKS.last()).firstNotNullOfOrNull { count ->
            LOOKS.filter { it <= count.size }.firstNotNullOfOrNull { offer(count.take(it), weights) }
        }
        val now = some.size % LOOKS.last()
        val looked = some.size - now + (LOOKS.lastOrNull { it <= now } ?: 0)
        return Outcome(offer, looked, some.take(looked).count { it.felt == Felt.SAME }, LOOKS.first { it > now } - now)
    }

    /** [points] of weight from one input to the other, and what that does to the score of each morning. */
    private class Shift(val from: Readiness.Factor, val to: Readiness.Factor, val points: Int, val weights: Map<Readiness.Factor, Int>, val by: DoubleArray) {
        private val even = by.average().let { mean -> DoubleArray(by.size) { by[it] - mean } }
        private val square = even.sumOf { it * it }

        /** How much smaller it makes the squared miss of what was [said], leaving aside who always feels better, or worse, than the number: no weight is to blame for that. */
        fun gain(said: DoubleArray): Double {
            var along = 0.0
            for (i in said.indices) along += said[i] * even[i]
            return 2 * along - square
        }
    }

    private fun offer(answers: List<Answer>, weights: Map<Readiness.Factor, Int>): Proposal? {
        val said = DoubleArray(answers.size) {
            when (answers[it].felt) {
                Felt.BETTER -> OFF
                Felt.SAME -> 0.0
                Felt.WORSE -> -OFF
            }
        }
        val disagreed = said.count { it != 0.0 }
        if (disagreed < MIN_DISAGREED) return null
        val shifts = shifts(answers, weights)
        val best = shifts.maxByOrNull { it.gain(said) } ?: return null
        val gain = best.gain(said)
        // Closer to what was said, not only to its ups and downs.
        if (said.indices.sumOf { (said[it] - best.by[it]).let { miss -> miss * miss } } >= said.sumOf { it * it }) return null
        val random = Random(answers.size)
        // A good week and a bad one are not seven mornings each: neighbours stay together, longer among more answers.
        val run = maxOf(4, answers.size / 8)
        var asGood = 0
        repeat(DRAWS) {
            val other = reorder(said, run, random)
            if (shifts.any { it.gain(other) >= gain - 1e-9 } && ++asGood > ALLOWED) return null
        }
        return Proposal(best.from, best.to, best.points, best.weights, disagreed, answers.size)
    }

    private fun shifts(answers: List<Answer>, weights: Map<Readiness.Factor, Int>): List<Shift> {
        fun score(a: Answer, w: Map<Readiness.Factor, Int>) = Readiness.average(a.parts.map { (factor, score) -> Readiness.Part(factor, score, w.getValue(factor)) })
        val before = answers.map { score(it, weights) }
        val seen = answers.flatMap { it.parts.keys }.toSet()
        return seen.flatMap { from -> (seen - from).flatMap { to -> STEPS.map { Triple(from, to, it) } } }
            .filter { (from, _, points) -> weights.getValue(from) - points >= MIN_WEIGHT }
            .map { (from, to, points) ->
                val moved = weights + mapOf(from to weights.getValue(from) - points, to to weights.getValue(to) + points)
                Shift(from, to, points, moved, DoubleArray(answers.size) { score(answers[it], moved) - before[it] })
            }
    }
}
