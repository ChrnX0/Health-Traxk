package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.BestTimes.Distance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class BestTimesTest {
    private val begin = 1_797_000_000L

    /** A straight way of stretches, each so many seconds long at so many metres a second, with a fix every five seconds. */
    private fun route(vararg stretches: Pair<Int, Double>): List<PhoneFix> {
        var metres = 0.0
        var at = 0
        val fixes = mutableListOf(PhoneFix(begin, 0.0, 0.0))
        for ((seconds, speed) in stretches) repeat(seconds / 5) {
            at += 5
            metres += 5 * speed
            fixes += PhoneFix(begin + at, metres / METRES_A_DEGREE, 0.0)
        }
        return fixes
    }

    private fun times(route: List<PhoneFix>, shown: Int, onFoot: Boolean = true) =
        BestTimes.of(assertNotNull(RouteWay.of(route, shown, begin, route.last().time, onFoot)), onFoot)

    @Test
    fun `each distance that was gone has its time, and where it began`() {
        // 2 km at 4 m/s, 1 km at 5 m/s, 2.4 km at 4 m/s.
        val times = times(route(500 to 4.0, 200 to 5.0, 600 to 4.0), shown = 5_400)
        assertEquals(listOf(Distance.RUN_1K, Distance.RUN_3K, Distance.RUN_5K), times.map { it.distance })
        assertEquals(BestTimes.Time(Distance.RUN_1K, 200, 2_000, null), times[0])
        // The fast kilometre, and two or four of the others.
        assertEquals(listOf(200, 200 + 500, 200 + 1_000), times.map { it.seconds })
    }

    @Test
    fun `on wheels the distances are longer`() {
        val times = times(route(3_000 to 8.0), shown = 24_000, onFoot = false)
        assertEquals(listOf(Distance.RIDE_5K to 625, Distance.RIDE_10K to 1_250, Distance.RIDE_20K to 2_500), times.map { it.distance to it.seconds })
    }

    @Test
    fun `what nobody can do takes all the times of the workout with it`() {
        assertEquals(emptyList(), times(route(1_000 to 4.0, 125 to 8.0, 1_000 to 4.0), shown = 9_000), "a kilometre in 2:05")
        // A kilometre in 3:10 could be, but not when 400 m of it took 40 seconds.
        assertEquals(emptyList(), times(route(1_000 to 4.0, 40 to 10.0, 1_000 to 4.0), shown = 8_400), "400 m in 40 s")
        assertEquals(emptyList(), times(route(600 to 21.0), shown = 12_600, onFoot = false), "10 km at 76 km/h")
        assertEquals(2, times(route(600 to 19.0), shown = 11_400, onFoot = false).size, "a long way down at 68 km/h")
    }

    @Test
    fun `a route that doesn't go with the distance tells no time`() {
        assertEquals(emptyList(), times(route(2_000 to 4.0), shown = 5_000))
        assertEquals(3, times(route(2_000 to 4.0), shown = 8_000).size)
        // A ride of 26 km in 70 minutes whose route has 9.4: 5 km in 37 minutes would be told next to 22 km an hour.
        assertEquals(emptyList(), times(route(4_200 to 2.245), shown = 26_040, onFoot = false))
    }

    @Test
    fun `a stretch that goes down says so`() {
        fun down(perKm: Double) = route(2_000 to 4.0).map { it.copy(altitudeM = 800 - (it.time - begin) * 4 * perKm / 1_000) }
        // A metre less than it is, because where the route begins there are only heights to one side.
        assertEquals(listOf(29, 89, 149), times(down(30.0), shown = 8_000).map { it.drop })
        // 15 m on one kilometre are no more than the heights may be off, and 8 m on each are what any way may have.
        assertEquals(listOf(null, 45, 75), times(down(15.0), shown = 8_000).map { it.drop })
        assertEquals(listOf(null, null, null), times(down(8.0), shown = 8_000).map { it.drop })
        assertEquals(listOf(null, null, null), times(down(-30.0), shown = 8_000).map { it.drop }, "nor is it told of a way up")
    }

    @Test
    fun `the record of a distance is the least time over it, and tells what it beat`() {
        fun time(distance: Distance, seconds: Int) = BestTimes.Time(distance, seconds, 0, null)
        val records = BestTimes.records(
            mapOf(
                30L to listOf(time(Distance.RUN_1K, 290)),
                10L to listOf(time(Distance.RUN_1K, 300), time(Distance.RUN_3K, 960)),
                20L to listOf(time(Distance.RUN_1K, 280), time(Distance.RUN_3K, 960)),
            ),
        )
        assertEquals(listOf(Distance.RUN_1K, Distance.RUN_3K), records.map { it.kind })
        assertEquals(listOf(RecordMark(300, 10), RecordMark(280, 20)), records[0].marks)
        assertEquals(3, records[0].measured)
        assertEquals(listOf(RecordMark(960, 10)), records[1].marks, "as long is no faster")
        assertEquals(emptyList(), BestTimes.records(emptyMap()))
    }

    private companion object {
        const val METRES_A_DEGREE = 6_371_000 * Math.PI / 180
    }
}
