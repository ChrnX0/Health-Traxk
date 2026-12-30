package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.Evenings.Alarm
import kotlin.test.Test
import kotlin.test.assertEquals

class EveningsTest {
    private val woke = 1_000_000L
    private val bed get() = woke - hours(8)
    private fun hours(h: Int) = h * 3_600L
    private fun minutes(m: Int) = m * 60L
    private fun seen(at: Long, phone: Long = Evenings.NONE, band: Long = Evenings.NONE) = Alarm(at, phone, band)

    @Test
    fun `woke with an alarm that rang near the end of the night, on either device`() {
        assertEquals(true, Evenings.wokeWith(listOf(seen(woke - hours(8), phone = woke + minutes(5))), bed, woke))
        assertEquals(true, Evenings.wokeWith(listOf(seen(woke - hours(8), band = woke - minutes(20))), bed, woke))
        // Snoozed: the alarm seen last is the snooze's, and one near the waking is enough.
        assertEquals(true, Evenings.wokeWith(listOf(seen(woke - hours(8), phone = woke - hours(1)), seen(woke - minutes(40), phone = woke - minutes(2))), bed, woke))
    }

    @Test
    fun `an alarm turned off before its time woke nobody`() {
        val looks = listOf(seen(woke - hours(8), phone = woke), seen(woke - hours(2)))
        assertEquals(false, Evenings.wokeWith(looks, bed, woke))
    }

    @Test
    fun `an alarm that rang in the night and was slept through leaves it out`() {
        // At six it rang, the sleep went on until seven, and the look after it showed none.
        val looks = listOf(seen(woke - hours(8), phone = woke - hours(1)), seen(woke - minutes(59)))
        assertEquals(null, Evenings.wokeWith(looks, bed, woke))
        // One that rang before going to bed says nothing of the night.
        val before = listOf(seen(woke - hours(12), phone = woke - hours(10)), seen(woke - hours(9)))
        assertEquals(false, Evenings.wokeWith(before, bed, woke))
    }

    @Test
    fun `woke on their own when none was set, or it was still to ring`() {
        assertEquals(false, Evenings.wokeWith(listOf(seen(woke - hours(8))), bed, woke))
        assertEquals(false, Evenings.wokeWith(listOf(seen(woke - hours(8), phone = woke + hours(2))), bed, woke))
    }

    @Test
    fun `nobody knows without a recent look, behind another app's time, or without the band's list`() {
        assertEquals(null, Evenings.wokeWith(emptyList(), bed, woke))
        assertEquals(null, Evenings.wokeWith(listOf(seen(woke - hours(19))), bed, woke))
        // A look taken after waking says nothing of how the night ended.
        assertEquals(null, Evenings.wokeWith(listOf(seen(woke + hours(1))), bed, woke))
        assertEquals(null, Evenings.wokeWith(listOf(seen(woke - hours(8), phone = Evenings.UNKNOWN)), bed, woke))
        assertEquals(null, Evenings.wokeWith(listOf(seen(woke - hours(8), band = Evenings.UNKNOWN)), bed, woke))
        // It was to ring two hours before: it rang, and the sleep went on past it.
        assertEquals(null, Evenings.wokeWith(listOf(seen(woke - hours(8), phone = woke - hours(2))), bed, woke))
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
