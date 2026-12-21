package club.touchtech.openmemeband.protocol.data

import club.touchtech.openmemeband.protocol.data.PermissionLog.Access
import club.touchtech.openmemeband.protocol.data.PermissionLog.Entry
import club.touchtech.openmemeband.protocol.data.PermissionLog.Level
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DataControlTest {
    @Test
    fun nothingIsDroppedByDefaultOrForAnUnknownPeriod() {
        assertNull(Retention.cutoff(0, 1_000))
        assertEquals(0, Retention.days(Retention.Kind.RAW_FILES, 7))
        assertEquals(7, Retention.days(Retention.Kind.DIAGNOSTICS, 7))
        assertEquals(0L, Retention.cutoff(7, 7 * 86_400_000L))
    }

    @Test
    fun aStackTraceGoesWithItsLine() {
        val log = "tail of an older line\n2026-01-01 10:00:00.000 E CRASH\n  at x\n2026-01-05 10:00:00.000 I ok\n  at y\n"
        assertEquals(
            "tail of an older line\n2026-01-05 10:00:00.000 I ok\n  at y\n",
            Retention.pruneLog(log, LocalDate.of(2026, 1, 5)),
        )
        assertEquals(log, Retention.pruneLog(log, LocalDate.of(2026, 1, 1)))
    }

    @Test
    fun onlyChangesAreRecorded() {
        val start = PermissionLog.changes(emptyList(), mapOf(Access.LOCATION to Level.ON), 10)
        assertEquals(listOf(Entry(10, Access.LOCATION, Level.ON, first = true)), start)
        assertEquals(emptyList(), PermissionLog.changes(start, mapOf(Access.LOCATION to Level.ON), 20))
        assertEquals(
            listOf(Entry(30, Access.LOCATION, Level.PARTIAL, first = false)),
            PermissionLog.changes(start, mapOf(Access.LOCATION to Level.PARTIAL), 30),
        )
    }

    @Test
    fun trimmingKeepsTheLatestOfEach() {
        val old = Entry(1, Access.BLUETOOTH, Level.ON, true)
        val a = Entry(2, Access.LOCATION, Level.ON, true)
        val b = Entry(3, Access.LOCATION, Level.OFF, false)
        assertEquals(listOf(b, old), PermissionLog.trim(listOf(old, a, b), max = 1))
        assertEquals(listOf(b, old), PermissionLog.trim(listOf(old, a, b), max = 9, oldest = 3))
    }
}
