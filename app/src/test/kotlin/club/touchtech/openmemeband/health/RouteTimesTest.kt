package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.BestTimes.Distance
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The best times of each workout are read from its route once, and again only when the route or the distance is another one. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RouteTimesTest {
    private val context = RuntimeEnvironment.getApplication()
    private val file = File(context.cacheDir, RouteTimes.FILE)
    private lateinit var store: HealthStore

    @Before
    fun open() {
        file.delete()
        context.deleteDatabase("health.db")
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    /** A workout of [seconds] straight to the north at [speed] metres a second, with a place every five seconds. */
    private fun put(at: Long, seconds: Int = 900, speed: Double = 4.0, sport: Int = RUN, metres: Int = (seconds * speed).toInt(), route: Boolean = true) {
        store.putWorkout(
            HealthStore.Workout(
                start = at, end = at + seconds, tz = 0, sport = sport, fileSubtype = Sports.subtype(sport, route = true), durationS = seconds, distanceM = metres,
                kcal = null, avgHr = null, maxHr = null, minHr = null, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null,
                load = null, effect = null,
            ),
            null,
        )
        if (route) store.putRoute(at, List(seconds / 5 + 1) { HealthStore.Point(at + it * 5, it * 5 * speed / METRES_A_DEGREE, 0.0, null, 4.0) }, source = 1)
        store.notifyChanged()
    }

    /** All that is said while the routes are read, by the app as it was or by one [opened] again. */
    private fun told(times: RouteTimes = RouteTimes(context, store)) = runBlocking { times.of(store.workouts()).transformWhile { emit(it); it.unread > 0 }.toList() }

    private fun RouteTimes.Found.seconds(at: Long, distance: Distance) = of[at]?.firstOrNull { it.distance == distance }?.seconds

    @Test
    fun `each workout has the times of its own way`() {
        put(START)
        put(START + DAY, speed = 3.0, seconds = 1_100)
        put(START + 2 * DAY, speed = 8.0, sport = CYCLING)
        put(START + 3 * DAY, route = false)
        // On water nobody asks for the best kilometre, and 900 m have none.
        put(START + 4 * DAY, sport = ROWING)
        put(START + 5 * DAY, seconds = 225)
        val found = told().last()
        assertEquals(0, found.unread)
        assertEquals(listOf(Distance.RUN_1K to 250, Distance.RUN_3K to 750), found.of[START]?.map { it.distance to it.seconds })
        assertEquals(333, found.seconds(START + DAY, Distance.RUN_1K))
        assertEquals(listOf(Distance.RIDE_5K to 625), found.of[START + 2 * DAY]?.map { it.distance to it.seconds })
        assertEquals(setOf(START, START + DAY, START + 2 * DAY), found.of.filterValues { it.isNotEmpty() }.keys)
    }

    @Test
    fun `a route is read once, also when the app is opened again`() {
        put(START)
        assertEquals(250, told().last().seconds(START, Distance.RUN_1K))
        // The places move with nothing to show that they did: only one who reads them all again would know.
        store.writableDatabase.execSQL("UPDATE route SET lat = lat * 0.95")
        store.notifyChanged()
        assertEquals("not read again", 250, told().last().seconds(START, Distance.RUN_1K))
        // The band's own way comes, and it is the one that counts. Its first kilometre was gone in 200 seconds.
        store.putRoute(START, List(181) { HealthStore.Point(START + it * 5, (minOf(it, 40) * 25.0 + maxOf(it - 40, 0) * 2_600 / 140.0) / METRES_A_DEGREE, 0.0, null, 4.0) }, source = 0)
        store.notifyChanged()
        assertEquals("another way", 200, told().last().seconds(START, Distance.RUN_1K))
        store.writableDatabase.execSQL("UPDATE workouts SET distance_m = 3700")
        store.notifyChanged()
        assertEquals("another distance", 195, told().last().seconds(START, Distance.RUN_1K))
    }

    @Test
    fun `a route that comes after its workout is read as it comes`() {
        put(START, route = false)
        val found = runBlocking {
            withTimeout(20_000) {
                RouteTimes(context, store).of(store.workouts()).onEach { if (it.of.isEmpty()) put(START) }.first { it.of.isNotEmpty() }
            }
        }
        assertEquals(250, found.seconds(START, Distance.RUN_1K))
    }

    @Test
    fun `what is gone or can't be read is found again`() {
        put(START)
        put(START + DAY)
        told()
        assertTrue(file.readText(), "$START" in file.readText())
        store.deleteWorkoutsRange(START, START)
        assertFalse("the times of a deleted workout go with it", file.isFile && "$START" in file.readText())
        assertEquals(setOf(START + DAY), told().last().of.keys)
        file.writeText("{\"workouts\": [")
        assertEquals(250, told().last().seconds(START + DAY, Distance.RUN_1K))
        file.writeText("{}")
        assertEquals(250, told().last().seconds(START + DAY, Distance.RUN_1K))
    }

    @Test
    fun `with many to read it says first how many are left`() {
        repeat(30) { put(START + it * DAY) }
        val times = RouteTimes(context, store)
        val told = told(times)
        assertEquals(30, told.first().unread)
        assertTrue("${told.map { it.unread }}", told.zipWithNext().all { (a, b) -> b.unread < a.unread })
        assertEquals(0, told.last().unread)
        assertEquals(30, told.last().of.size)
        // One more is no reason to say anything.
        put(START + 30 * DAY)
        assertEquals(listOf(0), told(times).map { it.unread })
        assertEquals(31, told(RouteTimes(context, store)).single().of.size)
    }

    private companion object {
        const val START = 1_797_000_000L
        const val DAY = 86_400L
        const val RUN = 1
        const val CYCLING = 6
        const val ROWING = 107
        const val METRES_A_DEGREE = 6_371_000 * Math.PI / 180
    }
}
