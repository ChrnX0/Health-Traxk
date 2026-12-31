package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.discovery.Estimate
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import kotlin.test.Test
import kotlin.test.assertEquals

class DayNotesTest {
    private val today = 20_000L

    private fun changed(kind: NumberKind, by: Double) = Reason.Changed(Change(kind, null, if (by > 0) Answer.HIGHER else Answer.LOWER, Estimate(by, by - 1, by + 1, 28), 1.0))

    /** An overview whose areas have just these reasons. */
    private fun overview(vararg reasons: Pair<HealthArea, Reason>) = Overview(
        today, reasons.groupBy({ it.first }, { it.second }).map { (area, of) -> AreaView(area, AreaView.State.CHANGED, emptyList(), of, emptyList()) },
    )

    private val shortSleep = HealthArea.SLEEP to Reason.Limit(Standing.Sleep(Estimate(330.0, 320.0, 340.0, 28), Place.MISSED))
    private val steps = HealthArea.MOVEMENT to changed(HealthNumbers["steps"]!!, -5.0)
    private val pulse = HealthArea.HEART to changed(HealthNumbers.RESTING_HR, 3.0)
    private val stress = HealthArea.RECOVERY to changed(HealthNumbers["stress"]!!, 2.0)

    private fun said(id: String, day: Long, helpful: Boolean? = null) = DayNotes.Said(id, HealthArea.MOVEMENT, day, helpful)

    private fun DayNotes.Page.ids() = told.map { it.id }
    private fun DayNotes.Page.why() = quiet.associate { it.note.id to it.why }

    @Test
    fun `what falls short comes first, then the furthest change, and no more than three`() {
        val page = DayNotes.pick(overview(stress, pulse, steps, shortSleep), emptyList())
        assertEquals(listOf("limit:sleep", "changed:steps:down", "changed:resting_hr:up"), page.ids())
        assertEquals(mapOf("changed:stress:up" to DayNotes.Why.OTHERS_FIRST), page.why())
    }

    @Test
    fun `one note for each part of the health`() {
        val page = DayNotes.pick(overview(shortSleep, HealthArea.SLEEP to changed(HealthNumbers["deep"]!!, -9.0)), emptyList())
        assertEquals(listOf("limit:sleep"), page.ids())
    }

    @Test
    fun `what was said waits a week, and stays on the page on the day it was said`() {
        val of = overview(steps)
        fun told(ago: Long) = DayNotes.pick(of, listOf(said("changed:steps:down", today - ago)))
        assertEquals(listOf("changed:steps:down"), told(0).ids())
        assertEquals(mapOf("changed:steps:down" to DayNotes.Why.SAID_BEFORE), told(6).why())
        assertEquals(listOf("changed:steps:down"), told(7).ids())
    }

    @Test
    fun `what did not help waits a month`() {
        val of = overview(steps)
        fun refused(ago: Long) = DayNotes.pick(of, listOf(said("changed:steps:down", today - ago, helpful = false)))
        assertEquals(mapOf("changed:steps:down" to DayNotes.Why.NOT_HELPFUL), refused(29).why())
        assertEquals(listOf("changed:steps:down"), refused(30).ids())
    }

    @Test
    fun `the same number going the other way is another thing to say`() {
        val page = DayNotes.pick(overview(steps), listOf(said("changed:steps:up", today - 1)))
        assertEquals(listOf("changed:steps:down"), page.ids())
    }

    @Test
    fun `what was said today keeps its place when something more pressing comes in`() {
        val before = listOf("changed:steps:down", "changed:resting_hr:up", "changed:stress:up").zip(listOf(HealthArea.MOVEMENT, HealthArea.HEART, HealthArea.RECOVERY)) { id, area -> DayNotes.Said(id, area, today) }
        val page = DayNotes.pick(overview(shortSleep, steps, pulse, stress), before)
        assertEquals(before.map { it.id }.toSet(), page.ids().toSet())
        assertEquals(mapOf("limit:sleep" to DayNotes.Why.OTHERS_FIRST), page.why())
    }

    @Test
    fun `a note that no longer holds still counts for the day`() {
        val before = listOf("changed:steps:down" to HealthArea.MOVEMENT, "changed:resting_hr:up" to HealthArea.HEART, "changed:stress:up" to HealthArea.RECOVERY)
            .map { (id, area) -> DayNotes.Said(id, area, today) }
        val page = DayNotes.pick(overview(steps, pulse, shortSleep), before)
        assertEquals(listOf("changed:steps:down", "changed:resting_hr:up"), page.ids())
        assertEquals(mapOf("limit:sleep" to DayNotes.Why.OTHERS_FIRST), page.why())
    }
}
