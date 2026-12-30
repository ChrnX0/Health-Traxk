package club.touchtech.openmemeband.protocol.labs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LabsTest {
    private fun result(value: Double, low: Double? = null, high: Double? = null, sign: LabSign = LabSign.EXACT, unit: String = "mg/dL", day: Long = 1, marker: String = "glucose", name: String = "", id: Long = day) =
        LabResult(id, day, marker, name, value, sign, unit, low, high)

    @Test
    fun `where an exact result stands`() {
        assertEquals(LabPlace.UNKNOWN, result(92.0).place)
        assertEquals(LabPlace.WITHIN, result(70.0, 70.0, 99.0).place)
        assertEquals(LabPlace.WITHIN, result(99.0, 70.0, 99.0).place)
        assertEquals(LabPlace.BELOW, result(69.9, 70.0, 99.0).place)
        assertEquals(LabPlace.ABOVE, result(100.0, high = 99.0).place)
        assertEquals(LabPlace.BELOW, result(30.0, low = 40.0).place)
    }

    @Test
    fun `a limit is told only where it settles it`() {
        assertEquals(LabPlace.WITHIN, result(0.3, high = 0.5, sign = LabSign.UNDER).place)
        assertEquals(LabPlace.UNKNOWN, result(5.0, high = 3.0, sign = LabSign.UNDER).place)
        assertEquals(LabPlace.BELOW, result(2.0, 3.0, 9.0, LabSign.UNDER).place)
        assertEquals(LabPlace.UNKNOWN, result(5.0, 3.0, 9.0, LabSign.UNDER).place)
        assertEquals(LabPlace.ABOVE, result(90.0, high = 60.0, sign = LabSign.OVER).place)
        assertEquals(LabPlace.WITHIN, result(90.0, low = 60.0, sign = LabSign.OVER).place)
        assertEquals(LabPlace.UNKNOWN, result(50.0, low = 60.0, sign = LabSign.OVER).place)
    }

    @Test
    fun `numbers as people type them`() {
        assertEquals(250_000.0, Labs.number("250.000", comma = true))
        assertEquals(1_250_000.5, Labs.number("1.250.000,5", comma = true))
        assertEquals(5.6, Labs.number("5.6", comma = true))
        assertEquals(5.6, Labs.number("5,6", comma = true))
        assertEquals(0.5, Labs.number("0.500", comma = true))
        assertEquals(1.015, Labs.number("1,015", comma = true))
        assertEquals(250_000.0, Labs.number("250,000", comma = false))
        assertEquals(5.6, Labs.number("5,6", comma = false))
        assertEquals(0.3, Labs.number(",3", comma = true))
        listOf("", " ", "abc", "1,2,3", "-4", "<3", "1e5", "2.000.0").forEach { assertNull(Labs.number(it, comma = true), it) }
        assertNull(Labs.number("9999999999", comma = true))
    }

    @Test
    fun `one series for each test and unit, newest first`() {
        val all = listOf(
            result(90.0, day = 10),
            result(95.0, day = 2),
            result(5.0, unit = "mmol/L", day = 3),
            result(1.0, marker = "", name = "Cortisol", unit = "µg/dL", day = 20, id = 1),
            result(2.0, marker = "", name = " cortisol ", unit = "μg/dL", day = 21, id = 2),
        )
        assertEquals(listOf(listOf(1.0, 2.0), listOf(95.0, 90.0), listOf(5.0)), Labs.series(all).map { s -> s.map { it.value } })
    }

    @Test
    fun `the last of the same test gives unit and reference`() {
        val all = listOf(result(90.0, 70.0, 99.0, day = 1), result(92.0, 70.0, 100.0, day = 9), result(1.0, marker = "tsh", day = 30))
        assertEquals(100.0, Labs.lastOf(all, "glucose", "")?.high)
        assertNull(Labs.lastOf(all, "", "Cortisol"))
    }

    @Test
    fun `a saved number goes back to its field and reads the same`() {
        for (comma in listOf(true, false)) for (value in listOf(0.0, 0.00001, 1.234, 92.0, 250_000.0, 1234.56789)) {
            assertEquals(value, Labs.number(Labs.typed(value, comma), comma))
        }
        assertEquals("0,00001", Labs.typed(0.00001, true))
        assertEquals("250000", Labs.typed(250_000.0, false))
    }
}
