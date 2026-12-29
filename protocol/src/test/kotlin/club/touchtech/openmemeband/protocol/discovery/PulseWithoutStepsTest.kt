package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.HeartRates
import club.touchtech.openmemeband.protocol.data.Span
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.random.asJavaRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The pulse less what the steps add to it, and which minutes of it count. */
class PulseWithoutStepsTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2026, 9, 14)

    private fun at(time: String, date: LocalDate = day, zone: ZoneId = this.zone) = date.atTime(LocalTime.parse(time)).atZone(zone).toEpochSecond()

    /** The minutes that count of what was made of them, by the clock. */
    private fun PulseWithoutSteps.told(): Map<String, Double> = minutes.withIndex().filter { !it.value.isNaN() }.associate { (i, pulse) ->
        val minute = first + i
        "${LocalDate.ofEpochDay((minute / 1440).toLong())} ${LocalTime.ofSecondOfDay(minute % 1440 * 60L)}" to pulse.toDouble()
    }

    /** [days] with a reading a minute from 7:00 to 23:00: 60 beats, 5 more in the afternoon, walks by chance, and what each step adds at once and kept up. */
    private class Life(days: Int, seed: Int, atOnce: Double, keptUp: Double, noise: Double = 3.0, first: Long, val rest: (Int) -> Double = { if (it >= 13 * 60) 65.0 else 60.0 }) {
        val steps = ArrayList<Pair<Long, Int>>()
        val rates = ArrayList<Pair<Long, Int>>()
        val calm = ArrayList<Double>()

        init {
            val chance = Random(seed)
            val luck = chance.asJavaRandom()
            var quick = 0.0
            var slow = 0.0
            var pace = 0
            for (i in 0 until days * 1440) {
                if (chance.nextInt(if (pace == 0) 90 else 12) == 0) pace = if (pace == 0) chance.nextInt(20, 125) else 0
                val up = i % 1440 in 7 * 60 until 23 * 60
                val walked = if (up) pace else 0
                if (walked > 0) steps += first + i * 60L to walked
                quick += (1 - exp(-1 / 2.0)) * (walked / 100.0 - quick)
                slow += (1 - exp(-1 / 45.0)) * (walked / 100.0 - slow)
                if (!up) continue
                calm += rest(i % 1440)
                rates += first + i * 60L to (calm.last() + atOnce * quick + keptUp * slow + noise * luck.nextGaussian()).roundToInt()
            }
        }

        fun without(zone: ZoneId) = PulseWithoutSteps.of(HeartRates.of(rates), steps, emptyList(), emptyList(), zone)
    }

    @Test
    fun `without a step it is the pulse as it was read`() {
        val rates = HeartRates.of(listOf(at("10:00") to 61, at("10:01") to 62, at("23:59") to 63, at("00:00", day.plusDays(1)) to 64))
        val told = PulseWithoutSteps.of(rates, emptyList(), emptyList(), emptyList(), zone)
        assertEquals(mapOf("2026-09-14 10:00" to 61.0, "2026-09-14 10:01" to 62.0, "2026-09-14 23:59" to 63.0, "2026-09-15 00:00" to 64.0), told.told())
        assertEquals(4, told.size)
        assertEquals(2 * 1440, told.minutes.size, "whole days")
    }

    @Test
    fun `neither asleep, nor a workout, nor the hour after it`() {
        val rates = HeartRates.of((at("06:00") until at("20:00") step 60).map { it to 70 })
        val told = PulseWithoutSteps.of(rates, emptyList(), listOf(Span(at("00:10"), at("06:58") + 1), Span(at("14:00"), at("14:30"))), listOf(Span(at("17:05"), at("18:00"))), zone).told()
        assertEquals("2026-09-14 06:59", told.keys.first(), "the minute it woke up in was slept in part")
        assertTrue(listOf("13:59", "14:30", "17:04", "19:00").all { "2026-09-14 $it" in told })
        assertTrue(listOf("14:00", "14:29", "17:05", "18:59").none { "2026-09-14 $it" in told })
        assertEquals(13 * 60 + 1 - 30 - 115, told.size, "from 6:59 to 20:00, less the nap and what is from 17:05 to 19:00")
    }

    @Test
    fun `it learns what the steps of this person add`() {
        for ((atOnce, keptUp) in listOf(30.0 to 30.0, 15.0 to 45.0, 45.0 to 5.0)) {
            val life = Life(30, 1, atOnce, keptUp, first = at("00:00"))
            val told = life.without(zone)
            assertEquals(atOnce, told.atOnce, 1.5, "$atOnce and $keptUp")
            assertEquals(keptUp, told.keptUp, 3.0, "$atOnce and $keptUp")
            val left = told.minutes.toList().chunked(1440).flatMap { it.subList(7 * 60, 23 * 60) }.zip(life.calm).filter { !it.first.isNaN() }.map { (pulse, calm) -> pulse - calm }
            assertEquals(0.0, left.average(), 0.5, "$atOnce and $keptUp: nothing of the steps is left")
            assertTrue(left.size > life.calm.size * 0.7, "${left.size} of ${life.calm.size} minutes")
        }
    }

    @Test
    fun `the first day goes mostly by what the steps of others add`() {
        val told = Life(1, 2, 10.0, 80.0, first = at("00:00")).without(zone)
        val month = Life(30, 2, 10.0, 80.0, first = at("00:00")).without(zone)
        assertTrue(abs(told.atOnce - 30) < 15 && abs(told.keptUp - 31) < 25, "${told.atOnce} and ${told.keptUp}")
        assertEquals(10.0, month.atOnce, 3.0)
        assertEquals(80.0, month.keptUp, 8.0)
    }

    @Test
    fun `what one does at the same time every day is not put down to the steps`() {
        // Walks at noon every day, when the pulse is 20 higher anyway: from day to day the steps change, and the pulse goes by them alone.
        val life = Life(30, 3, 20.0, 20.0, first = at("00:00")) { if (it in 12 * 60 until 13 * 60) 80.0 else 60.0 }
        val told = life.without(zone)
        assertEquals(20.0, told.atOnce, 2.0)
        assertEquals(20.0, told.keptUp, 4.0)
        val noon = told.told().filterKeys { " 12:" in it }.values.average()
        assertEquals(80.0, noon, 1.0)
    }

    @Test
    fun `steps never lower the pulse`() {
        for ((atOnce, keptUp) in listOf(-20.0 to 40.0, 40.0 to -30.0, -10.0 to -10.0)) {
            val told = Life(40, 4, atOnce, keptUp, first = at("00:00")).without(zone)
            assertTrue(told.atOnce >= 0 && told.keptUp >= 0, "${told.atOnce} and ${told.keptUp}")
        }
    }

    @Test
    fun `a brisk walk doesn't count, and counts again once little of it is left`() {
        val rates = HeartRates.of((at("09:00") until at("12:00") step 60).map { it to 90 })
        val walk = (at("10:00") until at("10:20") step 60).map { it to 110 }
        val told = PulseWithoutSteps.of(rates, walk, emptyList(), emptyList(), zone).told()
        assertTrue("2026-09-14 09:59" in told && "2026-09-14 10:00" !in told && "2026-09-14 10:19" !in told)
        val again = told.keys.first { it > "2026-09-14 10:19" }
        assertTrue(again in "2026-09-14 10:22".."2026-09-14 10:45", again)
        assertTrue(told.getValue(again) in 82.0..83.0, "just under 8 beats of it are left: ${told[again]}")
        assertTrue(told.keys.filter { it > again }.size == 11 * 60 + 59 - LocalTime.parse(again.takeLast(5)).toSecondOfDay() / 60, "and from then on all count")
        assertTrue(told.getValue("2026-09-14 11:59") > 88)
    }

    @Test
    fun `the hour is the one of the clock where the phone is, also over the night that has 23 or 25 hours`() {
        for (zone in listOf("Asia/Kolkata", "Europe/Lisbon", "America/St_Johns").map(ZoneId::of)) for (date in listOf(LocalDate.of(2026, 3, 28), LocalDate.of(2026, 10, 24), LocalDate.of(2026, 10, 31))) {
            val from = at("22:00", date, zone)
            val to = at("08:00", date.plusDays(1), zone)
            val told = PulseWithoutSteps.of(HeartRates.of((from until to step 60).map { it to if (it < from + 60) 90 else if (it >= to - 60) 50 else 70 }), emptyList(), emptyList(), emptyList(), zone).told()
            assertEquals("$date 22:00" to 90.0, told.entries.first().toPair(), "$zone $date")
            assertEquals("${date.plusDays(1)} 07:59" to 50.0, told.entries.last().toPair(), "$zone $date")
        }
    }

    @Test
    fun `a reading every ten minutes stands for those around it`() {
        val readings = (at("09:00") until at("11:00") step 600).withIndex().map { (i, time) -> time to 60 + i }
        val told = PulseWithoutSteps.of(HeartRates.of(readings), emptyList(), listOf(Span(at("08:00"), at("08:58"))), listOf(Span(at("10:53"), at("12:00"))), zone).told()
        assertEquals("2026-09-14 08:58", told.keys.first(), "and for none that was slept")
        assertEquals("2026-09-14 10:52", told.keys.last(), "nor for one of a workout")
        assertEquals(115, told.size, "without a hole between them")
        fun by(time: String) = told.getValue("2026-09-14 $time")
        assertEquals(listOf(60.0, 60.0, 61.0, 61.0, 61.0, 62.0), listOf("09:00", "09:05", "09:06", "09:10", "09:15", "09:16").map(::by))
    }

    @Test
    fun `each day tells how far apart its readings are`() {
        val seldom = (at("09:00") until at("12:00") step 1800).map { it to 60 }
        val next = day.plusDays(1)
        val often = ((at("09:00", next) until at("10:00", next) step 60) + (at("10:20", next) until at("11:00", next) step 60)).map { it to 70 }
        val told = PulseWithoutSteps.of(HeartRates.of(seldom + often), emptyList(), emptyList(), emptyList(), zone).told().keys
        assertEquals(6 * 30, told.count { it.startsWith("2026-09-14") }, "one every half hour")
        assertEquals("2026-09-14 08:46", told.first())
        assertEquals(100, told.count { it.startsWith("2026-09-15") }, "one a minute, and what is missing is missing")
        val rare = PulseWithoutSteps.of(HeartRates.of(listOf(at("09:00") to 60, at("15:00") to 61)), emptyList(), emptyList(), emptyList(), zone).told()
        assertEquals(60, rare.size, "at most half an hour each")
    }

    @Test
    fun `how often it is read is told by the last days that were read`() {
        fun read(vararg days: Pair<Int, Int>): Int {
            var date = day
            val rates = days.flatMap { (count, every) -> (1..count).flatMap { (at("09:00", date) until at("21:00", date) step every * 60L).map { it to 60 }.also { date = date.plusDays(1) } } }
            return PulseWithoutSteps.of(HeartRates.of(rates), emptyList(), emptyList(), emptyList(), zone).every
        }
        assertEquals(1, read(3 to 1))
        assertEquals(10, read(20 to 10))
        assertEquals(30, read(20 to 1, 7 to 30, 1 to 30), "changed on the way")
        assertEquals(1, read(40 to 30, 8 to 1), "and changed back")
        assertEquals(1, read(20 to 1, 3 to 10), "too few days yet to go by")
        val hourly = HeartRates.of((0 until 5).map { at("09:00", day.plusDays(it.toLong())) to 60 })
        assertEquals(0, PulseWithoutSteps.of(hourly, emptyList(), emptyList(), emptyList(), zone).every, "one a day tells nothing")
    }

    @Test
    fun `a workout read every minute, or one reading by hand, doesn't make the whole day so`() {
        val seldom = (at("09:00") until at("21:00") step 600).map { it to 60 }
        val readings = seldom.filter { it.first !in at("15:00") until at("18:00") } + (at("15:00") until at("18:00") step 60).map { it to 140 } + (at("10:03") to 66)
        val told = PulseWithoutSteps.of(HeartRates.of(readings.sortedBy { it.first }), emptyList(), emptyList(), listOf(Span(at("15:00"), at("18:00"))), zone).told()
        assertEquals(60.0, told["2026-09-14 12:35"])
        // That of 10:00 to 10:01, that of 10:03 to 10:06, and that of 10:10 from there on.
        assertEquals(listOf(60.0, 60.0, 66.0, 66.0, 60.0), listOf("10:00", "10:01", "10:02", "10:06", "10:07").map { told["2026-09-14 $it"] })
    }

    @Test
    fun `what the steps add is taken out of the reading, and not of the minutes it stands for`() {
        val readings = (at("09:00") until at("12:00") step 600).map { it to 80 }
        // Ends right before the reading of 10:10, and one of a few steps is in the middle of what that of 11:00 stands for.
        val steps = (at("10:01") until at("10:10") step 60).map { it to 110 } + (at("11:02") to 40)
        val told = PulseWithoutSteps.of(HeartRates.of(readings), steps, emptyList(), emptyList(), zone).told()
        assertTrue((6..15).none { "2026-09-14 10:%02d".format(it) in told }, "too much of the walk is in that one")
        assertEquals(1, (56..59).mapTo(HashSet()) { told["2026-09-14 10:$it"] }.also { it += (0..5).map { m -> told["2026-09-14 11:0$m"] } }.size)
        assertEquals(80.0, told.getValue("2026-09-14 09:30"), 1e-6)
    }

    @Test
    fun `nothing read is nothing`() {
        val told = PulseWithoutSteps.of(HeartRates.of(emptyList()), listOf(at("10:00") to 50), emptyList(), emptyList(), zone)
        assertEquals(0, told.size)
        assertEquals(0, told.minutes.size)
        assertEquals(0, told.every)
    }

    @Test
    fun `steps of before the first reading and after the last are no trouble`() {
        val rates = HeartRates.of(listOf(at("10:00") to 70))
        val steps = listOf(at("10:00", day.minusDays(2)) to 100, at("09:00") to 5, at("10:00", day.plusDays(3)) to 100)
        assertEquals(70.0, PulseWithoutSteps.of(rates, steps, emptyList(), emptyList(), zone).told().getValue("2026-09-14 10:00"), 0.5)
    }
}
