package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.TodayStory.Facts
import club.touchtech.openmemeband.protocol.activity.TodayStory.Kind
import club.touchtech.openmemeband.protocol.activity.TodayStory.Normal
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.HolidayYear
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TodayStoryTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone)
    private fun sec(text: String) = at(text).toEpochSecond()
    private val sleep = Normal(360.0, 400.0, 440.0)
    private val steps = Normal(3000.0, 4000.0, 6000.0)

    @Test
    fun `the morning tells the night against the user's own range`() {
        fun kind(min: Int) = TodayStory.now(Facts(sleptMinutes = min, sleepNormal = sleep, steps = 100, stepsNormal = steps), sec("2026-12-22T08:00"), zone).kind
        assertEquals(Kind.SLEPT_LESS, kind(359))
        assertEquals(Kind.SLEPT_USUAL, kind(360))
        assertEquals(Kind.SLEPT_MORE, kind(441))
        assertEquals(Kind.SLEPT, TodayStory.now(Facts(sleptMinutes = 300), sec("2026-12-22T08:00"), zone).kind)
        assertEquals(Kind.NO_NIGHT, TodayStory.now(Facts(steps = 100), sec("2026-12-22T08:00"), zone).kind)
    }

    @Test
    fun `a night as long as the limit the page writes is not beyond it`() {
        // Written "6h 40m – 7h 20m".
        val normal = Normal(400.4, 420.0, 439.6)
        fun kind(min: Int) = TodayStory.past(Facts(sleptMinutes = min, sleepNormal = normal)).kind
        assertEquals(listOf(Kind.SLEPT_LESS, Kind.SLEPT_USUAL, Kind.SLEPT_USUAL, Kind.SLEPT_MORE), listOf(399, 400, 440, 441).map(::kind))
    }

    @Test
    fun `the day tells the movement and a workout close by comes first`() {
        val facts = Facts(sleptMinutes = 400, steps = 2000, stepsNormal = steps, workoutAt = sec("2026-12-22T19:00"))
        assertEquals(Kind.MOVED_LESS, TodayStory.now(facts, sec("2026-12-22T15:00"), zone).kind)
        assertEquals(TodayStory.Headline(Kind.WORKOUT_NEXT, 90), TodayStory.now(facts, sec("2026-12-22T17:30"), zone))
        assertEquals(Kind.MOVED_LESS, TodayStory.now(facts, sec("2026-12-22T19:30"), zone).kind)
    }

    @Test
    fun `the night counts the sleep left until the alarm`() {
        val facts = Facts(sleepNormal = sleep, alarmAt = sec("2026-12-23T05:24"), bedtimeMinute = 1400)
        assertEquals(TodayStory.Headline(Kind.SLEEP_LEFT, 384), TodayStory.now(facts, sec("2026-12-22T23:00"), zone))
        // Past midnight it is still the same night.
        assertEquals(264, TodayStory.now(facts, sec("2026-12-23T01:00"), zone).value)
        assertEquals(Kind.BEDTIME, TodayStory.now(facts.copy(alarmAt = sec("2026-12-24T05:24")), sec("2026-12-22T23:00"), zone).kind)
    }

    @Test
    fun `the pace compares with the same time on other days`() {
        val day = LocalDate.parse("2026-12-01")
        val readings = (0L until 12).flatMap { d ->
            listOf(9 to 1000, 15 to 1000 * (d.toInt() + 1)).map { (hour, count) ->
                DayRibbon.Reading(day.plusDays(d).atTime(hour, 5).atZone(zone).toEpochSecond(), null, count, null)
            }
        }
        val pace = DayPace.of(readings, zone)
        assertEquals(0.0, pace.usual(9 * 60, day)?.typical)
        assertEquals(1000.0, pace.usual(12 * 60, day)?.typical)
        assertEquals(7500.0, pace.usual(1440, day)?.typical)
        assertNull(DayPace.of(readings.take(10), zone).usual(1440, day))
    }

    @Test
    fun `a day the phone has only part of counts whole, but not towards the hours`() {
        val day = LocalDate.parse("2026-12-01")
        fun walked(back: Long, steps: Int) = DayRibbon.Reading(day.minusDays(back).atTime(17, 0).atZone(zone).toEpochSecond(), null, steps, null)
        val whole = (0L until 10).map { walked(it, 8_000) }
        val totals = (0L until 30).associate { day.minusDays(it) to 8_000 }
        val pace = DayPace.of(whole + (10L until 30).map { walked(it, 2_000) }, zone, totals)
        assertEquals(Normal(8_000.0, 8_000.0, 8_000.0), pace.usual(20 * 60, day))
        assertEquals(Normal(8_000.0, 8_000.0, 8_000.0), pace.usual(1440, day))
        // Of too few days are the hours known: only the whole day can be told.
        val few = DayPace.of(whole.drop(1) + walked(12, 2_000), zone, totals)
        assertNull(few.usual(20 * 60, day))
        assertEquals(8_000.0, few.usual(1440, day)?.typical)
    }

    @Test
    fun `the days of an illness say nothing of the usual steps, unless every day is marked`() {
        val day = LocalDate.parse("2026-12-30")
        val back = 1L..30
        val walked = back.map { DayRibbon.Reading(day.minusDays(it).atTime(17, 0).atZone(zone).toEpochSecond(), null, if (it <= 12) 1_000 else 8_000, null) }
        fun usual(marked: LongRange?) = DayPace.of(walked, zone, unusual = (marked ?: LongRange.EMPTY).map { day.minusDays(it).toEpochDay() }.toSet())
            .let { pace -> listOf(20 * 60, 1440).map { pace.usual(it, day)?.low } }
        assertEquals(listOf(1_000.0, 1_000.0), usual(null))
        assertEquals(listOf(8_000.0, 8_000.0), usual(1L..12))
        assertEquals(listOf(1_000.0, 1_000.0), usual(back))
    }

    @Test
    fun `a day off is held against the other days off, and a day of work against those of work`() {
        val christmas = LocalDate.parse("2026-12-25")
        val friday = LocalDate.parse("2027-01-08")
        val calendar = WorkCalendar(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), setOf(BrazilHoliday.CHRISTMAS, BrazilHoliday.NEW_YEAR))
        // Slightly more every day, so that one day taken for the other kind moves the middle.
        val walked = (1L..42).map { back ->
            val day = friday.minusDays(back)
            DayRibbon.Reading(day.atTime(17, 0).atZone(zone).toEpochSecond(), null, (if (calendar.works(day)) 9_000 else 5_000) + back.toInt(), null)
        }
        val pace = DayPace.of(walked, zone, calendar = calendar)
        fun told(date: LocalDate) = listOf(20 * 60, 1440).map { minute -> pace.usual(minute, date)?.let { it.typical to it.of } }.distinct()
        assertEquals(listOf(9_022.5 to DayKind.WORK), told(friday))
        assertEquals(listOf(5_019.5 to DayKind.OFF), told(friday.plusDays(1)))
        assertEquals(told(friday.plusDays(1)), told(christmas), "a holiday is a day off, whatever its weekday")
    }

    @Test
    fun `with too few days of a kind, all of them say what is usual`() {
        val sunday = LocalDate.parse("2026-12-20")
        val weekend = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        fun told(days: Int, free: Set<DayOfWeek>, date: LocalDate): Pair<Double, DayKind?>? {
            val calendar = WorkCalendar(free)
            val walked = (1L..days).map(sunday::minusDays)
                .map { DayRibbon.Reading(it.atTime(17, 0).atZone(zone).toEpochSecond(), null, if (calendar.works(it)) 9_000 else 5_000, null) }
            return DayPace.of(walked, zone, calendar = calendar).usual(1440, date)?.let { it.typical to it.of }
        }
        // Three weeks back are three Saturdays and three Sundays; the Saturday before them is the seventh day off.
        assertEquals(9_000.0 to null, told(21, weekend, sunday))
        assertEquals(5_000.0 to DayKind.OFF, told(22, weekend, sunday))
        // Six days of work among ten.
        assertEquals(9_000.0 to null, told(10, setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY, DayOfWeek.MONDAY), sunday.plusDays(2)))
        assertNull(told(9, weekend, sunday.plusDays(1)), "of nine days in all nothing is told")
        // Who works every day, or none, has only one kind of day.
        assertEquals(9_000.0 to null, told(42, emptySet(), sunday))
        assertEquals(5_000.0 to null, told(42, DayOfWeek.entries.toSet(), sunday))
    }

    private fun alarm(repeat: AlarmRepeat, days: Int = 0, on: Boolean = true) = BandAlarm(1, 6, 0, repeat, days, on, false)

    @Test
    fun `an alarm rings on its next day`() {
        val friday = at("2026-12-25T07:00")
        fun next(alarm: BandAlarm) = DayAhead.nextRing(alarm, friday, emptyList())
        assertEquals(sec("2026-12-26T06:00"), next(alarm(AlarmRepeat.ONCE)))
        assertEquals(sec("2026-12-28T06:00"), next(alarm(AlarmRepeat.MON_TO_FRI)))
        assertEquals(sec("2027-01-01T06:00"), next(alarm(AlarmRepeat.CUSTOM, 1 shl 4)))
        assertNull(next(alarm(AlarmRepeat.CUSTOM)))
        assertNull(next(alarm(AlarmRepeat.OTHER)))
        assertNull(next(alarm(AlarmRepeat.DAILY, on = false)))
        val both = listOf(alarm(AlarmRepeat.MON_TO_FRI), alarm(AlarmRepeat.DAILY))
        assertEquals(sec("2026-12-26T06:00"), DayAhead.next(both, friday, emptyList())?.second)
    }

    @Test
    fun `an alarm for working days waits for the first of them, however long the days off`() {
        val thursday = at("2026-12-24T07:00")
        // Away from Christmas to the end of January.
        val calendar = listOf(2026, 2027).map { year ->
            HolidayYear.of(year) { it.dayOfWeek.value <= 5 && it !in LocalDate.parse("2026-12-25")..LocalDate.parse("2027-01-31") }
        }
        val work = alarm(AlarmRepeat.WORKDAYS)
        assertEquals(sec("2027-02-01T06:00"), DayAhead.nextRing(work, thursday, calendar))
        assertEquals(sec("2026-12-25T06:00"), DayAhead.nextRing(work, thursday, emptyList()), "a band that was never told")
        assertEquals(sec("2026-12-25T06:00"), DayAhead.nextRing(alarm(AlarmRepeat.DAYS_OFF), thursday, calendar))
        assertEquals(sec("2026-12-26T06:00"), DayAhead.nextRing(alarm(AlarmRepeat.DAYS_OFF), thursday, emptyList()))
        assertEquals(sec("2026-12-25T06:00"), DayAhead.next(listOf(work, alarm(AlarmRepeat.MON_TO_FRI)), thursday, calendar)?.second)
    }

    @Test
    fun `the ribbon reaches tomorrow only for the alarm that ends the night`() {
        val now = at("2026-12-22T22:00")
        val midnight = sec("2026-12-23T00:00")
        assertEquals(midnight, DayAhead.end(now, null))
        assertEquals(midnight, DayAhead.end(now, sec("2026-12-23T18:00")))
        assertEquals(sec("2026-12-23T06:30"), DayAhead.end(now, sec("2026-12-23T06:00")))
        assertEquals(sec("2026-12-23T21:00"), DayAhead.nextAt(21 * 60, now))
    }

    @Test
    fun `the next bedtime is the one before the day it leads to`() {
        // At 23:00 before a day of work and at half past midnight before the weekend; the 25th is a Friday.
        fun next(now: String) = DayAhead.nextBedtime(at(now)) { if (it.dayOfWeek.value > 5) 30 else 23 * 60 }
        assertEquals(sec("2026-12-24T23:00"), next("2026-12-24T09:00"))
        assertEquals(sec("2026-12-26T00:30"), next("2026-12-25T09:00"), "the evening before a Saturday")
        assertEquals(sec("2026-12-26T00:30"), next("2026-12-26T00:10"), "still up past midnight")
        assertEquals(sec("2026-12-27T00:30"), next("2026-12-26T00:30"))
        assertEquals(sec("2026-12-27T23:00"), next("2026-12-27T09:00"), "Sunday evening, before work")
        assertNull(DayAhead.nextBedtime(at("2026-12-24T09:00")) { null })
    }

    @Test
    fun `the scale turns back into the same time on both sides of now`() {
        val scale = RibbonScale(0, 36_000, 86_400, 20f, 8f)
        assertEquals(200f, scale.nowAt)
        assertEquals(312f, scale.length)
        listOf(0L, 18_000L, 36_000L, 54_000L, 86_400L).forEach { assertEquals(it, scale.time(scale.at(it))) }
    }

    @Test
    fun `a stretch still open waits for a sync`() {
        val date = LocalDate.parse("2026-12-22")
        val readings = (0 until 60).map { DayRibbon.Reading(date.atTime(8, 0).atZone(zone).toEpochSecond() + it * 60L, 60, 0, null) }
        val day = DayRibbon.build(date, zone, readings, emptyList(), emptyList(), DayRibbon.normal(emptyList(), emptyList(), emptyList(), zone))
        val now = day.until(sec("2026-12-22T12:00"))
        assertEquals(sec("2026-12-22T09:00"), now.readUntil)
        assertEquals(listOf(day.start), now.moments.map { it.start })
        assertEquals(sec("2026-12-22T12:00"), now.end)
    }

    @Test
    fun `labels never overlap and stay beside the ribbon`() {
        fun place(wanted: List<Float>, length: Float) = RibbonLabels.place(wanted, wanted.map { 20f }, length)
        assertEquals(listOf(10f, 30f, 80f), place(listOf(10f, 12f, 90f), 100f))
        assertEquals(listOf(40f, 60f, 80f), place(listOf(95f, 96f, 97f), 100f))
        // More than fit: they go on past the end rather than on top of each other.
        assertEquals(listOf(0f, 20f, 40f), place(listOf(0f, 0f, 0f), 30f))
    }

    @Test
    fun `a label takes the room of its own lines`() {
        assertEquals(listOf(10f, 30f, 90f), RibbonLabels.place(listOf(10f, 12f, 14f), listOf(20f, 60f, 20f), 200f))
        assertEquals(listOf(0f, 20f, 80f), RibbonLabels.place(listOf(95f, 96f, 97f), listOf(20f, 60f, 20f), 100f))
    }

    @Test
    fun `when not every label fits the more important ones stay`() {
        assertEquals(listOf(0, 2), RibbonLabels.keep(listOf(1, 3, 0), listOf(20f, 20f, 20f), 40f))
        // One too tall for what is left gives its place to a smaller one.
        assertEquals(listOf(0, 2, 3), RibbonLabels.keep(listOf(0, 2, 1, 3), listOf(20f, 60f, 20f, 20f), 70f))
        // However short the ribbon, one is told.
        assertEquals(listOf(1), RibbonLabels.keep(listOf(1, 0), listOf(20f, 20f), 5f))
    }

    @Test
    fun `a night without stages is time in bed, not nothing`() {
        val facts = Facts(inBedMinutes = 452)
        assertEquals(TodayStory.Headline(Kind.IN_BED, 452), TodayStory.past(facts))
        assertEquals(Kind.IN_BED, TodayStory.now(facts, sec("2026-12-22T08:00"), zone).kind)
        assertEquals(Kind.SLEPT, TodayStory.past(facts.copy(sleptMinutes = 400)).kind)
    }
}
