package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.LocalDate
import java.time.LocalDateTime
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
    fun `working days and days off go out under their own names, without days`() {
        assertEquals(2, sent(AlarmRepeat.WORKDAYS).int(3))
        assertNull(sent(AlarmRepeat.WORKDAYS).int(4))
        assertEquals(3, sent(AlarmRepeat.DAYS_OFF).int(3))
        assertNull(sent(AlarmRepeat.DAYS_OFF).int(4))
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
    fun `working days are not Monday to Friday, which rings on a holiday too`() {
        val workdays = weekdays.copy(repeat = AlarmRepeat.WORKDAYS)
        assertTrue(workdays.sameAs(workdays.copy(id = 9)))
        assertTrue(workdays.sameAs(workdays.copy(rawRepeat = 0, days = 31)), "an alarm that was another before")
        assertFalse(workdays.sameAs(weekdays))
        assertFalse(weekdays.sameAs(workdays))
        assertFalse(workdays.sameAs(workdays.copy(repeat = AlarmRepeat.DAYS_OFF)))
        assertFalse(workdays.sameAs(workdays.copy(minute = 46)))
    }

    @Test
    fun `an alarm rings on the days of its repeat, and only two of them know the calendar`() {
        val thursday = LocalDate.parse("2026-12-24")
        val christmas = LocalDate.parse("2026-12-25")
        val saturday = LocalDate.parse("2026-12-26")
        val workedSaturday = LocalDate.parse("2026-12-19")
        val calendar = listOf(HolidayYear(2026, off = listOf(christmas), worked = listOf(workedSaturday)))
        fun rings(repeat: AlarmRepeat, days: Int = 0) = listOf(thursday, christmas, saturday, workedSaturday)
            .map { weekdays.copy(repeat = repeat, days = days, rawRepeat = 6).ringsOn(it, calendar) }
        assertEquals(listOf(true, false, false, true), rings(AlarmRepeat.WORKDAYS))
        assertEquals(listOf(false, true, true, false), rings(AlarmRepeat.DAYS_OFF))
        assertEquals(listOf(true, true, false, false), rings(AlarmRepeat.MON_TO_FRI))
        assertEquals(listOf(false, false, true, true), rings(AlarmRepeat.CUSTOM, Alarms.SATURDAY))
        assertEquals(listOf(true, true, true, true), rings(AlarmRepeat.DAILY))
        assertEquals(listOf(true, true, true, true), rings(AlarmRepeat.ONCE), "whichever comes first")
        assertEquals(listOf<Boolean?>(null, null, null, null), rings(AlarmRepeat.OTHER), "only the app that set it knows")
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

    @Test
    fun `switching an alarm that the band no longer has is a no`() {
        fun answer(schedule: ProtoWriter) = Incoming.parse(17, 5, ProtoWriter().uint(1, 17).uint(2, 5).message(19, schedule).toByteArray())
        assertEquals(Incoming.AlarmsChanged(5, null), answer(ProtoWriter()))
        val zeros = ProtoWriter().uint(1, 0).message(2, ProtoWriter().message(2, ProtoWriter().uint(1, 0).uint(2, 0)).uint(3, 0).bool(5, false))
        assertEquals(Incoming.AlarmsChanged(5, Incoming.NOT_TAKEN), answer(ProtoWriter().message(3, zeros)), "an alarm of zeros")
    }

    @Test
    fun `the list says whether the band takes working days and days off`() {
        fun reply(calendar: Boolean?) = ProtoWriter().uint(1, 17).uint(2, 0)
            .message(19, ProtoWriter().message(1, ProtoWriter().uint(2, 10).apply { if (calendar != null) bool(3, calendar) })).toByteArray()
        assertEquals(Incoming.AlarmList(emptyList(), 10, calendar = true), Incoming.parse(17, 0, reply(true)))
        assertEquals(Incoming.AlarmList(emptyList(), 10, calendar = false), Incoming.parse(17, 0, reply(false)))
        assertEquals(Incoming.AlarmList(emptyList(), 10, calendar = false), Incoming.parse(17, 0, reply(null)))
    }

    private fun at(text: String) = LocalDateTime.parse(text)

    @Test
    fun `one that rings once has rung when its time came since the list was read`() {
        val once = weekdays.copy(repeat = AlarmRepeat.ONCE)
        assertFalse(once.rangSince(at("2026-12-23T06:40"), at("2026-12-23T06:44")), "not yet")
        assertTrue(once.rangSince(at("2026-12-23T06:40"), at("2026-12-23T06:45")), "at its minute")
        assertFalse(once.rangSince(at("2026-12-23T06:45"), at("2026-12-23T23:00")), "read as it rang or later, still on: it is for tomorrow")
        assertTrue(once.rangSince(at("2026-12-23T06:46"), at("2026-12-24T06:45")))
        assertFalse(once.rangSince(at("2026-12-23T06:46"), at("2026-12-23T06:40")), "the clock was put back")
        assertFalse(weekdays.rangSince(at("2026-12-23T06:40"), at("2026-12-23T06:50")), "one that repeats rings again")
    }

    @Test
    fun `a list read before one for once rang has it off after that`() {
        val once = weekdays.copy(id = 1, repeat = AlarmRepeat.ONCE)
        val list = listOf(once, weekdays, once.copy(id = 2, hour = 9), once.copy(id = 4, enabled = false))
        val later = Alarms.asOf(list, readAt = at("2026-12-23T06:00"), now = at("2026-12-23T07:00"))
        assertEquals(listOf(once.copy(enabled = false)) + list.drop(1), later)
        assertEquals(list, Alarms.asOf(list, readAt = at("2026-12-23T06:00"), now = at("2026-12-23T06:30")))
        assertEquals(list, Alarms.asOf(list, readAt = null, now = at("2026-12-23T07:00")), "nobody knows how old the list is")
    }

    /** Whether [alarm], read the evening before, rings less than a minute and a half from [now]. */
    private fun near(alarm: BandAlarm, now: String, calendar: List<HolidayYear> = emptyList()) =
        Alarms.mayRingNear(listOf(alarm), at("2026-12-22T20:00"), at(now), seconds = 90, calendar)

    @Test
    fun `an alarm rings near its time, before and after`() {
        val times = listOf("06:43:29", "06:43:30", "06:45:00", "06:46:30", "06:46:31")
        assertEquals(listOf(false, true, true, true, false), times.map { near(weekdays, "2026-12-23T$it") })
        assertFalse(near(weekdays.copy(enabled = false), "2026-12-23T06:45:00"), "turned off")
        assertFalse(Alarms.mayRingNear(emptyList(), null, at("2026-12-23T06:45"), 90, emptyList()))
        val list = listOf(weekdays.copy(hour = 9), weekdays)
        assertTrue(Alarms.mayRingNear(list, null, at("2026-12-23T06:45"), 90, emptyList()), "one of them is enough")
    }

    @Test
    fun `near midnight it is the alarm's own day that counts`() {
        val thursday = 1 shl 3
        val first = weekdays.copy(hour = 0, minute = 0, repeat = AlarmRepeat.CUSTOM, days = thursday)
        assertTrue(near(first, "2026-12-23T23:59:00"), "Wednesday, a minute before")
        assertFalse(near(first, "2026-12-24T23:59:00"), "Thursday, a minute before Friday")
        val last = weekdays.copy(hour = 23, minute = 59, repeat = AlarmRepeat.CUSTOM, days = thursday)
        assertTrue(near(last, "2026-12-25T00:00:10"), "Friday, a minute after")
        assertFalse(near(last, "2026-12-24T00:00:10"), "Thursday, a minute after Wednesday")
    }

    @Test
    fun `an alarm is near only on the days it rings, unless nobody knows which they are`() {
        val christmas = "2026-12-25T06:45"
        val calendar = listOf(HolidayYear(2026, off = listOf(LocalDate.parse("2026-12-25")), worked = emptyList()))
        assertFalse(near(weekdays, "2026-12-26T06:45"), "a Saturday")
        assertTrue(near(weekdays, christmas, calendar))
        assertFalse(near(weekdays.copy(repeat = AlarmRepeat.WORKDAYS), christmas, calendar))
        assertTrue(near(weekdays.copy(repeat = AlarmRepeat.OTHER, rawRepeat = 6), "2026-12-26T06:45"))
    }

    @Test
    fun `one for once may still ring just after its time, and not again the day after`() {
        val once = weekdays.copy(repeat = AlarmRepeat.ONCE)
        assertTrue(near(once, "2026-12-23T06:45:40"), "it rings now")
        assertFalse(near(once, "2026-12-24T06:45:00"), "it rang yesterday")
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
    fun `working days and days off read back as what was asked for`() {
        assertEquals(BandAlarm(3, 6, 45, AlarmRepeat.WORKDAYS, days = 0, enabled = true, smart = false), read(repeat = 2))
        assertEquals(BandAlarm(3, 6, 45, AlarmRepeat.DAYS_OFF, days = 0, enabled = true, smart = false), read(repeat = 3))
    }

    @Test
    fun `days beside a repeat that has none of its own are left out`() {
        assertEquals(0, read(repeat = 1, days = 127).days)
        assertEquals(0, read(repeat = 2, days = 31).days)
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
                    ProtoWriter().uint(1, 4).message(2, ProtoWriter().message(2, ProtoWriter().uint(1, 99).uint(2, 5)).uint(3, 6).bool(5, true)),
                ),
            ),
        ).toByteArray()
        val alarm = (Incoming.parse(17, 0, fromMiFitness) as Incoming.AlarmList).alarms.single()
        assertEquals(AlarmRepeat.OTHER, alarm.repeat)
        assertEquals(23, alarm.hour, "out-of-range hours are clamped")
        val d = ProtoMessage.parse(Alarms.setEnabled(alarm, false)).message(19)!!.message(3)!!.message(2)!!
        assertEquals(6, d.int(3))
        assertEquals(false, d.bool(5))
    }
}
