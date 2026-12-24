package club.touchtech.openmemeband.protocol.backup

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DailyCopyTest {
    private val zone = ZoneId.of("America/Sao_Paulo")

    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun due(copied: Long?, now: Long, tried: Long? = copied) = DailyCopy.due(copied, tried, now, zone)

    @Test
    fun `one copy a day has all that came in`() {
        assertTrue(due(null, at(20, 8)))
        assertFalse(due(at(20, 8), at(20, 9)))
        assertFalse(due(at(20, 8), at(20, 23, 59)))
        assertTrue(due(at(20, 8), at(21, 0, 5)))
    }

    @Test
    fun `a copy late at night does for the hours after midnight`() {
        assertFalse(due(at(20, 23, 50), at(21, 0, 5)))
        assertFalse(due(at(20, 23, 50), at(21, 5, 45)))
        assertTrue(due(at(20, 23, 50), at(21, 6)))
    }

    @Test
    fun `one that failed is tried again some hours later`() {
        assertFalse(due(at(20, 8), now = at(21, 9), tried = at(21, 7)))
        assertTrue(due(at(20, 8), now = at(21, 13), tried = at(21, 7)))
        assertFalse(due(null, now = at(21, 9), tried = at(21, 7)))
        assertTrue(due(null, now = at(21, 13), tried = at(21, 7)))
    }

    @Test
    fun `a clock set back neither stops the copies nor makes one more`() {
        assertFalse(due(at(20, 8), at(20, 7, 50)))
        assertFalse(due(at(21, 0, 5), at(20, 23, 55)))
        val wrong = ZonedDateTime.of(2031, 1, 1, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertTrue(due(wrong, at(20, 8)))
        assertTrue(DailyCopy.late(wrong, at(20, 8)))
        assertFalse(DailyCopy.late(at(20, 8), at(20, 7, 50)))
    }

    @Test
    fun `after two days any network will do`() {
        assertFalse(DailyCopy.late(at(20, 8), at(22, 7, 59)))
        assertTrue(DailyCopy.late(at(20, 8), at(22, 8)))
        assertTrue(DailyCopy.late(null, at(20, 8)))
    }

    /** New data comes in at any hour, some days all the time and some days not at all, also where the clock changes with the season. */
    @Test
    fun `a month of drawn days has one copy for each with new data and never two`() {
        for (seed in 1..400) {
            val random = Random(seed)
            val zone = ZoneId.of(listOf("America/Sao_Paulo", "Europe/London", "Asia/Tokyo", "Australia/Lord_Howe", "America/New_York").random(random))
            val start = LocalDate.of(2026, random.nextInt(1, 13), random.nextInt(1, 29)).atStartOfDay(zone).toInstant().toEpochMilli()
            var now = start
            var copied: Long? = null
            val copies = mutableListOf<LocalDate>()
            val changes = mutableListOf<ZonedDateTime>()
            while (now < start + 30 * 86_400_000L) {
                val here = Instant.ofEpochMilli(now).atZone(zone)
                changes += here
                if (DailyCopy.due(copied, copied, now, zone)) {
                    copied = now
                    copies += here.toLocalDate()
                }
                now += if (random.nextInt(20) == 0) random.nextLong(60_000, 60 * 3_600_000L) else random.nextLong(1_000, 2 * 3_600_000L)
            }
            assertEquals(copies.distinct(), copies, "seed $seed: two on one day")
            // Six hours after a copy at 23:59 it can be seven on the clock.
            val missed = changes.filter { it.toLocalTime() >= LocalTime.of(7, 0) }.map { it.toLocalDate() }.toSet() - copies.toSet()
            assertEquals(emptySet(), missed, "seed $seed: new data and no copy")
        }
    }
}
