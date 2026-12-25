package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.LightMovement.Minute
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RestActivityTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val first = LocalDate.of(2026, 3, 2)

    /** [days] days whose hour h of day d moves [level] (d, h); null for an hour not measured. */
    private fun days(days: Int, level: (Int, Int) -> Int?) = (0 until days).flatMap { d ->
        val start = first.plusDays(d.toLong()).atStartOfDay(zone).toEpochSecond()
        (0 until 1_440).mapNotNull { m -> level(d, m / 60)?.let { Minute(start + m * 60L, 0, it, pulse = false, steps = false) } }
    }

    private fun rhythm(minutes: List<Minute>, days: Int = 14, zone: ZoneId = this.zone) = RestActivity.of(minutes, first, first.plusDays(days - 1L), zone)

    /** Stillest from 23:00 to 04:00, most active from 10:00 to 20:00. */
    private fun usual(hour: Int) = when (hour) {
        in 0..3, 23 -> 40
        in 4..6 -> 60
        in 10..19 -> 3_000
        else -> 1_200
    }

    /** No pattern in it, and the same at each run. */
    private fun uneven(day: Int, hour: Int) = usual(hour) + (day * 37 + hour * 101 + day * hour * 13) % 700

    @Test
    fun `days that are all the same are perfectly stable`() {
        val rhythm = assertNotNull(rhythm(days(14) { _, h -> usual(h) }))
        assertEquals(1.0, rhythm.stability, 1e-9)
        assertEquals(14, rhythm.days)
        assertEquals(LocalTime.of(23, 0), rhythm.restStart)
        assertEquals(LocalTime.of(10, 0), rhythm.activeStart)
        assertEquals(40, rhythm.restMovement)
        assertEquals(3_000, rhythm.activeMovement)
        assertEquals(2_960.0 / 3_040.0, rhythm.amplitude, 1e-9)
    }

    // The numbers of the next two come from the formulas written apart, in Python with numpy.

    @Test
    fun `stability and variability are the ones of the published formulas`() {
        val rhythm = assertNotNull(rhythm(days(14, ::uneven)))
        assertEquals(0.977631596111, rhythm.stability, 1e-9)
        assertEquals(0.273718624114, rhythm.variability, 1e-9)
        assertEquals(0.807437223941, rhythm.amplitude, 1e-9)
        assertEquals(356, rhythm.restMovement)
        assertEquals(3_345, rhythm.activeMovement)
    }

    @Test
    fun `hours that weren't measured are left out, not taken for stillness`() {
        val rhythm = assertNotNull(rhythm(days(14) { d, h -> if ((d + h) % 9 == 0) null else uneven(d, h) }))
        assertEquals(0.978251020515, rhythm.stability, 1e-9)
        assertEquals(0.274661108715, rhythm.variability, 1e-9)
        assertEquals(0.807776701906, rhythm.amplitude, 1e-9)
        assertEquals(14, rhythm.days)
    }

    @Test
    fun `from the hour before a broken day to the one after it there is no step`() {
        val rhythm = assertNotNull(rhythm(days(10) { d, h -> if (d == 4) null else uneven(d, h) }))
        assertEquals(0.978973637855, rhythm.stability, 1e-9)
        assertEquals(0.274492124344, rhythm.variability, 1e-9)
        assertEquals(9, rhythm.days)
    }

    @Test
    fun `hours nobody ever measured are neither rest nor activity`() {
        // Four hours on the charger every evening, after one spent still: rest begins with the band back on.
        val charged = assertNotNull(rhythm(days(10) { _, h -> if (h in 20..23) null else if (h == 19) 5 else usual(h) }))
        assertEquals(LocalTime.of(0, 0), charged.restStart)
        assertEquals(44, charged.restMovement)
        // Two of the ten most active, always at the same time.
        val swimming = assertNotNull(rhythm(days(10) { _, h -> usual(h).takeIf { h !in 12..13 } }))
        assertEquals(3_000, swimming.activeMovement)
        assertEquals(LocalTime.of(10, 0), swimming.activeStart)
    }

    @Test
    fun `a few minutes of an hour don't stand for it in the average day either`() {
        val without = days(10) { d, h -> uneven(d, h).takeIf { h != 1 || d != 3 } }
        val start = first.plusDays(3).atStartOfDay(zone).toEpochSecond() + 3_600
        val few = (0 until 20).map { Minute(start + it * 60L, 0, 60_000, pulse = false, steps = false) }
        assertEquals(rhythm(without), rhythm(without + few))
    }

    @Test
    fun `it doesn't depend on the unit of the movement`() {
        val one = assertNotNull(rhythm(days(10, ::uneven)))
        val other = assertNotNull(rhythm(days(10) { d, h -> 3 * uneven(d, h) }))
        assertEquals(one.stability, other.stability, 1e-9)
        assertEquals(one.variability, other.variability, 1e-9)
        assertEquals(one.amplitude, other.amplitude, 1e-9)
        assertEquals(one.restStart, other.restStart)
    }

    @Test
    fun `it takes more than seven whole days`() {
        assertNull(rhythm(days(7, ::uneven)))
        assertEquals(8, rhythm(days(8, ::uneven))!!.days)
        assertNull(rhythm(emptyList()))
    }

    @Test
    fun `a day is whole with twenty of its hours, and half of each`() {
        fun with(level: (Int, Int) -> Int?) = rhythm(days(9, level))?.days
        assertEquals(9, with { d, h -> uneven(d, h).takeIf { h >= 4 || d != 0 } })
        assertEquals(8, with { d, h -> uneven(d, h).takeIf { h >= 5 || d != 0 } })
        val minutes = days(9, ::uneven)
        val start = minutes.first().time
        // Five hours of the first day with twenty-nine minutes each, and then with thirty.
        assertEquals(8, rhythm(minutes.filter { it.time >= start + 5 * 3_600 || (it.time - start) % 3_600 < 29 * 60 })!!.days)
        assertEquals(9, rhythm(minutes.filter { it.time >= start + 5 * 3_600 || (it.time - start) % 3_600 < 30 * 60 })!!.days)
    }

    @Test
    fun `what a broken day has counts for nothing`() {
        val whole = days(8, ::uneven)
        val broken = first.plusDays(8).atStartOfDay(zone).toEpochSecond().let { start -> (0 until 600).map { Minute(start + it * 60L, 0, 9_000, pulse = false, steps = false) } }
        assertEquals(rhythm(whole), rhythm(whole + broken))
    }

    @Test
    fun `the five stillest hours may cross midnight, and begin at any minute`() {
        val minutes = days(8) { _, _ -> 2_000 }.map {
            val minute = LocalTime.ofSecondOfDay(Math.floorMod(it.time, 86_400L))
            if (minute >= LocalTime.of(22, 47) || minute < LocalTime.of(3, 47)) it.copy(movement = 10) else it
        }
        val rhythm = assertNotNull(rhythm(minutes))
        assertEquals(LocalTime.of(22, 47), rhythm.restStart)
        assertEquals(10, rhythm.restMovement)
    }

    @Test
    fun `the hours are those of the clock on the wall`() {
        val sao = ZoneId.of("America/Sao_Paulo")
        // Three hours behind: who is stillest from 23:00 UTC is so from 20:00.
        val rhythm = assertNotNull(rhythm(days(12) { _, h -> usual(h) }, zone = sao))
        assertEquals(LocalTime.of(20, 0), rhythm.restStart)
        assertEquals(LocalTime.of(7, 0), rhythm.activeStart)
    }

    @Test
    fun `days outside those asked for don't count`() {
        val minutes = days(14, ::uneven)
        assertEquals(rhythm(days(9, ::uneven)), rhythm(minutes, days = 9))
        assertNull(RestActivity.of(minutes, first.plusDays(7), first.plusDays(13), zone))
    }

    @Test
    fun `without any change through the day there is no rhythm to tell`() {
        assertNull(rhythm(days(14) { _, _ -> 500 }))
        assertNull(rhythm(days(14) { _, _ -> 0 }))
    }

    @Test
    fun `two weeks are asked for, and fewer whole days make it less certain`() {
        assertEquals(MetricQuality.Grade.GOOD, rhythm(days(14, ::uneven))!!.quality.grade)
        assertEquals(100, rhythm(days(14, ::uneven))!!.quality.coveragePercent)
        assertEquals(MetricQuality.Grade.FAIR, rhythm(days(8, ::uneven))!!.quality.grade)
    }
}
