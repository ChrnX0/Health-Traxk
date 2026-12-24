package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.BandUse.Cause
import club.touchtech.openmemeband.protocol.activity.BandUse.Charge
import club.touchtech.openmemeband.protocol.activity.BandUse.Power
import club.touchtech.openmemeband.protocol.activity.BandUse.PowerEvent
import club.touchtech.openmemeband.protocol.activity.BandUse.Screen
import club.touchtech.openmemeband.protocol.activity.BandUse.Share
import club.touchtech.openmemeband.protocol.activity.WearLog.Entry
import club.touchtech.openmemeband.protocol.activity.WearLog.Event
import club.touchtech.openmemeband.protocol.features.UsageRecord
import club.touchtech.openmemeband.protocol.features.UsageRecord.Line
import kotlin.test.Test
import kotlin.test.assertEquals

class BandUseTest {
    private val t = 1_766_000_000L

    private fun lit(code: Int, at: Long, seconds: Long) = Line(1, code.toString(), t + at, seconds, "")
    private fun event(code: Int, at: Long, seconds: Long, rest: String) = Line(3, code.toString(), t + at, seconds, rest)
    private fun screen(vararg lines: Line, from: Long = 0, to: Long = 1_000) = BandUse.screen(lines.toList(), t + from, t + to)

    // --- the screen ---

    @Test
    fun `the time it was lit is split by what lit it, the longest first`() {
        assertEquals(
            Screen(27, 4, listOf(Share(Cause.PHONE, 12, 1), Share(Cause.WRIST, 10, 2), Share(Cause.TOUCH, 5, 1)), alwaysOn = 0),
            screen(lit(5, 0, 4), lit(5, 10, 6), lit(7, 20, 12), lit(29, 40, 5)),
        )
    }

    @Test
    fun `every reason the band notes has a place`() {
        val expected = mapOf(
            Cause.WRIST to listOf(5),
            Cause.TOUCH to listOf(1, 2, 3, 4, 29),
            Cause.PHONE to listOf(7),
            Cause.CALL to listOf(11),
            Cause.ALARM to listOf(9),
            Cause.REMINDER to listOf(10, 12, 27),
            Cause.HEALTH to listOf(8, 20),
            Cause.WORKOUT to listOf(6, 23),
            Cause.BATTERY to listOf(15, 19),
            Cause.OTHER to listOf(13, 14, 16, 21, 24, 25, 26, 28),
        )
        expected.forEach { (cause, codes) -> codes.forEach { assertEquals(listOf(Share(cause, 3, 1)), screen(lit(it, 0, 3)).shares, "$it") } }
        // Put on, taken off and numbers nobody knows are no light.
        listOf(17, 18, 30, 99).forEach { assertEquals(Screen(0, 0, emptyList(), 0), screen(lit(it, 0, 3)), "$it") }
    }

    @Test
    fun `the same light noted twice counts once`() {
        // The charger's page and the screen both note it, and a call's page lies inside the light that showed it.
        assertEquals(Screen(9, 1, listOf(Share(Cause.BATTERY, 9, 1)), 0), screen(lit(15, 0, 5), lit(15, 0, 9)))
        assertEquals(Screen(9, 1, listOf(Share(Cause.BATTERY, 9, 1)), 0), screen(lit(15, 0, 0), lit(15, 0, 9)))
        assertEquals(Screen(30, 1, listOf(Share(Cause.CALL, 30, 1)), 0), screen(lit(11, 0, 30), lit(11, 2, 20)))
    }

    @Test
    fun `what goes on when one light ends into another is time, not another light`() {
        assertEquals(
            Screen(15, 1, listOf(Share(Cause.WRIST, 10, 1), Share(Cause.CALL, 5, 0)), 0),
            screen(lit(5, 0, 10), lit(11, 8, 7)),
        )
    }

