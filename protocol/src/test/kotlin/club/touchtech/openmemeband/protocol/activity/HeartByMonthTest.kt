package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.WorkoutStory.Effort
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.random.asJavaRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeartByMonthTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val today = LocalDate.of(2026, 12, 20)

    private fun run(month: Int, day: Int, bpm: Int?, pace: Int? = 360, minutes: Int = 30, year: Int = 2026) =
        Effort(LocalDate.of(year, month, day).atTime(23, 30).atZone(zone).toEpochSecond(), 1, minutes * 60, 5_000, pace, bpm, null)

    /** Runs of one month on its first days, all at the pace that they are held at. */
    private fun month(month: Int, vararg bpm: Int) = bpm.mapIndexed { i, it -> run(month, i + 1, it) }

    private fun of(runs: List<Effort>, resting: Int? = 54) = HeartByMonth.of(runs, resting, today, zone, count = 12)

    @Test
    fun `every run is carried to the middle pace of them all`() {
        // Standing is 54 + 26 = 80. 70 beats above it at 6:00 a km are 84 at 5:00 and 60 at 7:00.
        val found = assertNotNull(of(listOf(run(12, 3, 164, pace = 300), run(12, 1, 150, pace = 360), run(12, 2, 140, pace = 420))))
        assertEquals(360, found.paceS)
        assertEquals(listOf(150, 150, 150), found.months.last().runs.map { it.bpm })
        assertEquals(listOf(1, 2, 3).map { run(12, it, 0).start }, found.months.last().runs.map { it.start }, "oldest first")
    }

    @Test
    fun `the pace is told in tens of seconds`() {
        assertEquals(360, of(listOf(run(12, 1, 150, pace = 356)))?.paceS)
        assertEquals(350, of(listOf(run(12, 1, 150, pace = 354)))?.paceS)
    }

    @Test
    fun `the months come oldest first, also those without runs, and nothing older counts`() {
        val old = run(12, 31, 190, pace = 400, year = 2025)
        val found = assertNotNull(of(listOf(old, run(1, 1, 150), run(12, 20, 144))))
        assertEquals((1..12).map { YearMonth.of(2026, it) }, found.months.map { it.month })
        assertEquals(listOf(1, 12), found.months.filter { it.runs.isNotEmpty() }.map { it.month.monthValue })
        assertEquals(360, found.paceS)
    }

    @Test
    fun `runs after the last month don't move the pace`() {
        val found = assertNotNull(of(listOf(run(12, 1, 150), run(1, 1, 190, pace = 420, year = 2027), run(1, 2, 190, pace = 420, year = 2027))))
        assertEquals(360, found.paceS)
        assertEquals(listOf(150), found.months.flatMap { it.runs }.map { it.bpm })
    }

    @Test
    fun `a month has a mean from four runs on`() {
        val found = assertNotNull(of(month(11, 150, 151, 152) + month(12, 140, 141, 143, 146)))
        assertNull(found.months[10].bpm)
        assertEquals(143, found.months[11].bpm, "142.5")
        assertNull(found.change, "there's nothing to hold it against")
    }

    @Test
    fun `short runs, those far from the pace and those without a heart rate stay out`() {
        val far = listOf(run(12, 5, 170, pace = 280), run(12, 6, 120, pace = 440))
        val nothing = listOf(run(12, 7, null), run(12, 8, 80), run(12, 9, 150, pace = null), run(12, 10, 175, minutes = 14))
        val found = assertNotNull(of(month(12, 150, 150, 150, 150) + far + nothing + run(12, 11, 150, minutes = 15)))
        assertEquals(List(5) { 150 }, found.months.last().runs.map { it.bpm })
    }

    @Test
    fun `without a resting heart rate or a run to show there's nothing`() {
        assertNull(of(month(12, 150, 150, 150, 150), resting = null))
        assertNull(of(emptyList()))
        assertNull(of(listOf(run(12, 1, 160, pace = 240), run(12, 2, 130, pace = 480))), "the middle one of these is nobody's pace")
    }

    @Test
    fun `the last month is held against the one nearest to three months before`() {
        fun from(vararg months: Int) = assertNotNull(assertNotNull(of(months.flatMap { month(it, 150, 151, 149, 150) })).change).let { it.from.monthValue to it.to.monthValue }
        assertEquals(9 to 12, from(7, 8, 9, 10, 11, 12))
        assertEquals(11 to 12, from(11, 12))
        assertEquals(2 to 12, from(1, 2, 12))
        assertEquals(8 to 12, from(8, 10, 12), "of two as near, the older")
        assertEquals(5 to 8, from(5, 6, 7, 8), "nothing in the last months")
    }

    @Test
    fun `three beats less are a change where one run is like another`() {
        fun beats(last: Int) = assertNotNull(of(month(9, 150, 150, 150, 150) + month(12, last, last, last, last))).change!!.let { it.beats to it.differs }
        assertEquals(-2 to false, beats(148))
        assertEquals(-3 to true, beats(147))
        assertEquals(2 to false, beats(152))
        assertEquals(3 to true, beats(153))
    }

    @Test
    fun `the more the runs of a month differ, the more it takes`() {
        fun differs(vararg first: Int) = assertNotNull(of(month(9, *first) + first.mapIndexed { i, it -> run(12, i + 1, it - 6) })).change!!.also { assertEquals(-6, it.beats) }.differs
        assertEquals(true, differs(150, 152, 148, 150))
        assertEquals(false, differs(140, 160, 145, 155))
        assertEquals(true, differs(*IntArray(28) { listOf(140, 160, 145, 155)[it % 4] }), "with this many runs it's no longer chance")
    }

    @Test
    fun `other months tell how much one run differs from another too`() {
        val steady = month(9, 150, 150, 150, 150) + month(12, 146, 146, 146, 146)
        assertEquals(true, of(steady)?.change?.differs)
        assertEquals(false, of(steady + month(10, 135, 165, 135, 165) + month(11, 135, 165, 135, 165))?.change?.differs)
    }

    @Test
    fun `one who gets no fitter is seldom told of a change, and eight beats in three months are mostly found`() {
        val random = Random(2014)
        val java = random.asJavaRandom()
        fun told(fall: Int): Int = (1..1_000).count {
            val spread = random.nextDouble(3.0, 5.0)
            val runs = listOf(9, 10, 11, 12).flatMap { m -> List(8) { d -> run(m, d + 1, (150 - fall * (m - 9) / 3.0 + java.nextGaussian() * spread).roundToInt()) } }
            assertNotNull(of(runs)).change!!.differs
        }
        assertTrue(told(fall = 0) <= 60, "with no change: ${told(0)} in 1,000")
        assertTrue(told(fall = 8) >= 850, "with 8 beats less: ${told(8)} in 1,000")
    }
}
