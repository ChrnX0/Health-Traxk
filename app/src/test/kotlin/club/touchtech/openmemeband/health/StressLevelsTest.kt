package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Where the stress of a day falls is the same on its own page and on that of its month. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class StressLevelsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val last = LocalDate.of(2026, 12, 10)
    private lateinit var store: HealthStore

    @Before
    fun open() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        context.deleteDatabase("health.db")
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    @Test
    fun `a whole month has each of its days as the page of that day has it, and is read once`() {
        val chance = Random(5)
        for (back in 0L..80) {
            val midnight = last.minusDays(back).atStartOfDay(zone).toEpochSecond()
            store.putMinutes(-10_800, List(24) { MinuteSample(midnight + it * 3_600, stress = 20 + chance.nextInt(40)) })
        }
        // The last day is asked for right before the month that ends on it: what is kept of the one is not taken for the other.
        val days = (29L downTo 0).map { last.minusDays(it) }
        val alone = days.associateWith { StressLevels.of(context, store, it, it, zone).getValue(it) }
        assertEquals(alone, StressLevels.of(context, store, days.first(), last, zone))
        val asked = store.operations()
        StressLevels.of(context, store, days.first(), last, zone)
        assertEquals("the second time from what was read", asked, store.operations())
    }
}
