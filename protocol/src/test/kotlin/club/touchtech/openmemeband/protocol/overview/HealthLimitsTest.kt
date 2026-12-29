package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.activity.ActiveDay
import club.touchtech.openmemeband.protocol.activity.ActiveMinutes
import club.touchtech.openmemeband.protocol.activity.ActiveWeek
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.cpap.CpapSummary
import club.touchtech.openmemeband.protocol.discovery.Estimate
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Numbers held against what is published for every adult: told as reached or missed only when missing days can't change that. */
class HealthLimitsTest {
    private val today = LocalDate.of(2026, 12, 29)

    private fun average(value: Double, margin: Double = 0.0, nights: Int = 28) = Estimate(value, value - margin, value + margin, nights)
    private fun sleep(value: Double, margin: Double = 0.0, nights: Int = 28) = HealthLimits.sleep(average(value, margin, nights)).place

    @Test
    fun `seven hours a night are enough, a quarter of an hour less is nearly that, and below it they are missed`() {
        assertEquals(420, HealthLimits.SLEEP_MINUTES)
        assertEquals(listOf(Place.MET, Place.CLOSE, Place.CLOSE, Place.MISSED), listOf(420.0, 419.0, 405.0, 404.0).map { sleep(it) })
        assertTrue(HealthLimits.sleep(average(404.0)).asks && !HealthLimits.sleep(average(405.0)).asks)
    }

    @Test
    fun `nights that nobody measured leave it open`() {
        assertEquals(Place.MET, sleep(450.0, 30.0))
        assertEquals(Place.CLOSE, sleep(430.0, 25.0), "surely nearly, not surely enough")
        assertEquals(Place.UNKNOWN, sleep(430.0, 26.0))
        assertEquals(Place.UNKNOWN, sleep(400.0, 5.0), "it may be nearly enough")
        assertEquals(Place.MISSED, sleep(400.0, 4.0))
        assertEquals(Place.UNKNOWN, sleep(300.0, 0.0, nights = 6), "less than a week of nights")
        assertEquals(Place.MISSED, sleep(300.0, 0.0, nights = 7))
    }

    @Test
    fun `a pulse or an oxygen that is off for anybody is told only when it surely is, and nobody hears that it is fine`() {
        assertEquals(average(104.0, 4.0), HealthLimits.restingHr(average(104.0, 4.0))?.average)
        assertNull(HealthLimits.restingHr(average(104.0, 5.0)))
        assertNull(HealthLimits.restingHr(average(60.0)))
        assertNull(HealthLimits.restingHr(average(120.0, nights = 6)))
        assertEquals(average(88.0, 1.0), HealthLimits.oxygen(average(88.0, 1.0))?.average)
        assertNull(HealthLimits.oxygen(average(88.0, 2.0)))
        assertNull(HealthLimits.oxygen(average(96.0)))
        assertNull(HealthLimits.oxygen(average(85.0, nights = 6)))
        assertTrue(HealthLimits.oxygen(average(88.0))!!.asks && HealthLimits.restingHr(average(110.0))!!.asks)
    }

    /** Weeks up to this one, oldest first, each day with so many minutes and so much of it seen. */
    private fun weeks(vararg minutes: Int, seen: Int = 100, strength: Int = 0): List<ActiveWeek> {
        val monday = LocalDate.of(2026, 12, 28)
        return minutes.mapIndexed { i, a ->
            ActiveWeek(
                List(7) { day ->
                    val date = monday.minusWeeks(minutes.size - 1L - i).plusDays(day.toLong())
                    val over = date < today
                    ActiveDay(date, if (over) ActiveMinutes(a, 0) else null, emptyMap(), 0, if (over) seen else null, strength = over && day < strength)
                },
                today,
            )
        }
    }

    @Test
    fun `the minutes of the weeks that are over are held against 150`() {
        // 7 days of 22 are 154, of 20 are 140, of 19 are 133. This week, with more or less, isn't over.
        fun place(a: Int) = HealthLimits.activity(weeks(a, a, a, a, 90))
        assertEquals(Standing.Activity(154, 4, Place.MET), place(22))
        assertEquals(Standing.Activity(140, 4, Place.CLOSE), place(20))
        assertEquals(Standing.Activity(133, 4, Place.MISSED), place(19))
        assertEquals(Standing.Activity(133, 4, Place.MISSED), HealthLimits.activity(weeks(90, 19, 19, 19, 19, 0)), "only the last four")
        assertNull(HealthLimits.activity(weeks(19, 0)), "one week says little")
        assertNull(HealthLimits.activity(weeks(19, 19, 19, 0, seen = 40)), "hardly seen")
    }

    @Test
    fun `hours that the band wasn't there to see may have been the missing minutes`() {
        // A tenth unseen: with twice as much in it, 91 minutes become 111 and 119 become 145.
        assertEquals(Place.MISSED, HealthLimits.activity(weeks(13, 13, 13, 13, 0, seen = 90))?.place)
        assertEquals(Place.UNKNOWN, HealthLimits.activity(weeks(17, 17, 17, 17, 0, seen = 90))?.place)
        assertEquals(Place.MET, HealthLimits.activity(weeks(22, 22, 22, 22, 0, seen = 60))?.place, "what was seen is enough")
    }

    @Test
    fun `strength is told to whoever records it, and never asks for anything`() {
        assertNull(HealthLimits.strength(weeks(20, 20, 20, 20, 0)))
        val once = HealthLimits.strength(weeks(20, 20, 20, 20, 0, strength = 1))!!
        assertEquals(Standing.Strength(1.0, 4, Place.MISSED), once)
        assertFalse(once.asks)
        assertEquals(Place.MET, HealthLimits.strength(weeks(20, 20, 20, 20, 0, strength = 2))?.place)
    }

