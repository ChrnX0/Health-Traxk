package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.AHEAD
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.ASLEEP
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.STANDING
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.STILL
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.UNKNOWN
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class StandingDayTest {
    /** A mask with a bit for each of [hours], midnight's first. */
    private fun mask(vararg hours: Int) = hours.fold(0) { m, h -> m or (1 shl h) }

    /** Asleep until seven, then worn all day. */
    private fun day(vararg stood: Int, worn: Set<Int> = (0..23).toSet(), asleep: Set<Int> = (0..6).toSet(), now: Int? = null) =
        assertNotNull(StandingDay.of(mask(*stood), walked = stood.toSet(), worn = worn, asleep = asleep, now = now))

    @Test
    fun `an hour is standing, still, asleep or unknown`() {
        val d = day(7, 8, 9, 12, 18, worn = (0..23).toSet() - setOf(20, 21))
        assertEquals(List(7) { ASLEEP }, d.hours.take(7))
        assertEquals(listOf(STANDING, STANDING, STANDING, STILL, STILL, STANDING), d.hours.subList(7, 13))
        assertEquals(listOf(STANDING, STILL, UNKNOWN, UNKNOWN, STILL, STILL), d.hours.subList(18, 24))
        assertEquals(5, d.standing)
        assertEquals(24, d.hours.size)
    }

    @Test
    fun `an hour on their feet counts even at night or with its minutes missing`() {
        val d = day(3, 15, worn = setOf(10))
        assertEquals(STANDING, d.hours[3])
        assertEquals(STANDING, d.hours[15])
    }

    @Test
    fun `the hour that isn't over is still to come, unless it has its mark`() {
        assertEquals(listOf(STILL, AHEAD, AHEAD), day(8, 9, now = 11).hours.subList(10, 13))
        assertEquals(listOf(STANDING, AHEAD), day(8, 11, now = 11).hours.subList(11, 13))
    }

    @Test
    fun `the longest stretch without standing is of waking hours in a row`() {
        assertEquals(13..17, day(7, 8, 9, 10, 12, 18, 19, 22).longestStill)
        assertEquals(10..11, day(7, 8, 9, 12, 13, 16, 17, 18, 19, 20, 21, 22, 23).longestStill, "the first of two as long")
        assertNull(day(7, 9, 11, 13, 15, 17, 19, 21, 23).longestStill, "an hour is no stretch")
        assertEquals(13..14, day(7, 8, 9, 10, 11, 12, 18, 19, 20, 21, 22, 23, worn = (0..23).toSet() - 15).longestStill, "nobody knows about three o'clock")
        assertNull(day(7, 8, 9, now = 11).longestStill, "the hour going on can still be stood")
    }

    @Test
    fun `marks on their way leave the hours after the last one open`() {
        // Ten hours stood, says the band; only two of the marks are here, and nobody knows where the newer ones go.
        val d = day(7, 9, worn = (0..23).toSet() - 11, now = 15).behind()
        assertEquals(listOf(STANDING, STILL, STANDING, AHEAD, UNKNOWN, AHEAD), d.hours.subList(7, 13))
        assertEquals(List(7) { ASLEEP }, d.hours.take(7))
        assertNull(d.longestStill)
        assertEquals(List(7) { ASLEEP } + List(17) { AHEAD }, day().behind().hours, "without a mark there is no hour to go by")
    }

    @Test
    fun `an hour is measured when anything is known of it`() {
        assertEquals(24, day(7, 8).measured)
        assertEquals(21, day(7, 8, worn = (0..23).toSet() - setOf(15, 16, 17)).measured)
        assertEquals(11, day(7, 8, now = 11).measured)
    }

    @Test
    fun `the quality is of the day so far`() {
        assertEquals(MetricQuality(Grade.GOOD, used = 24, coveragePercent = 100), day(7, 8).quality)
        assertEquals(MetricQuality(Grade.GOOD, used = 11, coveragePercent = 100), day(7, 8, now = 11).quality, "the hours to come are not missing")
        assertEquals(MetricQuality(Grade.FAIR, used = 12, coveragePercent = 50), day(7, 8, worn = (7..11).toSet()).quality)
        assertEquals(Grade.NOT_ENOUGH, day(worn = emptySet(), asleep = emptySet(), now = 3).quality?.grade)
        assertNull(day(worn = emptySet(), asleep = emptySet(), now = 0).quality, "a day that has just begun is missing nothing")
    }

    @Test
    fun `the hours asleep come in stretches`() {
        assertEquals(listOf(0..2, 4..6, 22..23), day(3, 8, asleep = (0..6).toSet() + setOf(22, 23)).runs(ASLEEP))
        assertEquals(emptyList(), day(8, asleep = emptySet()).runs(ASLEEP))
    }

    @Test
    fun `an import knows how many hours, not which`() {
        val nine = (1 shl 9) - 1
        assertNull(StandingDay.of(nine, walked = setOf(7, 8, 12, 18), worn = (0..23).toSet(), asleep = (0..6).toSet(), now = null))
        assertNull(StandingDay.of(nine, walked = emptySet(), worn = emptySet(), asleep = emptySet(), now = null))
        // Up late: the first hours of the day, and the minutes show the steps.
        assertEquals(3, StandingDay.of(7, walked = setOf(0, 1, 2), worn = (0..23).toSet(), asleep = (4..11).toSet(), now = null)?.standing)
        assertEquals(0, StandingDay.of(0, walked = emptySet(), worn = (0..23).toSet(), asleep = emptySet(), now = null)?.standing)
    }

    @Test
    fun `the hours of several days say when standing is rare`() {
        // Three days on their feet from 7 to 12 and at 18, one of them also at 14.
        val days = List(3) { i -> day(7, 8, 9, 10, 11, 12, 18, 19, 20, 21, 22, 23, *(if (i == 0) intArrayOf(14) else intArrayOf())) }
        val hours = StandingDay.byHour(days)
        assertEquals(StandingDay.Share(0, 0), hours[3], "asleep says nothing about sitting")
        assertEquals(StandingDay.Share(3, 3), hours[9])
        assertEquals(StandingDay.Share(1, 3), hours[14])
        assertEquals(13..17, StandingDay.rareStretch(hours))
        assertNull(StandingDay.rareStretch(StandingDay.byHour(days.take(2))), "two days are no habit")
        assertNull(StandingDay.rareStretch(StandingDay.byHour(List(3) { day(7, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23) })), "an hour is no stretch")
    }

    @Test
    fun `standing on half of the days is not rare`() {
        val days = List(4) { i -> day(7, 8, 9, 10, 11, 12, 15, 16, 17, 18, 19, 20, 21, 22, 23, *(if (i < 2) intArrayOf(13, 14) else intArrayOf())) }
        assertNull(StandingDay.rareStretch(StandingDay.byHour(days)))
    }

    @Test
    fun `the usual count is the middle one of a week or more`() {
        assertNull(StandingDay.usual(List(6) { 9 }))
        assertEquals(9, StandingDay.usual(listOf(4, 9, 9, 10, 12, 8, 14)))
        assertEquals(10, StandingDay.usual(listOf(4, 9, 9, 10, 12, 10, 14, 13)))
    }
}
