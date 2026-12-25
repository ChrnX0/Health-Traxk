package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.LifeModes.Off
import club.touchtech.openmemeband.protocol.activity.LifeModes.Period
import club.touchtech.openmemeband.protocol.activity.LifeModes.Was
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LifeModesTest {
    private val trip = Period("t", LifeMode.TRAVEL, 100, 104, silence = true, alarms = listOf(Off(1), Off(3)))
    private val first = LocalDate.ofEpochDay(100)

    /** At half past [hour]. */
    private fun alarm(id: Int, hour: Int, repeat: AlarmRepeat = AlarmRepeat.DAILY) = BandAlarm(id, hour, 30, repeat, days = 0, enabled = false, smart = false)

    /** A mode that switched [alarms] off as it began, at 06:00. */
    private fun begun(vararg alarms: BandAlarm): Period {
        val since = first.atTime(6, 0)
        return trip.copy(alarms = alarms.map { Off(it.id!!, listOf(Was(it.copy(id = null, enabled = true), since))) }, since = since)
    }

    /** The numbers that the alarms to switch on have by now. */
    private fun Period.on(held: List<BandAlarm>, now: LocalDateTime = first.plusDays(2).atTime(8, 0)) = back(held, now).on.values.map { it.id }

    @Test fun `it ends by itself, and the band is owed until put back`() {
        assertNotNull(LifeModes.active(listOf(trip), 104))
        assertNull(LifeModes.active(listOf(trip), 105))
        assertNull(LifeModes.toPutBack(listOf(trip), 104))
        assertEquals(trip, LifeModes.toPutBack(listOf(trip), 105))
        assertNull(LifeModes.toPutBack(listOf(trip.copy(alarms = emptyList())), 105))
    }

    @Test fun `ending early takes effect today`() {
        val ended = LifeModes.end(trip, 100)
        assertNull(LifeModes.active(listOf(ended), 100))
        assertEquals(ended, LifeModes.toPutBack(listOf(ended), 100))
        assertEquals(emptyMap(), LifeModes.days(listOf(ended), 100))
        assertEquals(104, LifeModes.end(trip, 200).to)
    }

    @Test fun `the reminder comes on the last evening, and only when the band was changed`() {
        val zone = ZoneId.of("America/Sao_Paulo")
        assertEquals(LocalDate.ofEpochDay(104).atTime(19, 0).atZone(zone).toEpochSecond(), LifeModes.remindAt(trip, zone))
        assertNull(LifeModes.remindAt(trip.copy(alarms = emptyList()), zone))
        assertNull(LifeModes.remindAt(trip.copy(reminded = true), zone))
    }

    @Test fun `days to come aren't lived yet`() {
        val days = LifeModes.days(listOf(trip, Period("s", LifeMode.SICK, 101, 101)), 102)
        assertEquals(setOf(100L, 101L, 102L), days.keys)
        assertEquals(setOf(LifeMode.TRAVEL, LifeMode.SICK), days[101])
    }

    @Test fun `an alarm for once whose time went by during the mode stays off`() {
        val held = listOf(alarm(1, 6, AlarmRepeat.ONCE), alarm(2, 22, AlarmRepeat.ONCE), alarm(3, 6))
        // From before what they are was noted: they go by their number.
        val old = trip.copy(alarms = listOf(1, 2, 3).map { Off(it) }, since = first.atTime(6, 0))
        for (mode in listOf(old, begun(*held.toTypedArray()))) {
            assertEquals(listOf(1, 2, 3), mode.on(held, first.atTime(6, 10)))
            assertEquals(listOf(2, 3), mode.on(held, first.atTime(8, 0)))
            assertEquals(listOf(3), mode.on(held, first.plusDays(2).atTime(8, 0)))
            assertEquals(0, mode.back(held, first.plusDays(2).atTime(8, 0)).gone, "they are still there")
        }
        // One from before the hour was noted: on its first day nothing is sure to have gone by.
        assertEquals(listOf(1, 2, 3), old.copy(since = null).on(held, first.atTime(23, 0)))
        assertEquals(listOf(2, 3), old.copy(since = null).on(held, first.plusDays(1).atTime(8, 0)))
        assertEquals(2, old.back(held.drop(2), first.atTime(8, 0)).gone, "no longer on the band")
    }

    @Test fun `an alarm is known by what it is, whatever its number is by now`() {
        val mode = begun(alarm(1, 6), alarm(2, 9))
        assertEquals(listOf(0, 2), mode.on(listOf(alarm(0, 6), alarm(1, 7), alarm(2, 9))))
        val back = mode.back(listOf(alarm(1, 7), alarm(2, 9)), first.atTime(8, 0))
        assertEquals(listOf(2), back.on.values.map { it.id }, "07:30 has the number that 06:30 had")
        assertEquals(1, back.gone)
    }

    @Test fun `of two alarms alike each is one`() {
        assertEquals(listOf(1, 2), begun(alarm(1, 6), alarm(2, 6)).on(listOf(alarm(1, 6), alarm(2, 6))))
        assertEquals(1, begun(alarm(1, 6), alarm(2, 6)).back(listOf(alarm(4, 6)), first.atTime(8, 0)).gone)
    }

    @Test fun `an alarm changed in the app is known as what it was asked to be, or as before if the band didn't take that`() {
        val held = listOf(alarm(1, 6), alarm(2, 9))
        val noon = first.atTime(12, 0)
        // Once from before what they are was noted, too.
        for (mode in listOf(begun(alarm(1, 6)), trip.copy(alarms = listOf(Off(1))))) {
            val changed = mode.changed(held, held[0], Was(alarm(1, 8), noon))
            assertEquals(listOf(0), changed.on(listOf(alarm(0, 8), alarm(1, 7), alarm(2, 9))))
            assertEquals(listOf(1), changed.on(held))
            assertEquals(listOf(3), changed.on(listOf(alarm(1, 6), alarm(3, 8))), "a new one like it was before")
            val again = changed.changed(listOf(alarm(0, 8), alarm(2, 9)), alarm(0, 8), Was(alarm(0, 5), noon))
            assertEquals(listOf(1), again.on(listOf(alarm(1, 5), alarm(2, 9))))
            assertEquals(mode, mode.changed(held, held[1], Was(alarm(2, 8), noon)), "no mode switched that one off")
        }
    }

    @Test fun `one changed leaves the others as they are`() {
        val held = listOf(alarm(1, 6), alarm(2, 9))
        val changed = begun(alarm(1, 6), alarm(2, 9)).changed(held, held[0], Was(alarm(1, 8), first.atTime(12, 0)))
        assertEquals(listOf<Int?>(0, 2), changed.on(listOf(alarm(0, 8), alarm(2, 9))))
    }

    @Test fun `one changed to ring once stays off only if its time came after that`() {
        val held = listOf(alarm(1, 6))
        val once = alarm(0, 8, AlarmRepeat.ONCE)
        val mode = begun(alarm(1, 6)).changed(held, held[0], Was(once, first.plusDays(1).atTime(10, 0)))
        assertEquals(listOf(0), mode.on(listOf(once), first.plusDays(2).atTime(8, 0)))
        assertEquals(emptyList(), mode.on(listOf(once), first.plusDays(2).atTime(9, 0)))
    }

    @Test fun `the stretches that went by come newest first, without one that covers no day or is still owed`() {
        val flu = Period("f", LifeMode.SICK, 80, 84)
        val shift = Period("s", LifeMode.SHIFT, 90, 90)
        val dropped = LifeModes.end(Period("d", LifeMode.SICK, 95, 99), 95)
        assertEquals(listOf(shift, flu), LifeModes.over(listOf(flu, dropped, shift, trip), 105))
        assertEquals(emptyList(), LifeModes.over(listOf(flu), 84), "its last day isn't over")
    }

    @Test fun `days are marked already when stretches of that mode cover them all`() {
        val flu = listOf(Period("a", LifeMode.SICK, 80, 84), Period("b", LifeMode.SICK, 85, 90))
        assertTrue(LifeModes.covered(flu, LifeMode.SICK, 82, 88))
        assertFalse(LifeModes.covered(flu, LifeMode.SICK, 79, 88))
        assertFalse(LifeModes.covered(flu, LifeMode.TRAVEL, 82, 88))
    }
}
