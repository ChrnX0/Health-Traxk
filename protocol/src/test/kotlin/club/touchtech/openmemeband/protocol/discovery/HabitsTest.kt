package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.discovery.Habits.Measure
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.random.asJavaRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Made-up nights with and without something, and what of it is told. */
class HabitsTest {
    private val first = 20_000L
    private val coffee = "coffee"

    private fun off(day: Long) = (day + 3) % 7 >= 5

    /** Never the same two nights in a row, and nothing in it goes along with a week. */
    private fun wobble(i: Int, most: Int) = i * 37 % (2 * most + 1) - most

    private fun night(day: Long, vararg values: Pair<Measure, Number>, with: Boolean? = false, others: Map<String, Boolean> = emptyMap(), source: String? = null) = Habits.Night(
        day, off(day), others + listOfNotNull(with?.let { coffee to it }), values.associate { (measure, value) -> measure to value.toDouble() }, values.associate { it.first to source },
    )

    private fun found(nights: List<Habits.Night>, habit: String = coffee, unusual: Set<Long> = emptySet(), kinds: Map<String, Habits.Kind> = emptyMap()) =
        Habits.of(nights, unusual, kinds).getValue(habit)

    private operator fun Habits.Found.get(measure: Measure) = differences.singleOrNull { it.measure == measure }

    /** Every third night has it. */
    private fun third(i: Int) = i % 3 == 0