    @Test
    fun `weeks of more than a month ago say nothing of now`() {
        val before = weeks(20, 20, 20, 0, 0, 0, 0, 0, strength = 2)
        // Of the last four, one was measured, and nobody trained in them.
        val lately = before.mapIndexed { i, week -> if (i < 3) week else week.copy(days = week.days.map { it.copy(coveragePercent = if (i == 3) 100 else 10, strength = false) }) }
        assertEquals(20 * 7, ActiveWeek.usual(lately.dropLast(1))?.points?.times(4)?.div(3), "three of 140 and one of nothing, for whoever looks further back")
        assertNull(HealthLimits.activity(lately))
        assertNull(HealthLimits.strength(lately))
    }

    /** Two readings in the morning and two in the evening of each of [days] days, the last one [back] days ago. */
    private fun pressures(back: Long, days: Int, systolic: Int, diastolic: Int = 70) = (0 until days).flatMap { i ->
        val day = today.minusDays(back + i)
        listOf(8 to 0, 8 to 2, 20 to 0, 20 to 2).map { (h, m) -> HomePressure.Reading(day.atTime(h, m), systolic.toDouble(), diastolic.toDouble()) }
    }

    @Test
    fun `the newest week with enough readings says how the pressure is`() {
        val high = HealthLimits.pressure(pressures(back = 3, days = 5, systolic = 134), "own", today)!!
        assertEquals(Place.MISSED to "own", high.place to high.source)
        assertEquals(today.minusDays(3), high.period.to)
        assertEquals(134, high.period.all?.systolic)
        assertEquals(Place.MET, HealthLimits.pressure(pressures(3, 5, 124), null, today)?.place)
        assertEquals(Place.MISSED, HealthLimits.pressure(pressures(3, 5, 124, diastolic = 80), null, today)?.place, "one of the two is enough")
        val both = pressures(15, 5, 150) + pressures(1, 5, 120)
        assertEquals(Place.MET, HealthLimits.pressure(both, null, today)?.place, "what was before is over")
    }

    @Test
    fun `a single reading later on takes nothing back`() {
        val one = HomePressure.Reading(today.atTime(9, 0), 121.0, 75.0)
        val told = HealthLimits.pressure(pressures(12, 5, 150) + one, null, today)!!
        assertEquals(Place.MISSED to today.minusDays(12), told.place to told.period.to)
    }

    @Test
    fun `with too few readings it stays open, and with none in four weeks there is nothing to say`() {
        val few = HealthLimits.pressure(pressures(4, 2, 150), null, today)!!
        assertEquals(Place.UNKNOWN to today.minusDays(4), few.place to few.period.to)
        assertEquals(150, few.period.all?.systolic, "what there is so far")
        assertEquals(Place.MISSED, HealthLimits.pressure(pressures(27, 5, 150), null, today)?.place)
        assertNull(HealthLimits.pressure(pressures(28, 5, 150), null, today))
        assertNull(HealthLimits.pressure(emptyList(), null, today))
    }

    /** Nights with the CPAP from yesterday evening back, null for one that nobody told of. */
    private fun cpap(vararg minutes: Int?) = minutes.mapIndexed { i, m -> CpapSummary(today.minusDays(i + 1L), m, null) }

    @Test
    fun `four hours on seven nights in ten are regular use`() {
        fun nights(long: Int, short: Int) = HealthLimits.cpap(cpap(*Array(long) { 240 }, *Array(short) { 239 }), today)
        assertEquals(Standing.Cpap(21, 30, 0, Place.MET), nights(21, 9))
        assertEquals(Standing.Cpap(20, 30, 0, Place.MISSED), nights(20, 10))
        assertEquals(Standing.Cpap(30, 30, 0, Place.MET), nights(30, 40), "older nights are over")
        assertEquals(Standing.Cpap(0, 13, 0, Place.UNKNOWN), nights(0, 13), "too few nights since the first one")
        assertEquals(Standing.Cpap(0, 14, 0, Place.MISSED), nights(0, 14))
    }

    @Test
    fun `nights of the CPAP that nobody told of may have been long or not`() {
        val some = Array<Int?>(30) { i -> if (i < 20) 300 else if (i < 22) null else 60 }
        assertEquals(Standing.Cpap(20, 30, 2, Place.UNKNOWN), HealthLimits.cpap(cpap(*some), today))
        some[0] = null
        some[1] = null
        assertEquals(Standing.Cpap(18, 30, 4, Place.UNKNOWN), HealthLimits.cpap(cpap(*some), today))
        some[2] = 60
        some[3] = 60
        assertEquals(Standing.Cpap(16, 30, 4, Place.MISSED), HealthLimits.cpap(cpap(*some), today), "not even with all of them")
        // Not told at all, or told without its minutes, is the same, and the night of today hasn't been yet.
        val gone = cpap(*some).filter { it.usageMinutes != null } + CpapSummary(today, 10, null)
        assertEquals(Standing.Cpap(16, 30, 4, Place.MISSED), HealthLimits.cpap(gone, today))
    }

    @Test
    fun `without a night of the CPAP in the last thirty there is nothing to say of it`() {
        assertNull(HealthLimits.cpap(emptyList(), today))
        assertNull(HealthLimits.cpap(listOf(CpapSummary(today.minusDays(31), 300, 1.0)), today))
        assertNull(HealthLimits.cpap(listOf(CpapSummary(today.minusDays(2), null, 1.0)), today))
    }
}
