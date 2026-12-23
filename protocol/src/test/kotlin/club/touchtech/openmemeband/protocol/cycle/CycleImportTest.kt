package club.touchtech.openmemeband.protocol.cycle

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class CycleImportTest {
    private fun p(from: Int, to: Int?, month: Int = 3) = Period(LocalDate.of(2026, month, from), to?.let { LocalDate.of(2026, month, it) })

    @Test
    fun `logged periods stay and only separate ones come in`() {
        val logged = listOf(p(10, 14), p(8, null, 4))
        val found = listOf(p(12, 16), p(15, 16), p(1, 4), p(3, 5), p(9, 12, 4), p(20, 24, 4), p(1, 28, 5), p(5, 2, 5))
        assertEquals(listOf(p(1, 4), p(10, 14), p(8, null, 4), p(20, 24, 4)), CycleImport.merge(logged, found))
    }

    @Test
    fun `a forgotten period comes in with its usual length unless the next one is close`() {
        val logged = listOf(p(10, 14), p(8, null, 4))
        assertEquals(p(20, 24), CycleImport.forgotten(logged, LocalDate.of(2026, 3, 20), 5))
        assertEquals(p(6, 8), CycleImport.forgotten(logged, LocalDate.of(2026, 3, 6), 5))
        assertEquals(null, CycleImport.forgotten(logged, LocalDate.of(2026, 3, 12), 5))
    }
}
