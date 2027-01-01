package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.discovery.Estimate
import kotlin.test.Test
import kotlin.test.assertEquals

class FollowUpTest {
    private val today = 20_000L
    private val steps = HealthNumbers["steps"]!!

    private fun view(now: Double, days: Int = 28) =
        NumberView(steps, null, Estimate(now, now - 1, now + 1, days), null, emptyList(), null, days, 28, emptyList(), null)

    private fun overview(number: NumberView?, vararg reasons: Reason) = Overview(
        today, listOf(AreaView(HealthArea.MOVEMENT, AreaView.State.STEADY, listOfNotNull(number), reasons.toList(), emptyList())),
    )

    /** Steps that had fallen from about 8000 a day, where 500 is the smallest difference worth a word. */
    private fun said(ago: Long, id: String = "changed:steps:down", acted: Boolean = false) =
        DayNotes.Said(id, HealthArea.MOVEMENT, today - ago, acted = acted, was = DayNotes.Was(8000.0, 500.0).takeIf { id.startsWith("changed") })

    @Test
    fun `back only where it is measured again and where it was before`() {
        val back = FollowUp.of(overview(view(7800.0)), listOf(said(20, acted = true))).single()
        assertEquals(true to true, back.back to back.acted)
        assertEquals(emptyList(), FollowUp.of(overview(view(7800.0, days = 3)), listOf(said(20))))
        assertEquals(emptyList(), FollowUp.of(overview(null), listOf(said(20))))
        // Far above where it was: that is not back.
        assertEquals(emptyList(), FollowUp.of(overview(view(9000.0)), listOf(said(20))))
    }

    @Test
    fun `one that stayed low is still away, also when it no longer changes`() {
        val told = FollowUp.of(overview(view(5000.0)), listOf(said(30), said(2))).single()
        assertEquals(false to today - 30, told.back to told.since)
    }

    @Test
    fun `not before two weeks, and not long after it was last said`() {
        val of = overview(view(7900.0))
        assertEquals(0, FollowUp.of(of, listOf(said(13))).size)
        assertEquals(1, FollowUp.of(of, listOf(said(14))).size)
        assertEquals(0, FollowUp.of(of, listOf(said(36))).size)
    }

    @Test
    fun `a limit is back when it is held and no longer asks`() {
        fun of(place: Place) = overview(null, Reason.Limit(Standing.Sleep(Estimate(430.0, 425.0, 435.0, 28), place)))
        val was = listOf(said(20, "limit:sleep"))
        assertEquals(true, FollowUp.of(of(Place.MET), was).single().back)
        assertEquals(false, FollowUp.of(of(Place.MISSED), was).single().back)
        assertEquals(emptyList(), FollowUp.of(of(Place.UNKNOWN), was))
        assertEquals(emptyList(), FollowUp.of(overview(null), was))
    }
}
