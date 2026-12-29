package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg
import club.touchtech.openmemeband.protocol.hometest.OneLegTry
import club.touchtech.openmemeband.protocol.hometest.WalkBody
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import club.touchtech.openmemeband.protocol.hometest.Walked
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What came out of the tests done at home, kept for the next one to be held against. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HomeTestStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val file get() = File(context.filesDir, "home_tests.json")

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    private val tried = OneLegTry(1_798_000_000, Eyes.OPEN, Leg.LEFT, 32.47, 0.213)
    private val everything = WalkDone(
        at = 1_798_000_500,
        walked = Walked(561.4, listOf(95.0, 94.2, 92.0, 93.1, 93.0, 94.1), 1, 12, false, MetricQuality(Grade.FAIR, 352, 97)),
        body = WalkBody.Told(72, 121, 124, HeartRateRecovery.Drop(28, exact = true), 702),
        effort = 4,
    )
    private val little = WalkDone(
        at = 1_798_003_000,
        walked = Walked(540.0, List(6) { 90.0 }, null, null, null, MetricQuality(Grade.GOOD, 18, 100)),
        body = WalkBody.Told(null, null, null, null, null),
        course = WalkDone.Course(30.0, 18),
    )

    @Test
    fun `what was measured comes back as it was`() {
        HomeTestStore.save(context, tried)
        HomeTestStore.save(context, tried.copy(at = 1_798_000_090, eyes = Eyes.CLOSED, leg = Leg.RIGHT, seconds = 4.0, sway = null))
        HomeTestStore.save(context, everything)
        HomeTestStore.save(context, little)
        assertEquals(listOf(tried, tried.copy(at = 1_798_000_090, eyes = Eyes.CLOSED, leg = Leg.RIGHT, seconds = 4.0, sway = null)), HomeTestStore.tries(context))
        assertEquals(listOf(everything, little), HomeTestStore.walks(context))
    }

    @Test
    fun `one is deleted and the others stay`() {
        HomeTestStore.save(context, tried)
        HomeTestStore.save(context, tried.copy(at = 1_798_000_090))
        HomeTestStore.save(context, everything)
        HomeTestStore.save(context, little)
        HomeTestStore.deleteTries(context, setOf(tried.at))
        HomeTestStore.deleteWalk(context, little.at)
        assertEquals(listOf(1_798_000_090L), HomeTestStore.tries(context).map { it.at })
        assertEquals(listOf(everything), HomeTestStore.walks(context))
    }

    @Test
    fun `a whole test goes at once`() {
        listOf(1_798_000_000, 1_798_000_090, 1_798_000_180).forEach { HomeTestStore.save(context, tried.copy(at = it.toLong())) }
        val before = HomeTestStore.changes.value
        HomeTestStore.deleteTries(context, setOf(1_798_000_000, 1_798_000_180))
        assertEquals(listOf(1_798_000_090L), HomeTestStore.tries(context).map { it.at })
        assertEquals("a page never sees it half gone", before + 1, HomeTestStore.changes.value)
    }

    @Test
    fun `what is said later of a walk changes only that one, and none that was deleted`() {
        HomeTestStore.save(context, everything)
        HomeTestStore.save(context, little)
        HomeTestStore.change(context, little.at) { it.copy(effort = 7) }
        HomeTestStore.change(context, everything.at) { it.copy(effort = null) }
        assertEquals(setOf(everything.copy(effort = null), little.copy(effort = 7)), HomeTestStore.walks(context).toSet())
        HomeTestStore.deleteWalk(context, little.at)
        val before = HomeTestStore.changes.value
        HomeTestStore.change(context, little.at) { it.copy(effort = 2) }
        assertEquals(listOf(everything.copy(effort = null)), HomeTestStore.walks(context))
        assertEquals("nothing was written", before, HomeTestStore.changes.value)
    }

    /** As it is written to the file, so that something given another name doesn't lose what people measured. */
    @Test
    fun `what isn't a result is left out, and stays in the file for a version that knows it`() {
        file.writeText(
            """{"balance":[{"id":"100","at":100,"eyes":"OPEN","leg":"RIGHT","seconds":12.5},{"id":"200","at":200,"eyes":"HALF","leg":"RIGHT","seconds":9},""" +
                """{"id":"300","at":300,"eyes":"CLOSED","leg":"LEFT","seconds":3.2,"sway":0.4}],""" +
                """"walks":[{"id":"400","at":400,"metres":500.5,"minutes":[80,90,80,90,80,80.5],"grade":"WEAK","used":300,"coverage":84,"stops":2,"stopped":31,""" +
                """"hilly":true,"before":70,"end":110,"highest":112,"drop":20,"dropExact":false,"steps":640,"length":25.5,"lengths":19,"effort":0},""" +
                """{"id":"500","metres":500}],"jumps":[{"id":"1"}]}""",
        )
        assertEquals(listOf(OneLegTry(100, Eyes.OPEN, Leg.RIGHT, 12.5), OneLegTry(300, Eyes.CLOSED, Leg.LEFT, 3.2, 0.4)), HomeTestStore.tries(context))
        assertEquals(
            listOf(
                WalkDone(
                    400, Walked(500.5, listOf(80.0, 90.0, 80.0, 90.0, 80.0, 80.5), 2, 31, true, MetricQuality(Grade.WEAK, 300, 84)),
                    WalkBody.Told(70, 110, 112, HeartRateRecovery.Drop(20, exact = false), 640), WalkDone.Course(25.5, 19), effort = 0,
                ),
            ),
            HomeTestStore.walks(context),
        )
        HomeTestStore.save(context, tried)
        HomeTestStore.deleteWalk(context, 400)
        val root = JSONObject(file.readText())
        assertEquals("""[{"id":"500","metres":500}]""", root.getJSONArray("walks").toString())
        assertTrue(root.getJSONArray("balance").toString(), """{"id":"200","at":200,"eyes":"HALF"""" in root.getJSONArray("balance").toString())
        assertEquals("""[{"id":"1"}]""", root.getJSONArray("jumps").toString())
    }

    @Test
    fun `who keeps the time is remembered, and nothing is lost by it`() {
        assertNull("nobody has chosen", HomeTestStore.tapped(context))
        HomeTestStore.save(context, tried)
        listOf(true, false).forEach {
            HomeTestStore.setTapped(context, it)
            assertEquals(it, HomeTestStore.tapped(context))
        }
        assertEquals(listOf(tried), HomeTestStore.tries(context))
    }

    @Test
    fun `it is read once for all who ask`() {
        HomeTestStore.save(context, tried)
        HomeTestStore.save(context, everything)
        assertSame(HomeTestStore.tries(context), HomeTestStore.tries(context))
        assertSame(HomeTestStore.walks(context), HomeTestStore.walks(context))
    }
}
