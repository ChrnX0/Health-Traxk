package club.touchtech.openmemeband.protocol.fit

import club.touchtech.openmemeband.protocol.fit.ExportFields.Content
import club.touchtech.openmemeband.protocol.fit.ExportFields.Field
import club.touchtech.openmemeband.protocol.fit.ExportFields.Format
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExportFieldsTest {
    private val full = Content(10, true, true, true, true, true, true, true, true)

    @Test
    fun `each format lists what it can hold`() {
        assertEquals(Field.entries.toSet(), ExportFields.of(Format.FIT, full))
        assertEquals(Field.entries.toSet() - setOf(Field.TIME_ZONE, Field.CLIMB, Field.SPEED, Field.CADENCE), ExportFields.of(Format.TCX, full))
        assertEquals(setOf(Field.START, Field.SPORT, Field.LOCATION, Field.ALTITUDE, Field.HEART_RATE), ExportFields.of(Format.GPX, full))
    }

    @Test
    fun `a hidden route takes its fields along`() {
        val hidden = full.copy(points = 0)
        assertEquals(setOf(Field.START, Field.SPORT), ExportFields.of(Format.GPX, hidden))
        val fit = ExportFields.of(Format.FIT, hidden)
        assertFalse(Field.LOCATION in fit || Field.ALTITUDE in fit)
        assertTrue(Field.HEART_RATE in fit)
    }
}
