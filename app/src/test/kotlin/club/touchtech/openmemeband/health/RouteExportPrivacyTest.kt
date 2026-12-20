package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.RoutePrivacy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RouteExportPrivacyTest {
    private val line = listOf(
        HealthStore.Point(time = 0, lat = -23.5500, lon = -46.6330, alt = null, accuracy = null),
        HealthStore.Point(time = 60, lat = -23.5540, lon = -46.6330, alt = null, accuracy = null), // ~445 m
        HealthStore.Point(time = 120, lat = -23.5590, lon = -46.6330, alt = null, accuracy = null), // ~1000 m
        HealthStore.Point(time = 180, lat = -23.5640, lon = -46.6330, alt = null, accuracy = null), // ~1556 m
        HealthStore.Point(time = 240, lat = -23.5680, lon = -46.6330, alt = null, accuracy = null), // ~2001 m
    )

    @Test
    fun `applyPrivacy returns unchanged route when trim is zero and no zones exist`() {
        assertEquals(line, RouteExport.applyPrivacy(line, 0.0, emptyList()))
    }

    @Test
    fun `applyPrivacy trims endpoints and masks custom zones`() {
        val zone = RoutePrivacy.Zone(lat = -23.5590, lon = -46.6330, radiusMeters = 100.0)
        val result = RouteExport.applyPrivacy(line, trimEndpointsMeters = 250.0, zones = listOf(zone))
        assertEquals(listOf(60L, 180L), result.map { it.time })
    }

    @Test
    fun `applyPrivacy can empty route when zone covers remaining points`() {
        val bigZone = RoutePrivacy.Zone(lat = -23.5590, lon = -46.6330, radiusMeters = 2_000.0)
        val result = RouteExport.applyPrivacy(line, trimEndpointsMeters = 0.0, zones = listOf(bigZone))
        assertTrue(result.isEmpty())
    }
}
