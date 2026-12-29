package club.touchtech.openmemeband.protocol.airsense

import club.touchtech.openmemeband.protocol.airsense.PretendPages.AUTOSET
import club.touchtech.openmemeband.protocol.airsense.PretendPages.settings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The changes are written here from the numbers of the fields, not by what reads them. */
class AirSenseSettingsTest {
    private val applied = 1_780_000_000_000

    private fun read(page: ByteArray): AirSenseSettings = AirSenseSettings.changes(page).single()

    @Test
    fun `a change says the mode, its pressures and the comfort settings`() {
        val change = read(
            settings(
                applied, 1, mapOf(AUTOSET, 3 to listOf(1 to 1, 2 to 1000, 3 to 400)),
                mapOf(
                    2 to listOf(1 to 2, 2 to 2, 3 to 2, 4 to 200),
                    3 to listOf(1 to 2, 2 to 4500),
                    5 to listOf(1 to 3, 2 to 3, 3 to 1),
                    6 to listOf(1 to 1, 2 to 2, 3 to 5, 4 to 3, 5 to 2840),
                ),
            ),
        )
        assertEquals(applied / 1000, change.applied)
        assertEquals(TherapyMode.AUTOSET, change.mode)
        assertEquals(listOf(7.0, 15.0, 5.0), listOf(change.least, change.greatest, change.first))
        assertEquals(2.0, change.relief)
        assertEquals(true, change.reliefOnlyInRamp)
        assertEquals(45, change.ramp)
        assertEquals(false, change.rampByItself)
        assertEquals(MaskKind.FULL_FACE, change.mask)
        assertEquals(true, change.climateByItself)
        assertEquals(5, change.humidity)
        assertEquals(28.4, change.tube)
    }

    @Test
    fun `one steady pressure is the least and the greatest at once`() {
        val change = read(settings(applied, 3, mapOf(AUTOSET, 3 to listOf(1 to 1, 2 to 1000, 3 to 400))))
        assertEquals(TherapyMode.CPAP, change.mode)
        assertEquals(listOf(10.0, 10.0, 4.0), listOf(change.least, change.greatest, change.first))
    }

    @Test
    fun `the softer AutoSet has pressures of its own`() {
        val change = read(settings(applied, 2, mapOf(AUTOSET, 2 to listOf(1 to 12, 2 to 400, 3 to 500, 4 to 1200))))
        assertEquals(TherapyMode.AUTOSET_FOR_HER, change.mode)
        assertEquals(listOf(5.0, 12.0, 4.0), listOf(change.least, change.greatest, change.first))
    }

    @Test
    fun `what is turned off is zero, and what nobody said is missing`() {
        val off = read(
            settings(applied, 1, mapOf(AUTOSET), mapOf(2 to listOf(2 to 1, 4 to 300), 3 to listOf(1 to 1, 2 to 2000), 6 to listOf(1 to 2, 2 to 1, 3 to 5, 4 to 1, 5 to 2700))),
        )
        assertEquals(0.0, off.relief)
        assertNull(off.reliefOnlyInRamp)
        assertEquals(0, off.ramp)
        assertEquals(0, off.humidity)
        assertNull(off.tube)
        assertEquals(false, off.climateByItself)
        val silent = read(settings(applied, 1, mapOf(AUTOSET)))
        assertEquals(listOf(null, null, null, null), listOf(silent.relief, silent.ramp, silent.humidity, silent.mask))
        assertNull(silent.climateByItself)
    }

    @Test
    fun `a ramp that ends by itself has no length`() {
        val change = read(settings(applied, 1, mapOf(AUTOSET), mapOf(3 to listOf(1 to 3, 2 to 2000))))
        assertEquals(true, change.rampByItself)
        assertNull(change.ramp)
    }

    @Test
    fun `the mode of another machine has no pressures here, and the rest is still read`() {
        val change = read(settings(applied, 6, mapOf(AUTOSET, 7 to listOf(1 to 8, 2 to 400, 3 to 900)), mapOf(5 to listOf(1 to 2))))
        assertNull(change.mode)
        assertEquals(listOf(null, null, null), listOf(change.least, change.greatest, change.first))
        assertEquals(MaskKind.PILLOWS, change.mask)
    }

    @Test
    fun `a night had the last change before its day ended`() {
        val hour = 3_600_000L
        val end = applied + 10 * hour
        fun from(at: Long, least: Int) = settings(at, 1, mapOf(1 to listOf(1 to 2, 2 to 400, 3 to least, 4 to 1500)))
        val changes = AirSenseSettings.changes(from(applied, 700) + from(applied + 6 * hour, 400) + from(end + hour, 900))
        assertEquals(listOf(7.0, 4.0, 9.0), changes.map { it.least })
        assertEquals(4.0, AirSenseSettings.inForce(changes, end / 1000)?.least)
        // The machine keeps no change from before the first one.
        assertNull(AirSenseSettings.inForce(changes, applied / 1000))
        assertNull(AirSenseSettings.inForce(emptyList(), end / 1000))
    }

    @Test
    fun `a page that was cut gives the whole changes, and what isn't one gives none`() {
        val page = settings(applied, 1, mapOf(AUTOSET)) + settings(applied + 1, 1, mapOf(AUTOSET))
        assertEquals(listOf(applied / 1000), AirSenseSettings.changes(page.copyOf(page.size - 5)).map { it.applied })
        assertEquals(emptyList(), AirSenseSettings.changes(PretendPages.day(applied, listOf(applied to 60))))
        assertEquals(emptyList(), AirSenseSettings.changes(settings(0, 1, mapOf(AUTOSET))))
        assertEquals(emptyList(), AirSenseSettings.changes(byteArrayOf(-1, -1, -1)))
    }
}
