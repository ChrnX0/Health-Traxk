package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.HeartRates
import club.touchtech.openmemeband.protocol.data.Span
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** Which minutes of the pulse say how it is, and which only say that one walked. */
class PulseQuartersTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2026, 9, 16)

    private fun at(time: String, date: LocalDate = day, zone: ZoneId = this.zone) = date.atTime(LocalTime.parse(time)).atZone(zone).toEpochSecond()

    /** A reading a minute from [from] until before [to], each of [bpm] at that minute since [from]. */
    private fun rates(from: Long, to: Long, bpm: (Int) -> Int = { 70 }) = HeartRates.of((from until to step 60).mapIndexed { i, time -> time to bpm(i) })

    private fun still(rates: HeartRates, steps: List<Long> = emptyList(), sleeps: List<Span> = emptyList(), workouts: List<Span> = emptyList()) =
        PulseQuarters.still(rates, steps.toLongArray(), sleeps, workouts, zone)

    @Test
    fun `a minute counts once the twelve before it had no step`() {
        // Steps at 9:00 only. Each minute's pulse is its number, so an average tells which of them counted.
        val rates = rates(at("09:00"), at("09:30")) { 100 + it }
        assertEquals(mapOf(day to mapOf(9 to listOf(113.5, 122.0))), still(rates, listOf(at("09:00"))), "13 and 14 of the first quarter, and all of the second")
        assertEquals(mapOf(day to mapOf(9 to listOf(107.0, 122.0))), still(rates), "no step at all")
        assertEquals(mapOf(day to mapOf(9 to listOf(128.5))), still(rates, (0L..15).map { at("09:00") + it * 60 }), "walked until 9:15: only the last two")
    }

    @Test
    fun `the steps before the first reading count, also those of the day before`() {
        val rates = rates(at("00:00"), at("00:15")) { 60 + it }
        assertEquals(mapOf(day to mapOf(0 to listOf(71.0))), still(rates, listOf(at("23:55", day.minusDays(1)))), "from 0:08 on")
        assertEquals(mapOf(day to mapOf(0 to listOf(60.5))), still(rates, listOf("00:02", "00:05", "00:14").map(::at)), "0:00 and 0:01: before the first step nothing is known of one")
    }

    @Test
    fun `asleep doesn't count, and awake begins with the minute the sleep ends`() {
        val rates = rates(at("06:00"), at("08:00")) { 50 + it }
        val told = still(rates, sleeps = listOf(Span(at("06:30"), at("06:40")), Span(at("00:10"), at("06:15"))))
        assertEquals(mapOf(day to mapOf(6 to listOf(72.0, 92.0, 102.0), 7 to listOf(117.0, 132.0, 147.0, 162.0))), told)
    }

    @Test
    fun `neither a workout nor the hour after it counts`() {
        val rates = rates(at("17:00"), at("19:30")) { 60 + it }
        val told = still(rates, workouts = listOf(Span(at("17:15"), at("18:00"))))
        assertEquals(mapOf(day to mapOf(17 to listOf(67.0), 19 to listOf(187.0, 202.0))), told)
        assertEquals(mapOf(day to mapOf(17 to listOf(67.0), 18 to listOf(127.0, 142.0, 157.0, 172.0), 19 to listOf(187.0, 202.0))), PulseQuarters.all(rates, listOf(Span(at("17:15"), at("18:00"))), zone), "the line of a day has all but the workout")
    }

    @Test
    fun `what is left out in any order, one inside another`() {
        val rates = rates(at("13:00"), at("16:00")) { 60 + it }
        // The longest of them doesn't end last in the list.
        val sleeps = listOf(Span(at("13:20"), at("13:30")), Span(at("13:15"), at("14:45")))
        assertEquals(mapOf(day to mapOf(13 to listOf(67.0), 14 to listOf(172.0), 15 to listOf(187.0, 202.0, 217.0, 232.0))), still(rates, sleeps = sleeps))
    }

    @Test
    fun `the hour is the one of the clock where the phone is`() {
        val india = ZoneId.of("Asia/Kolkata")
        val rates = rates(at("23:30", zone = india), at("00:30", day.plusDays(1), india)) { if (it < 30) 80 else 60 }
        assertEquals(mapOf(day to mapOf(23 to listOf(80.0, 80.0)), day.plusDays(1) to mapOf(0 to listOf(60.0, 60.0))), PulseQuarters.still(rates, LongArray(0), emptyList(), emptyList(), india))
    }

    @Test
    fun `a pulse read now and then still has its quarter`() {
        val rates = HeartRates.of(listOf(at("10:05") to 64, at("10:35") to 66, at("11:05") to 90))
        assertEquals(mapOf(day to mapOf(10 to listOf(64.0, 66.0))), still(rates, listOf(at("11:00"))))
        assertEquals(emptyMap(), still(HeartRates.of(emptyList()), listOf(at("11:00"))))
    }

    @Test
    fun `on days made up by chance it is minute by minute what it says`() {
        repeat(300) { seed ->
            val chance = Random(seed)
            val from = at("00:00")
            fun spans(most: Int, minutes: Int) = List(chance.nextInt(most)) { (from + chance.nextInt(2 * 86_400)).let { Span(it, it + chance.nextInt(1, minutes) * 60L) } }
            val every = listOf(1, 2, 5, 10).random(chance)
            val rates = (0 until 2 * 1440 step every).filter { chance.nextInt(10) > 0 }.map { from + it * 60L to chance.nextInt(45, 160) }
            val steps = List(chance.nextInt(300)) { from - 3_600 + chance.nextInt(2 * 1440 + 60) * 60L }.distinct().sorted()
            val sleeps = spans(4, 600)
            val workouts = spans(3, 120)
            fun quarters(counts: (Long) -> Boolean) = rates.filter { counts(it.first) }.groupBy { it.first / 900 }.entries.map { (quarter, of) ->
                Instant.ofEpochSecond(quarter * 900).atZone(zone) to of.map { it.second }.average()
            }.groupBy { it.first.toLocalDate() }.mapValues { (_, of) -> of.groupBy({ it.first.hour }, { it.second }) }
            val calm = quarters { time ->
                steps.none { it <= time && time < it + 13 * 60 } && sleeps.none { time >= it.start && time < it.end } && workouts.none { time >= it.start && time < it.end + 3_600 }
            }
            assertEquals(calm, still(HeartRates.of(rates), steps, sleeps, workouts), "$seed")
            assertEquals(quarters { time -> workouts.none { time >= it.start && time < it.end } }, PulseQuarters.all(HeartRates.of(rates), workouts, zone), "$seed")
        }
    }
}
