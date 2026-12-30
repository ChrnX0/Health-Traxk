package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.discovery.DayNumbers.Series
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Made-up days, and what is told of the last four weeks against the four before them. */
class DayNumbersTest {
    private val first = 20_000L
    private val last = first + 2 * DayNumbers.PERIOD_DAYS - 1

    /** Never the same two days in a row, and nothing in it goes along with a week. */
    private fun wobble(i: Int, most: Int) = i * 37 % (2 * most + 1) - most

    /** Eight weeks of days, [lately] being the last four. */
    private fun days(source: String? = null, value: (i: Int, lately: Boolean) -> Number) =
        List(2 * DayNumbers.PERIOD_DAYS) { i -> Reading(first + i, value(i, i >= DayNumbers.PERIOD_DAYS).toDouble(), source) }

    private fun told(days: List<Reading>, noticeable: Noticeable? = Noticeable(1_000.0), unusual: Set<Long> = emptySet(), calendar: WorkCalendar? = null) =
        DayNumbers.lately(listOf(Series("steps", days, noticeable)), last, unusual, calendar).singleOrNull()

    @Test
    fun `more steps in the last four weeks are told, and by how much`() {
        val steps = told(days { i, lately -> 7_000 + 50 * wobble(i, 20) + if (lately) 2_000 else 0 })!!
        assertEquals("steps" to Answer.HIGHER, steps.key to steps.answer)
        assertEquals(2_000.0, steps.by.value, 150.0)
        assertTrue(2_000.0 in steps.by.low..steps.by.high && steps.by.low > 0, "${steps.by}")
        assertEquals(28, steps.by.nights, "the days of the last weeks")
        assertEquals(steps.by.value / 1_000, steps.weight, 0.001, "twice what is worth a word")
        assertEquals(Answer.LOWER, told(days { i, lately -> 7_000 + 50 * wobble(i, 20) - if (lately) 2_000 else 0 })!!.answer)
    }

    @Test
    fun `days like those before are told as alike, and days too far apart from each other as unknown`() {
        assertEquals(Answer.ALIKE, told(days { i, _ -> 7_000 + 50 * wobble(i, 20) })!!.answer)
        assertEquals(Answer.UNKNOWN, told(days { i, _ -> 7_000 + 300 * wobble(i, 20) })!!.answer)
        assertEquals(Answer.ALIKE, told(days { i, lately -> 7_000 + 5 * wobble(i, 20) + if (lately) 400 else 0 })!!.answer, "sure, and too little to matter")
    }

    @Test
    fun `no other day counts`() {
        val days = days { i, lately -> 7_000 + 50 * wobble(i, 20) + if (lately) 2_000 else 0 }
        assertEquals(told(days), told(listOf(Reading(first - 1, 90_000.0)) + days + Reading(last + 1, 0.0)))
    }

    @Test
    fun `each of the two periods needs ten days with a number`() {
        assertEquals(10, DayNumbers.MIN_DAYS)
        val days = days { i, _ -> 7_000 + 50 * wobble(i, 20) }
        for ((kept, there) in listOf(9 to false, 10 to true)) {
            assertEquals(there, told(days.drop(28 - kept)) != null, "$kept days before")
            assertEquals(there, told(days.dropLast(28 - kept)) != null, "$kept days now")
        }
        val without = days.map { if ((it.day - first) % 28 >= 9) it.copy(value = Double.NaN) else it }
        assertEquals(null, told(without), "what isn't a number is no day")
    }

    @Test
    fun `an unusual day counts in neither of the two periods`() {
        val ill = (last - 9..last - 3).toSet()
        val days = days { i, _ -> if (first + i in ill) 200 else 7_000 + 50 * wobble(i, 20) }
        assertEquals(Answer.ALIKE, told(days, unusual = ill)!!.answer)
        assertEquals(21, told(days, unusual = ill)!!.by.nights)
        assertTrue(told(days)!!.by.value < -500, "they would have told")
    }

