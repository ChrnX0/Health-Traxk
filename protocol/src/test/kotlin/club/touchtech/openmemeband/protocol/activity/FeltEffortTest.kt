package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.FeltEffort.Given
import club.touchtech.openmemeband.protocol.activity.FeltEffort.Rated
import club.touchtech.openmemeband.protocol.data.Span
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeltEffortTest {
    @Test
    fun `the points are the number times the minutes that the screens tell`() {
        assertEquals(315, FeltEffort.points(rating = 7, seconds = 45 * 60))
        assertEquals(315, FeltEffort.points(rating = 7, seconds = 45 * 60 + 59), "45 min is what the page of the workout says")
        assertEquals(0, FeltEffort.points(rating = 0, seconds = 3_600))
        assertEquals(14_400, FeltEffort.points(rating = 10, seconds = 86_400))
    }

    @Test
    fun `for two weeks a workout can still be asked about`() {
        val end = 1_700_000_000L
        assertTrue(FeltEffort.canAsk(end, now = end))
        assertTrue(FeltEffort.canAsk(end, now = end + 14 * 86_400))
        assertFalse(FeltEffort.canAsk(end, now = end + 14 * 86_400 + 1))
        assertTrue(FeltEffort.canAsk(end, now = end - 60), "the clock of the band is ahead of the phone's")
    }

    @Test
    fun `a workout is held against those before it, the oldest first`() {
        val against = FeltEffort.against(Rated(500, 6), listOf(Rated(300, 6), Rated(100, 4), Rated(900, 10), Rated(200, 8), Rated(400, 5)))!!
        assertEquals(listOf(Rated(100, 4), Rated(200, 8), Rated(300, 6), Rated(400, 5)), against.before, "the one at 900 came later")
        assertEquals(listOf(2, 1, 1), listOf(against.lower, against.same, against.higher))
    }

    @Test
    fun `only the last twelve count`() {
        val against = FeltEffort.against(Rated(100, 5), List(20) { Rated(it.toLong(), if (it < 8) 10 else 1) })!!
        assertEquals((8L..19L).toList(), against.before.map { it.start })
        assertEquals(listOf(12, 0, 0), listOf(against.lower, against.same, against.higher))
    }

    @Test
    fun `the first one is held against nothing, nor is one against itself`() {
        assertNull(FeltEffort.against(Rated(500, 6), emptyList()))
        assertNull(FeltEffort.against(Rated(500, 6), listOf(Rated(500, 6), Rated(501, 3))))
    }

    @Test
    fun `each workout has the number that it was given`() {
        val given = listOf(Given(Span(1_000, 4_600), 7), Given(Span(9_000, 9_600), 0))
        assertEquals(mapOf(1_000L to 7, 9_000L to 0), FeltEffort.of(listOf(Span(1_000, 4_600), Span(5_000, 8_000), Span(9_000, 9_900)), given))
        assertEquals(emptyMap(), FeltEffort.of(listOf(Span(1_000, 4_600)), emptyList()))
    }

    @Test
    fun `the number follows a workout whose record gave way to the band's own`() {
        // Begun from the phone, and a few seconds later on the wrist.
        val given = listOf(Given(Span(1_000, 4_600), 7), Given(Span(20_000, 23_600), 4))
        assertEquals(mapOf(1_012L to 7), FeltEffort.of(listOf(Span(1_012, 4_580)), given))
        assertEquals(emptyMap(), FeltEffort.of(listOf(Span(2_000, 2_900), Span(23_600, 27_000)), given), "a walk inside it, and the workout right after the other")
        assertEquals(mapOf(1_012L to 9), FeltEffort.of(listOf(Span(1_012, 4_580)), given + Given(Span(1_012, 4_580), 9)), "its own number comes first")
    }
}
