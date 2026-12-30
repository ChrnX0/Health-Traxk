package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.Evenings.Alarm
import kotlin.test.Test
import kotlin.test.assertEquals

class EveningsTest {
    private val woke = 1_000_000L
    private fun hours(h: Int) = h * 3_600L
    private fun minutes(m: Int) = m * 60L
    private fun seen(at: Long, phone: Long = Evenings.NONE, band: Long = Evenings.NONE) = Alarm(at, phone, band)

    @Test
    fun `woke with an alarm that rang near the end of the night, on either device`() {
        assertEquals(true, Evenings.wokeWith(listOf(seen(woke - hours(8), phone = woke + minutes(5))), woke))
        assertEquals(true, Evenings.wokeWith(listOf(seen(woke - hours(8), band = woke - minutes(20))), woke))
        // Snoozed: the alarm seen last is the snooze's, and one near the waking is enough.
        assertEquals(true, Evenings.wokeWith(listOf(seen(woke - hours(8), phone = woke - hours(1)), seen(woke - minutes(40), phone = woke - minutes(2))), woke))
    }

    @Test
    fun `an alarm turned off before its time woke nobody`() {
        val looks = listOf(seen(woke - hours(8), phone = woke), seen(woke - hours(2)))
        assertEquals(false, Evenings.wokeWith(looks, woke))
    }

    @Test
    fun `woke on their own when none was set, or it was still to ring`() {
        assertEquals(false, Evenings.wokeWith(listOf(seen(woke - hours(8))), woke))
        assertEquals(false, Evenings.wokeWith(listOf(seen(woke - hours(8), phone = woke + hours(2))), woke))
    }

    @Test
    fun `nobody knows without a recent look, behind another app's time, or without the band's list`() {
        assertEquals(null, Evenings.wokeWith(emptyList(), woke))
        assertEquals(null, Evenings.wokeWith(listOf(seen(woke - hours(19))), woke))
        // A look taken after waking says nothing of how the night ended.
        assertEquals(null, Evenings.wokeWith(listOf(seen(woke + hours(1))), woke))
        assertEquals(null, Evenings.wokeWith(listOf(seen(woke - hours(8), phone = Evenings.UNKNOWN)), woke))
        assertEquals(null, Evenings.wokeWith(listOf(seen(woke - hours(8), band = Evenings.UNKNOWN)), woke))
        // It was to ring two hours before: it rang, and the sleep went on past it.
        assertEquals(null, Evenings.wokeWith(listOf(seen(woke - hours(8), phone = woke - hours(2))), woke))
    }

    @Test
    fun `the reminder counts as it was at going to bed`() {
        val log = listOf(Evenings.Reminder(100, false), Evenings.Reminder(500, true), Evenings.Reminder(900, false))
        assertEquals(null, Evenings.remindedAt(log, 50))
        assertEquals(false, Evenings.remindedAt(log, 100))
        assertEquals(true, Evenings.remindedAt(log, 899))
        assertEquals(false, Evenings.remindedAt(log, 5_000))
    }

    @Test
    fun `a look is kept when it says something new or the last one is old`() {
        val first = seen(0, phone = 50_000)
        assertEquals(false, Evenings.worthKeeping(first, seen(minutes(30), phone = 50_000)))
        assertEquals(true, Evenings.worthKeeping(first, seen(minutes(30), phone = 60_000)))
        assertEquals(true, Evenings.worthKeeping(first, seen(hours(4), phone = 50_000)))
        assertEquals(true, Evenings.worthKeeping(null, first))
    }
}
