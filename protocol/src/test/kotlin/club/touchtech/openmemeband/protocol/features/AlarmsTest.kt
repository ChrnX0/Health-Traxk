package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlarmsTest {
    private val weekdays = BandAlarm(id = 3, hour = 6, minute = 45, repeat = AlarmRepeat.MON_TO_FRI, days = 0, enabled = true, smart = false)

    @Test
    fun `create writes time, mode, enabled and smart`() {
        val cmd = ProtoMessage.parse(Alarms.create(weekdays.copy(id = null)))
        assertEquals(17, cmd.int(1))
        assertEquals(1, cmd.int(2))
        val d = cmd.message(19)!!.message(2)!!
        assertEquals(6, d.message(2)!!.int(1))
        assertEquals(45, d.message(2)!!.int(2))
        assertEquals(true, d.bool(5))
        assertEquals(2, d.int(7))
    }

    private fun sent(repeat: AlarmRepeat) = ProtoMessage.parse(Alarms.create(weekdays.copy(id = null, repeat = repeat))).message(19)!!.message(2)!!

    @Test
    fun `Monday to Friday goes out as its five days, because a Band 10 keeps the value 4 as an alarm that rings once`() {
        val d = sent(AlarmRepeat.MON_TO_FRI)
        assertEquals(5, d.int(3))
        assertEquals(31, d.int(4))
    }

    @Test
    fun `once and every day go out without days`() {
        assertEquals(0, sent(AlarmRepeat.ONCE).int(3))
        assertNull(sent(AlarmRepeat.ONCE).int(4))
        assertEquals(1, sent(AlarmRepeat.DAILY).int(3))
        assertNull(sent(AlarmRepeat.DAILY).int(4))
    }

    @Test
    fun `custom days and the enable toggle`() {
        val custom = weekdays.copy(repeat = AlarmRepeat.CUSTOM, days = Alarms.MONDAY or Alarms.SUNDAY)
        val toggle = ProtoMessage.parse(Alarms.setEnabled(custom, enabled = false))
        assertEquals(5, toggle.int(2))
        val info = toggle.message(19)!!.message(3)!!
        assertEquals(3, info.int(1))
        assertEquals(65, info.message(2)!!.int(4))
        assertEquals(false, info.message(2)!!.bool(5))
        assertFailsWith<IllegalArgumentException> { Alarms.edit(weekdays.copy(id = null)) }
    }

    @Test
    fun `an alarm is the same one under another id, and however its days are told`() {
        assertTrue(weekdays.sameAs(weekdays.copy(id = 9)))
        assertTrue(weekdays.sameAs(weekdays.copy(repeat = AlarmRepeat.CUSTOM, days = 31)))
        assertTrue(weekdays.copy(repeat = AlarmRepeat.DAILY).sameAs(weekdays.copy(repeat = AlarmRepeat.CUSTOM, days = 127)))
        val named = weekdays.copy(repeat = AlarmRepeat.OTHER, rawRepeat = 6, days = 64)
        assertTrue(named.sameAs(named.copy(id = 9)))
        val different = listOf(
            weekdays.copy(repeat = AlarmRepeat.ONCE), weekdays.copy(repeat = AlarmRepeat.CUSTOM, days = 30),
            weekdays.copy(hour = 7), weekdays.copy(minute = 46), weekdays.copy(enabled = false), weekdays.copy(smart = true), named,
        )
        different.forEach { assertFalse(weekdays.sameAs(it), "$it") }
        listOf(named.copy(rawRepeat = 7), named.copy(days = 1)).forEach { assertFalse(named.sameAs(it), "$it") }
    }

    @Test
    fun `delete lists ids`() {
        val del = ProtoMessage.parse(Alarms.delete(listOf(1, 4)))
        assertEquals(4, del.int(2))
        assertEquals(4, del.message(19)!!.message(5)!!.int(1), "last of the repeated ids")
    }

    @Test
    fun `parses the alarm list and change replies`() {
        val alarm = ProtoWriter().uint(1, 2).message(
            2,
            ProtoWriter().message(2, ProtoWriter().uint(1, 7).uint(2, 30)).uint(3, 5).uint(4, 96).bool(5, true).uint(7, 1),
        )
        val reply = ProtoWriter().uint(1, 17).uint(2, 0)
            .message(19, ProtoWriter().message(1, ProtoWriter().message(1, alarm).uint(2, 10))).toByteArray()
        assertEquals(
            Incoming.AlarmList(listOf(BandAlarm(2, 7, 30, AlarmRepeat.CUSTOM, 96, enabled = true, smart = true)), 10),
            Incoming.parse(17, 0, reply),
        )
        val empty = ProtoWriter().uint(1, 17).uint(2, 0).toByteArray()
        assertEquals(Incoming.AlarmList(emptyList(), 0), Incoming.parse(17, 0, empty))
        val created = ProtoWriter().uint(1, 17).uint(2, 1).message(19, ProtoWriter().uint(4, 5)).toByteArray()
        assertEquals(Incoming.AlarmsChanged(1, null), Incoming.parse(17, 1, created))
    }
}

