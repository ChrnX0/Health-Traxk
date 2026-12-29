package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Stay
import club.touchtech.openmemeband.protocol.discovery.StayPoints.Fix
import club.touchtech.openmemeband.protocol.discovery.StayPoints.Place
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Where a phone stopped, on made-up ways. A thousandth of a degree north is 111 m. */
class StayPointsTest {
    private val lat = -23.5
    private val lon = -46.6

    /** Found [north] metres up from the beginning, so many minutes in. */
    private fun fix(minute: Int, north: Double = 0.0, within: Double = 30.0) = Fix(minute * 60L, lat + north / 111_195, lon, within)

    private fun spans(vararg fixes: Fix) = StayPoints.of(fixes.toList()).map { it.span.start / 60 to it.span.end / 60 }

    @Test
    fun `twenty minutes around a point are a stop, and less is on the way`() {
        assertEquals(listOf(0L to 20L), spans(fix(0), fix(10, 60.0), fix(20, 20.0)))
        assertEquals(emptyList(), spans(fix(0), fix(10, 60.0), fix(19, 20.0)))
        assertEquals(emptyList(), spans(fix(0), fix(10, 1_000.0), fix(20, 2_000.0), fix(30, 3_000.0)))
        assertEquals(emptyList(), spans())
    }

    @Test
    fun `two stops and the way between them`() {
        val day = StayPoints.of(listOf(0, 10, 20, 30).map { fix(it) } + fix(40, 2_500.0) + fix(50, 6_000.0) + listOf(60, 70, 80, 90).map { fix(it, 8_000.0) })
        assertEquals(listOf(Span(0, 1_800), Span(3_600, 5_400)), day.map { it.span })
        assertTrue(day[0].over)
        assertFalse(day[1].over)
        assertEquals(lat + 8_000.0 / 111_195, day[1].lat, 1e-6)
        assertEquals(lon, day[1].lon, 1e-9)
    }

    @Test
    fun `one place right after another is two stops, and a slow walk is none`() {
        assertEquals(listOf(0L to 20L, 30L to 50L), spans(fix(0), fix(10), fix(20), fix(30, 900.0), fix(40, 900.0), fix(50, 900.0)))
        assertEquals(emptyList(), StayPoints.of((0..20).map { fix(it * 10, it * 140.0) }))
    }

    @Test
    fun `one fix that is far off doesn't end a stop, and two in a row do`() {
        assertEquals(listOf(0L to 40L), spans(fix(0), fix(10), fix(20, 900.0), fix(30), fix(40)))
        assertEquals(listOf(0L to 20L), spans(fix(0), fix(10), fix(20), fix(30, 900.0), fix(40, 1_800.0), fix(50), fix(60)))
        // It may still go on after a single one.
        assertFalse(StayPoints.of(listOf(fix(0), fix(20), fix(30, 900.0))).single().over)
        assertTrue(StayPoints.of(listOf(fix(0), fix(20), fix(30, 900.0), fix(40, 900.0))).single().over)
    }

    @Test
    fun `a fix that can be anywhere around tells nothing`() {
        assertEquals(listOf(0L to 30L), spans(fix(0), fix(10, 2_000.0, within = 1_500.0), fix(20, 2_500.0, within = 201.0), fix(30)))
        assertEquals(emptyList(), spans(fix(0, within = 500.0), fix(30, within = 500.0)))
    }

    @Test
    fun `lying still the phone isn't looked for, and after too long without a word nobody knows`() {
        assertEquals(listOf(0L to 700L), spans(fix(0), fix(700)))
        assertEquals(listOf(0L to 30L, 800L to 830L), spans(fix(0), fix(30), fix(800), fix(830)))
        assertTrue(StayPoints.of(listOf(fix(0), fix(30), fix(800))).single().over)
    }

    @Test
    fun `it finds the stops of a day although every fix is some way off`() {
        repeat(100) { seed ->
            val chance = Random(seed)
            fun around(minute: Int, north: Double) = Fix(minute * 60L, lat + (north + chance.nextDouble(-40.0, 40.0)) / 111_195, lon + chance.nextDouble(-40.0, 40.0) / 101_975, chance.nextDouble(15.0, 100.0))
            val day = (0..480 step 10).map { around(it, 0.0) } + around(490, 3_000.0) + around(500, 6_000.0) + (510..1020 step 10).map { around(it, 9_000.0) } + around(1030, 5_000.0) + around(1040, 2_000.0) +
                (1050..1430 step 10).map { around(it, 0.0) }
            assertEquals(listOf(0L to 480L, 510L to 1020L, 1050L to 1430L), StayPoints.of(day).map { it.span.start / 60 to it.span.end / 60 }, "seed $seed")
        }
    }

    @Test
    fun `a stop is at the nearest place that is close enough`() {
        val home = Place(1, lat, lon)
        val shop = Place(2, lat + 250.0 / 111_195, lon)
        assertEquals(home, StayPoints.placeOf(lat + 100.0 / 111_195, lon, listOf(shop, home)))
        assertEquals(shop, StayPoints.placeOf(lat + 150.0 / 111_195, lon, listOf(home, shop)))
        assertNull(StayPoints.placeOf(lat - 210.0 / 111_195, lon, listOf(home, shop)))
        assertNull(StayPoints.placeOf(lat, lon, emptyList()))
    }

    @Test
    fun `home is where one is in the middle of the night`() {
        val zone = ZoneId.of("America/Sao_Paulo")
        fun stay(from: String, to: String, place: Long) = Stay(Span(LocalDateTime.parse(from).atZone(zone).toEpochSecond(), LocalDateTime.parse(to).atZone(zone).toEpochSecond()), place)
        val days = listOf(
            stay("2026-12-01T19:00", "2026-12-02T08:00", 1), stay("2026-12-02T09:00", "2026-12-02T18:00", 2),
            stay("2026-12-02T19:00", "2026-12-03T02:59", 1), stay("2026-12-03T09:00", "2026-12-03T18:00", 2),
            stay("2026-12-03T19:00", "2026-12-04T03:00", 1), stay("2026-12-04T09:00", "2026-12-04T18:00", 2),
        )
        assertNull(StayPoints.home(days, zone))
        assertEquals(1, StayPoints.home(days + stay("2026-12-05T01:00", "2026-12-05T04:00", 1), zone))
        // One stay of several days is as many nights.
        assertEquals(3, StayPoints.home(days + stay("2026-12-05T22:00", "2026-12-09T09:00", 3), zone))
    }
}
