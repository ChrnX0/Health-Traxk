package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.DayEffort
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.NightBreathing
import club.touchtech.openmemeband.protocol.activity.NightMotion
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Effort, the night's low and the quality marks, from what the database holds. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class NewMetricsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 20)
    private val limits = listOf(100, 120, 140, 160, 180)

    @Before
    fun open() {
        File(context.filesDir, "work_week.json").delete()
        context.deleteDatabase("health.db")
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    private fun at(day: LocalDate, hour: Int) = day.atStartOfDay(zone).toEpochSecond() + hour * 3600L

    /** One reading every five minutes from [from] until [to]. */
    private fun pulse(from: Long, to: Long, hr: (Long) -> Int) =
        store.putMinutes(0, (from until to step 300).map { MinuteSample(it, heartRate = hr(it)) })

    /** Asleep from 23:00 to 07:00 of [date], at 60 bpm but for 40 minutes at [low] from 04:00. */
    private fun night(date: LocalDate, low: Int): HealthStore.Sleep {
        val start = at(date.minusDays(1), 23)
        val end = at(date, 7)
        pulse(start, end) { if (it in at(date, 4) until at(date, 4) + 2_400) low else 60 }
        return HealthStore.Sleep(start, end, 0, 90, 300, 90, 0, 60, 48, 96, false, 3)
    }

    @Test
    fun `a day's effort stops at now and is measured against the days before`() {
        for (back in 1..20L) pulse(at(today.minusDays(back), 0), at(today.minusDays(back), 24)) { 110 }
        pulse(at(today, 0), at(today, 24)) { 110 }
        val before = EffortCalc.before(store, today, zone, limits)
        val day = EffortCalc.day(store, today, zone, limits, before, Readiness.Level.STEADY, at(today, 6))

        assertEquals(DayEffort.TARGET_DAYS, before.size)
        assertEquals("days without a reading don't count", 20, day.validDays)
        assertEquals("zone 1 for six hours", 360, day.effort!!.points)
        assertEquals(MetricQuality.Grade.GOOD, day.effort!!.quality.grade)
        assertEquals(1440, day.target!!.high)
        assertEquals(EffortDay.SHOWN_DAYS, day.recent.size)
        assertEquals(360, day.recent.last()!!.points)
    }

    @Test
    fun `a day without readings is a gap, not a zero`() {
        val before = EffortCalc.before(store, today, zone, limits)
        val day = EffortCalc.day(store, today, zone, limits, before, null, at(today, 12))
        assertEquals(List(EffortDay.SHOWN_DAYS) { null }, day.recent)
        assertNull(day.target)
        assertEquals(0, day.validDays)
    }

    @Test
    fun `the night's low is set against the lows of the nights before`() {
        val before = (1..20L).map { today.minusDays(it) to night(today.minusDays(it), 50) }
        pulse(at(today.minusDays(1), 8), at(today.minusDays(1), 23)) { 80 }
        val low = store.nightLow(today, night(today, 56), before, emptySet())!!

        assertEquals(56, low.heart.lowest)
        assertTrue("within those 40 minutes", low.heart.lowestAt in at(today, 4)..at(today, 4) + 2_400)
        assertEquals(PersonalRange.Position.ABOVE, low.position)
        assertEquals(MetricQuality.Grade.GOOD, low.quality.grade)
        assertEquals(List(13) { 50 } + 56, low.recent)
        assertEquals(26.0, low.heart.dropPercent!!, 1.0)
    }

    @Test
    fun `what is usual for the low is of the six weeks before, without the nights the user marked`() {
        val feverish = (1..3L).map { today.minusDays(it) }
        val before = (feverish.map { it to 58 } + listOf(4L, 5, 6, 7, 8, 9, 42).map { today.minusDays(it) to 50 } + (today.minusDays(43) to 40))
            .map { (day, lowest) -> day to night(day, lowest) }
        val low = store.nightLow(today, night(today, 56), before, feverish.map { it.toEpochDay() }.toSet())!!
        assertEquals(7, low.usual!!.typical.nights)
        assertEquals(50.0, low.usual.typical.value, 0.01)
        assertEquals(PersonalRange.Position.ABOVE, low.position)
        assertEquals("the chart has them all", listOf(50, 58, 58, 58, 56), low.recent.takeLast(5))
    }

    @Test
    fun `few nights give a low without a usual, and none gives nothing`() {
        val before = listOf(today.minusDays(3) to night(today.minusDays(3), 50))
        val tonight = night(today, 52)
        val low = store.nightLow(today, tonight, before, emptySet())!!
        assertNull(low.usual)
        assertNull(low.position)
        assertEquals(listOf(50, null, null, 52), low.recent.takeLast(4))
        assertNull("the readings of another month", store.nightLow(today.plusDays(30), tonight.copy(start = at(today, 1) + 30 * 86_400L, end = at(today, 7) + 30 * 86_400L), before, emptySet()))
    }

    @Test
    fun `only a night with its own count of readings gets a mark`() {
        night(today, 50)
        store.putHrv(HealthStore.Hrv(at(today.minusDays(1), 23), at(today, 7), 0, 42.0, 60, 40), "f")
        assertNotNull(store.nightQuality(NightMetric.HRV, today, zone))
        assertNull(store.nightQuality(NightMetric.HRV, today.minusDays(3), zone))
        store.putMotion(
            HealthStore.Motion(at(today.minusDays(1), 23), at(today, 7), 0, NightMotion(28_800, 300, 40, 3_000), NightBreathing(14.0, 12, 17, 21_600)), "f",
        )
        assertEquals(75 to MetricQuality.Grade.FAIR, store.nightQuality(NightMetric.BREATHING, today, zone)!!.let { it.coveragePercent to it.grade })
        store.putOldBreathing(at(today.minusDays(3), 23), at(today.minusDays(2), 7), 15.3, "gone")
        assertNull("nobody counted how much of it was measured", store.nightQuality(NightMetric.BREATHING, today.minusDays(2), zone))
        assertNull("the band sends it worked out", store.nightQuality(NightMetric.RESTING_HR, today, zone))
    }

    @Test
    fun `the weekend is free until the user says otherwise, and no free day is an answer too`() {
        assertEquals(WorkWeekStore.WEEKEND, WorkWeekStore.free(context))
        WorkWeekStore.change(context) { setOf(DayOfWeek.MONDAY) }
        assertEquals(setOf(DayOfWeek.MONDAY), WorkWeekStore.free(context))
        WorkWeekStore.change(context) { emptySet() }
        assertEquals(emptySet<DayOfWeek>(), WorkWeekStore.free(context))
    }
}
