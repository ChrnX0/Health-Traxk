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
import kotlin.test.assertTrue

/** What becomes of the alarms that a mode switched off when the person puts them back by hand. */
class LifeModesByHandTest {
    private val first = LocalDate.ofEpochDay(100)
    private val after = first.plusDays(5).atTime(8, 0)

    /** At half past [hour]. */
    private fun alarm(id: Int, hour: Int, on: Boolean = false, repeat: AlarmRepeat = AlarmRepeat.DAILY) =
        BandAlarm(id, hour, 30, repeat, days = 0, enabled = on, smart = false)

    /** Five days of a mode that switched [alarms] off as it began, at 06:00. */
    private fun begun(vararg alarms: BandAlarm): Period {
        val since = first.atTime(6, 0)
        val off = alarms.map { Off(it.id!!, listOf(Was(it.copy(id = null, enabled = true), since))) }
        return Period("t", LifeMode.TRAVEL, 100, 104, alarms = off, since = since)
    }

    /** The band says that its alarms are [held]. */
    private fun Period.told(vararg held: BandAlarm, now: LocalDateTime = first.atTime(20, 0)) = told(held.toList(), now)

    private val Period.numbers get() = alarms.map { it.id }

    @Test fun `an alarm that is on again isn't owed, and one switched off once more is`() {
        val one = begun(alarm(1, 6), alarm(2, 9)).told(alarm(1, 6, on = true), alarm(2, 9))
        assertEquals(listOf(true, false), one.alarms.map { it.settled })
        assertTrue(one.owed)
        val both = one.told(alarm(1, 6, on = true), alarm(2, 9, on = true))
        assertFalse(both.owed)
        assertEquals(listOf(1, 2), both.numbers, "the mode still knows them")
        assertTrue(both.told(alarm(1, 6), alarm(2, 9, on = true)).owed)
    }

    @Test fun `once the mode is over, one that was on again is forgotten for good`() {
        val over = begun(alarm(1, 6), alarm(2, 9)).told(alarm(1, 6, on = true), alarm(2, 9), now = after)
        assertEquals(listOf(2), over.numbers)
        assertEquals(listOf(2), over.told(alarm(1, 6), alarm(2, 9), now = after).numbers)
        // Off again before the app looked: by then it is the person's own choice.
        assertFalse(begun(alarm(1, 6)).told(alarm(1, 6, on = true)).told(alarm(1, 6), now = after).touched)
    }

    @Test fun `one that rings once isn't owed after its time`() {
        val once = alarm(1, 22, repeat = AlarmRepeat.ONCE)
        assertTrue(begun(once).told(once, now = first.atTime(22, 0)).owed)
        assertFalse(begun(once).told(once, now = first.atTime(23, 0)).owed)
    }

    @Test fun `one that is gone is owed unless it was on again`() {
        val changedOnTheWrist = begun(alarm(1, 6)).told(alarm(1, 7, on = true))
        assertTrue(changedOnTheWrist.owed)
        assertEquals(1, changedOnTheWrist.back(listOf(alarm(1, 7, on = true)), after).gone)
        val deleted = begun(alarm(1, 6)).told(alarm(1, 6, on = true)).told()
        assertFalse(deleted.owed)
        assertEquals(0, deleted.back(emptyList(), after).gone)
    }

    @Test fun `of two alarms alike only the one that is on again isn't owed`() {
        val mode = begun(alarm(1, 6), alarm(2, 6)).told(alarm(1, 6, on = true), alarm(2, 6))
        assertEquals(listOf(true, false), mode.alarms.map { it.settled })
        assertEquals(listOf(2), mode.told(alarm(1, 6, on = true), alarm(2, 6), now = after).numbers)
    }

    @Test fun `one that is on again and then changed in the app isn't owed either`() {
        val on = begun(alarm(1, 6)).told(alarm(1, 6, on = true))
        val changed = on.changed(listOf(alarm(1, 6, on = true)), alarm(1, 6, on = true), Was(alarm(1, 8, on = true).copy(id = null), first.atTime(21, 0)))
        assertFalse(changed.owed)
        assertFalse(changed.told(alarm(0, 8, on = true)).owed)
        assertTrue(changed.told(alarm(0, 8)).owed)
    }

    /** By the evening of the last day another one may be off. */
    @Test fun `the hour of the reminder doesn't go by what is owed before it`() {
        val zone = ZoneId.of("America/Sao_Paulo")
        val mode = begun(alarm(1, 6))
        assertEquals(LifeModes.remindAt(mode, zone), LifeModes.remindAt(mode.told(alarm(1, 6, on = true)), zone))
    }
}
