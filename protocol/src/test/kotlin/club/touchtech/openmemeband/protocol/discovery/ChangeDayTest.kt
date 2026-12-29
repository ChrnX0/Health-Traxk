package club.touchtech.openmemeband.protocol.discovery

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ChangeDayTest {
    private fun noise(r: Random, nights: Int, carry: Double = 0.0) = mapOf(
        NightMetric.RESTING_HR to Noise.resting(r, nights, carry),
        NightMetric.HRV to Noise.hrv(r, nights, carry),
        NightMetric.SLEEP_MINUTES to Noise.sleep(r, nights, carry),
    )

    private fun shifted(r: Random, at: Long, by: Double, nights: Int = 120) =
        Noise.resting(r, nights).map { if (it.day >= at) it.copy(value = it.value + by) else it }

    @Test
    fun `noise has no day of change`() {
        Noise.assertSilent { ChangeDay.find(noise(it, 90)).changes.isNotEmpty() }
    }

    @Test
    fun `noise that carries over from night to night has none either`() {
        Noise.assertSilent { ChangeDay.find(noise(it, 120, carry = 0.3)).changes.isNotEmpty() }
    }

    @Test
    fun `finds the day a resting heart rate dropped and by how much`() {
        var found = 0
        var size = 0
        var date = 0
        repeat(60) { seed ->
            val changes = ChangeDay.find(mapOf(NightMetric.RESTING_HR to shifted(Random(seed), 70, -4.0))).changes
            val change = changes.firstOrNull { kotlin.math.abs(it.day - 70) <= 5 } ?: return@repeat
            found++
            if (-4.0 in change.shift.low..change.shift.high) size++
            if (70 in change.earliest..change.latest) date++
            if (changes.size == 1) assertEquals(120, change.shift.nights)
            assertEquals(change.shift.value, change.after - change.before, 1e-9)
        }
        assertTrue(found >= 57, "found $found of 60")
        assertTrue(size >= found * 0.85, "shift margin held $size of $found")
        assertTrue(date >= found * 0.85, "date margin held $date of $found")
    }

    @Test
    fun `finds two changes in order`() {
        val nights = Noise.resting(Random(5), 180).map { it.copy(value = it.value + if (it.day in 60L until 120L) 6.0 else 0.0) }
        val days = ChangeDay.find(mapOf(NightMetric.RESTING_HR to nights)).changes.map { it.day }
        assertEquals(2, days.size, "$days")
        assertTrue(days[0] in 57L..63L && days[1] in 117L..123L, "$days")
    }

    @Test
    fun `a few wild nights are not a change`() {
        Noise.assertSilent { r ->
            val nights = Noise.resting(r, 90).map { if (it.day in listOf(20L, 50L, 51L)) it.copy(value = 110.0) else it }
            ChangeDay.find(mapOf(NightMetric.RESTING_HR to nights)).changes.isNotEmpty()
        }
    }

    @Test
    fun `a real but tiny change is not worth telling`() {
        val steady = List(120) { Reading(it.toLong(), if (it < 60) 58.0 + it % 2 else 59.0 + it % 2) }
        assertEquals(emptyList(), ChangeDay.find(mapOf(NightMetric.RESTING_HR to steady)).changes)
    }

    @Test
    fun `how far the HRV has to go to be told goes by how much one had`() {
        fun changes(usual: Int, less: Double) =
            ChangeDay.find(mapOf(NightMetric.HRV to List(120) { Reading(it.toLong(), usual * (1 + it % 3 / 100.0) * if (it < 60) 1.0 else 1 - less) })).changes.map { it.day }
        for (usual in listOf(20, 100)) {
            assertEquals(listOf(60L), changes(usual, less = 0.15), "of $usual")
            assertEquals(emptyList(), changes(usual, less = 0.06), "of $usual")
        }
    }

    @Test
    fun `names a change of source or of firmware on the same days`() {
        val nights = shifted(Random(9), 70, 6.0).map { it.copy(source = if (it.day < 70) "import" else "band") }
        val bySource = ChangeDay.find(mapOf(NightMetric.RESTING_HR to nights)).changes.single()
        assertEquals(listOf(ChangeDay.Marker(70, ChangeDay.Cause.SOURCE)), bySource.suspects)
        val firmware = ChangeDay.Marker(71, ChangeDay.Cause.FIRMWARE)
        val far = ChangeDay.Marker(20, ChangeDay.Cause.FIRMWARE)
        val byFirmware = ChangeDay.find(mapOf(NightMetric.RESTING_HR to shifted(Random(9), 70, 6.0)), listOf(firmware, far)).changes.single()
        assertEquals(listOf(firmware), byFirmware.suspects)
    }

    @Test
    fun `says which series were long enough and copes with flat ones`() {
        val flat = List(60) { Reading(it.toLong(), 60.0) }
        val result = ChangeDay.find(mapOf(NightMetric.RESTING_HR to flat, NightMetric.HRV to Noise.hrv(Random(1), 20)))
        assertEquals(emptyList(), result.changes)
        assertEquals(mapOf(NightMetric.RESTING_HR to 60, NightMetric.HRV to 20), result.nights)
        assertEquals(setOf(NightMetric.RESTING_HR), result.searched)
    }

    @Test
    fun `the same nights always give the same answer`() {
        val nights = mapOf(NightMetric.RESTING_HR to shifted(Random(2), 70, -4.0))
        assertEquals(assertNotNull(ChangeDay.find(nights)), ChangeDay.find(nights))
    }
}
