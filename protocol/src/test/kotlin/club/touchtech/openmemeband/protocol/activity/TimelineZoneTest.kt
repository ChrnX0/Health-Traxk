package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TimelineZoneTest {
    @Test
    fun `same timezone does not differ from current`() {
        val ctx = TimelineZone.resolve(originOffsetSeconds = -10_800, currentOffsetSeconds = -10_800)
        assertTrue(ctx.hasValidOrigin)
        assertFalse(ctx.differsFromCurrent)
        assertEquals("UTC−3", ctx.originLabel)
        assertEquals("UTC−3", ctx.currentLabel)
        assertEquals(-10_800, ctx.effectiveOffsetSeconds(TimelineZone.Mode.ORIGIN))
        assertEquals(-10_800, ctx.effectiveOffsetSeconds(TimelineZone.Mode.CURRENT_LOCAL))
    }

    @Test
    fun `travel timezone distinguishes origin from current local`() {
        val ctx = TimelineZone.resolve(originOffsetSeconds = 7_200, currentOffsetSeconds = -10_800)
        assertTrue(ctx.hasValidOrigin)
        assertTrue(ctx.differsFromCurrent)
        assertEquals("UTC+2", ctx.originLabel)
        assertEquals("UTC−3", ctx.currentLabel)
        assertEquals(7_200, ctx.effectiveOffsetSeconds(TimelineZone.Mode.ORIGIN))
        assertEquals(-10_800, ctx.effectiveOffsetSeconds(TimelineZone.Mode.CURRENT_LOCAL))
        assertEquals("UTC+2", ctx.activeLabel(TimelineZone.Mode.ORIGIN))
        assertEquals("UTC−3", ctx.activeLabel(TimelineZone.Mode.CURRENT_LOCAL))
    }

    @Test
    fun `formats zero and fractional offsets properly`() {
        assertEquals("UTC", TimelineZone.formatOffset(0))
        assertEquals("UTC+5:30", TimelineZone.formatOffset(19_800))
        assertEquals("UTC+5:45", TimelineZone.formatOffset(20_700))
        assertEquals("UTC−3:30", TimelineZone.formatOffset(-12_600))
    }

    @Test
    fun `invalid or null origin falls back to current local`() {
        val nullOrigin = TimelineZone.resolve(originOffsetSeconds = null, currentOffsetSeconds = -10_800)
        assertFalse(nullOrigin.hasValidOrigin)
        assertFalse(nullOrigin.differsFromCurrent)
        assertEquals(-10_800, nullOrigin.effectiveOffsetSeconds(TimelineZone.Mode.ORIGIN))
        assertEquals("UTC−3", nullOrigin.originLabel)

        val outOfRange = TimelineZone.resolve(originOffsetSeconds = 999_999, currentOffsetSeconds = 3_600)
        assertFalse(outOfRange.hasValidOrigin)
        assertFalse(outOfRange.differsFromCurrent)
        assertEquals(3_600, outOfRange.effectiveOffsetSeconds(TimelineZone.Mode.ORIGIN))
        assertEquals("UTC+1", outOfRange.originLabel)
    }
}