    @Test
    fun `a light across the edge of the period counts for the part inside, and as a time where it began`() {
        assertEquals(Screen(4, 0, listOf(Share(Cause.WRIST, 4, 0)), 0), screen(lit(5, -6, 10)))
        assertEquals(Screen(6, 1, listOf(Share(Cause.WRIST, 6, 1)), 0), screen(lit(5, 994, 10)))
        assertEquals(Screen(0, 0, emptyList(), 0), screen(lit(5, 1_000, 10), lit(5, -10, 10)))
    }

    @Test
    fun `the screen that is always on is told apart`() {
        assertEquals(
            Screen(4, 1, listOf(Share(Cause.WRIST, 4, 1)), alwaysOn = 700),
            screen(lit(22, 100, 300), lit(5, 400, 4), lit(22, 404, 400), lit(22, 990, 500), to = 804),
        )
    }

    @Test
    fun `a light too short to have a second is still a time`() {
        assertEquals(Screen(0, 2, listOf(Share(Cause.TOUCH, 0, 2)), 0), screen(lit(1, 0, 0), lit(1, 9, 0)))
    }

    @Test
    fun `a day counts only when the record covers all of it`() {
        // It begins at midday of the first day, has nothing of the third, and stops in the fifth.
        val day = 86_400L
        val lines = listOf(lit(5, day / 2, 10), lit(5, day + 5, 20), lit(7, 3 * day + 9, 30), lit(5, 4 * day + 60, 40))
        assertEquals(listOf(null, 20L, null, 30L, null), BandUse.days(lines, (0L..5L).map { t + it * day }).map { it?.seconds })
        assertEquals(emptyList(), BandUse.days(lines, listOf(t)))
        assertEquals(listOf(null), BandUse.days(emptyList(), listOf(t, t + day)))
    }

    @Test
    fun `days add up to one picture of them`() {
        val monday = Screen(30, 3, listOf(Share(Cause.WRIST, 20, 2), Share(Cause.PHONE, 10, 1)), alwaysOn = 100)
        val tuesday = Screen(25, 2, listOf(Share(Cause.PHONE, 25, 2)), alwaysOn = 0)
        assertEquals(Screen(55, 5, listOf(Share(Cause.PHONE, 35, 3), Share(Cause.WRIST, 20, 2)), alwaysOn = 100), BandUse.total(listOf(monday, tuesday)))
        assertEquals(Screen(0, 0, emptyList(), 0), BandUse.total(emptyList()))
    }

    // --- on the wrist ---

    @Test
    fun `put on and taken off, in the order it happened`() {
        assertEquals(
            listOf(Entry(t, Event.ON), Entry(t + 500, Event.OFF), Entry(t + 900, Event.ON)),
            BandUse.worn(listOf(lit(18, 500, 0), lit(17, 900, 0), lit(5, 3, 4), lit(17, 0, 0), lit(17, 40, 0))),
        )
    }

    @Test
    fun `nobody knows where a band that was off was`() {
        val log = BandUse.worn(listOf(lit(17, 0, 0), event(15, 400, 0, "1,2,0,0,0,0"), lit(17, 900, 0)))
        assertEquals(listOf(Entry(t, Event.ON), Entry(t + 400, Event.UNKNOWN), Entry(t + 900, Event.ON)), log)
        assertEquals(emptyList(), WearLog.offSpans(log, t, t + 2_000))
        // Before the first time it was put on or taken off, a power-off says nothing.
        assertEquals(emptyList(), BandUse.worn(listOf(event(15, 400, 0, "1,1,0,0,0,0"))))
    }

    @Test
    fun `the first change also tells how it was before, as far back as the record goes`() {
        assertEquals(listOf(Entry(t, Event.ON), Entry(t + 500, Event.OFF)), BandUse.worn(listOf(lit(5, 0, 4), lit(7, 90, 4), lit(18, 500, 0))))
        assertEquals(listOf(Entry(t, Event.OFF), Entry(t + 500, Event.ON)), BandUse.worn(listOf(event(3, 0, 300, "20,2,100,0,0,0"), lit(17, 500, 0))))
        // A record without a change says nothing.
        assertEquals(emptyList(), BandUse.worn(listOf(lit(5, 0, 4), lit(7, 90, 4))))
    }