    @Test
    fun `less sleep on the nights with it is told, and by how much`() {
        val nights = List(60) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20) - if (third(i)) 40 else 0, with = third(i)) }
        val told = found(nights)
        val sleep = assertNotNull(told[Measure.SLEEP_MINUTES])
        assertEquals(Answer.LOWER, sleep.answer)
        assertEquals(-40.0, sleep.by.value, 4.0)
        assertEquals(390.0, sleep.with, 4.0)
        assertEquals(sleep.with - sleep.by.value, sleep.without, 0.001, "what the same nights would be without it")
        assertTrue(-40.0 in sleep.by.low..sleep.by.high && sleep.by.high < 0, "${sleep.by}")
        assertEquals(20, sleep.by.nights, "the nights with it")
        assertEquals(20 to 40, told.with.size to told.without.size)
        assertEquals(told.with.sortedDescending(), told.with, "newest first")
    }

    @Test
    fun `nights that would be longer anyway are no sign of it`() {
        // Only before the days off, and those nights are an hour longer with it or without it.
        fun has(i: Int) = off(first + i) && i % 2 == 0
        val nights = List(90) { i -> night(first + i, Measure.SLEEP_MINUTES to 420 + wobble(i, 20) + if (off(first + i)) 60 else 0, with = has(i)) }
        val sleep = assertNotNull(found(nights)[Measure.SLEEP_MINUTES])
        assertTrue(sleep.answer != Answer.HIGHER && abs(sleep.by.value) < 10, "$sleep")
        assertEquals(480.0, sleep.with, 8.0)
        assertTrue(found(nights).without.all { off(it) }, "only nights before days off are held against them")
    }

    @Test
    fun `a slow change over the months is no sign of what began lately`() {
        // The heart slows by a beat every three weeks, and the habit began with the last two months.
        val nights = List(365) { i -> night(first + i, Measure.RESTING_HR to 66 - i / 21.0 + wobble(i, 2), with = i >= 300 && i % 2 == 0) }
        val told = found(nights)
        val heart = assertNotNull(told[Measure.RESTING_HR])
        assertEquals(Answer.ALIKE, heart.answer, "$heart")
        assertTrue(told.without.min() >= first + 300 - Habits.REACH_DAYS, "nights too far from any with it")
    }

    @Test
    fun `five nights with it and four without it are the fewest that tell anything, and it says how many there are`() {
        fun few(with: Int, without: Int) = found(List(with + without) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20), with = i < with).copy(off = false) })
        assertEquals(1, few(5, 4).differences.size)
        assertEquals(5 to 4, Habits.MIN_NIGHTS to Habits.MIN_WITHOUT, "what a card says is needed")
        for ((with, without) in listOf(4 to 30, 30 to 3)) {
            val found = few(with, without)
            assertEquals(Triple(with, without, 0), Triple(found.with.size, found.without.size, found.differences.size))
        }
    }

    @Test
    fun `only nights with three others around them count`() {
        fun nights(from: Int, count: Int, asleep: (Int) -> Int, with: (Int) -> Boolean) = List(count) { i -> night(first + from + i, Measure.SLEEP_MINUTES to asleep(i), with = with(i)).copy(off = false) }
        // Two times of the year, each with three nights with it: a night without it is held against the others, never against itself.
        fun twice(without: Int) = found(listOf(0, 100).flatMap { from -> nights(from, 3 + without, { 430 + wobble(from + it, 20) }) { it < 3 } }).differences
        assertEquals(emptyList(), twice(without = 3))
        assertEquals(6, twice(without = 4).single().by.nights)
        // Three more nights with it had only two around them.
        fun some(held: Int) = found(nights(0, 30, { 430 + wobble(it, 20) }) { it % 6 == 0 && it / 6 < held } + nights(130, 5, { 300 }) { it < 3 }).differences
        assertEquals(emptyList(), some(held = 4))
        assertEquals(5, some(held = 5).single().by.nights)
    }

    @Test
    fun `nights far from any with it change nothing`() {
        val nights = List(60) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20) - if (third(i)) 40 else 0, with = third(i)) }
        val before = List(60) { i -> night(first - 120 + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 200)) }
        assertEquals(found(nights), found(before + nights))
    }

    @Test
    fun `a night nobody told of is neither with nor without it`() {
        val nights = List(60) { i -> night(first + i, Measure.SLEEP_MINUTES to if (i % 2 == 0) 300 else 430 + wobble(i, 20) - if (i % 3 == 0) 40 else 0, with = if (i % 2 == 0) null else i % 3 == 0) }
        val told = found(nights)
        assertEquals(390.0, assertNotNull(told[Measure.SLEEP_MINUTES]).with, 8.0)
        assertTrue((told.with + told.without).none { (it - first) % 2 == 0L })
    }

    @Test
    fun `marked days tell nothing, but for what marks them itself`() {
        val ill = (20 until 27).mapTo(HashSet()) { first + it }
        val away = (40 until 44).mapTo(HashSet()) { first + it }
        val nights = List(60) { i ->
            val sick = first + i in ill
            night(first + i, Measure.RESTING_HR to 58 + wobble(i, 2) + if (sick) 12 else 0, with = third(i) || sick, others = mapOf("ill" to sick, "trip" to (first + i in away)))
        }
        val told = Habits.of(nights, unusual = ill + away, kinds = listOf("ill", "trip").associateWith { Habits.Kind(marks = true) })
        val coffee = told.getValue(coffee)
        assertTrue((coffee.with + coffee.without).none { it in ill || it in away })
        assertEquals(58.0, assertNotNull(coffee[Measure.RESTING_HR]).with, 1.0)
        val sick = told.getValue("ill")
        assertEquals(ill, sick.with.toSet())
        assertTrue(sick.without.none { it in away }, "a trip is no usual day without an illness")
        assertEquals(Answer.HIGHER, assertNotNull(sick[Measure.RESTING_HR]).answer)
        assertEquals(12.0, assertNotNull(sick[Measure.RESTING_HR]).by.value, 1.5)
    }

    @Test
    fun `HRV is compared by its logarithm and told in its own unit`() {
        val nights = List(80) { i -> night(first + i, Measure.HRV to 50 * exp(wobble(i, 10) / 60.0) * if (third(i)) 0.8 else 1.0, with = third(i)) }
        val hrv = assertNotNull(found(nights)[Measure.HRV])
        assertEquals(Answer.LOWER, hrv.answer)
        assertEquals(40.0, hrv.with, 1.0)
        assertEquals(50.0, hrv.without, 1.0)
        assertEquals(-10.0, hrv.by.value, 1.5)
        assertTrue(hrv.by.low < hrv.by.value && hrv.by.value < hrv.by.high && hrv.by.high < 0, "${hrv.by}")
    }

    /** 6 ms are much to who has 20 and little to who has 100. */
    @Test
    fun `how much less HRV is worth a word goes by how much one has`() {
        fun hrv(usual: Int, less: Double) = assertNotNull(found(List(80) { i ->
            night(first + i, Measure.HRV to usual * exp(wobble(i, 10) / 200.0) * if (third(i)) 1 - less else 1.0, with = third(i))
        })[Measure.HRV])
        for (usual in listOf(20, 100)) {
            val told = hrv(usual, less = 0.15)
            assertEquals(Answer.LOWER, told.answer, "$told")
            assertEquals(1.5, told.weight, 0.1, "once and a half a tenth of what one has")
            assertEquals(Answer.ALIKE, hrv(usual, less = 0.06).answer, "of $usual")
        }
    }

    @Test
    fun `an HRV of zero is no reading`() {
        val nights = List(60) { i -> night(first + i, Measure.HRV to 50 + wobble(i, 10), with = third(i)) }
        assertEquals(found(nights).differences, found(nights + List(4) { i -> night(first + 60 + i, Measure.HRV to 0, with = i % 2 == 0) }).differences)
    }

    /** An hour less asleep takes 20 minutes of REM with it, whatever took the hour. */
    @Test
    fun `less REM only for being a shorter night isn't told as less REM`() {
        fun nights(more: Int) = List(90) { i ->
            val asleep = 430 + wobble(i, 40) - if (third(i)) 60 else 0
            night(first + i, Measure.SLEEP_MINUTES to asleep, Measure.REM to (asleep - 130) / 3.0 + wobble(i * 11, 8) - if (third(i)) more else 0, with = third(i))
        }
        val short = found(nights(more = 0))
        assertEquals(Answer.LOWER, assertNotNull(short[Measure.SLEEP_MINUTES]).answer)
        val rem = assertNotNull(short[Measure.REM])
        assertEquals(Answer.ALIKE, rem.answer, "$rem")
        assertEquals(80.0, rem.with, 4.0, "what those nights had")
        assertEquals(80.0, rem.without, 4.0, "and not the 100 of longer nights")
        val less = assertNotNull(found(nights(more = 25))[Measure.REM])
        assertEquals(Answer.LOWER, less.answer)
        assertEquals(-25.0, less.by.value, 4.0)
    }

    @Test
    fun `nights that had more REM the shorter they were don't make a short one with the usual REM look like too little`() {
        val nights = List(90) { i ->
            val longer = wobble(i, 40)
            night(first + i, Measure.SLEEP_MINUTES to 430 + longer - if (third(i)) 60 else 0, Measure.REM to 95 + wobble(i * 11, 4) - if (third(i)) 0 else longer / 4, with = third(i))
        }
        val rem = assertNotNull(found(nights)[Measure.REM])
        assertEquals(Answer.ALIKE, rem.answer, "$rem")
        assertEquals(0.0, rem.by.value, 4.0)
    }

    /** Nights about as long as each other hardly tell how much REM an hour less takes. */
    @Test
    fun `less REM in nights far shorter than all the others has to be surer`() {
        val out = (0 until 300).count { seed ->
            val random = Random(seed)
            val longer = Noise.series(random, 40)
            val more = Noise.series(random, 40)
            val by = assertNotNull(found(List(40) { i ->
                val asleep = 430 + 15 * longer[i] - if (i % 4 == 0) 90 else 0
                night(first + i, Measure.SLEEP_MINUTES to asleep, Measure.REM to 95 + (asleep - 430) / 3 + 15 * more[i], with = i % 4 == 0)
            })[Measure.REM]).by
            by.low > 0 || by.high < 0
        }
        assertTrue(out <= 24, "a margin without zero in $out of 300 where there is nothing")
    }

    @Test
    fun `a bedtime past midnight is later and not a day earlier`() {
        // The first night of all began at noon, and the others aren't told from it.
        fun bed(with: (Int) -> Boolean) = assertNotNull(found(List(60) { i ->
            night(first + i, Measure.BEDTIME to if (i == 0) 720 else Math.floorMod(23 * 60 + 50 + wobble(i, 15) + if (third(i)) 40 else 0, 1440), with = with(i))
        })[Measure.BEDTIME])
        val later = bed { third(it) }
        assertEquals(Answer.HIGHER, later.answer)
        assertEquals(40.0, later.by.value, 4.0)
        assertEquals(30.0, later.with, 4.0, "00:30")
        assertEquals(23 * 60 + 50.0, later.without, 4.0)
        val earlier = bed { !third(it) }
        assertEquals(Answer.LOWER, earlier.answer)
        assertEquals(-40.0, earlier.by.value, 4.0)
        assertEquals(23 * 60 + 50.0, earlier.with, 4.0)
        assertEquals(30.0, earlier.without, 4.0, "00:30")
    }

    @Test
    fun `numbers of two sources are never held against each other`() {
        // Another device, ten beats off, measured the nights with it but for the last weeks.
        val nights = List(120) { i ->
            val other = i < 60
            night(first + i, Measure.RESTING_HR to 58 + wobble(i, 2) + if (other) 10 else 0, with = if (other) i % 9 != 0 else i % 9 == 0, source = if (other) "import" else "band")
        }
        val heart = assertNotNull(found(nights)[Measure.RESTING_HR])
        assertEquals(0.0, heart.by.value, 1.5)
        assertTrue(heart.answer != Answer.HIGHER, "$heart")
    }

    @Test
    fun `a difference too small to notice is told as none, however sure`() {
        val nights = List(300) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 10) - if (third(i)) 6 else 0, with = third(i)) }
        val sleep = assertNotNull(found(nights)[Measure.SLEEP_MINUTES])
        assertTrue(sleep.by.high < 0, "surely less: ${sleep.by}")
        assertEquals(Answer.ALIKE, sleep.answer)
    }

    @Test
    fun `few nights that vary a lot can't tell yet, which isn't the same as alike`() {
        val nights = List(24) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 90) + if (third(i)) 8 else 0, with = third(i)) }
        assertEquals(Answer.UNKNOWN, assertNotNull(found(nights)[Measure.SLEEP_MINUTES]).answer)
    }

    /** Who gives every night the same mark leaves nothing to work the spread out by. */
    @Test
    fun `nights that are all alike are held against each other too`() {
        for ((by, answer) in listOf(0 to Answer.ALIKE, 1 to Answer.HIGHER)) {
            val rating = assertNotNull(found(List(60) { i -> night(first + i, Measure.RATING to if (third(i)) 3 + by else 3, with = third(i)) })[Measure.RATING])
            assertEquals(answer, rating.answer, "$rating")
            assertTrue(by.toDouble() in rating.by.low..rating.by.high && rating.by.high - rating.by.low < 0.6, "$rating")
        }
    }

    /** A drink more or less, a trip near or far: the nights with it can lie further apart than the others, and few of them make it look like more. */
    @Test
    fun `five nights with it that vary more than the others have to be surer`() {
        val runs = 4000
        val out = (0 until runs).count { seed ->
            val random = Random(seed)
            val noise = Noise.series(random, 40)
            val has = (0 until 40).shuffled(random).take(5).toSet()
            // With three others of its kind around each.
            val by = found(List(40) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + 45 * noise[i] * if (i in has) 1.5 else 1.0, with = i in has) })[Measure.SLEEP_MINUTES]?.by
            by != null && (by.low > 0 || by.high < 0)
        }
        assertTrue(out in runs * 3 / 100..runs * 5 / 100, "a margin without zero in $out of $runs where there is nothing")
    }

    /** The nights with it and those without it then go up and down together. Their difference looks surer than it is in who has less of a night in the next one than others. */
    @Test
    fun `a habit of every other day has to be as sure as nights on their own`() {
        val out = (0 until 300).count { seed ->
            val noise = Noise.series(Random(seed), 60)
            val by = assertNotNull(found(List(60) { i -> night(first + i, Measure.RESTING_HR to 58 + 2.5 * noise[i], with = i % 2 == 0) })[Measure.RESTING_HR]).by
            by.low > 0 || by.high < 0
        }
        assertTrue(out <= 24, "a margin without zero in $out of 300 where there is nothing")
    }

    @Test
    fun `nights that never follow each other are held against each other too`() {
        val sleep = assertNotNull(found(List(40) { i -> night(first + 2 * i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20) - if (third(i)) 40 else 0, with = third(i)) })[Measure.SLEEP_MINUTES])
        assertEquals(Answer.LOWER, sleep.answer)
        assertTrue(-40.0 in sleep.by.low..sleep.by.high, "${sleep.by}")
    }

    @Test
    fun `nights in a row tell less than as many that lie days apart`() {
        fun width(days: Int): Double {
            val by = assertNotNull(found(List(40) { i -> night(first + days * i, Measure.RESTING_HR to 58 + wobble(i, 5), with = i / 10 % 2 == 0).copy(off = false) })[Measure.RESTING_HR]).by
            return by.high - by.low
        }
        assertTrue(width(1) > 1.2 * width(4), "${width(1)} in a row, ${width(4)} apart")
    }

    @Test
    fun `with one thing compared, what is told is what the margin leaves in no doubt and is large enough to notice`() {
        var told = 0; var small = 0; var doubtful = 0
        repeat(2000) { seed ->
            val noise = Noise.series(Random(seed), 24)
            val sleep = assertNotNull(found(List(24) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + 15 * noise[i] - if (i % 4 == 0) 18 else 0, with = i % 4 == 0) })[Measure.SLEEP_MINUTES])
            val sure = sleep.by.low > 0 || sleep.by.high < 0
            val large = abs(sleep.by.value) >= 15
            assertEquals(sure && large, sleep.answer == Answer.HIGHER || sleep.answer == Answer.LOWER, "$sleep")
            if (sure && large) told++ else if (sure) small++ else if (large) doubtful++
        }
        assertTrue(minOf(told, small, doubtful) >= 50, "$told told, $small too small, $doubtful in doubt")
    }

    /** One in twenty of the comparisons comes out by luck, and a card has many of them. */
    @Test
    fun `the more habits are looked at, the surer each has to be`() {
        val chance = Random(4)
        val noise = Noise.series(Random(912), 120)
        val alone = List(120) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + 40 * noise[i] - if (third(i)) 20 else 0, with = third(i)) }
        assertEquals(Answer.LOWER, assertNotNull(found(alone)[Measure.SLEEP_MINUTES]).answer)
        val many = alone.map { n -> n.copy(habits = n.habits + (1..30).associate { "other $it" to (chance.nextInt(3) == 0) }) }
        val among = assertNotNull(found(many)[Measure.SLEEP_MINUTES])
        assertEquals(assertNotNull(found(alone)[Measure.SLEEP_MINUTES]).by, among.by, "the same difference")
        assertEquals(Answer.UNKNOWN, among.answer)
    }

    /** First each habit as a whole, and then the numbers of those that stand out. */
    @Test
    fun `how sure a number has to be, worked out by hand`() {
        fun limits(vararg byLuck: List<Double>) = TwoGroups.limits(byLuck.toList())
        val none = 0.0
        // Of four numbers the surest needs 0.0125, two of them 0.025, and so on.
        assertEquals(listOf(0.024), limits(listOf(0.9, 0.024, 0.012, 0.4)))
        assertEquals(listOf(none), limits(listOf(0.9, 0.04, 0.013, 0.4)))
        // The second habit is 0.06 as a whole, too much. Alone of two, the first one's numbers go by 0.025 and not by 0.05.
        assertEquals(listOf(0.0001, none), limits(listOf(0.0001, 0.04), listOf(0.03, 0.5)))
        assertEquals(listOf(0.02, none), limits(listOf(0.0001, 0.02), listOf(0.03, 0.5)))
        // And here it is 0.04, as sure as two of two have to be.
        assertEquals(listOf(0.04, 0.02), limits(listOf(0.0001, 0.04), listOf(0.02, 0.5)))
        // One with nothing to compare isn't looked at.
        assertEquals(listOf(0.04, none), limits(listOf(0.0001, 0.04), emptyList()))
        assertEquals(listOf(none), limits(emptyList()))
        assertEquals(emptyList(), limits())
    }

    /** What the app sees by itself is there for everybody, day after day. It must not make what one takes the trouble to write down harder to tell. */
    @Test
    fun `what the app knows by itself is judged apart from what is written down`() {
        val chance = Random(4)
        val noise = Noise.series(Random(912), 120)
        val nights = List(120) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + 40 * noise[i] - if (third(i)) 20 else 0, with = third(i), others = (1..30).associate { "other $it" to (chance.nextInt(3) == 0) }) }
        fun told(kinds: Map<String, Habits.Kind>) = Habits.of(nights, kinds = kinds).filterValues { it.told.isNotEmpty() }.keys
        val automatic = Habits.Kind(automatic = true)
        assertEquals(emptySet(), told(emptyMap()), "one of thirty-one")
        assertEquals(setOf(coffee), told((1..30).associate { "other $it" to automatic }), "written down on its own")
        assertEquals(setOf(coffee), told(mapOf(coffee to automatic)), "seen on its own")
        assertEquals(emptySet(), told((1..30).associate { "other $it" to automatic } + (coffee to automatic)), "one of thirty-one that nobody wrote down")
        val inOrder = Habits.of(nights, kinds = (1..30 step 2).associate { "other $it" to automatic }).keys.toList()
        assertEquals(inOrder.sorted(), inOrder)
    }

    /** Going to bed late changes nearly every number of a night. That says nothing of the coffee. */
    @Test
    fun `a sure habit beside it doesn't make a doubtful one sure`() {
        fun told(less: Int, beside: Boolean): Pair<Answer, Set<Answer>> {
            val nights = List(60) { i ->
                val late = i % 4 == 1
                fun more(by: Int) = if (late) by else 0
                night(
                    first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 45) - if (third(i)) less else 0, Measure.AWAKE to 40 + wobble(i, 8) + more(60),
                    Measure.BEDTIME to 1380 + wobble(i, 17) + more(120), Measure.RESTING_HR to 58 + wobble(i, 3) + more(12), with = third(i), others = if (beside) mapOf("late" to late) else emptyMap(),
                )
            }
            val found = Habits.of(nights)
            return found.getValue(coffee)[Measure.SLEEP_MINUTES]!!.answer to found["late"]?.differences.orEmpty().filter { it.measure != Measure.SLEEP_MINUTES }.map { it.answer }.toSet()
        }
        val alone = (0..60).map { told(it, beside = false).first }
        assertEquals(setOf(Answer.LOWER, Answer.UNKNOWN), alone.toSet())
        assertEquals(alone, (0..60).map { told(it, beside = true).first })
        assertEquals(setOf(Answer.HIGHER), told(0, beside = true).second)
    }

    /** One in twenty of what is told may be luck, of each habit. Where most of the habits say nothing, those that do have to be surer of each number. */
    @Test
    fun `the fewer habits stand out, the surer each number of them has to be`() {
        val chance = Random(4)
        val noise = Noise.series(Random(912), 120)
        // Half an hour more awake in no doubt, and a little less sleep in some.
        val nights = List(120) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + 40 * noise[i] - if (third(i)) 20 else 0, Measure.AWAKE to 30 + wobble(i, 5) + if (third(i)) 30 else 0, with = third(i)) }
        assertEquals(setOf(Measure.SLEEP_MINUTES, Measure.AWAKE), found(nights).told.map { it.measure }.toSet())
        val many = nights.map { n -> n.copy(habits = n.habits + (1..30).associate { "other $it" to (chance.nextInt(3) == 0) }) }
        assertEquals(setOf(Measure.AWAKE), found(many).told.map { it.measure }.toSet())
    }

    /** A late night began late: that is no news. How it was slept is. */
    @Test
    fun `what is part of a habit is never compared for it, and is for the others`() {
        val nights = List(60) { i ->
            night(first + i, Measure.BEDTIME to 1380 + wobble(i, 17) + if (third(i)) 90 else 0, Measure.SLEEP_MINUTES to 430 + wobble(i, 20) - if (third(i)) 60 else 0, with = third(i), others = mapOf("late" to third(i)))
        }
        val told = Habits.of(nights, kinds = mapOf("late" to Habits.Kind(automatic = true, same = setOf(Measure.BEDTIME)), coffee to Habits.Kind(automatic = true)))
        assertEquals(setOf(Measure.SLEEP_MINUTES), told.getValue("late").differences.map { it.measure }.toSet())
        assertEquals(setOf(Measure.SLEEP_MINUTES, Measure.BEDTIME), told.getValue(coffee).told.map { it.measure }.toSet())
    }

    /** Nor does it count among all that was looked at, which would make the rest harder to tell. */
    @Test
    fun `what is part of a habit doesn't count as one more look`() {
        fun answers(same: Set<Measure>, bed: Boolean) = (0..60).map { less ->
            val nights = List(60) { i ->
                night(first + i, *listOfNotNull(Measure.SLEEP_MINUTES to 430 + wobble(i, 45) - if (third(i)) less else 0, if (bed) Measure.BEDTIME to 1380 + wobble(i, 17) else null).toTypedArray(), with = third(i))
            }
            found(nights, kinds = mapOf(coffee to Habits.Kind(same = same)))[Measure.SLEEP_MINUTES]!!.answer
        }
        val alone = answers(emptySet(), bed = false)
        assertEquals(alone, answers(setOf(Measure.BEDTIME), bed = true))
        assertTrue(alone != answers(emptySet(), bed = true), "$alone")
    }

    /** Luck brings each of these about once in forty times. One such among four is no wonder, and four are. */
    @Test
    fun `a difference is told sooner when others are there too`() {
        val usual = mapOf(Measure.SLEEP_MINUTES to (430.0 to 45.0), Measure.AWAKE to (90.0 to 30.0), Measure.BEDTIME to (1300.0 to 45.0), Measure.RESTING_HR to (58.0 to 4.0))
        fun told(there: Set<Measure>) = found(List(60) { i ->
            night(first + i, *usual.map { (measure, of) -> measure to of.first + of.second * (wobble(i, 20) / 12.0 + if (measure in there && third(i)) 0.87 else 0.0) }.toTypedArray(), with = third(i))
        }).told.map { it.measure }.toSet()
        assertEquals(usual.keys, told(usual.keys))
        assertEquals(emptySet(), told(setOf(Measure.SLEEP_MINUTES)))
    }

    @Test
    fun `what else goes with it is told, but not what only goes with days off, for they are alike on both sides`() {
        val nights = List(90) { i ->
            val has = if (off(first + i)) i % 5 != 0 else i % 9 == 0
            night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20), with = has, others = mapOf("late" to (has && i % 4 != 0), "nap" to off(first + i), "noise" to (i % 2 == 0)))
        }
        val others = found(nights).others
        assertEquals(listOf("late"), others.map { it.habit })
        assertTrue(others.single().with - others.single().without >= 0.3, "$others")
    }

    /** What nobody noted on a night isn't a night without it. */
    @Test
    fun `what else goes with it counts only the nights that tell of it`() {
        val nights = List(60) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20), with = third(i), others = if (i % 2 == 0) mapOf("late" to third(i)) else emptyMap()) }
        assertEquals(listOf(Habits.Other("late", 1.0, 0.0)), found(nights).others)
    }

    /** A day of so many steps as most have isn't one of many. */
    @Test
    fun `what a night had neither much nor little of counts as not much among what else goes with it`() {
        val nights = List(60) { i ->
            // Much on three of four nights with it. Of the others one in four has much, one little, and two neither.
            val much = if (third(i)) i % 4 != 0 else i % 4 == 0
            val little = if (third(i)) false else i % 4 == 1
            val plain = night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20), with = third(i))
            if (much || little) plain.copy(habits = plain.habits + ("steps" to much)) else plain.copy(between = setOf("steps"))
        }
        val steps = found(nights).others.single()
        assertEquals("steps", steps.habit)
        assertEquals(0.75, steps.with, 0.001)
        assertEquals(0.25, steps.without, 0.03)
        // Neither on any night with it, and much on half of the others.
        val never = List(60) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20), with = third(i)).let { if (!third(i) && i % 2 == 0) it.copy(habits = it.habits + ("steps" to true)) else it.copy(between = setOf("steps")) } }
        assertEquals(0.0 to 0.5, found(never).others.single().let { it.with to (it.without * 10).roundToInt() / 10.0 })
    }

    @Test
    fun `what sets the two sides apart the most is ahead, and a quarter more of the nights isn't worth a word`() {
        val nights = List(120) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20), with = third(i), others = mapOf("half" to (i % 6 == 0), "quarter" to (i % 12 == 0), "whole" to third(i))) }
        assertEquals(listOf("whole", "half"), found(nights).others.map { it.habit })
    }

    @Test
    fun `what else goes with it takes five nights that tell of it, each with three around it that do`() {
        fun others(with: Int, without: Int) = found(List(40) { i ->
            val has = i % 4 == 0
            val told = if (has) i / 4 < with else i - i / 4 - 1 < without
            night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20), with = has, others = if (told) mapOf("late" to has) else emptyMap()).copy(off = false)
        }).others
        assertEquals(listOf(Habits.Other("late", 1.0, 0.0)), others(5, 3))
        assertEquals(emptyList(), others(4, 3))
        assertEquals(emptyList(), others(5, 2))
    }

    // ------------------------------------------------ What there is always some of: much, little or neither

    private fun amounts(days: Int, value: (Int) -> Number) = List(days) { i -> Habits.Amount(first + i, off(first + i), value(i).toDouble()) }

    @Test
    fun `a third of the days had much of it, a third little, and the others neither`() {
        val days = amounts(90) { i -> 8000 + 100 * wobble(i, 40) }
        val told = Habits.thirds(days)
        assertEquals(days.map { it.day }.toSet(), told.keys)
        for (answer in listOf(true, false, null)) assertEquals(30.0, told.values.count { it == answer }.toDouble(), 5.0, "$answer")
        val value = days.associate { it.day to it.value }
        assertTrue(told.filterValues { it == true }.keys.minOf(value::getValue) > told.filterValues { it == false }.keys.maxOf(value::getValue))
    }

    /** Who walks more in spring than in winter walks much on some days of both. */
    @Test
    fun `much is what is much among the days around it, before and after`() {
        val days = amounts(180) { i -> (if (i < 90) 4000 else 12_000) + 100 * wobble(i, 20) }
        val told = Habits.thirds(days)
        fun share(within: IntRange, answer: Boolean?) = within.count { told.getValue(first + it) == answer } / within.count().toDouble()
        for (season in listOf(0..45, 135..179)) for (answer in listOf(true, false)) assertEquals(1 / 3.0, share(season, answer), 0.1, "$season $answer")
        // The last days before the change know what comes after it, and the first ones after it what came before.
        assertEquals(0.0, share(75..89, true))
        assertEquals(0.0, share(90..104, false))
    }

    @Test
    fun `a day off is held only against days off`() {
        val days = amounts(90) { i -> (if (off(first + i)) 3000 else 9000) + 100 * wobble(i, 15) }
        val told = Habits.thirds(days)
        for (kind in listOf(true, false)) {
            val of = days.filter { it.off == kind }.map { told.getValue(it.day) }
            for (answer in listOf(true, false)) assertEquals(1 / 3.0, of.count { it == answer } / of.size.toDouble(), 0.1, "off $kind, $answer")
        }
    }

    @Test
    fun `nine days around it are needed to tell, itself among them`() {
        fun told(days: Int) = Habits.thirds(List(days) { i -> Habits.Amount(first + i, false, 1000.0 * i) })
        assertEquals(emptyMap(), told(8))
        assertEquals(mapOf(0L to false, 1L to false, 2L to false, 3L to null, 4L to null, 5L to null, 6L to true, 7L to true, 8L to true), told(9).mapKeys { it.key - first })
        assertEquals(listOf(false, false, false, false, null, null, true, true, true, true), told(10).values.toList(), "one just at the edge has much, or little")
        val apart = List(8) { i -> Habits.Amount(first + i, false, 1000.0 * i) }
        assertEquals(9, Habits.thirds(apart + Habits.Amount(first + Habits.REACH_DAYS, false, 9000.0)).size)
        assertEquals(emptyMap(), Habits.thirds(apart + Habits.Amount(first + 7 + Habits.REACH_DAYS + 1, false, 9000.0)))
    }

    /** A week in bed would make every other day one of many steps. */
    @Test
    fun `an unusual day doesn't say what is much, but is told whether it had much`() {
        val ill = (30 until 40).mapTo(HashSet()) { first + it }
        fun day(i: Int) = 8000 + 100 * wobble(i, 40)
        val told = Habits.thirds(amounts(90) { i -> if (first + i in ill) 200 else day(i) }, ill)
        assertEquals(Habits.thirds(amounts(90, ::day).filter { it.day !in ill }), told - ill)
        assertEquals(setOf<Boolean?>(false), ill.map { told[it] }.toSet())
    }

    @Test
    fun `days that all have as much of it have neither much nor little`() {
        val told = Habits.thirds(amounts(60) { 1380 })
        assertEquals(60, told.size)
        assertEquals(setOf<Boolean?>(null), told.values.toSet())
        assertEquals(emptyMap(), Habits.thirds(emptyList()))
    }

    /** Every day has 30 in the morning and 60 later on. */
    @Test
    fun `a day read only in the evening is held against the evenings of the others`() {
        fun day(hours: IntRange, more: Int = 0) = hours.map { it to (if (it < 14) 30.0 else 60.0) + more }
        val days = List(9) { day(8..21) } + listOf(day(16..21), day(8..13, more = 10), day(17..21, more = 40), emptyList())
        val told = Habits.besideTheHour(days.withIndex().associate { (i, hours) -> first + i to hours })
        assertEquals((first..first + 10).toSet(), told.keys, "five hours say nothing of a day")
        assertEquals(0.0, told.getValue(first + 9), 1e-9)
        assertEquals(9.0, told.getValue(first + 10), 1e-9)
        assertEquals(-6.0 / 14, told.getValue(first), 1e-9)
        assertEquals(emptyMap(), Habits.besideTheHour(emptyMap()))
    }

    // ------------------------------------------------ The last four weeks against the four before them

    private val last = first + 2 * Habits.PERIOD_DAYS - 1

    /** Eight weeks of nights, each told whether it is one of the last four. */
    /** That a day had more steps than most doesn't say how many those are. */
    @Test
    fun `how much there was of it is told of the nights that are held against each other`() {
        val nights = List(60) { i -> night(first + i, with = third(i), others = mapOf("nap" to third(i))).copy(amounts = mapOf(coffee to if (third(i)) 3.0 + i % 2 else 1.0)) }
        val far = night(first + 200).copy(amounts = mapOf(coffee to 50.0))
        assertEquals(3.5 to 1.0, found(nights + far).amounts)
        assertEquals(null, found(nights + far, "nap").amounts, "of a nap there isn't always some")
        assertEquals(1.0, found(nights.map { if (it.day % 2 == 0L) it else it.copy(amounts = emptyMap()) }).amounts?.second, "some that nobody measured")
        assertEquals(null, found(nights.map { if (third((it.day - first).toInt())) it else it.copy(amounts = emptyMap()) }).amounts, "one side that nobody measured")
    }

    private fun weeks(night: (i: Int, lately: Boolean) -> Habits.Night) = List(2 * Habits.PERIOD_DAYS) { i -> night(i, i >= Habits.PERIOD_DAYS) }

    @Test
    fun `the last four weeks are held against the four before them, and no other night counts`() {
        val nights = weeks { i, lately -> night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20) - if (lately) 30 else 0) }
        val found = Habits.lately(nights + listOf(first - 1, last + 1).map { night(it, Measure.SLEEP_MINUTES to 100) }, last)
        assertEquals((last downTo last - 27).toList() to (last - 28 downTo first).toList(), found.with to found.without)
        val sleep = assertNotNull(found[Measure.SLEEP_MINUTES])
        assertEquals(Answer.LOWER, sleep.answer)
        assertEquals(400.0, sleep.with, 4.0)
        assertEquals(-30.0, sleep.by.value, 4.0)
        assertEquals(28, sleep.by.nights)
    }

    @Test
    fun `more days off than in the weeks before are no longer nights`() {
        // Holidays: every other of the last mornings was free, and those nights are an hour longer now as before.
        val nights = weeks { i, lately ->
            val free = if (lately) i % 2 == 0 else off(first + i)
            night(first + i, Measure.SLEEP_MINUTES to 420 + wobble(i, 20) + if (free) 60 else 0).copy(off = free)
        }
        val sleep = assertNotNull(Habits.lately(nights, last)[Measure.SLEEP_MINUTES])
        assertTrue(sleep.answer != Answer.HIGHER && abs(sleep.by.value) < 8, "$sleep")
    }

    @Test
    fun `a month off is held only against the free days before it, and the nights of both are counted whole`() {
        for (freeBefore in listOf(true, false)) {
            val nights = weeks { i, lately ->
                val free = lately || freeBefore && off(first + i)
                night(first + i, Measure.SLEEP_MINUTES to 420 + wobble(i, 20) + if (free) 60 else 0).copy(off = free)
            }
            val found = Habits.lately(nights, last)
            assertEquals(28 to 28, found.with.size to found.without.size)
            val sleep = found[Measure.SLEEP_MINUTES]
            if (freeBefore) assertTrue(assertNotNull(sleep).answer != Answer.HIGHER && abs(sleep.by.value) < 8, "$sleep") else assertEquals(null, sleep, "no free day to hold them against")
        }
    }

    @Test
    fun `a marked night counts in neither of the two periods`() {
        val ill = listOf(first + 5, first + 6, last - 3, last - 2, last - 1).toSet()
        val nights = weeks { i, _ -> night(first + i, Measure.RESTING_HR to 58 + wobble(i, 2) + if (first + i in ill) 15 else 0) }
        val found = Habits.lately(nights, last, ill)
        assertEquals(25 to 26, found.with.size to found.without.size)
        assertTrue((found.with + found.without).none { it in ill })
        assertEquals(58.0, assertNotNull(found[Measure.RESTING_HR]).with, 1.0)
    }

    @Test
    fun `a period with few nights isn't held against the other, and it says how many there are`() {
        val nights = weeks { i, _ -> night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20)) }
        for ((kept, told) in listOf(9 to 0, 10 to 1)) {
            val few = Habits.lately(nights.drop(Habits.PERIOD_DAYS - kept), last)
            assertEquals(Triple(28, kept, told), Triple(few.with.size, few.without.size, few.differences.size), "few before")
            val now = Habits.lately(nights.dropLast(Habits.PERIOD_DAYS - kept), last)
            assertEquals(Triple(kept, 28, told), Triple(now.with.size, now.without.size, now.differences.size), "few now")
        }
    }

    @Test
    fun `a bedtime that varies less is told, whatever the hour, and going to bed later before days off is no variation`() {
        val nights = weeks { i, lately ->
            val usual = 23 * 60 + if (off(first + i)) 90 else 0
            night(first + i, Measure.BEDTIME to Math.floorMod(usual + wobble(i, if (lately) 10 else 60), 1440), with = third(i))
        }
        val found = Habits.lately(nights, last)
        val varies = assertNotNull(found[Measure.BEDTIME_OFF])
        assertEquals(Answer.LOWER, varies.answer)
        assertEquals(5.5, varies.with, 2.0)
        assertEquals(30.0, varies.without, 6.0)
        assertTrue(assertNotNull(found[Measure.BEDTIME]).answer !in setOf(Answer.HIGHER, Answer.LOWER), "the hour is the same")
        assertEquals(null, found(nights)[Measure.BEDTIME_OFF], "one night isn't more even than another")
    }

    @Test
    fun `how far a bedtime is off goes by the middle one of enough nights of its kind of day`() {
        fun off(nights: List<Habits.Night>) = assertNotNull(Habits.lately(nights, last)[Measure.BEDTIME_OFF])
        // Half an hour before eleven and half an hour after it. The middle of ten nights lies closer to them than the hour they really go by.
        val either = weeks { i, _ -> night(first + i, Measure.BEDTIME to 23 * 60 + if (i % 2 == 0) 30 else -30).copy(off = false) }
        assertEquals(30 * sqrt(10 / 9.0), off(either.take(38)).with, 0.01)
        // One at three in the morning doesn't make the others less even.
        assertEquals(0.0, off(weeks { i, _ -> night(first + i, Measure.BEDTIME to if (i == 40) 180 else 23 * 60).copy(off = false) }).with, 0.01)
        // Two free nights have no middle.
        val free = weeks { i, lately -> night(first + i, Measure.BEDTIME to 23 * 60 + wobble(i, 10)).copy(off = if (lately) i == 30 || i == 40 else i % 4 == 0) }
        assertEquals(26, off(free).by.nights)
    }

    @Test
    fun `how far off each night began is known night by night, by the ones the four weeks go by`() {
        val either = weeks { i, _ -> night(first + i, Measure.BEDTIME to 23 * 60 + if (i % 2 == 0) 30 else -30).copy(off = false) }
        val ill = setOf(first + 3, first + 4, first + 40, first + 41)
        val off = Habits.bedtimesOff(either + night(first - 1, Measure.BEDTIME to 60), last, ill)
        assertEquals(either.map { it.day }.toSet() - ill, off.keys)
        assertTrue(off.values.all { abs(it - 30 * sqrt(26 / 25.0)) < 0.01 }, "eleven, the middle of 26 nights, lies half an hour from each: $off")
        val told = assertNotNull(Habits.lately(either, last, ill)[Measure.BEDTIME_OFF])
        assertEquals(off.values.first(), told.with, 0.001)
        assertEquals(off.values.last(), told.without, 0.001)
    }

    @Test
    fun `what was done more often lately is told beside what changed`() {
        val nights = weeks { i, lately -> night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20), with = lately && i % 2 == 0, others = mapOf("noise" to (i % 4 == 0))) }
        val others = Habits.lately(nights, last).others
        assertEquals(listOf(coffee), others.map { it.habit })
        assertEquals(0.5 to 0.0, others.single().with to others.single().without)
    }

    @Test
    fun `a month is held against another, however long ago it was, and no other night counts`() {
        val before = first..first + 30
        val now = first + 92..first + 121
        val nights = (before.first - 1..now.last + 1).map { day ->
            val i = (day - first).toInt()
            night(day, Measure.SLEEP_MINUTES to when (day) { in now -> 400 + wobble(i, 20); in before -> 430 + wobble(i, 20); else -> 100 })
        }
        val found = Habits.between(nights, now, before)
        assertEquals(now.reversed().toList() to before.reversed().toList(), found.with to found.without, "each from its first day to its last, newest first")
        val sleep = assertNotNull(found[Measure.SLEEP_MINUTES])
        assertEquals(Answer.LOWER, sleep.answer)
        assertEquals(-30.0, sleep.by.value, 4.0)
        assertEquals(30, sleep.by.nights, "the last night of one is as near to the first of the other as any")
    }

    /** Held against the weeks around it, each month would have as many days with many steps as any other. */
    @Test
    fun `what a month had much of goes by the days of both months together`() {
        val before = first..first + 30
        val now = first + 240..first + 269
        // Eight fewer every day: little beside how the days of any month differ, and more than that after eight of them. A day off has many more in any month.
        fun steps(day: Long) = (day - first).toInt().let { i -> 9_000.0 - 8 * i + 50 * wobble(i, 20) + if (off(day)) 10_000 else 0 }
        val days = before.first..now.last
        val much = Habits.thirds(days.map { Habits.Amount(it, off(it), steps(it)) })
        val nights = days.map { day ->
            night(day, Measure.SLEEP_MINUTES to 430 + wobble((day - first).toInt(), 20), with = much[day])
                .copy(between = if (much[day] == null) setOf(coffee) else emptySet(), amounts = mapOf(coffee to steps(day)))
        }
        val by = nights.filter { it.day in now }.let { month -> month.count { it.habits[coffee] == true }.toDouble() / month.size }
        assertTrue(by > 0.2, "beside its own weeks the month has $by of them, as any has")
        val steps = Habits.between(nights, now, before).others.single()
        assertEquals(coffee to 0.0, steps.habit to steps.with)
        assertEquals(2 / 3.0, steps.without, 0.08, "the third with the most is all of it in the month before")
        // Eight days off can't say what is much on one, whatever the weeks around each of them say.
        val known = before.filter(::off).take(6) + now.filter(::off).take(2)
        val few = nights.map { night ->
            val of = known.indexOf(night.day)
            if (!off(night.day)) night
            else night.copy(
                habits = if (of >= 0 && of % 2 == 0) mapOf(coffee to true) else emptyMap(), between = if (of % 2 == 1) setOf(coffee) else emptySet(),
                amounts = if (of >= 0) night.amounts else emptyMap(),
            )
        }
        assertEquals(Habits.between(nights.filter { !off(it.day) }, now, before).others, Habits.between(few, now, before).others, "only the workdays tell it")
    }

    /** How one woke up comes after the night, so it is no habit: it tells the nights apart, and they keep what was before them. */
    @Test
    fun `nights are held against each other by how they turned out, and some turned out neither way`() {
        // Rested after the longest nights, tired after the shortest and a coffee, and neither after the others.
        val nights = List(60) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 17) - 30 * (i % 3), Measure.ENERGY to 4 - i % 3, with = i % 3 == 2) }
        val ill = setOf(first + 30, first + 32)
        val found = Habits.byOutcome(nights.reversed(), ill, setOf(Measure.ENERGY)) { night ->
            when (night.values[Measure.ENERGY]) {
                4.0 -> true
                2.0 -> false
                else -> null
            }
        }
        assertEquals((59 downTo 0).filter { it % 3 == 0 && it != 30 }.map { first + it }, found.with)
        assertEquals((59 downTo 0).filter { it % 3 == 2 && it != 32 }.map { first + it }, found.without)
        val sleep = assertNotNull(found[Measure.SLEEP_MINUTES])
        assertEquals(Answer.HIGHER, sleep.answer)
        assertEquals(60.0, sleep.by.value, 4.0)
        assertEquals(null, found[Measure.ENERGY], "that is how they were told apart")
        assertEquals(listOf(coffee to (0.0 to 1.0)), found.others.map { it.habit to (it.with to it.without) })
    }

    @Test
    fun `without any night there are none to hold against each other`() {
        assertEquals(Habits.Found(emptyList(), emptyList(), emptyList(), emptyList()), Habits.lately(emptyList(), last))
    }

    // ------------------------------------------------ How often it is wrong, on made-up lives

    /**
     * How much of what sets a night apart the next one still has, as 46 people slept (docs/motor-de-descobertas.md): an hour less asleep says next to nothing
     * of the night after, while a heart that beats faster does.
     */
    private val lingers = mapOf(
        Measure.SLEEP_MINUTES to 0.11, Measure.DEEP to 0.0, Measure.REM to 0.0, Measure.AWAKE to 0.23, Measure.BEDTIME to 0.32,
        Measure.RESTING_HR to 0.48, Measure.HRV to 0.42, Measure.SPO2 to 0.3,
    )

    /** One in twenty by luck. More often would be wrong, and more seldom would hide what did change. */
    @Test
    fun `four weeks are told apart by each number as surely as its nights go along with each other`() {
        val nights = mapOf(
            Measure.SLEEP_MINUTES to (430.0 to 45.0), Measure.DEEP to (75.0 to 15.0), Measure.REM to (95.0 to 18.0), Measure.AWAKE to (45.0 to 12.0), Measure.BEDTIME to (1380.0 to 35.0),
            Measure.RESTING_HR to (58.0 to 2.5), Measure.HRV to (ln(45.0) to 0.18), Measure.SPO2 to (95.0 to 1.8),
        )
        val runs = 400
        val out = nights.keys.associateWithTo(sortedMapOf()) { 0 }
        repeat(runs) { seed ->
            val random = Random(seed)
            val noise = nights.keys.associateWith { Noise.series(random, 2 * Habits.PERIOD_DAYS, lingers.getValue(it)) }
            val lived = weeks { i, _ ->
                night(first + i, *nights.map { (measure, usual) -> measure to (usual.first + usual.second * noise.getValue(measure)[i]).let { if (measure == Measure.HRV) exp(it) else it } }.toTypedArray())
            }
            for (it in Habits.lately(lived, last).differences) if (it.by.low > 0 || it.by.high < 0) out.computeIfPresent(it.measure) { _, n -> n + 1 }
        }
        assertTrue(out.values.all { it in 8..32 }, "margins without zero where there is nothing, of $runs: $out")
    }

    @Test
    fun `three quarters of an hour less asleep every night for four weeks are told in most lives`() {
        val runs = 200
        val told = (0 until runs).count { seed ->
            val nights = life(Random(7000 + seed), 56, wanders = 0.0).mapIndexed { i, n -> if (i < 28) n else n.copy(values = n.values + (Measure.SLEEP_MINUTES to n.values.getValue(Measure.SLEEP_MINUTES) - 45)) }
            assertNotNull(Habits.lately(nights, last)[Measure.SLEEP_MINUTES]).answer == Answer.LOWER
        }
        assertTrue(told >= runs * 0.55, "told in $told of $runs")
    }

    /** Five numbers of the night, each its own way, with a habit now and then in runs, one before days off and one that began lately. The body itself [wanders] slowly. */
    private fun life(random: Random, nights: Int, wanders: Double = 0.03, effect: (habit: Int, measure: Measure) -> Double = { _, _ -> 0.0 }): List<Habits.Night> {
        val measures = listOf(Measure.SLEEP_MINUTES to 45.0, Measure.RESTING_HR to 2.5, Measure.HRV to 0.18, Measure.AWAKE to 12.0, Measure.RATING to 0.8)
        val middle = mapOf(Measure.SLEEP_MINUTES to 430.0, Measure.RESTING_HR to 58.0, Measure.HRV to ln(45.0), Measure.AWAKE to 25.0, Measure.RATING to 3.5)
        val noise = measures.associate { it.first to Noise.series(random, nights, lingers[it.first] ?: 0.3) }
        val gaussian = random.asJavaRandom()
        val level = measures.associateTo(HashMap()) { it.first to 0.0 }
        var run = false
        return List(nights) { i ->
            val day = first + i
            run = if (run) random.nextDouble() < 0.75 else random.nextDouble() < 0.1
            val habits = listOf(random.nextDouble() < 0.35, random.nextDouble() < if (off(day)) 0.45 else 0.06, run, i > nights - minOf(nights / 2, 60) && random.nextDouble() < 0.4)
            Habits.Night(
                day, off(day), habits.withIndex().associate { "habit ${it.index}" to it.value },
                measures.associate { (measure, spread) ->
                    level[measure] = level.getValue(measure) + wanders * gaussian.nextGaussian()
                    val gap = if (off(day) && measure == Measure.SLEEP_MINUTES) 0.8 else 0.0
                    val moved = noise.getValue(measure)[i] + level.getValue(measure) + gap + habits.indices.sumOf { if (habits[it]) effect(it, measure) else 0.0 }
                    val value = middle.getValue(measure) + spread * moved
                    measure to when (measure) {
                        Measure.HRV -> exp(value)
                        Measure.RESTING_HR -> value.roundToInt().toDouble()
                        Measure.RATING -> value.roundToInt().coerceIn(1, 5).toDouble()
                        else -> value.coerceAtLeast(0.0)
                    }
                },
            )
        }
    }

    /** Not each of its numbers: the whole card. */
    @Test
    fun `a card about nothing says nothing in about nineteen of twenty lives`() {
        for (nights in listOf(35, 90, 365)) {
            val runs = 300
            val wrong = (0 until runs).count { seed -> Habits.of(life(Random(1000 + seed), nights)).values.any { it.told.isNotEmpty() } }
            assertTrue(wrong <= runs * 0.08, "something told in $wrong of $runs lives of $nights nights with nothing there")
        }
    }

    @Test
    fun `four weeks like the four before them say nothing in about nineteen of twenty lives`() {
        val runs = 400
        val wrong = (0 until runs).count { seed -> Habits.lately(life(Random(3000 + seed), 56, wanders = 0.0), last).told.isNotEmpty() }
        assertTrue(wrong <= runs * 0.08, "something told in $wrong of $runs lives in which nothing changed")
    }

    @Test
    fun `a month like the one three months before it says nothing in about nineteen of twenty lives`() {
        val runs = 400
        val wrong = (0 until runs).count { seed ->
            Habits.between(life(Random(9000 + seed), 122, wanders = 0.0), first + 92..first + 121, first..first + 30).told.isNotEmpty()
        }
        assertTrue(wrong <= runs * 0.08, "something told in $wrong of $runs lives in which nothing changed")
    }

    /** A watch can even its resting number out over days. It then moves slowly by itself, and a month can lie apart from the next for no reason. */
    @Test
    fun `a number that lingers from night to night has to be surer`() {
        val runs = 2000
        fun out(carry: Double, of: (List<Habits.Night>) -> Habits.Found): Int = (0 until runs).count { seed ->
            val noise = Noise.series(Random(seed), 56, carry)
            // Runs of a week with it and a week without, as a trip or an illness has.
            val by = assertNotNull(of(weeks { i, _ -> night(first + i, Measure.RESTING_HR to 58 + 2.5 * noise[i], with = i / 7 % 2 == 0) })[Measure.RESTING_HR]).by
            by.low > 0 || by.high < 0
        }
        // Going by what nights usually have of the one before, it is one in four.
        val lingers = out(0.8) { Habits.lately(it, last) }
        assertTrue(lingers <= runs * 0.12, "a month apart from the next in $lingers of $runs")
        val alone = out(0.0) { Habits.lately(it, last) }
        assertTrue(alone <= runs * 0.05, "and in $alone when a night has nothing of the one before it")
        val weeks = out(0.8) { found(it) }
        assertTrue(weeks <= runs * 0.05, "weeks with it apart from those without in $weeks of $runs")
    }

    /** In most people the heart of a night is much like that of the night before it. A few weeks in which it goes up and down say little against that. */
    @Test
    fun `what usually lasts into the next night has to be surer, whatever a few weeks look like`() {
        fun width(measure: Measure, spread: Double): Double {
            val by = assertNotNull(Habits.lately(weeks { i, _ -> night(first + i, measure to 100 + spread * if (i % 2 == 0) 1 else -1) }, last)[measure]).by
            return (by.high - by.low) / spread
        }
        assertTrue(width(Measure.RESTING_HR, 10.0) > 1.25 * width(Measure.SLEEP_MINUTES, 60.0), "${width(Measure.RESTING_HR, 10.0)} of the heart, ${width(Measure.SLEEP_MINUTES, 60.0)} of the sleep")
    }

    @Test
    fun `a strong effect is found within two months, and its margin holds it`() {
        var there = 0; var told = 0; var held = 0; var alike = 0; val runs = 200
        repeat(runs) { seed ->
            // The heart three and a half beats faster on the nights with the first habit.
            val heart = Habits.of(life(Random(seed), 60) { habit, measure -> if (habit == 0 && measure == Measure.RESTING_HR) 1.4 else 0.0 })
                .getValue("habit 0")[Measure.RESTING_HR]!!
            there++
            if (heart.answer == Answer.HIGHER) told++
            if (heart.answer == Answer.ALIKE) alike++
            if (3.5 in heart.by.low..heart.by.high) held++
        }
        assertTrue(told >= there * 0.9, "told in $told of $there")
        assertTrue(held >= there * 0.91, "the margin holds it in $held of $there")
        assertEquals(0, alike)
    }

    @Test
    fun `alike is hardly ever said of what does make a difference`() {
        var wrong = 0; var right = 0; val runs = 200
        repeat(runs) { seed ->
            // Just past what can be noticed: 2.2 beats.
            val nights = life(Random(5000 + seed), 200) { habit, measure -> if (habit == 0 && measure == Measure.RESTING_HR) 2.2 / 2.5 else 0.0 }
            val found = Habits.of(nights)
            if (found.getValue("habit 0")[Measure.RESTING_HR]!!.answer == Answer.ALIKE) wrong++
            if (found.getValue("habit 2")[Measure.RESTING_HR]!!.answer == Answer.ALIKE) right++
        }
        assertTrue(wrong <= runs * 0.05, "alike in $wrong of $runs")
        // The habit that makes no difference comes in runs of nights, and a heart that beats faster lingers: such nights tell less than as many on their own.
        assertTrue(right >= runs * 0.7, "alike in $right of $runs where it was")
    }

    @Test
    fun `the habit that weighs the most is the one whose difference is the largest beside what can be noticed`() {
        val nights = List(120) { i ->
            night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 15) - (if (third(i)) 30 else 0) - (if (i % 4 == 0) 75 else 0), with = third(i), others = mapOf("noise" to (i % 4 == 0), "nothing" to (i % 5 == 0)))
        }
        val found = Habits.of(nights)
        assertTrue(found.getValue("noise").weight > found.getValue(coffee).weight && found.getValue(coffee).weight > 1, "${found.mapValues { it.value.weight }}")
        assertEquals(0.0, found.getValue("nothing").weight)
        assertEquals(5.0, found.getValue("noise").weight, 0.6)
    }

    @Test
    fun `what is told of a habit begins with the largest difference and leaves out the others`() {
        val nights = List(120) { i ->
            night(first + i, Measure.AWAKE to 20 + wobble(i, 5) + (if (third(i)) 15 else 0), Measure.RESTING_HR to 56 + wobble(i, 2) + (if (third(i)) 8 else 0), Measure.SPO2 to 96 + wobble(i, 2), with = third(i))
        }
        assertEquals(listOf(Measure.RESTING_HR, Measure.AWAKE), found(nights).told.map { it.measure })
    }

    @Test
    fun `the days are read as they are and in any order`() {
        val nights = List(60) { i -> night(first + i, Measure.SLEEP_MINUTES to 430 + wobble(i, 20) - if (third(i)) 40 else 0, with = third(i)) }
        assertEquals(Habits.of(nights), Habits.of(nights.shuffled(Random(1))))
        assertEquals(emptyMap(), Habits.of(emptyList()))
    }
}
