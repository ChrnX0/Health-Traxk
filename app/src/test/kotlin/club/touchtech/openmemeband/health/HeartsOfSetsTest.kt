package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.putLifts
import club.touchtech.openmemeband.ui.putStrength
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Where the heart rate of each set of a strength session comes from. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HeartsOfSetsTest {
    private lateinit var store: HealthStore
    private val start = 1_795_132_800L

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    /** How high the heart rate went with each set noted [at]; null for those that have none. */
    private fun hearts(at: List<Long>, estimated: Boolean = false): List<Int?> {
        val session = StrengthLog.Session("1", at.first(), listOf(StrengthLog.Exercise("Supino", at.map { StrengthLog.Entry(8, 60.0, it, estimated = estimated) })))
        return store.setHearts(session).let { found -> at.map { found[it] } }
    }

    @Test
    fun `the workout of the same time has the heart rate of each set`() {
        val at = store.putLifts(start, 128, 142, null, 135)
        assertEquals(listOf(128, 142, null, 135), hearts(at))
    }

    @Test
    fun `a set noted as the workout ended, or right after it, has what the phone went on hearing`() {
        store.putStrength(start, 600)
        store.putSamples(start, List(600) { HealthStore.Sample(start + it, 100, null, null) })
        store.putSamples(0, List(150) { HealthStore.Sample(start + 601 + it, if (it in 10..15) 133 else 110, null, null) })
        assertEquals(listOf(133), hearts(listOf(start + 590)))
        assertEquals("the band was already told to stop", listOf(110), hearts(listOf(start + 700)))
    }

    @Test
    fun `sets of two workouts, one after the other, have those of each`() {
        val at = store.putLifts(start, 128) + store.putLifts(start + 900, 142)
        assertEquals(listOf(128, 142), hearts(at))
    }

    @Test
    fun `the one reading a minute of the rest of the day is no answer`() {
        store.putMinutes(0, List(30) { MinuteSample(start / 60 * 60 + it * 60, heartRate = 128) })
        assertEquals(listOf(null), hearts(listOf(start + 600)))
        store.putStrength(start, 1_800)
        assertEquals("nor with a workout that has no readings", listOf(null), hearts(listOf(start + 600)))
    }

    @Test
    fun `a set whose time is a guess has none`() {
        val at = store.putLifts(start, 128, 142)
        assertEquals(listOf(null, null), hearts(at, estimated = true))
    }

    @Test
    fun `a session without sets has none`() {
        store.putLifts(start, 128)
        assertEquals(emptyMap<Long, Int>(), store.setHearts(StrengthLog.Session("1", start, emptyList())))
    }
}
