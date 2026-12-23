package club.touchtech.openmemeband.ui.discoveries

import android.content.Context
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putMotion
import club.touchtech.openmemeband.health.putOldBreathing
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.NightBreathing
import club.touchtech.openmemeband.protocol.activity.NightMotion
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** A year of each measure for the Explorer: the number the measure's own screen shows, from the days and nights that can be compared. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class MeasureReaderTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val today = LocalDate.of(2026, 11, 19)

    @Before
    fun open() {
        context.deleteDatabase("health.db")
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    private fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(zone).toEpochSecond()
    private fun ago(days: Long) = today.minusDays(days)

    /** The band on in these [hours] of [day], a reading every ten minutes and nothing done. */
    private fun worn(day: LocalDate, hours: IntRange = 8..21, hr: Int = 70) =
        store.putMinutes(-10_800, hours.flatMap { h -> (0..50 step 10).map { MinuteSample(at(day, h, it), heartRate = hr, intensity = 7) } })

    private fun active(day: LocalDate, moderate: Int, vigorous: Int = 0) = store.putMinutes(
        -10_800, (0 until moderate + vigorous).map { MinuteSample(at(day, 9) + it * 60, steps = 110, heartRate = 90, intensity = if (it < moderate) 3 else 4) },
    )

    private fun stood(day: LocalDate, hours: Int) = store.putSummary(DailySummary(at(day, 0), -10_800, standingMask = (1 shl hours) - 1), at(day, 23))

    /** Asleep into [day] from [wait] minutes after 23:00 until 7:00, with the heart at [low] for the hour from 4:00. */
    private fun night(day: LocalDate, wait: Int = 20, low: Int = 50, lay: Boolean = true, nap: Boolean = false): HealthStore.Sleep {
        val bed = at(day.minusDays(1), 23)
        val sleep = HealthStore.Sleep(bed + wait * 60, at(day, 7), -10_800, 90, 300, 60, 0, null, null, null, nap, inBed = bed.takeIf { lay })
        store.putSleep(sleep, emptyList(), "night$day")
        store.putMinutes(-10_800, (sleep.start until sleep.end step 600).map { MinuteSample(it, heartRate = if (it in at(day, 4) until at(day, 5)) low else 60) })
        return sleep
    }

    private fun read(m: Measure, maxHeartRate: Int? = 200): Map<LocalDate, Double> =
        MeasureReader(context, store, maxHeartRate, today, zone)[m].mapKeys { (day, _) -> LocalDate.ofEpochDay(day) }

    @Test
    fun `no steps or no stress on record is not a day of zero`() {
        fun stress(day: LocalDate, average: Int) = store.putSummary(DailySummary(at(day, 0), -10_800, avgStress = average), at(day, 23))
        store.putMinutes(-10_800, (8..21).map { MinuteSample(at(ago(1), it), steps = 0, heartRate = 70) })
        stress(ago(1), 0)
        active(ago(2), moderate = 10)
        stress(ago(2), 31)
        store.putMinutes(-10_800, listOf(30, 50).mapIndexed { i, s -> MinuteSample(at(ago(3), 10, i), stress = s) })
        assertEquals(mapOf(ago(2) to 1_100.0), read(Measure.STEPS))
        assertEquals("from the minutes when the day has no summary", mapOf(ago(3) to 40.0, ago(2) to 31.0), read(Measure.STRESS))
    }

    @Test
    fun `a day's activity is in the minutes its week shows, a hard one counting as two`() {
        worn(ago(1))
        active(ago(1), moderate = 30, vigorous = 10)
        worn(ago(2))
        worn(ago(3), 8..16)
        active(ago(3), moderate = 30)
        worn(today)
        active(today, moderate = 30)
        assertEquals("nine hours with the band on are too few, and today isn't over", mapOf(ago(2) to 0.0, ago(1) to 50.0), read(Measure.ACTIVE))
    }

    @Test
    fun `the effort of every day is in the same zones, however far back`() {
        // The heart in zone 1 one day, in zone 2 the next: 14 hours of it, and the last reading holds for five minutes.
        for (back in 1L..60L) worn(ago(back), hr = if (back % 2 == 0L) 110 else 130)
        worn(ago(61), 8..16, hr = 110)
        worn(today, hr = 110)
        val found = read(Measure.EFFORT)
        assertEquals((1L..60L).map(::ago).toSet(), found.keys)
        assertEquals(setOf(840.0), (2L..60L step 2).map { found[ago(it)] }.toSet())
        assertEquals(setOf(1_680.0), (1L..59L step 2).map { found[ago(it)] }.toSet())
        assertEquals("nobody knows the highest heart rate", emptyMap<LocalDate, Double>(), read(Measure.EFFORT, maxHeartRate = null))
    }

    @Test
    fun `standing hours are of the days with the band on for ten hours`() {
        worn(ago(1))
        stood(ago(1), 9)
        worn(ago(2), 8..16)
        stood(ago(2), 7)
        worn(ago(3))
        worn(ago(4))
        stood(ago(4), 0)
        worn(today)
        stood(today, 5)
        assertEquals(mapOf(ago(4) to 0.0, ago(1) to 9.0), read(Measure.STANDING))
    }

    @Test
    fun `a night's numbers belong to the day it ended on, tonight's too`() {
        night(today, wait = 40, low = 55)
        night(ago(1), wait = 0, low = 48)
        night(ago(2), lay = false, low = 52)
        assertEquals(mapOf(ago(1) to 0.0, today to 40.0), read(Measure.UNTIL_ASLEEP))
        assertEquals(mapOf(ago(2) to 52.0, ago(1) to 48.0, today to 55.0), read(Measure.NIGHT_LOW))
    }

    @Test
    fun `a night broken in two is one, from first lying down to last waking`() {
        fun part(start: Long, end: Long, inBed: Long, low: Int) {
            store.putSleep(HealthStore.Sleep(start, end, -10_800, 60, 90, 30, 0, null, null, null, false, inBed = inBed), emptyList(), "part$start")
            store.putMinutes(-10_800, (start until end step 600).map { MinuteSample(it, heartRate = if (it < start + 3_600) low else 60) })
        }
        part(at(ago(2), 23), at(ago(1), 2), inBed = at(ago(2), 22, 30), low = 45)
        part(at(ago(1), 3), at(ago(1), 7), inBed = at(ago(1), 2, 50), low = 52)
        assertEquals("the longer half took ten", mapOf(ago(1) to 30.0), read(Measure.UNTIL_ASLEEP))
        assertEquals(mapOf(ago(1) to 45.0), read(Measure.NIGHT_LOW))
    }

    @Test
    fun `a day with only a nap has no night`() {
        night(ago(1), nap = true)
        assertEquals(emptyMap<LocalDate, Double>(), read(Measure.UNTIL_ASLEEP))
        assertEquals(emptyMap<LocalDate, Double>(), read(Measure.NIGHT_LOW))
    }

    @Test
    fun `breathing measured the old way is not mixed with the new`() {
        fun breaths(day: LocalDate, average: Double) = night(day).let {
            store.putMotion(HealthStore.Motion(it.start, it.end, -10_800, NightMotion(27_600, 300, 40, 3_000), NightBreathing(average, 12, 17, 25_000)), "night$day")
        }
        night(ago(3)).let { store.putOldBreathing(it.start, it.end, 16.0, "night${ago(3)}") }
        assertEquals("alone, the old way is better than nothing", mapOf(ago(3) to 16.0), read(Measure.BREATHING))
        breaths(ago(2), 14.5)
        breaths(ago(1), 15.0)
        assertEquals(mapOf(ago(2) to 14.5, ago(1) to 15.0), read(Measure.BREATHING))
    }

    @Test
    fun `movement is the whole number on its card, of the nights with enough on record`() {
        fun moved(day: LocalDate, times: Int, seconds: Int = 27_600) = night(day).let {
            store.putMotion(HealthStore.Motion(it.start, it.end, -10_800, NightMotion(seconds, 300, times, 3_000), null), "night$day")
        }
        // Asleep for 7 h 40 min: exactly 12 an hour, and a little over 5.
        moved(today, 92)
        moved(ago(1), 40)
        moved(ago(2), 40, seconds = 3_600)
        night(ago(3))
        assertEquals(mapOf(ago(1) to 5.0, today to 12.0), read(Measure.MOVES))
    }

    @Test
    fun `a year goes back 365 days`() {
        for (back in listOf(1L, 365L, 366L)) {
            worn(ago(back))
            stood(ago(back), 8)
            night(ago(back - 1))
        }
        night(ago(366))
        for (m in listOf(Measure.ACTIVE, Measure.EFFORT, Measure.STANDING)) assertEquals("$m", setOf(ago(365), ago(1)), read(m).keys)
        for (m in listOf(Measure.UNTIL_ASLEEP, Measure.NIGHT_LOW)) assertEquals("$m", setOf(ago(365), ago(364), today), read(m).keys)
    }

    @Test
    fun `the first night of the year is whole, though it began the day before`() {
        fun part(start: Long, end: Long, inBed: Long) =
            store.putSleep(HealthStore.Sleep(start, end, -10_800, 0, ((end - start) / 60).toInt(), 0, 0, null, null, null, false, inBed = inBed), emptyList(), "part$start")
        part(at(ago(366), 21, 30), at(ago(366), 23, 30), inBed = at(ago(366), 21))
        part(at(ago(365), 0, 20), at(ago(365), 6), inBed = at(ago(365), 0, 10))
        assertEquals(mapOf(ago(365) to 30.0), read(Measure.UNTIL_ASLEEP))
    }
}
