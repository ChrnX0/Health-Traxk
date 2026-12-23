package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.FitnessFatigue
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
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
