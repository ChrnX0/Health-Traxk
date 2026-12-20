package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SleepMorningReferenceTest {
    @Test
    fun `one usable night per day excludes atypical and out of range days`() {
        val today = LocalDate.of(2026, 1, 20)
        val entries = listOf(
            SleepMorningNight(today.minusDays(1), 400, false), SleepMorningNight(today.minusDays(1), 420, false),
            SleepMorningNight(today.minusDays(2), 460, false), SleepMorningNight(today.minusDays(3), 500, false),
            SleepMorningNight(today.minusDays(4), 100, true), SleepMorningNight(today.minusDays(15), 100, false),
            SleepMorningNight(today, 100, false), SleepMorningNight(today.minusDays(5), null, false),
        )
        assertEquals(SleepBaseline(460, 3), SleepMorningReference.from(today, entries))
        assertNull(SleepMorningReference.from(today, entries.take(3)))
    }
}
