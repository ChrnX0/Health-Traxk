package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActivityResumeTest {
    @Test
    fun `checkpoint is limited to the same band and a forward moving short window`() {
        assertTrue(ActivityResume.valid(1000, 1999, 1000, "band", "band"))
        assertFalse(ActivityResume.valid(1000, 2000, 1000, "band", "band"))
        assertFalse(ActivityResume.valid(1000, 999, 1000, "band", "band"))
        assertFalse(ActivityResume.valid(1000, 1500, 1000, "other", "band"))
        assertFalse(ActivityResume.valid(0, 1, 1000, "band", "band"))
    }

    @Test
    fun `malformed keys are ignored without losing valid files`() {
        val file = ActivityFileId(1_700_000_000, -12, 4, 0, 8, 2)
        assertEquals(setOf(file), ActivityResume.parseKeys(setOf(file.key(), "00", "zz000000000000", "-1000000000000")))
    }
}
