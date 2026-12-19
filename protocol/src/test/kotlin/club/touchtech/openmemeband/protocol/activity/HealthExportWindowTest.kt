package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    @Test
    fun lateFilesAddOnlyTheirDatesAndAdjacentNights() {
        val recent = now - 2 * day
        val old = now - now % day - 100 * day
        val result = HealthExportWindow.ranges(recent, now, listOf(old, old + 60, now - 60))
        assertEquals(listOf(old - day until old + 2 * day, recent until now + 3600), result)
    }

    @Test
    fun overlappingDatesAndLongHistoryAreSplitWithoutPartialHourBuckets() {
        val result = HealthExportWindow.ranges(now - 30 * day + 123, now + 61, listOf(now - 31 * day))
        assertEquals(now - now % day - 32 * day, result.first().first)
        assertEquals(now + 3599, result.last().last)
        assertTrue(result.all { it.first % 3600 == 0L && (it.last + 1) % 3600 == 0L && it.last - it.first < 14 * day })
        assertTrue(result.zipWithNext().all { (a, b) -> a.last + 1 == b.first })
    }
}