    @Test
    fun `more days off than in the weeks before are no fewer steps`() {
        // On a day off half as many, now as before; and of the last weeks half were off.
        val week = WorkCalendar(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))
        val rest = (0..27 step 2).map { last - it }.toSet()
        val calendar = week.copy(marked = rest.map { LocalDate.ofEpochDay(it).let { d -> MarkedDays(d, d, works = false, everyYear = false) } })
        val days = days { i, _ -> 50 * wobble(i, 20) + if (calendar.works(LocalDate.ofEpochDay(first + i))) 9_000 else 4_500 }
        val held = told(days, calendar = calendar)!!
        assertTrue(held.answer !in setOf(Answer.LOWER, Answer.HIGHER) && abs(held.by.value) < 400, "$held")
        assertTrue(told(days)!!.by.value < -800, "without the calendar it looks like fewer")
    }

    @Test
    fun `numbers of two sources are never held against each other`() {
        // The new watch counts a fifth more of the same days.
        val changed = days { i, lately -> (7_000 + 50 * wobble(i, 20)) * if (lately) 1.2 else 1.0 }.map { it.copy(source = if (it.day >= first + 28) "new" else "old") }
        assertEquals(null, told(changed))
        val late = days { i, _ -> 7_000 + 20 * wobble(i, 20) }.map { if (it.day >= first + 40) it.copy(value = it.value * 1.2, source = "new") else it.copy(source = "old") }
        assertEquals(12 to Answer.ALIKE, told(late)!!.let { it.by.nights to it.answer }, "only the twelve days still counted by the old one")
    }

    @Test
    fun `a number that nobody looked at closer goes by how far its own days lie apart`() {
        // From -20 to 20 all as often: nine in ten of a normal curve that wide would lie within 32 of each other, a quarter of whose spread is worth a word.
        val climbed = told(days { i, lately -> 300 + wobble(i, 20) + if (lately) 40 else 0 }, noticeable = null)!!
        assertEquals(Answer.HIGHER, climbed.answer)
        assertEquals(40.0, climbed.by.value, 3.0)
        assertTrue(climbed.noticeable in 3.0..8.0, "$climbed")
        val steady = told(days { _, lately -> if (lately) 301 else 300 }, noticeable = null)!!
        assertEquals(Answer.ALIKE, steady.answer)
        assertEquals(3.0, steady.noticeable, 0.01, "one in a hundred of itself is the least of one that hardly moves")
        assertEquals(null, told(days { _, _ -> 0 }, noticeable = null), "nothing at all has nothing worth a word")
    }

    @Test
    fun `where a part of itself is worth a word of a number, who has little of it is told of less`() {
        fun told(usual: Int, part: Double, wobble: Double = 0.05) =
            told(days { i, lately -> usual * (1 + wobble * wobble(i, 20) / 20) * if (lately) 1 - part else 1.0 }, Noticeable(0.1, ofItself = true))!!
        for (usual in listOf(20, 100)) {
            val less = told(usual, part = 0.15)
            assertEquals(Answer.LOWER, less.answer, "$less")
            assertEquals(usual * 0.1, less.noticeable, usual * 0.002, "a tenth of what one had before")
            assertEquals(Answer.ALIKE, told(usual, part = 0.04).answer, "of $usual")
            assertEquals(Answer.LOWER, told(usual, part = 0.15, wobble = 0.0).answer, "of $usual, on days that are all alike")
        }
        assertEquals(null, told(days { _, _ -> 0 }, Noticeable(0.1, ofItself = true)), "nothing at all has no part of itself")
        assertEquals(2.0, Noticeable(0.1, ofItself = true).from(-20.0), "a number below zero has as large a tenth")
    }

    @Test
    fun `days that are all alike are held against each other too`() {
        assertEquals(Answer.ALIKE, told(days { _, _ -> 7_000 })!!.answer)
        val jumped = told(days { _, lately -> if (lately) 9_000 else 7_000 })!!
        assertEquals(Answer.HIGHER to 2_000.0, jumped.answer to jumped.by.value)
    }

    @Test
    fun `the more numbers are looked at, the surer each has to be, and those of another group don't count`() {
        // On its own it is just sure enough.
        val doubtful = days { i, lately -> 7_000 + 220 * wobble(i, 20) + if (lately) 3_200 else 0 }
        val quiet = List(12) { n -> Series("quiet$n", days { i, _ -> 7_000 + 220 * wobble(i + 3 * n, 20) }, Noticeable(1_000.0), group = "quiet") }
        fun answer(others: List<Series>, group: String) = DayNumbers.lately(others + Series("steps", doubtful, Noticeable(1_000.0), group = group), last).last().also { assertEquals("steps", it.key) }.answer
        assertEquals(Answer.HIGHER, answer(emptyList(), "steps"))
        assertEquals(Answer.UNKNOWN, answer(quiet, "quiet"))
        val sure = Series("sure", days { i, lately -> 7_000 + 50 * wobble(i, 20) + if (lately) 3_000 else 0 }, Noticeable(1_000.0), group = "sure")
        assertEquals(Answer.HIGHER, answer(listOf(sure), "steps"))
    }

    @Test
    fun `each number comes back under its key, in the order it was asked for, and the ones without days don't`() {
        val days = days { i, _ -> 7_000 + 50 * wobble(i, 20) }
        val asked = listOf(Series("b", days, Noticeable(1_000.0)), Series("none", days.take(20), Noticeable(1_000.0)), Series("a", days.shuffled(Random(1)), Noticeable(1_000.0)))
        val told = DayNumbers.lately(asked, last)
        assertEquals(listOf("b", "a"), told.map { it.key })
        assertEquals(told[0].by, told[1].by, "the days may come in any order")
        assertEquals(emptyList(), DayNumbers.lately(emptyList(), last))
    }

    /** Forty numbers in ten groups, as many as a full page has. */
    @Test
    fun `eight weeks with nothing in them say nothing in about nineteen of twenty lives`() {
        for (carry in listOf(0.0, 0.3)) Noise.assertSilent(runs = 300) { random ->
            val series = List(40) { n ->
                val noise = Noise.series(random, 56, carry)
                Series("n$n", List(56) { i -> Reading(first + i, 100 + 10 * noise[i]) }, noticeable = if (n % 2 == 0) Noticeable(2.0) else null, carry = carry, group = n / 4)
            }
            DayNumbers.lately(series, last).any { it.answer == Answer.HIGHER || it.answer == Answer.LOWER }
        }
    }
}
