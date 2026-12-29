package club.touchtech.openmemeband.ui.movers

import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.Estimate
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.discovery.HeartMovers.Course
import club.touchtech.openmemeband.protocol.discovery.HeartMovers.Found
import club.touchtech.openmemeband.protocol.discovery.HeartMovers.Moment
import club.touchtech.openmemeband.protocol.discovery.LifeThing
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Group
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Kind
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What the pages of what moves the heart reckon for themselves: which things are one line, how far a scale goes, and when somebody is usually at a place. */
class MoverPartsTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2026, 12, 1)

    private fun by(value: Double, margin: Double = 2.0) = Estimate(value, value - margin, value + margin, 10)

    private fun moment(time: String, minutes: Int = 60, back: Long = 0): Moment {
        val start = day.minusDays(back).atTime(LocalTime.parse(time)).atZone(zone).toEpochSecond()
        return Moment(Span(start, start + minutes * 60L), 80.0, 5.0, null, counts = true)
    }

    /** All of a kind has no name of its own, as in the app. */
    private fun mover(kind: Kind, name: String, answer: Answer = Answer.HIGHER, by: Estimate? = by(5.0), days: Int = 10, moments: List<Moment> = listOf(moment("10:00", days))) =
        Mover(LifeThing(kind, name.lowercase()), Found(answer, by, days, 0, moments), name.takeIf { kind.group != Group.GENERAL })

    // ------------------------------------------------------------------ Lines

    @Test
    fun `those that were always there together are one line, by the name of the meeting`() {
        val same = listOf(moment("10:00"), moment("10:00", back = 7))
        val line = Told(
            listOf(mover(Kind.MET, "Fernanda", moments = same), mover(Kind.MEETINGS, "Todos", moments = same), mover(Kind.MET, "Carlos", moments = same), mover(Kind.MEETING, "Diretoria", moments = same)),
        ).faster.single()
        assertEquals("Diretoria", line.mover.name)
        assertEquals(listOf("Carlos", "Fernanda"), line.with.map { it.name }, "in the order of their names, and without all meetings, which goes without saying")
    }

    @Test
    fun `another time of one of them makes two lines`() {
        val same = listOf(moment("10:00"), moment("10:00", back = 7))
        val told = Told(listOf(mover(Kind.MET, "Fernanda", moments = same), mover(Kind.MEETING, "Diretoria", moments = same + moment("10:00", back = 14))))
        assertEquals(setOf("Diretoria", "Fernanda"), told.faster.map { it.mover.name }.toSet())
        assertTrue(told.faster.all { it.with.isEmpty() })
    }

    @Test
    fun `where only one of them can be told, the line is that one`() {
        val line = Told(listOf(mover(Kind.MEETING, "Diretoria", Answer.UNKNOWN), mover(Kind.MET, "Fernanda"))).faster.single()
        assertEquals("Fernanda" to listOf("Diretoria"), line.mover.name to line.with.map { it.name })
    }

    @Test
    fun `what tells the most comes first in each list`() {
        fun one(name: String, answer: Answer, by: Estimate?, days: Int) = mover(Kind.APP, name, answer, by, days)
        val told = Told(
            listOf(
                one("a little faster", Answer.HIGHER, by(4.0), 11), one("much faster", Answer.HIGHER, by(9.0), 12),
                one("a little calmer", Answer.LOWER, by(-4.0), 13), one("much calmer", Answer.LOWER, by(-9.0), 14),
                one("alike for a while", Answer.ALIKE, by(0.5), 15), one("alike for long", Answer.ALIKE, by(-0.5), 30),
                one("too few days", Answer.UNKNOWN, null, 2), one("hardly any day", Answer.UNKNOWN, null, 1),
                one("far from known", Answer.UNKNOWN, by(1.0, margin = 9.0), 16), one("nearly known", Answer.UNKNOWN, by(2.0, margin = 4.0), 17),
            ),
        )
        assertEquals(listOf("much faster", "a little faster"), told.faster.map { it.mover.name })
        assertEquals(listOf("much calmer", "a little calmer"), told.calmer.map { it.mover.name })
        assertEquals(listOf("alike for long", "alike for a while"), told.alike.map { it.mover.name })
        assertEquals(listOf("nearly known", "far from known", "too few days", "hardly any day"), told.unknown.map { it.mover.name })
        assertEquals(8, told.compared, "two of them were never held against other days")
    }

    @Test
    fun `there on enough days, and hardly any day without it, isn't too few days`() {
        fun always(days: Int, alone: Int, by: Estimate? = null) = Found(Answer.UNKNOWN, by, days, alone, emptyList()).nearlyAlways
        assertTrue(always(days = 0, alone = 9))
        assertTrue(always(days = 3, alone = 2), "it was there on five days, and two of them have nothing to be held against")
        assertFalse(always(days = 3, alone = 1), "four days are too few, whatever the others are")
        assertFalse(always(days = 9, alone = 9, by = by(1.0)), "it was held against others")
    }

    // ------------------------------------------------------------------ When somebody is at a place

    private fun hours(vararg stays: Moment) = MoversState.usualHours(stays.toList(), zone)

    @Test
    fun `the hours of a place are those of most days, to the quarter`() {
        val work = hours(moment("08:32", 9 * 60 + 25), moment("08:41", 9 * 60 + 20, 1), moment("08:36", 9 * 60 + 31, 2), moment("14:00", 30, 3), moment("08:38", 9 * 60 + 28, 4))
        assertEquals(8 * 60 + 45 to 18 * 60 + 15, work, "one afternoon alone changes nothing")
    }

    @Test
    fun `around midnight the hours of a place aren't those of noon`() {
        val nights = hours(moment("23:40", 7 * 60, 1), moment("00:20", 7 * 60), moment("00:05", 7 * 60, 2), moment("23:50", 7 * 60, 3), moment("00:10", 7 * 60, 4))
        assertEquals(24 * 60 to 31 * 60, nights, "from midnight to seven")
    }

    @Test
    fun `a short stop still has a beginning and an end`() = assertEquals(12 * 60 to 12 * 60 + 15, hours(moment("12:03", 4)))

    // ------------------------------------------------------------------ Numbers

    @Test
    fun `a difference has its sign`() = assertEquals(listOf("+8", "−3", "0"), listOf(8, -3, 0).map(::signed))

    @Test
    fun `where a difference should be never holds zero once there is one to tell`() {
        assertEquals(1 to 7, Estimate(3.6, 0.3, 6.9, 10).ends(told = true))
        assertEquals(-7 to -1, Estimate(-3.6, -6.9, -0.3, 10).ends(told = true))
        assertEquals(0 to 7, Estimate(3.6, 0.3, 6.9, 10).ends(told = false), "and is told as it is while there is none")
        assertEquals(3 to 9, Estimate(6.0, 2.8, 9.2, 10).ends(told = true))
    }

    // ------------------------------------------------------------------ Scales and the chart

    @Test
    fun `a scale holds all it is for, zero with it, and has no more than five marks`() {
        for (all in listOf(listOf(by(6.0)), listOf(by(-6.0)), listOf(by(11.0), by(-7.0)), listOf(by(19.0), by(-19.0)), listOf(by(48.0)), listOf(by(-48.0)), listOf(by(0.2)), emptyList())) {
            val beats = Beats.of(all)
            assertTrue(0 in beats.marks, "zero is missing in ${beats.marks} for $all")
            assertTrue(beats.marks.size in 2..5, "${beats.marks} for $all")
            assertTrue(all.all { it.value in beats.marks.first().toDouble()..beats.marks.last().toDouble() }, "${beats.marks} for $all")
            assertEquals(1, beats.marks.zipWithNext { a, b -> b - a }.toSet().size, "${beats.marks} aren't as far apart")
        }
    }

    @Test
    fun `where a value stands is as far along as the marks say`() {
        val beats = Beats.of(listOf(by(8.0), by(-3.0)))
        assertEquals(listOf(-5, 0, 5, 10), beats.marks)
        assertEquals(listOf(0f, 1 / 3f, 2 / 3f, 1f), listOf(-5.0, 0.0, 5.0, 10.0).map(beats::at))
        assertEquals(listOf(0f, 1f), listOf(-40.0, 40.0).map(beats::at), "beyond the ends it stays at them")
    }

    @Test
    fun `what hardly anything is known of leaves the others their room`() {
        assertEquals(listOf(-20, -10, 0, 10, 20), Beats.of(listOf(by(5.0), by(1.0, margin = 45.0))).marks)
        assertEquals(listOf(-5, 0, 5), Beats.of(listOf(by(0.4, margin = 0.6)), least = 5).marks, "and next to nothing isn't drawn as a mountain")
    }

    @Test
    fun `the parts of a chart are as many runs as there are gaps between them, and one more`() {
        val (a, b, c) = listOf(by(1.0), by(2.0), by(3.0))
        assertEquals(listOf(listOf(1 to a, 2 to b), listOf(4 to c)), listOf(null, a, b, null, c, null).runs())
        assertEquals(emptyList<Any>(), listOf<Estimate?>(null, null).runs())
    }

    @Test
    fun `a chart takes something in the middle and one part more`() {
        val (none, some) = List<Estimate?>(4) { null } to listOf(null, by(1.0), null, null)
        assertTrue(Course(some, listOf(by(5.0)), none, 15).drawn)
        assertTrue(Course(none, listOf(by(5.0), by(6.0)), none, 30).drawn)
        assertFalse(Course(none, listOf(by(5.0)), none, 15).drawn, "one part alone goes nowhere")
        assertFalse(Course(some, listOf(null), some, 15).drawn, "nothing leads from before to after")
    }
}
