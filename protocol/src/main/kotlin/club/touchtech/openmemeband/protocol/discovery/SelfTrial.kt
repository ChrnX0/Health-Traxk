package club.touchtech.openmemeband.protocol.discovery

import kotlin.math.abs
import kotlin.random.Random

/**
 * A trial on oneself: nights with and without a factor in an order drawn by lot, so that weekends, stress or the
 * season can't line up with it. Each block holds a run of nights with and a run without; the lot decides which
 * comes first. The signal to judge by is part of the plan, chosen before the first night.
 */
public object SelfTrial {
    public data class PlannedNight(val day: Long, val block: Int, val withFactor: Boolean)

    /** Keep the whole plan, not its seed: another version may draw differently from the same one. */
    public data class Plan(val metric: NightMetric, val nights: List<PlannedNight>)

    public enum class Answer {
        /** The factor raises or lowers the signal, by at least the near end of the margin. */
        RAISES, LOWERS,

        /** Whatever the difference is, it is smaller than [NightMetric.noticeable]. */
        NO_REAL_DIFFERENCE,

        /** The margin holds both "nothing" and "something that matters". A fair result, not a failed trial. */
        UNKNOWN,

        /** Fewer than [MIN_BLOCKS] blocks have a reading on both sides. */
        NOT_ENOUGH,
    }

    public data class Result(
        val answer: Answer,
        /** With minus without, in the signal's unit; null with [Answer.NOT_ENOUGH]. */
        val effect: Estimate?,
        val blocks: Int,
        /** Nights in [effect] on which the plan wasn't followed. They stay on the side they were drawn for. */
        val notFollowed: Int,
        /** The smallest difference that matters in this trial, in the signal's unit; null with [Answer.NOT_ENOUGH]. */
        val matters: Double? = null,
    )

    /** With five blocks even a perfect result could be luck more than 5% of the time. */
    public const val MIN_BLOCKS: Int = 6
    public const val MAX_BLOCKS: Int = 12
    private const val CHANCE = 0.05
    private const val STEPS = 40

    /**
     * [blocks] blocks from [firstDay] on, each [run] nights with and [run] without. Runs of two or more give the
     * factor time to wear off between sides.
     */
    public fun plan(metric: NightMetric, firstDay: Long, blocks: Int, run: Int, seed: Long): Plan {
        require(blocks in MIN_BLOCKS..MAX_BLOCKS) { "blocks must be $MIN_BLOCKS..$MAX_BLOCKS" }
        require(run in 1..7) { "run must be 1..7" }
        val random = Random(seed)
        val nights = (0 until blocks).flatMap { block ->
            val withFirst = random.nextBoolean()
            List(2 * run) { PlannedNight(firstDay + block * 2L * run + it, block, (it < run) == withFirst) }
        }
        return Plan(metric, nights)
    }

    /** Whether every planned night is past or already read. Looking at the result before that makes luck look like an effect. */
    public fun isOver(plan: Plan, readings: List<Reading>, today: Long): Boolean {
        val last = plan.nights.maxOf { it.day }
        return last < today || last == today && readings.usable().any { it.day == last }
    }

    /**
     * Compares the two sides within each block. The margin comes from the lot itself: it holds every effect that,
     * once taken away, leaves differences the draw could easily have produced. Dropping nights that weren't
     * followed would undo the draw (one skips on the hard days), so [notFollowed] days are only counted.
     */
    public fun evaluate(plan: Plan, readings: List<Reading>, notFollowed: Set<Long> = emptySet()): Result {
        val byDay = readings.usable().associateBy({ it.day }, { it.value })
        val whole = plan.nights.filter { it.day in byDay }.groupBy { it.block }.values
            .filter { block -> block.any { it.withFactor } && block.any { !it.withFactor } }
        val used = whole.flatten()
        val skipped = used.count { it.day in notFollowed }
        if (whole.size < MIN_BLOCKS) return Result(Answer.NOT_ENOUGH, null, whole.size, skipped)
        val sides = whole.map { block ->
            val (with, without) = block.partition { it.withFactor }
            with.map { byDay.getValue(it.day) }.average() to without.map { byDay.getValue(it.day) }.average()
        }
        val differences = sides.map { (with, without) -> with - without }.toDoubleArray()
        val mean = differences.average()
        val effect = Estimate(mean, edge(differences, mean, differences.min()), edge(differences, mean, differences.max()), used.size)
        val matters = plan.metric.noticeable.from(sides.map { (_, without) -> without }.average())
        val answer = when {
            effect.low > -matters && effect.high < matters -> Answer.NO_REAL_DIFFERENCE
            effect.low > 0 -> Answer.RAISES
            effect.high < 0 -> Answer.LOWERS
            else -> Answer.UNKNOWN
        }
        return Result(answer, effect, whole.size, skipped, matters)
    }

    /** The last effect between [mean] and [end] that the draw could still have produced. */
    private fun edge(differences: DoubleArray, mean: Double, end: Double): Double {
        var inside = mean
        var outside = end
        repeat(STEPS) {
            val middle = (inside + outside) / 2
            if (byLot(differences, middle) > CHANCE) inside = middle else outside = middle
        }
        return outside
    }

    /** Of all ways the lot could have fallen, the share with a mean as far from [effect] as the real one. */
    private fun byLot(differences: DoubleArray, effect: Double): Double {
        val left = DoubleArray(differences.size) { differences[it] - effect }
        var sum = left.sum()
        val needed = abs(sum) - 1e-9 * left.sumOf { abs(it) }
        val ways = 1 shl left.size
        var asFar = 1
        // Each step turns one block round, and together they pass every combination once (a Gray code).
        for (i in 1 until ways) {
            val block = i.countTrailingZeroBits()
            left[block] = -left[block]
            sum += 2 * left[block]
            if (abs(sum) >= needed) asFar++
        }
        return asFar.toDouble() / ways
    }
}
