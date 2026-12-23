package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoutePrivacyTest {
    @Test
    fun `maskEndpoints trims points within radius of start and end`() {
        val pts = listOf(
            RoutePrivacy.Point(-23.5500, -46.6333),
            RoutePrivacy.Point(-23.5505, -46.6333), // ~55m from start
            RoutePrivacy.Point(-23.5530, -46.6333), // ~333m from start
            RoutePrivacy.Point(-23.5560, -46.6333), // ~667m from start
            RoutePrivacy.Point(-23.5590, -46.6333), // ~111m from end
            RoutePrivacy.Point(-23.5600, -46.6333),
        )
        val masked = RoutePrivacy.maskEndpoints(pts, radiusMeters = 200.0, lat = { it.lat }, lon = { it.lon })
        assertEquals(2, masked.size)
        assertEquals(-23.5530, masked.first().lat)
        assertEquals(-23.5560, masked.last().lat)
    }

    @Test
    fun `laps that come by the start again are hidden there too`() {
        val lap = listOf(0.0, 0.002, 0.004, 0.006, 0.004, 0.002)
        val pts = (lap + lap + 0.0).map { RoutePrivacy.Point(-23.55 + it, -46.6333) }
        val masked = RoutePrivacy.maskEndpoints(pts, 200.0, lat = { it.lat }, lon = { it.lon })
        assertEquals(listOf(0.002, 0.004, 0.006, 0.004, 0.002).let { it + it }, masked.map { Math.round((it.lat + 23.55) * 1000) / 1000.0 })
    }

    @Test
    fun `maskZones removes points inside home zone`() {
        val home = RoutePrivacy.Zone(-23.5500, -46.6333, 250.0)
        val pts = listOf(
            RoutePrivacy.Point(-23.5500, -46.6333),
            RoutePrivacy.Point(-23.5510, -46.6333), // ~111m -> masked
            RoutePrivacy.Point(-23.5540, -46.6333), // ~444m -> kept
        )
        val masked = RoutePrivacy.maskZones(pts, listOf(home), lat = { it.lat }, lon = { it.lon })
        assertEquals(1, masked.size)
        assertEquals(-23.5540, masked.first().lat)
    }

    @Test
    fun `maskEndpoints returns empty when entire route fits inside radius`() {
        val pts = listOf(
            RoutePrivacy.Point(-23.5500, -46.6333),
            RoutePrivacy.Point(-23.5501, -46.6333),
        )
        assertTrue(RoutePrivacy.maskEndpoints(pts, 500.0, lat = { it.lat }, lon = { it.lon }).isEmpty())
    }
}