    @Test
    fun `a band that starts again tells where it was with its next change`() {
        assertEquals(
            listOf(Entry(t, Event.ON), Entry(t + 400, Event.UNKNOWN), Entry(t + 700, Event.OFF), Entry(t + 900, Event.ON)),
            BandUse.worn(listOf(lit(17, 0, 0), event(15, 400, 0, "1,2,0,0,0,0"), lit(15, 700, 3), lit(17, 900, 0))),
        )
        assertEquals(
            listOf(Entry(t, Event.ON), Entry(t + 400, Event.UNKNOWN), Entry(t + 420, Event.ON), Entry(t + 900, Event.OFF)),
            BandUse.worn(listOf(lit(17, 0, 0), event(15, 400, 0, "2,0,0,0,0,0"), lit(5, 420, 4), lit(5, 600, 4), lit(18, 900, 0))),
        )
    }

    // --- charges and power ---

    @Test
    fun `a charge tells when it began, when it ended and how full it left the band`() {
        val lines = listOf(event(3, 9_000, 1_800, "40,1,71,5,30,0"), event(3, 0, 2_880, "20,2,100,4,170,0"))
        assertEquals(
            listOf(Charge(t, t + 2_880, 20, 100, full = true), Charge(t + 9_000, t + 10_800, 40, 71, full = false)),
            BandUse.charges(lines),
        )
    }

    @Test
    fun `a charge that can't be right is no charge`() {
        val wrong = listOf("", "20", "20,1", "x,1,30,0,0,0", "20,1,130,0,0,0", "-1,1,30,0,0,0")
        assertEquals(emptyList(), BandUse.charges(wrong.map { event(3, 0, 10, it) }))
        assertEquals(emptyList(), BandUse.charges(listOf(event(5, 0, 10, "20,1,30,0,0,0"))), "another event")
        assertEquals(emptyList(), BandUse.charges(listOf(lit(3, 0, 10))), "a key that lit the screen")
    }

    @Test
    fun `turned off, out of battery and started again are told apart`() {
        assertEquals(
            listOf(PowerEvent(t, Power.OFF), PowerEvent(t + 10, Power.EMPTY), PowerEvent(t + 20, Power.RESTART)),
            BandUse.power(
                listOf(
                    event(15, 20, 0, "2,0,0,0,0,0"),
                    event(15, 10, 0, "1,2,0,0,0,0"),
                    event(15, 0, 0, "1,1,0,0,0,0"),
                    // Paired again with the same account, a value nobody knows, and the charger lighting the screen.
                    event(15, 30, 0, "4,0,0,0,0,0"),
                    event(15, 40, 0, "9"),
                    lit(15, 50, 0),
                ),
            ),
        )
    }

    @Test
    fun `a line has a word for whoever reads it by itself`() {
        assertEquals("screen_wrist", BandUse.word(lit(5, 0, 4)))
        assertEquals("screen_phone", BandUse.word(lit(7, 0, 4)))
        assertEquals("put_on", BandUse.word(lit(17, 0, 0)))
        assertEquals("taken_off", BandUse.word(lit(18, 0, 0)))
        assertEquals("screen_always_on", BandUse.word(lit(22, 0, 90)))
        assertEquals("app", BandUse.word(Line(2, "com.example.timer", t, 30, "1")))
        assertEquals("unread", BandUse.word(UsageRecord.asItCame("4,1,x")))
        assertEquals("charge", BandUse.word(event(3, 0, 10, "20,1,30,0,0,0")))
        assertEquals("turned_off", BandUse.word(event(15, 0, 0, "1,1,0,0,0,0")))
        assertEquals("ran_out", BandUse.word(event(15, 0, 0, "1,2,0,0,0,0")))
        assertEquals("restarted", BandUse.word(event(15, 0, 0, "2,0,0,0,0,0")))
        // Not known: a number that no version has, a pairing, a thing of another kind.
        listOf(lit(99, 0, 4), event(15, 0, 0, "4,0,0,0,0,0"), event(18, 0, 0, "1"), Line(5, "3", t, 0, "")).forEach { assertEquals(null, BandUse.word(it)) }
    }
}
