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

    /** Nights with these minutes awake before sleep, the first one being the last before [date]. */
    private fun waiting(vararg waits: Int) = waits.mapIndexed { i, wait -> date.minusDays(i + 1L).let { it to night(it, wait) } }

    private fun inBed(before: List<Pair<LocalDate, HealthStore.Sleep>>, night: HealthStore.Sleep = night(), unusual: Set<Long> = emptySet()) =
        store.nightInBed(date, night, before, unusual)

    @Test
    fun `what is usual is the middle one of the nights before`() {
        val found = inBed(waiting(5, 35, 10, 30, 15, 25, 20), night(wait = 90))!!
        assertEquals(90, found.night.untilAsleep)
        assertEquals(20, found.usualUntilAsleep)
        assertEquals("(480 - 20 - 12) / 480", 93, found.usualEfficiency)
    }

    @Test
    fun `only the six weeks before the night count`() {
        assertEquals(20, inBed(before(1, 2, 3, 4, 5, 6, 42))!!.usualUntilAsleep)
        assertNull("a night of another time", inBed(before(1, 2, 3, 4, 5, 6, 43))!!.usualUntilAsleep)
        assertNull("the night itself", inBed(before(0, 1, 2, 3, 4, 5, 6))!!.usualUntilAsleep)
    }

    @Test
    fun `a night marked as unusual says nothing of what is usual`() {
        val nights = waiting(120, 120, 120, 5, 35, 10, 30, 15, 25, 20)
        assertEquals("with the three nights away", 30 to 92, inBed(nights)!!.let { it.usualUntilAsleep to it.usualEfficiency })
        val away = (1L..3L).map { date.toEpochDay() - it }.toSet()
        assertEquals("without them", 20 to 93, inBed(nights, unusual = away)!!.let { it.usualUntilAsleep to it.usualEfficiency })
        assertNull("six are left", inBed(nights, unusual = away + (date.toEpochDay() - 4))!!.usualUntilAsleep)
    }

    @Test
    fun `a night without stages counts only for the time to fall asleep`() {
        val found = inBed(before(1, 2, 3, 4, 5, 6, 7, without = 3))!!
        assertEquals(20, found.usualUntilAsleep)
        assertNull(found.usualEfficiency)
    }

    @Test
    fun `the quality is of the whole time in bed`() {
        // Lay awake from 23:00 to 3:00, and the readings begin with the sleep.
        val night = night(wait = 240)
        store.putMinutes(0, (0 until 24).map { MinuteSample(night.start + it * 600L, heartRate = 55) })
        assertEquals(MetricQuality(Grade.FAIR, used = 24, coveragePercent = 50), inBed(emptyList(), night)!!.quality)
    }

    @Test
    fun `without readings the times are still the band's`() {
        val found = inBed(emptyList())!!
        assertEquals(20, found.night.untilAsleep)
        assertNull(found.quality)
    }

    @Test
    fun `there is nothing to say of a night nobody knows the beginning of`() {
        assertNull(inBed(before(1, 2, 3, 4, 5, 6, 7), night().copy(inBed = null)))
    }
}