class AlarmsRoundTripTest {
    /** The alarm of a 17/0 reply with this repeat, and these days when the band says any. */
    private fun read(repeat: Int, days: Int? = null): BandAlarm {
        val details = ProtoWriter().message(2, ProtoWriter().uint(1, 6).uint(2, 45)).uint(3, repeat)
        if (days != null) details.uint(4, days)
        val list = ProtoWriter().message(1, ProtoWriter().uint(1, 3).message(2, details.bool(5, true).uint(7, 2)))
        val reply = ProtoWriter().uint(1, 17).uint(2, 0).message(19, ProtoWriter().message(1, list)).toByteArray()
        return (Incoming.parse(17, 0, reply) as Incoming.AlarmList).alarms.single()
    }

    @Test
    fun `the five working days read back as Monday to Friday, the alarm that was asked for`() {
        assertEquals(BandAlarm(3, 6, 45, AlarmRepeat.MON_TO_FRI, days = 0, enabled = true, smart = false), read(repeat = 5, days = 31))
        assertEquals(AlarmRepeat.CUSTOM, read(repeat = 5, days = 30).repeat)
        assertEquals(30, read(repeat = 5, days = 30).days)
    }

    @Test
    fun `days beside a repeat that has none of its own are left out`() {
        assertEquals(0, read(repeat = 1, days = 127).days)
        assertEquals(0, read(repeat = 0, days = 64).days)
        assertEquals(64, read(repeat = 6, days = 64).days)
    }

    @Test
    fun `a band that names Monday to Friday is understood, and gets the five days back`() {
        val alarm = read(repeat = 4)
        assertEquals(AlarmRepeat.MON_TO_FRI, alarm.repeat)
        val d = ProtoMessage.parse(Alarms.setEnabled(alarm, false)).message(19)!!.message(3)!!.message(2)!!
        assertEquals(5, d.int(3))
        assertEquals(31, d.int(4))
    }

    @Test
    fun `a mode we don't model is sent back unchanged when toggled`() {
        val fromMiFitness = ProtoWriter().uint(1, 17).uint(2, 0).message(
            19,
            ProtoWriter().message(
                1,
                ProtoWriter().message(
                    1,
                    ProtoWriter().uint(1, 4).message(2, ProtoWriter().message(2, ProtoWriter().uint(1, 99).uint(2, 5)).uint(3, 2).bool(5, true)),
                ),
            ),
        ).toByteArray()
        val alarm = (Incoming.parse(17, 0, fromMiFitness) as Incoming.AlarmList).alarms.single()
        assertEquals(AlarmRepeat.OTHER, alarm.repeat)
        assertEquals(23, alarm.hour, "out-of-range hours are clamped")
        val d = ProtoMessage.parse(Alarms.setEnabled(alarm, false)).message(19)!!.message(3)!!.message(2)!!
        assertEquals(2, d.int(3))
        assertEquals(false, d.bool(5))
    }
}
