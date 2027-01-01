package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.discovery.Estimate
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import kotlin.test.Test
import kotlin.test.assertEquals

class FollowUpTest {
    private val today = 20_000L
    private val steps = HealthNumbers["steps"]!!

    private fun view(answer: Answer): NumberView {
        val change = Change(steps, null, answer, Estimate(-5.0, -6.0, -4.0, 28), 1.0)
        return NumberView(steps, null, null, null, emptyList(), null, 28, 28, emptyList(), change)
    }

    private fun overview(number: NumberView?, vararg reasons: Reason) = Overview(
        today, listOf(AreaView(HealthArea.MOVEMENT, AreaView.State.STEADY, listOfNotNull(number), reasons.toList(), emptyList())),
    )

    private fun said(ago: Long, id: String = "changed:steps:down", acted: Boolean = false) = DayNotes.Said(id, HealthArea.MOVEMENT, today - ago, acted = acted)

    @Test
    fun `back only where it is measured again and alike`() {
        val back = FollowUp.of(overview(view(Answer.ALIKE)), listOf(said(20, acted = true))).single()
        assertEquals(true to true, back.back to back.acted)
        assertEquals(emptyList(), FollowUp.of(overview(view(Answer.UNKNOWN)), listOf(said(20))))
        assertEquals(emptyList(), FollowUp.of(overview(null), listOf(said(20))))
        // Now it goes the other way: that is not back to usual.
        assertEquals(emptyList(), FollowUp.of(overview(view(Answer.HIGHER)), listOf(said(20))))
    }

    @Test
    fun `still there is said, since the first time`() {
        val of = overview(view(Answer.LOWER), Reason.Changed(view(Answer.LOWER).change!!))
        val told = FollowUp.of(of, listOf(said(30), said(2))).single()
        assertEquals(false to today - 30, told.back to told.since)
    }

    @Test
    fun `not before two weeks, and not long after it was last said`() {
        val of = overview(view(Answer.ALIKE))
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
