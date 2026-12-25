package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.AHEAD
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.ASLEEP
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.STANDING
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.STILL
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.UNKNOWN
import club.touchtech.openmemeband.protocol.activity.Usual
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class StandingCalcTest {
    private lateinit var store: HealthStore
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2026, 11, 18)

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private fun at(hour: Int, minute: Int = 0, date: LocalDate = day) = date.atTime(hour, minute).atZone(zone).toEpochSecond()

    /** The band on in [hours], with steps in those of [walked]. */
    private fun worn(hours: Iterable<Int>, walked: Set<Int> = emptySet(), date: LocalDate = day) = store.putMinutes(
        -10_800, hours.flatMap { h -> listOf(20, 50).map { MinuteSample(at(h, it, date), steps = if (h in walked) 30 else 0, heartRate = 70) } },
    )

    private fun stood(vararg hours: Int, date: LocalDate = day) =
        store.putSummary(DailySummary(at(0, date = date), -10_800, standingMask = hours.fold(0) { m, h -> m or (1 shl h) }), at(23, date = date))

    private fun sleep(from: Long, to: Long, nap: Boolean = false) =
        store.putSleep(HealthStore.Sleep(from, to, -10_800, null, null, null, null, null, null, null, nap), emptyList(), "band")

    /** On how many hours the user usually stands, before [date]. Every day is one of work. */
    private fun usual(unusual: Set<Long> = emptySet(), date: LocalDate = day) = StandingCalc.usual(store, date, zone, unusual, WorkCalendar(emptySet()))?.value

    private fun days(count: Int = 1, first: LocalDate = day, now: Long = at(12, date = day.plusDays(40))) = StandingCalc.days(store, first, count, zone, now)

    @Test
    fun `an hour comes from its mark, and without one from the sleep and the minutes`() {
        sleep(at(23, 30, day.minusDays(1)), at(7, 20))
        worn((0..19) + (22..23), walked = setOf(7, 8, 9, 12, 13))
        stood(8, 9, 12)
        worn(8..8, date = day.plusDays(1))
        val found = days().single()
        assertEquals(day, found.date)
        assertEquals(3, found.count)
        assertEquals(
            List(7) { ASLEEP } + listOf(STILL, STANDING, STANDING, STILL, STILL, STANDING) + List(7) { STILL } + listOf(UNKNOWN, UNKNOWN, STILL, STILL),
            found.hours!!.hours,
        )
    }

    @Test
    fun `half an hour of sleep makes it an hour asleep`() {
        sleep(at(13, 45), at(14, 30), nap = true)
        sleep(at(17, 20), at(17, 49), nap = true)
        worn(0..23)
        stood(9)
        val hours = days().single().hours!!.hours
        assertEquals(listOf(STILL, ASLEEP, STILL), hours.subList(13, 16))
        assertEquals(STILL, hours[17])
    }

    @Test
    fun `the hours of today that aren't over are still to come`() {
        worn(0..15)
        stood(9, 10)
        assertEquals(listOf(STILL, AHEAD), days(now = at(15, 55)).single().hours!!.hours.subList(14, 16))
        worn(16..16)
        assertEquals("a reading after it closes the hour", listOf(STILL, AHEAD), days(now = at(16, 55)).single().hours!!.hours.subList(15, 17))
    }

    @Test
    fun `an hour cut short by the last sync is not called still`() {
        worn(0..14)
        stood(9)
        // Synced a little before three in the afternoon, and never again since.
        assertEquals(listOf(STILL, UNKNOWN, UNKNOWN), days().single().hours!!.hours.subList(13, 16))
        assertEquals("today, what comes after it is still to come", listOf(STILL, AHEAD, AHEAD, AHEAD), days(now = at(17, 10)).single().hours!!.hours.subList(13, 17))
        // The next readings close the day before.
        worn(8..9, date = day.plusDays(1))
        assertEquals(listOf(STILL, STILL, UNKNOWN), days().single().hours!!.hours.subList(13, 16))
    }

    @Test
    fun `an import has a count and no hours`() {
        worn(0..23, walked = setOf(8, 9))
        store.importBatch { it.day(at(0), -10_800, List(13) { i -> if (i == 12) (1 shl 9) - 1 else null }) }
        val found = days().single()
        assertEquals(9, found.count)
        assertNull(found.hours)
    }

    @Test
    fun `a day without a summary has neither`() {
        worn(0..23)
        val found = days().single()
        assertNull(found.count)
        assertNull(found.hours)
    }

    @Test
    fun `days in a row are the same as each alone`() {
        for (i in 0L..2L) {
            val date = day.plusDays(i)
            sleep(at(23, 40, date.minusDays(1)), at(6, 50, date))
            worn(0..23, date = date)
            stood(8 + i.toInt(), 20, date = date)
        }
        val together = days(3)
        assertEquals(listOf(day, day.plusDays(1), day.plusDays(2)), together.map { it.date })
        assertEquals((0L..2L).map { days(first = day.plusDays(it)).single() }, together)
        assertEquals(listOf(STANDING, STILL), together[0].hours!!.hours.subList(8, 10))
        assertEquals(listOf(STILL, STANDING), together[1].hours!!.hours.subList(8, 10))
    }

    @Test
    fun `the usual count is of the six weeks before, on days with the band on`() {
        for (i in 1L..7L) {
            worn(8..17, date = day.minusDays(i * 6))
            stood(*IntArray(4 + 2 * i.toInt()) { it }, date = day.minusDays(i * 6))
        }
        assertEquals("six to eighteen", 12, usual())
        assertNull("a day later, the first of the seven is out of reach", usual(date = day.plusDays(1)))

        // The day itself, one from before that, and one with the band off for most of it say nothing.
        val none = listOf(day, day.minusDays(43))
        none.forEach { worn(8..17, date = it) }
        worn(8..16, date = day.minusDays(1))
        (none + day.minusDays(1)).forEach { stood(*IntArray(20) { h -> h }, date = it) }
        assertEquals("any of them would move the middle", 12, usual())
    }

    @Test
    fun `the days of an illness say nothing of the usual count, unless every day is marked`() {
        for (i in 1L..28L) {
            worn(8..17, date = day.minusDays(i))
            // Six to twelve hours, and two on the last ten days.
            stood(*IntArray(if (i <= 10) 2 else 6 + (i % 7).toInt()) { it }, date = day.minusDays(i))
        }
        fun marked(back: LongRange) = usual(back.map { day.minusDays(it).toEpochDay() }.toSet())
        assertEquals("every day counts", 7, marked(LongRange.EMPTY))
        assertEquals(10, marked(1L..10))
        assertEquals("who marks every day has no other", 7, marked(1L..28))
    }

    @Test
    fun `a day off is held against the other days off`() {
        val calendar = WorkCalendar(setOf(day.dayOfWeek, day.plusDays(1).dayOfWeek))
        for (i in 1L..42L) {
            worn(8..17, date = day.minusDays(i))
            stood(*IntArray(if (calendar.works(day.minusDays(i))) 12 else 8) { it }, date = day.minusDays(i))
        }
        val told = (0L..2L).map { StandingCalc.usual(store, day.plusDays(it), zone, emptySet(), calendar) }
        assertEquals(listOf(Usual(8, DayKind.OFF), Usual(8, DayKind.OFF), Usual(12, DayKind.WORK)), told)
    }

    @Test
    fun `a day the clocks change still has an hour for each`() {
        val spring = LocalDate.of(2026, 3, 8)
        val york = ZoneId.of("America/New_York")
        fun ny(hour: Int, minute: Int = 0) = spring.atTime(hour, minute).atZone(york).toEpochSecond()
        store.putMinutes(-18_000, (0..23).filter { it != 2 }.map { MinuteSample(ny(it, 20), steps = 0, heartRate = 70) })
        store.putSleep(HealthStore.Sleep(ny(0), ny(6), -18_000, null, null, null, null, null, null, null, false), emptyList(), "band")
        store.putSummary(DailySummary(ny(0), -18_000, standingMask = 1 shl 9), ny(23))
        val hours = StandingCalc.days(store, spring, 1, york, ny(23) + 86_400).single().hours!!.hours
        assertEquals("nobody lived the hour the clock jumped", listOf(ASLEEP, ASLEEP, UNKNOWN, ASLEEP, ASLEEP, ASLEEP, STILL), hours.take(7))
        assertEquals(STANDING, hours[9])
        assertNotNull(hours.getOrNull(23))
    }
}
