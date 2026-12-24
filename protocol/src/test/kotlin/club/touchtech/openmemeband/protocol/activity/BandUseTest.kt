package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.BandUse.Cause
import club.touchtech.openmemeband.protocol.activity.BandUse.Charge
import club.touchtech.openmemeband.protocol.activity.BandUse.Power
import club.touchtech.openmemeband.protocol.activity.BandUse.PowerEvent
import club.touchtech.openmemeband.protocol.activity.BandUse.Screen
import club.touchtech.openmemeband.protocol.activity.BandUse.Share
import club.touchtech.openmemeband.protocol.activity.WearLog.Entry
import club.touchtech.openmemeband.protocol.activity.WearLog.Event
import club.touchtech.openmemeband.protocol.activity.WearLog.Span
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
    fun `days add up to one picture of them`() {
        val monday = Screen(30, 3, listOf(Share(Cause.WRIST, 20, 2), Share(Cause.PHONE, 10, 1)), alwaysOn = 100)
        val tuesday = Screen(25, 2, listOf(Share(Cause.PHONE, 25, 2)), alwaysOn = 0)
        assertEquals(Screen(55, 5, listOf(Share(Cause.PHONE, 35, 3), Share(Cause.WRIST, 20, 2)), alwaysOn = 100), BandUse.total(listOf(monday, tuesday)))
        assertEquals(Screen(0, 0, emptyList(), 0), BandUse.total(emptyList()))
    }

    // --- some days, as a page tells them ---

    private val hour = 3_600L
    private val day = 86_400L

    /** Pages opened and left at once, none of them light: what a band notes of everything else, so often that nothing can be missing between them. */
    private fun notes(from: Long, to: Long) = (from..to step day / 4).map { event(14, it, 0, "2,0,0,0,0,0") }

    private fun bounds(days: Int) = (0L..days).map { t + it * day }

    private fun summary(vararg lines: Line, days: Int = 2) = BandUse.summary(lines.toList() + notes(0, days * day), bounds(days))

    @Test
    fun `a day counts only when the record covers all of it`() {
        // It begins at midday of the first day and stops in the fourth.
        val lines = notes(day / 2, 3 * day + 60) + lit(5, day + 5, 20) + lit(7, 2 * day + 9, 30) + lit(5, 3 * day + 60, 40)
        assertEquals(listOf(null, 20L, 30L, null), BandUse.summary(lines, bounds(4)).days.map { it?.seconds })
        assertEquals(emptyList(), BandUse.summary(lines, bounds(0)).days)
        assertEquals(listOf(null), BandUse.summary(emptyList(), bounds(1)).days)
    }

    /** The band lets go of its oldest file when it is full, and another phone may have taken one. What is left looks like a band that did nothing. */
    @Test
    fun `a day with a silence that long isn't whole, because lines were lost`() {
        fun seen(silence: Long) = notes(-day, day + 12 * hour) + notes(day + 12 * hour + silence, 4 * day) + notes(4 * day, 4 * day)
        assertEquals(listOf(true, false, false, true), BandUse.summary(seen(18 * hour), bounds(4)).days.map { it != null })
        // As long as a night goes on, with a late morning: nothing lit the screen.
        assertEquals(listOf(true, true, true, true), BandUse.summary(seen(18 * hour - 1), bounds(4)).days.map { it != null })
        // A light that lasted counts from its end.
        assertEquals(listOf(true, true, true, true), BandUse.summary(seen(18 * hour) + lit(23, day + 12 * hour, 2 * hour), bounds(4)).days.map { it != null })
    }

    @Test
    fun `off the wrist or turned off, a band has nothing to note`() {
        fun seen(last: Line, next: Line) = BandUse.summary(notes(-day, day / 2) + last + next + notes(day + day / 2, 2 * day), bounds(2)).days.map { it != null }
        assertEquals(listOf(true, true), seen(lit(18, day / 2, 0), lit(17, day + day / 2, 0)))
        assertEquals(listOf(true, true), seen(event(15, day / 2, 0, "1,1,0,0,0,0"), event(15, day + day / 2, 0, "2,0,0,0,0,0")))
        assertEquals(listOf(true, true), seen(event(15, day / 2, 0, "1,2,0,0,0,0"), event(15, day + day / 2, 0, "2,0,0,0,0,0")))
        // It was put on before the silence.
        assertEquals(listOf(false, false), seen(lit(17, day / 2, 0), lit(18, day + day / 2, 0)))
    }

    @Test
    fun `after lines were lost nobody knows where the band was, until the next change`() {
        val lines = listOf(lit(17, -100, 0)) + notes(0, day / 2) + notes(day + day / 2, 3 * day) + lit(18, day + 57_600, 0) + lit(17, 2 * day + 60, 0)
        val s = BandUse.summary(lines, bounds(3))
        assertEquals(listOf(null, null, day - 60), s.worn)
        assertEquals(listOf(WearLog.Span(t + day + 57_600, t + 2 * day + 60)), s.off)
        // Put on some hours after the silence: off since the first thing that it noted again, and before that nobody knows.
        val off = listOf(lit(18, day / 2 - 600, 0), lit(17, day / 2 - 300, 0)) + notes(0, day / 2) + notes(day + day / 2, 3 * day) + lit(17, day + 57_600, 0)
        assertEquals(listOf(t + day + day / 2, t + day / 2 - 600), BandUse.summary(off, bounds(3)).off.map { it.start })
    }

    @Test
    fun `whole days and the one that goes on are told apart`() {
        val s = summary(lit(5, -100, 4), lit(5, 3_600, 1_800), lit(7, day + 3_600, 600), lit(5, 2 * day + 60, 30), lit(29, 2 * day + 300, 5))
        assertEquals(listOf(1_800L, 600L), s.days.map { it?.seconds })
        assertEquals(Screen(35, 2, listOf(Share(Cause.WRIST, 30, 1), Share(Cause.TOUCH, 5, 1)), 0), s.today)
        assertEquals(t + 2 * day + 305, s.until)
    }

    @Test
    fun `the time on the wrist is that of the days that are known whole`() {
        val s = summary(lit(5, -100, 4), lit(18, 36_000, 0), lit(17, 43_200, 0), lit(5, day + 9, 4), lit(5, 2 * day + 60, 30))
        assertEquals(listOf(day - 7_200, day), s.worn)
        assertEquals(listOf(WearLog.Span(t + 36_000, t + 43_200)), s.off)
        assertEquals(false, s.offAtLast)
        // The first day has a stretch with the band turned off.
        val dark = summary(lit(17, -100, 0), event(15, 600, 0, "1,1,0,0,0,0"), lit(17, 900, 0), lit(5, day + 9, 4), lit(5, 2 * day + 60, 30))
        assertEquals(listOf(null, day), dark.worn)
    }

    /** In a drawer it has nothing to tell, and such a day would only pull the average down. */
    @Test
    fun `a day without a line isn't one of use`() {
        val lines = notes(-day, day / 2) + lit(18, day / 2, 0) + lit(17, 2 * day + 60, 0) + notes(2 * day + 60, 3 * day) + notes(3 * day, 3 * day)
        assertEquals(listOf(true, false, true), BandUse.summary(lines, bounds(3)).days.map { it != null })
    }

    @Test
    fun `a band that is still off counts as off until the last thing it noted`() {
        val s = summary(lit(17, -100, 0), lit(5, 60, 4), lit(18, 2 * day + 600, 0), lit(15, 2 * day + 900, 100))
        assertEquals(listOf(WearLog.Span(t + 2 * day + 600, t + 2 * day + 1_000)), s.off)
        assertEquals(true, s.offAtLast)
    }

    @Test
    fun `times off the wrist come newest first, and those before the days stay out`() {
        val s = summary(lit(18, -900, 0), lit(17, -300, 0), lit(18, 600, 0), lit(17, 1_200, 0), lit(18, day, 0), lit(17, day + 300, 0), lit(5, 2 * day + 60, 30))
        assertEquals(listOf(t + day, t + 600), s.off.map { it.start })
    }

    /** Who only takes it off to charge it has no change for more than a week. */
    @Test
    fun `whether it was being worn when the days began is known from an older change`() {
        val lines = listOf(lit(5, 60, 4), lit(5, day + 9, 4), lit(5, 2 * day + 60, 30)) + notes(300, 2 * day)
        val bounds = bounds(2)
        val earlier = listOf(lit(18, -21 * day, 0), lit(17, -20 * day, 0))
        assertEquals(listOf(null, null), BandUse.summary(lines, bounds).worn)
        assertEquals(listOf(day, day), BandUse.summary(listOf(lit(5, -100, 4)) + lines, bounds, earlier).worn)
        // A day that those lines don't cover isn't covered by the older ones either, and one that is in both is no change that got lost.
        val again = BandUse.summary(listOf(lit(17, 30, 0)) + lines, bounds, earlier + lit(18, 10, 0) + lit(17, 30, 0))
        assertEquals(listOf(null, day), again.worn)
        assertEquals(listOf(null, 4L), again.days.map { it?.seconds })
    }

    @Test
    fun `without a line there is nothing to tell`() {
        val s = BandUse.summary(emptyList(), bounds(2))
        assertEquals(listOf(null, null), s.days)
        assertEquals(null, s.until)
        assertEquals(listOf(null, null), s.worn)
        // Lines without one of being put on or taken off say nothing of the wrist.
        assertEquals(listOf(null, null), summary(lit(5, -100, 4), lit(5, 60, 4), lit(5, day + 60, 4), lit(5, 2 * day, 4)).worn)
    }

    // --- on the wrist ---

    @Test
    fun `put on and taken off, in the order it happened`() {
        assertEquals(
            listOf(Entry(t, Event.ON), Entry(t + 500, Event.OFF), Entry(t + 900, Event.ON)),
            BandUse.worn(listOf(lit(18, 500, 0), lit(17, 900, 0), lit(5, 3, 4), lit(17, 0, 0))),
        )
    }

    /** The band only notes a change: with the same one twice, the one between them never came. */
    @Test
    fun `a change that was lost leaves a gap, from the line before it`() {
        val log = BandUse.worn(listOf(lit(18, 0, 0), lit(17, 100, 0), lit(5, 160, 4), lit(17, 900, 0), lit(18, 1_000, 0), lit(18, 1_500, 0)))
        assertEquals(
            listOf(
                Entry(t, Event.OFF), Entry(t + 100, Event.ON), Entry(t + 160, Event.UNKNOWN), Entry(t + 900, Event.ON),
                Entry(t + 1_000, Event.OFF), Entry(t + 1_000, Event.UNKNOWN), Entry(t + 1_500, Event.OFF),
            ),
            log,
        )
        assertEquals(listOf(WearLog.Span(t, t + 100), WearLog.Span(t + 1_500, t + 2_000)), WearLog.offSpans(log, t, t + 2_000))
        assertEquals(null, WearLog.wornSeconds(log, t, t + 1_000))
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

    // --- a night ---

    @Test
    fun `off the wrist in a night, also where the sleep goes on for the minutes that the band takes to be sure`() {
        val log = listOf(Entry(t - day, Event.ON), Entry(t + 3 * hour, Event.OFF), Entry(t + 4 * hour, Event.ON), Entry(t + 9 * hour, Event.OFF))
        val asleep = listOf(Span(t, t + 3 * hour + 300), Span(t + 4 * hour + 900, t + 8 * hour))
        assertEquals(listOf(Span(t + 3 * hour, t + 4 * hour)), BandUse.offAtNight(log, t, t + 8 * hour, asleep))
        // The night was over because it was taken off.
        assertEquals(listOf(Span(t + 9 * hour, t + 9 * hour + 300)), BandUse.offAtNight(log, t + 5 * hour, t + 9 * hour + 300, listOf(Span(t + 5 * hour, t + 9 * hour + 300))))
    }

    /** It can only record that on a wrist: what is missing is the note that it was put back on. */
    @Test
    fun `a band that recorded the sleep wasn't off`() {
        val log = listOf(Entry(t - day, Event.OFF), Entry(t + 7 * hour, Event.UNKNOWN))
        assertEquals(emptyList(), BandUse.offAtNight(log, t, t + 8 * hour, listOf(Span(t, t + 3 * hour), Span(t + 4 * hour, t + 8 * hour))))
        // Put on when the person was already in bed, by a night that they corrected.
        assertEquals(listOf(Span(t, t + hour)), BandUse.offAtNight(listOf(Entry(t - day, Event.OFF), Entry(t + hour, Event.ON)), t, t + 8 * hour, listOf(Span(t + hour, t + 8 * hour))))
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

    /** Its magnets let go easily: the band notes each time that it gets power. */
    @Test
    fun `a charge that goes on after a pause is one charge`() {
        val slipped = listOf(event(3, 0, 600, "20,1,40,4,170,0"), event(3, 700, 900, "40,1,71,5,0,0"), event(3, 5_200, 1_000, "70,2,100,6,0,0"))
        assertEquals(listOf(Charge(t, t + 6_200, 20, 100, full = true)), BandUse.charges(slipped))
        // An hour and more later it is another, and so is one that finds the band emptier than it was left.
        val apart = listOf(event(3, 0, 600, "20,1,40,4,170,0"), event(3, 4_201, 900, "40,1,71,5,1,0"), event(3, 5_200, 1_000, "50,2,100,6,0,0"))
        assertEquals(listOf(40, 71, 100), BandUse.charges(apart).map { it.to })
    }

    @Test
    fun `how often it is charged goes by when each charge began`() {
        fun at(vararg starts: Long) = starts.map { Charge(t + it, t + it + 3_000, 20, 100, full = true) }
        assertEquals(500_000L, BandUse.chargedEvery(at(0, 400_000, 1_000_000)))
        assertEquals(null, BandUse.chargedEvery(at(0)))
        assertEquals(null, BandUse.chargedEvery(emptyList()))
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
