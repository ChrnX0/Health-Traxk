package club.touchtech.openmemeband.protocol.activity

/**
 * Learns from "I don't agree with this number". The user says how the morning really felt; when they keep
 * disagreeing, this looks for the one shift of weight between two inputs that would have fitted those mornings
 * better. It only ever proposes: the weights change when the user says yes.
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

    public const val MIN_ANSWERS: Int = 7
    public const val MIN_DISAGREED: Int = 4
    public const val STEP: Int = 10

    /** No input falls below this, so none is switched off by the back door. */
    public const val MIN_WEIGHT: Int = 5

    /** "Better" or "worse" is taken as this many points off: enough to matter, too few to chase one morning. */
    private const val OFF = 10

    /** The better fit has to take away at least this share of the miss. */
    private const val MIN_GAIN = 0.15

    public fun propose(answers: List<Answer>, weights: Map<Readiness.Factor, Int>): Proposal? {
        val usable = answers.filter { it.parts.size > 1 && Readiness.Factor.HRV in it.parts }
        val disagreed = usable.count { it.felt != Felt.SAME }
        if (usable.size < MIN_ANSWERS || disagreed < MIN_DISAGREED) return null
        // What the number should have been stays put while the weights move.
        val wanted = usable.map { a ->
            score(a, weights) + when (a.felt) {
                Felt.BETTER -> OFF
                Felt.SAME -> 0
                Felt.WORSE -> -OFF
            }
        }
        fun miss(w: Map<Readiness.Factor, Int>) = usable.indices.sumOf { i -> (score(usable[i], w) - wanted[i]).let { it * it }.toDouble() }
        val before = miss(weights)
        val seen = usable.flatMap { it.parts.keys }.toSet()
        return seen.flatMap { from -> seen.filter { it != from }.map { from to it } }
            .filter { (from, _) -> weights.getValue(from) - STEP >= MIN_WEIGHT }
            .map { (from, to) -> Triple(from, to, weights + mapOf(from to weights.getValue(from) - STEP, to to weights.getValue(to) + STEP)) }
            .minByOrNull { miss(it.third) }
            ?.takeIf { miss(it.third) <= before * (1 - MIN_GAIN) }
            ?.let { (from, to, w) -> Proposal(from, to, STEP, w, disagreed, usable.size) }
    }

    private fun score(a: Answer, weights: Map<Readiness.Factor, Int>): Int =
        Readiness.combine(a.parts.map { (factor, score) -> Readiness.Part(factor, score, weights.getValue(factor)) })
}
