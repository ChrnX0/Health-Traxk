package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.Readiness.Factor
import club.touchtech.openmemeband.protocol.activity.ReadinessFeedback.Answer
import club.touchtech.openmemeband.protocol.activity.ReadinessFeedback.Felt
import java.util.Random
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadinessFeedbackTest {
    private val weights = Readiness.DEFAULT_WEIGHTS
    private fun offer(answers: List<Answer>, weights: Map<Factor, Int>) = ReadinessFeedback.look(answers, weights).offer
    private fun parts(hrv: Int, sleep: Int, resting: Int = 75, load: Int = 90) =
        mapOf(Factor.HRV to hrv, Factor.SLEEP to sleep, Factor.RESTING_HR to resting, Factor.LOAD to load)

    /** Bad nights come when they come: were it every other one, an answer would fit two mornings later as well. */
    private val badNights = setOf(2L, 3L, 4L, 8L, 11L, 13L)

    /** Two weeks of somebody who feels every bad night and agrees on the other mornings. */
    private fun feelsBadNights(days: LongRange = 0L until 14) = days.map { day ->
        if (day % 14 in badNights) Answer(day, parts(85, 30), Felt.WORSE) else Answer(day, parts(75, 75, load = 75), Felt.SAME)
    }

    @Test
    fun `someone who feels every bad night is offered more weight on sleep`() {
        val p = assertNotNull(offer(feelsBadNights(), weights))
        assertEquals(Factor.SLEEP, p.to)
        assertEquals(6 to 14, p.disagreed to p.answers)
        // Worse is taken as ten points off. On these nights ten of weight would bring the number down by five or six, twenty by eleven.
        assertEquals(20, p.points)
        assertEquals(weights.values.sum(), p.weights.values.sum())
        assertEquals(weights.getValue(Factor.SLEEP) + p.points, p.weights[Factor.SLEEP])
        assertEquals(weights.getValue(p.from) - p.points, p.weights[p.from])
    }

    /** Two weeks in which only [bad] nights were bad, very bad, and all of them felt. */
    private fun feels(bad: Set<Long>) = (0L until 14).map { if (it in bad) Answer(it, parts(85, 5), Felt.WORSE) else Answer(it, parts(75, 75), Felt.SAME) }

    @Test
    fun `few answers or agreement change nothing`() {
        assertNull(offer(feelsBadNights().take(13), weights))
        // Three mornings, and all three after the worst nights: too few to change anything. With a fourth they are enough.
        assertNull(offer(feels(setOf(2, 8, 13)), weights))
        assertEquals(4, assertNotNull(offer(feels(setOf(2, 8, 12, 13)), weights)).disagreed)
    }

    @Test
    fun `a disagreement no weight explains is left alone`() {
        // Every input says the same, so moving weight around can't change the number.
        assertNull(offer((0L until 14).map { Answer(it, parts(60, 60, 60, 60), if (it in badNights) Felt.WORSE else Felt.SAME) }, weights))
        // The same morning, felt both ways.
        assertNull(offer((0L until 14).map { Answer(it, parts(85, 30), if (it in badNights) Felt.WORSE else Felt.BETTER) }, weights))
    }

    @Test
    fun `who feels worse than the number every morning says nothing of the weights`() {
        // More weight on what is lowest would bring the number down, on the good mornings as well.
        val random = Random(3)
        assertNull(offer(mornings(random).mapIndexed { i, m -> Answer(i.toLong(), m + (Factor.SLEEP to m.getValue(Factor.SLEEP) / 2), Felt.WORSE) }, weights))
    }

    @Test
    fun `who often feels worse, and always after a short night, is offered more weight on sleep`() {
        // The resting heart rate is low every morning: more weight on it would bring every number down and tell the short nights from none.
        val offers = (0 until 40).mapNotNull { person ->
            val random = Random(person.toLong())
            offer((0L until 28).map {
                val short = random.nextInt(5) < 2
                Answer(it, parts(85, if (short) 60 else 90, resting = 40), if (short || random.nextInt(5) < 2) Felt.WORSE else Felt.SAME)
            }, weights)
        }
        assertTrue(offers.size >= 20, "found in ${offers.size} of 40")
        assertEquals(setOf(Factor.SLEEP), offers.map { it.to }.toSet())
    }

    @Test
    fun `what follows the ups and downs but leads away from what was said is no offer`() {
        // Better than the number after the longer nights. More weight on sleep would follow that, and yet bring every number down.
        val answers = (0L until 14).map { if (it in badNights) Answer(it, parts(75, 10, load = 75), Felt.SAME) else Answer(it, parts(75, 60, load = 75), Felt.BETTER) }
        assertNull(offer(answers, weights))
        // The same ups and downs, felt as worse after the short nights: now the number should come down.
        assertEquals(Factor.SLEEP, offer(answers.map { it.copy(felt = if (it.felt == Felt.SAME) Felt.WORSE else Felt.SAME) }, weights)?.to)
    }

    @Test
    fun `no input is emptied`() {
        var w = weights
        repeat(12) { offer(feelsBadNights(), w)?.let { w = it.weights } }
        assertTrue(w.values.all { it >= ReadinessFeedback.MIN_WEIGHT }, "$w")
    }

    /**
     * Mornings that vary as the real ones of 38 people did: a part goes up and down by 24 points, that of the resting
     * heart rate mostly along with the HRV, the training part is full on three mornings of four and changes slowly.
     */
    private fun mornings(random: Random, count: Int = ReadinessFeedback.LOOKS.last()): List<Map<Factor, Int>> {
        fun part(z: Double) = (75 + 30 * z).roundToInt().coerceIn(0, 100)
        val hrv = moods(random, count, 0.3)
        val resting = moods(random, count, 0.3)
        val sleep = moods(random, count, 0.0)
        val load = moods(random, count, 0.8)
        return List(count) { i -> parts(part(hrv[i]), part(sleep[i]), part(0.75 * hrv[i] + 0.66 * resting[i]), (100 + 40 * (load[i] + 0.7)).roundToInt().coerceIn(0, 100)) }
    }

    /** Values around zero, each keeping the share [stays] of the one before. */
    private fun moods(random: Random, count: Int, stays: Double): DoubleArray {
        val out = DoubleArray(count)
        out[0] = random.nextGaussian()
        for (i in 1 until count) out[i] = stays * out[i - 1] + Math.sqrt(1 - stays * stays) * random.nextGaussian()
        return out
    }

    private fun value(parts: Map<Factor, Int>, weights: Map<Factor, Int>) = parts.entries.sumOf { (f, s) -> s * weights.getValue(f) } / 100.0

    /** The first offer that [answers] bring as they come in. */
    private fun firstOffer(answers: List<Answer>) = ReadinessFeedback.LOOKS.firstNotNullOfOrNull { offer(answers.take(it), weights) }

    /** After how many answers each of 500 people who got an offer in 112 mornings got it, when what they say has nothing to do with the night. */
    private fun offersToNobody(say: (Random) -> List<Felt>): List<Int> = (0 until 500).mapNotNull { person ->
        val random = Random(person.toLong())
        firstOffer(mornings(random).zip(say(random)).mapIndexed { i, (m, felt) -> Answer(i.toLong(), m, felt) })?.answers
    }

    @Test
    fun `answers given by lot bring an offer to one person in twenty at the most`() {
        val offers = offersToNobody { r -> List(112) { Felt.entries[r.nextInt(3)] } }
        assertTrue(offers.size <= 25, "${offers.size}: $offers")
    }

    @Test
    fun `good and bad days that come in a row bring no more offers than chance`() {
        val offers = offersToNobody { r -> moods(r, 112, 0.5).map { if (it > 0.7) Felt.BETTER else if (it < -0.7) Felt.WORSE else Felt.SAME } }
        assertTrue(offers.size <= 25, "${offers.size}: $offers")
    }

    @Test
    fun `eight good weeks and eight bad ones are two things that happened, not a hundred and twelve`() {
        val offers = offersToNobody { r -> List(112) { if (r.nextInt(10) < 3) Felt.SAME else if (it < 56) Felt.BETTER else Felt.WORSE } }
        assertTrue(offers.count { it == 112 } <= 10, "${offers.count { it == 112 }}: $offers")
    }

    @Test
    fun `someone for whom sleep counts most is found out in the end, and brought nearer`() {
        val truth = mapOf(Factor.HRV to 15, Factor.SLEEP to 60, Factor.RESTING_HR to 10, Factor.LOAD to 15)
        var early = 0
        val offers = (0 until 100).mapNotNull { person ->
            val random = Random(person.toLong())
            val mood = moods(random, 112, 0.35)
            val answers = mornings(random).mapIndexed { i, m ->
                val off = value(m, truth) - value(m, weights) + 15 * mood[i]
                Answer(i.toLong(), m, if (off >= 10) Felt.BETTER else if (off <= -10) Felt.WORSE else Felt.SAME)
            }
            firstOffer(answers)?.also { if (it.answers <= 28) early++ }
        }
        assertTrue(offers.size >= 95, "found in ${offers.size} of 100")
        assertTrue(early >= 45, "by the second look in $early of 100")
        assertTrue(offers.count { it.to == Factor.SLEEP } >= 95, "${offers.groupingBy { it.to }.eachCount()}")
    }

    @Test
    fun `an offer stands until it is answered, whatever is said after it`() {
        val two = feelsBadNights()
        val offer = assertNotNull(offer(two, weights))
        val against = (14L until 27).map { Answer(it, parts(85, 30), Felt.BETTER) }
        assertEquals(offer, offer(two + against, weights))
        // Whatever order they come in: the days say which were first.
        assertEquals(offer, offer((two + against).reversed(), weights))
    }

    @Test
    fun `between two looks nothing new is offered`() {
        // Two weeks without a bad night; from then on every one is felt.
        val quiet = (0L until 14).map { Answer(it, parts(75, 75, load = 75), Felt.SAME) }
        val felt = feelsBadNights(14L until 28)
        for (n in 0 until 14) assertNull(offer(quiet + felt.take(n), weights), "after ${14 + n}")
        val offer = assertNotNull(offer(quiet + felt, weights))
        assertEquals(28, offer.answers)
    }

    @Test
    fun `after the last look the answers start again from none`() {
        val quiet = (0L until 112).map { Answer(it, parts(75, 75, load = 75), Felt.SAME) }
        // Among all of them two weeks of bad nights would be a few mornings in a quiet half year. They are the first two of a new count.
        val felt = feelsBadNights(112L until 126)
        for (n in 0 until 14) assertNull(offer(quiet + felt.take(n), weights), "after ${112 + n}")
        assertEquals(14, assertNotNull(offer(quiet + felt, weights)).answers)
        // And what the first count brought stands, however many come after it.
        val offer = offer(feelsBadNights(), weights)
        assertEquals(offer, offer(feelsBadNights() + (14L until 300).map { Answer(it, parts(75, 75, load = 75), Felt.SAME) }, weights))
    }

    @Test
    fun `it is known how many answers were looked at, and how many the next look waits for`() {
        fun after(count: Int) = ReadinessFeedback.look(List(count) { Answer(it.toLong(), parts(75, 75), Felt.SAME) }, weights).let { it.looked to it.missing }
        assertEquals(listOf(0 to 14, 0 to 13, 0 to 1, 14 to 14, 14 to 1, 28 to 28, 28 to 1, 56 to 56, 56 to 1), listOf(0, 1, 13, 14, 27, 28, 55, 56, 111).map(::after))
        // From none again, and those of before were looked at all the same.
        assertEquals(listOf(112 to 14, 112 to 13, 126 to 14, 140 to 28, 224 to 14), listOf(112, 113, 126, 140, 224).map(::after))
        // And on how many of them the number matched: not on the one still waiting for the next look.
        val some = feelsBadNights() + Answer(14, parts(75, 75), Felt.SAME)
        assertEquals(8, ReadinessFeedback.look(some.reversed(), weights).agreed)
        // One with nothing beside the HRV isn't among them.
        assertEquals(14, ReadinessFeedback.look(listOf(Answer(0, mapOf(Factor.HRV to 85), Felt.WORSE)), weights).missing)
    }

    @Test
    fun `a morning without one of the inputs counts with the others`() {
        val answers = feelsBadNights().map { if (it.day % 3 == 0L) it.copy(parts = it.parts - Factor.LOAD) else it }
        assertEquals(Factor.SLEEP, assertNotNull(offer(answers, weights)).to)
        // One with nothing beside the HRV says nothing of the weights, so these are thirteen.
        assertNull(offer(answers.dropLast(1) + answers.last().copy(parts = mapOf(Factor.HRV to 85)), weights))
    }
}
