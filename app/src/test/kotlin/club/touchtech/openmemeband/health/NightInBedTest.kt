package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import club.touchtech.openmemeband.protocol.activity.MinuteSample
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
class NightInBedTest {
    private lateinit var store: HealthStore
    private val date = LocalDate.of(2026, 11, 18)

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    /** In bed from 23:00 to 7:00 of [day], [wait] minutes of it before falling asleep and [awake] after. */
    private fun night(day: LocalDate = date, wait: Int = 20, awake: Int = 12, stages: Boolean = true): HealthStore.Sleep {
        val lay = day.minusDays(1).atTime(23, 0).toEpochSecond(ZoneOffset.UTC)
        val slept = (480 - wait - awake).takeIf { stages }
        return HealthStore.Sleep(
            lay + wait * 60, lay + 480 * 60, 0, slept?.let { 0 }, slept, slept?.let { 0 }, slept?.let { awake }, null, null, null, false, inBed = lay,
        )
    }

    private fun before(vararg daysAgo: Long, without: Long? = null) =
        daysAgo.map { it to date.minusDays(it) }.map { (ago, day) -> day to night(day, stages = ago != without) }

    @Test
    fun `what is usual is the middle one of the nights before`() {
        val waits = listOf(5, 35, 10, 30, 15, 25, 20)
        val found = store.nightInBed(date, night(wait = 90), waits.mapIndexed { i, wait -> date.minusDays(i + 1L).let { it to night(it, wait) } })!!
        assertEquals(90, found.night.untilAsleep)
        assertEquals(20, found.usualUntilAsleep)
        assertEquals("(480 - 20 - 12) / 480", 93, found.usualEfficiency)
    }

    @Test
    fun `only the 28 days before the night count`() {
        assertEquals(20, store.nightInBed(date, night(), before(1, 2, 3, 4, 5, 6, 28))!!.usualUntilAsleep)
        assertNull("a night of another month", store.nightInBed(date, night(), before(1, 2, 3, 4, 5, 6, 29))!!.usualUntilAsleep)
        assertNull("the night itself", store.nightInBed(date, night(), before(0, 1, 2, 3, 4, 5, 6))!!.usualUntilAsleep)
    }

    @Test
    fun `a night without stages counts only for the time to fall asleep`() {
        val found = store.nightInBed(date, night(), before(1, 2, 3, 4, 5, 6, 7, without = 3))!!
        assertEquals(20, found.usualUntilAsleep)
        assertNull(found.usualEfficiency)
    }

    @Test
    fun `the quality is of the whole time in bed`() {
        // Lay awake from 23:00 to 3:00, and the readings begin with the sleep.
        val night = night(wait = 240)
        store.putMinutes(0, (0 until 24).map { MinuteSample(night.start + it * 600L, heartRate = 55) })
        assertEquals(MetricQuality(Grade.FAIR, used = 24, coveragePercent = 50), store.nightInBed(date, night, emptyList())!!.quality)
    }

    @Test
    fun `without readings the times are still the band's`() {
        val found = store.nightInBed(date, night(), emptyList())!!
        assertEquals(20, found.night.untilAsleep)
        assertNull(found.quality)
    }

    @Test
    fun `there is nothing to say of a night nobody knows the beginning of`() {
        assertNull(store.nightInBed(date, night().copy(inBed = null), before(1, 2, 3, 4, 5, 6, 7)))
    }
}
