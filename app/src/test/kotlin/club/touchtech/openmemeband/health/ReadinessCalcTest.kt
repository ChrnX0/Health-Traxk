package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.FitnessFatigue
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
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
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ReadinessCalcTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 20)

    @Before
    fun open() {
        context.deleteDatabase("health.db")
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    private fun load(date: LocalDate, load: Int?) {
        val at = date.atStartOfDay(zone).toEpochSecond()
        store.putSummary(DailySummary(at, 0, trainingLoadDay = load), at + 80_000)
    }

    @Test
    fun `the same training every day is not an overload`() {
        for (back in 1L..50L) load(today.minusDays(back), 100)
        assertEquals(FitnessFatigue.Zone.NEUTRAL, ReadinessCalc.days(store, listOf(today), zone).single().formZone)
    }

    /** The night that ended [back] days ago, 23:00 to 07:00, with its [hrv], the [resting] heart rate of that day and the minutes [asleep]. */
    private fun night(back: Long, hrv: Double, resting: Int, asleep: Int = 450) {
        val day = today.minusDays(back).atStartOfDay(zone).toEpochSecond()
        val sleep = HealthStore.Sleep(day - 3_600, day + 25_200, 0, 60, asleep - 150, 90, 480 - asleep, null, null, null, false)
        store.putSleep(sleep, listOf(HealthStore.Stage(sleep.start, sleep.end, SleepStage.LIGHT)), "night$back")
        store.putHrv(HealthStore.Hrv(sleep.start, sleep.end, 0, hrv, 60, 50), "night$back")
        store.putSummary(DailySummary(day + 80_000, 0, restingHr = resting), day + 80_000)
    }

    private fun morning(back: Long = 0) = ReadinessCalc.days(store, listOf(today.minusDays(back)), zone).single()

    @Test
    fun `a morning is held against the same usual as in the discoveries`() {
        for (back in 0L..50) night(back, 40.0 + back * 7 % 13, (52 + back * 5 % 7).toInt())
        for (back in 3L..6) SleepDiaryStore.save(context, today.toEpochDay() - back, SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        val history = DiscoveryHistory.read(context, store, today.minusDays(80), today, zone)
        fun PersonalRange?.told() = this?.let { Triple(it.typical, it.low, it.high) }
        val day = morning()
        assertEquals(history.usual(NightMetric.HRV, today.toEpochDay()).told(), day.hrvUsual.told())
        assertEquals(history.usual(NightMetric.RESTING_HR, today.toEpochDay()).told(), day.restingUsual.told())
        assertEquals(history.usual(NightMetric.SLEEP_MINUTES, today.toEpochDay()).told(), day.sleepUsual.told())
        assertEquals("six weeks but for the four nights ill", 38, day.hrvUsual?.typical?.nights)
        assertEquals("and so does each morning of a chart", day.score, ReadinessCalc.days(store, (9L downTo 0).map { today.minusDays(it) }, zone).last().score)
    }

    @Test
    fun `the score starts with the eighth night`() {
        for (back in 0L..7) night(back, 45.0, 55)
        assertEquals(6, morning(back = 1).hrvNights)
        assertNull("six nights before it", morning(back = 1).score)
        assertEquals(7, morning().hrvNights)
        assertNotNull(morning().score)
    }

    @Test
    fun `a week ill, once marked, no longer lowers what is usual`() {
        for (back in 0L..40) night(back, if (back in 1L..14) 25.0 else 50.0, if (back in 1L..14) 66 else 54)
        val unmarked = morning()
        for (back in 1L..14) SleepDiaryStore.save(context, today.toEpochDay() - back, SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        val marked = morning()
        assertEquals(50.0, marked.hrvUsual!!.typical.value, 0.01)
        assertEquals(54.0, marked.restingUsual!!.typical.value, 0.01)
        assertTrue("${unmarked.hrvUsual?.typical}", unmarked.hrvUsual!!.typical.value < 45.0)
        assertTrue("an ordinary night looked like a splendid one", unmarked.score!!.value > marked.score!!.value)
    }

    private fun ReadinessDay.part(factor: Readiness.Factor) = score!!.parts.singleOrNull { it.factor == factor }?.score

    @Test
    fun `a night is held against one's own nights, not against eight hours`() {
        // Somebody who sleeps five hours and a half, give or take ten minutes.
        for (back in 1L..42) night(back, 45.0, 55, asleep = 320 + (back * 5 % 3).toInt() * 10)
        night(0, 45.0, 55, asleep = 330)
        val usual = morning()
        assertEquals(330, usual.sleepMinutes)
        assertEquals("as long as ever", 75, usual.part(Readiness.Factor.SLEEP))
        assertNull(usual.score!!.reason)
        night(0, 45.0, 55, asleep = 270)
        val short = morning()
        assertTrue("an hour less: ${short.score}", short.part(Readiness.Factor.SLEEP)!! < Readiness.LOW_PART)
        assertEquals(Readiness.Factor.SLEEP, short.score!!.reason)
        night(0, 45.0, 55, asleep = 390)
        assertEquals("an hour more", 100, morning().part(Readiness.Factor.SLEEP))
    }

    @Test
    fun `a night before a day off is held against nights before days off`() {
        // Nearly eight hours on the weekend, and six and a half before work.
        fun off(back: Long) = today.minusDays(back).dayOfWeek >= DayOfWeek.SATURDAY
        for (back in 0L..80) night(back, 45.0, 55, asleep = if (off(back)) 470 else 390)
        assertEquals("today is a Sunday", DayKind.OFF, morning().sleepUsual?.of)
        assertEquals(75, morning().part(Readiness.Factor.SLEEP))
        assertEquals(DayKind.WORK, morning(back = 2).sleepUsual?.of)
        assertEquals(75, morning(back = 2).part(Readiness.Factor.SLEEP))
    }

    @Test
    fun `a night with no stages has no sleep part, and none is made up`() {
        for (back in 1L..20) night(back, 45.0, 55)
        val day = today.atStartOfDay(zone).toEpochSecond()
        store.putSleep(HealthStore.Sleep(day - 3_600, day + 25_200, 0, null, null, null, null, null, null, null, false), emptyList(), "bare")
        store.putHrv(HealthStore.Hrv(day - 3_600, day + 25_200, 0, 45.0, 60, 50), "bare")
        assertNull(morning().sleepMinutes)
        assertNull(morning().part(Readiness.Factor.SLEEP))
        assertNotNull(morning().score)
    }

    @Test
    fun `a nap's HRV is no night's`() {
        for (back in 1L..10) night(back, 45.0, 55)
        val noon = today.atTime(13, 0).toEpochSecond(zone)
        store.putSleep(HealthStore.Sleep(noon, noon + 5_400, 0, 20, 50, 20, 0, null, null, null, true), emptyList(), "nap")
        store.putHrv(HealthStore.Hrv(noon, noon + 5_400, 0, 70.0, 20, 15), "nap")
        assertNull(morning().hrvMs)
        assertNull(morning().score)
    }

    @Test
    fun `a day without readings is missing, a day without training is zero`() {
        load(today.minusDays(3), 80)
        load(today.minusDays(1), null)
        val loads = ReadinessCalc.dailyLoads(store, zone)
        assertEquals(80, loads[today.minusDays(3)])
        assertNull(loads[today.minusDays(2)])
        assertEquals(0, loads[today.minusDays(1)])
    }
}
