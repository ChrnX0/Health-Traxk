package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class HealthExportWindowTest {
    private val now = 1_800_000_000L
    private val previous = setOf("steps", "heart")
    private val day = 86_400L

    @Test
    fun permissionChangesReplayOnlyWhenANewTypeIsAvailable() {
        assertEquals(now - 30 * day, HealthExportWindow.from(now, now - day, previous + "sleep", previous))
        assertEquals(now - 2 * day, HealthExportWindow.from(now, now - day, setOf("steps"), previous))
    }

    @Test
    fun initialExportAndClockResetUseRecentHistory() {
        assertEquals(now - 30 * day, HealthExportWindow.from(now, 0, previous, previous))
        assertEquals(now - 30 * day, HealthExportWindow.from(now, now + 10, previous, previous))
    }
}
