package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.LightMovement.Minute
import club.touchtech.openmemeband.protocol.data.Span
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LightMovementTest {
    private val noon = 1_773_144_000L

    /** A minute [i] minutes after noon. */
    private fun at(i: Int, light: Int = 0, movement: Int = 0, pulse: Boolean = false, steps: Boolean = false) = Minute(noon + i * 60L, light, movement, pulse, steps)

    /** Every minute from [from] until [to], dark and still, with a pulse each ten minutes. */
    private fun still(from: Int, to: Int, light: Int = 0) = (from until to).map { at(it, light = light, pulse = it % 10 == 0) }

    private fun moving(from: Int, to: Int, light: Int = 0, movement: Int = 2_000) = (from until to).map { at(it, light, movement) }

    private fun measured(minutes: List<Minute>, vararg asleep: Span) = LightMovement.measured(minutes, asleep.toList()).map { ((it.time - noon) / 60).toInt() }

    private fun span(from: Int, to: Int) = Span(noon + from * 60L, noon + to * 60L)

    @Test
    fun `with the option off the band writes zeros, and none of them is a measure`() {
        assertEquals(emptyList(), measured((0 until 300).map { at(it, pulse = true, steps = it % 7 == 0) }))
        assertEquals(emptyList(), measured((0 until 300).map { at(it, pulse = true) }, span(0, 300)))
        assertEquals(emptyList(), measured(emptyList()))
    }

    @Test
    fun `a dark and still stretch between two minutes that showed something was measured`() {
        val minutes = moving(0, 5) + still(5, 94) + moving(94, 100)
        assertEquals((0 until 100).toList(), measured(minutes))
    }

    @Test
    fun `awake, zeros for more than an hour and a half may be the option switched off`() {
        // Ninety minutes from the last that showed something to the next, and then ninety-one.
        assertEquals((0..94).toList(), measured(moving(0, 5) + still(5, 94) + moving(94, 95)))
        assertEquals((0 until 5).toList() + 95, measured(moving(0, 5) + still(5, 95) + moving(95, 96)))
    }

    @Test
    fun `asleep they may last three hours, of which an hour and a half awake`() {
        fun night(end: Int, vararg asleep: Span) = measured(moving(0, 1) + still(1, end) + moving(end, end + 1), *asleep)
        assertEquals((0..180).toList(), night(180, span(-60, 400)))
        assertEquals(listOf(0, 181), night(181, span(-60, 400)))
        assertEquals((0..150).toList(), night(150, span(90, 400)))
        assertEquals(listOf(0, 150), night(150, span(91, 400)))
        // Two sleeps that share a stretch don't count it twice, and one inside the other doesn't end it.
        assertEquals(listOf(0, 150), night(150, span(100, 400), span(100, 400)))
        assertEquals((0..150).toList(), night(150, span(60, 400), span(70, 80)))
    }

    @Test
    fun `steps without any movement say that the option was off`() {
        val minutes = moving(0, 5) + (5 until 20).map { at(it, pulse = true, steps = it == 12) } + moving(20, 25)
        assertEquals((0 until 5) + (20 until 25), measured(minutes))
        // Counted in the same minute as the movement, they say nothing against it.
        assertEquals((0 until 25).toList(), measured((0 until 25).map { at(it, movement = 3_000, steps = true) }))
    }

    @Test
    fun `nothing is known before the first minute that showed something, nor after the last`() {
        val minutes = still(0, 40) + moving(40, 45) + still(45, 80)
        assertEquals((40 until 45).toList(), measured(minutes))
    }

    @Test
    fun `the light of a band left by the window isn't light on a wrist`() {
        val byTheWindow = (10 until 200).map { at(it, light = 4_000) }
        assertEquals((0 until 10) + (200 until 210), measured(moving(0, 10, light = 300) + byTheWindow + moving(200, 210, light = 300)))
        assertEquals(emptyList(), measured(byTheWindow))
    }

    @Test
    fun `who sits still in the light is measured by the light`() {
        // The last pulse came at 190.
        assertEquals((0..190).toList(), measured(still(0, 200, light = 90)))
    }

    @Test
    fun `half an hour without moving nor a pulse is still a wrist, more than that isn't`() {
        fun quiet(end: Int) = measured(moving(0, 1, light = 90) + (1 until end).map { at(it, light = 90) } + moving(end, end + 1, light = 90))
        assertEquals((0..30).toList(), quiet(30))
        assertEquals(listOf(0, 31), quiet(31))
    }

    @Test
    fun `who sleeps has the band on, also without a pulse`() {
        val minutes = moving(0, 1) + (1 until 120).map { at(it) } + moving(120, 121)
        assertEquals((0..120).toList(), measured(minutes, span(0, 121)))
        assertEquals(listOf(0, 120), measured(minutes))
    }

    @Test
    fun `a minute the band never sent isn't measured, whatever is around it`() {
        assertEquals((0 until 10) + (30 until 40), measured(moving(0, 10) + moving(30, 40)))
    }

    @Test
    fun `the minutes may come in any order`() {
        val minutes = moving(0, 5) + still(5, 60) + moving(60, 65)
        assertEquals((0 until 65).toList(), measured(minutes.shuffled(kotlin.random.Random(7))))
    }

    // --- the light of a day ---

    private fun day(minutes: List<Minute>, from: Int = -720, to: Int = 720, now: Int = to, vararg asleep: Span) =
        LightMovement.day(minutes, noon + from * 60L, noon + to * 60L, noon + now * 60L, asleep.toList())

    @Test
    fun `a day tells how long the light was bright, when it began and when it was brightest`() {
        val day = day(moving(0, 30, light = 999) + moving(30, 90, light = 1_000) + moving(90, 95, light = 41_300) + moving(95, 200, light = 200))!!
        assertEquals(65, day.brightMinutes)
        assertEquals(noon + 30 * 60, day.firstBright)
        assertEquals(41_300, day.brightest.light)
        assertEquals(noon + 90 * 60, day.brightest.time)
    }

    @Test
    fun `a day without bright light has none, and says how far it went`() {
        val day = day(moving(0, 30, light = 420))!!
        assertEquals(0, day.brightMinutes)
        assertNull(day.firstBright)
        assertEquals(420, day.brightest.light)
    }

    @Test
    fun `where the light stayed is told of the time awake`() {
        val minutes = moving(0, 10, light = 0) + moving(10, 30, light = 10) + moving(30, 60, light = 11) + moving(60, 100, light = 250) +
            moving(100, 150, light = 999) + moving(150, 210, light = 1_000)
        assertEquals(listOf(30, 30, 90, 60), day(minutes)!!.levels)
        // Asleep in the first twenty minutes.
        assertEquals(listOf(10, 30, 90, 60), day(minutes, asleep = arrayOf(span(-30, 20)))!!.levels)
    }

    @Test
    fun `how much someone moved is told of the time awake`() {
        val minutes = moving(0, 60, movement = 90) + moving(60, 120, movement = 1_000) + moving(120, 180, movement = 3_001)
        assertEquals(2_001, day(minutes, asleep = arrayOf(span(-30, 60)))!!.movement)
        assertNull(day(minutes.take(60), asleep = arrayOf(span(-30, 60)))!!.movement)
    }

    @Test
    fun `only what was measured that day counts`() {
        val day = day(moving(-5, 5, light = 5_000) + moving(100, 120, light = 5_000), from = 0, to = 100)!!
        assertEquals(5, day.brightMinutes)
        assertEquals(noon, day.firstBright)
        assertNull(day(moving(-5, 0, light = 5_000), from = 0, to = 100))
        assertNull(day(emptyList()))
    }

    @Test
    fun `a day is well measured with ten hours, or with all it has had so far`() {
        assertEquals(100, day(moving(-300, 300))!!.quality.coveragePercent)
        assertEquals(MetricQuality.Grade.GOOD, day(moving(-300, 180))!!.quality.grade)
        assertEquals(50, day(moving(0, 300))!!.quality.coveragePercent)
        // At one in the afternoon of a day that began at noon: an hour of one.
        assertEquals(100, day(moving(0, 60), from = 0, to = 1_440, now = 60)!!.quality.coveragePercent)
        assertFalse(day(moving(0, 60))!!.quality.usable)
    }

    @Test
    fun `a day can be held against another from ten hours on, and not a minute before`() {
        assertEquals(listOf(true, false), listOf(300, 299).map { day(moving(-300, it))!!.whole })
    }

    @Test
    fun `a day is judged by the time awake, which a night on the wrist tells nothing of`() {
        val night = span(-780, -300)
        val inBed = day(moving(-720, -300), asleep = arrayOf(night))!!
        assertEquals(0, inBed.quality.coveragePercent)
        assertFalse(inBed.quality.usable)
        assertEquals(50, day(moving(-720, 0), asleep = arrayOf(night))!!.quality.coveragePercent)
        // Up at seven, and now it is eight: there was one hour to measure.
        assertEquals(100, day(moving(-720, -240), now = -240, asleep = arrayOf(night))!!.quality.coveragePercent)
        assertEquals(50, day(moving(-720, -270), now = -240, asleep = arrayOf(night))!!.quality.coveragePercent)
        // At five in the morning, asleep since the evening before: no time awake to tell of.
        assertEquals(0, day(moving(-720, -420), now = -420, asleep = arrayOf(night))!!.quality.coveragePercent)
    }

    @Test
    fun `a day slept through but for eight hours is judged by those eight`() {
        // A sleep told twice is taken off once, and what comes after the day changes nothing.
        val asleep = arrayOf(span(-780, -240), span(240, 800), span(300, 400))
        assertEquals(100, day(moving(-240, 240), now = 5_000, asleep = asleep)!!.quality.coveragePercent)
        assertEquals(50, day(moving(-240, 0), now = 5_000, asleep = asleep)!!.quality.coveragePercent)
    }

    // --- the light of a night ---

    private val night = listOf(span(180, 660))

    @Test
    fun `the evening is the three hours before falling asleep`() {
        val minutes = moving(-60, 0, light = 9_000) + moving(0, 60, light = 300) + moving(60, 100, light = 40) + moving(100, 180, light = 10) + moving(180, 660)
        val light = LightMovement.night(minutes, night)!!
        assertEquals(40, light.evening!!.median)
        assertEquals(100, light.evening!!.above)
        assertEquals(180, light.evening!!.minutes)
        assertEquals(100, light.evening!!.quality.coveragePercent)
    }

    @Test
    fun `asleep, anything above one lux is told`() {
        val minutes = moving(170, 180, light = 300) + moving(180, 600) + moving(600, 610, light = 1) + moving(610, 630, light = 75) +
            moving(630, 660, light = 2) + moving(660, 700, light = 900)
        val light = LightMovement.night(minutes, night)!!
        assertEquals(50, light.asleep!!.above)
        assertEquals(480, light.asleep!!.minutes)
        assertEquals(0, light.asleep!!.median)
        assertEquals(75, light.asleep!!.brightest.light)
        assertNull(light.evening)
    }

    @Test
    fun `a night broken in two has the light of both halves, and not of the time up in between`() {
        val minutes = moving(0, 180, light = 5) + moving(180, 300) + moving(300, 360, light = 200) + moving(360, 660, light = 3)
        val light = LightMovement.night(minutes, listOf(span(360, 660), span(180, 300)))!!
        assertEquals(420, light.asleep!!.minutes)
        assertEquals(300, light.asleep!!.above)
        assertEquals(3, light.asleep!!.brightest.light)
        assertEquals(100, light.asleep!!.quality.coveragePercent)
        assertEquals("180 5", light.evening!!.let { "${it.minutes} ${it.median}" })
    }

    @Test
    fun `too little of a stretch isn't told, and a night with neither of them is none`() {
        // A fifth of three hours is thirty-six minutes.
        assertEquals(36, LightMovement.night(moving(0, 36, light = 80), night)!!.evening!!.minutes)
        assertNull(LightMovement.night(moving(0, 35, light = 80), night))
        val asleep = LightMovement.night(moving(0, 35, light = 80) + moving(180, 660), night)!!
        assertNull(asleep.evening)
        assertEquals(480, asleep.asleep!!.minutes)
    }

    @Test
    fun `a night is as well measured as the weaker of its parts`() {
        fun quality(minutes: List<Minute>) = LightMovement.night(minutes, night)!!.quality.let { "${it.grade} ${it.coveragePercent}" }
        assertEquals("GOOD 100", quality(moving(0, 660)))
        assertEquals("FAIR 50", quality(moving(90, 660)))
        assertEquals("WEAK 25", quality(moving(0, 300)))
        assertEquals("FAIR 50", quality(moving(420, 660)), "of the only one there is")
    }

    @Test
    fun `with an even number of minutes the middle is between two of them`() {
        assertEquals(150, LightMovement.night(moving(0, 60, light = 100) + moving(60, 120, light = 200), night)!!.evening!!.median)
    }

    // --- movement through the day ---

    private fun byHour(minutes: List<Minute>, zone: String = "UTC") = LightMovement.byHour(minutes, ZoneId.of(zone)).also { assertEquals(24, it.size) }
        .withIndex().filter { it.value != null }.associate { it.index to it.value }

    @Test
    fun `each hour of the clock has the average of its minutes`() {
        val minutes = moving(0, 30, movement = 1_000) + moving(30, 60, movement = 2_000) + moving(60, 90, movement = 500) + moving(120, 149, movement = 700)
        // Under half an hour says little of the hour.
        assertEquals(mapOf(12 to 1_500, 13 to 500), byHour(minutes))
        assertEquals(mapOf(9 to 1_500, 10 to 500), byHour(minutes, "America/Sao_Paulo"))
        assertTrue(byHour(emptyList()).isEmpty())
    }

    @Test
    fun `when the clocks change an hour has nothing, or the minutes of both`() {
        fun twoHours(from: Long) = List(120) { Minute(from + it * 60L, 0, if (it < 60) 1_000 else 3_000, pulse = false, steps = false) }
        // 8 March 2026 in New York goes from 01:59 to 03:00, and 1 November has 01:00 to 01:59 twice.
        assertEquals(mapOf(1 to 1_000, 3 to 3_000), byHour(twoHours(1_772_949_600), "America/New_York"))
        assertEquals(mapOf(1 to 2_000), byHour(twoHours(1_793_509_200), "America/New_York"))
    }
}
