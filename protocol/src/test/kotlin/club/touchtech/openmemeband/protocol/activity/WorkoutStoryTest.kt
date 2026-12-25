package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.WorkoutStory.Effort
import club.touchtech.openmemeband.protocol.activity.WorkoutStory.Kind
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkoutStoryTest {
    private fun run(day: Int, pace: Int? = 360, hr: Int? = 150, drop: Int? = 25, metres: Int? = 5000, sport: Int = 1, from: Int = 160) =
        Effort(day * 86_400L, sport, 1800, metres, pace, hr, drop?.let { PulseDrop(it, from, inRests = false) })

    private val history = (1..6).map { run(it) }
    private fun kind(w: Effort) = WorkoutStory.of(w, history).kind

    @Test
    fun `the heart settling faster comes first`() {
        val story = WorkoutStory.of(run(9, pace = 330, drop = 33), history)
        assertEquals(Kind.RECOVERED_FASTER, story.kind)
        assertEquals(33 to 25, story.value to story.usual)
        assertEquals(6, story.others)
        assertEquals(Kind.RECOVERED_SLOWER, kind(run(9, drop = 18)))
        // Six beats away from 25 is as much as the measure itself varies.
        assertEquals(Kind.USUAL, kind(run(9, drop = 31)))
        // From a much higher heart rate it is another fall.
        assertEquals(Kind.USUAL, kind(run(9, drop = 33, from = 175)))
    }

    @Test
    fun `pace and heart are read together`() {
        assertEquals(Kind.FASTER_SAME_HEART, kind(run(9, pace = 340)))
        assertEquals(Kind.SLOWER_SAME_HEART, kind(run(9, pace = 380)))
        assertEquals(Kind.CALMER_SAME_PACE, kind(run(9, hr = 142)))
        assertEquals(Kind.HARDER_SAME_PACE, kind(run(9, hr = 158)))
        // Faster with a higher heart rate is only a harder run, not a better one.
        assertEquals(Kind.HEART_HIGHER, kind(run(9, pace = 330, hr = 162)))
        assertEquals(Kind.USUAL, kind(run(9)))
    }

    @Test
    fun `the heart rate of a run is held against what its pace asks for`() {
        // Standing is 54 + 26 = 80, so 6:00 a km at 150 is 156 at 5:30 and 145 at 6:30.
        val runs = history.map { it.copy(resting = 54) }
        fun story(pace: Int, hr: Int) = WorkoutStory.of(run(9, pace, hr).copy(resting = 54), runs)
        fun told(pace: Int, hr: Int) = story(pace, hr).let { Triple(it.kind, it.value, it.usual) }
        assertEquals(Triple(Kind.CALMER_FOR_PACE, 150, 156), told(330, 150))
        assertEquals(Triple(Kind.HARDER_FOR_PACE, 162, 156), told(330, 162))
        assertEquals(Triple(Kind.FASTER_HEART_FOLLOWS, 330, 360), told(330, 157))
        assertEquals(Triple(Kind.SLOWER_HEART_FOLLOWS, 390, 360), told(390, 144))
        assertEquals(Triple(Kind.HARDER_FOR_PACE, 151, 145), told(390, 151))
        // At the pace of always the words are the ones of always.
        assertEquals(Triple(Kind.CALMER_SAME_PACE, 143, 151), told(355, 143))
        assertEquals(Triple(Kind.HARDER_SAME_PACE, 157, 149), told(365, 157))
        // As many beats, and only a little faster.
        assertEquals(Triple(Kind.FASTER_SAME_HEART, 345, 360), told(345, 150))
        assertEquals(Triple(Kind.USUAL, 150, 150), told(360, 150))
        assertEquals(6, story(330, 150).others)
    }

    @Test
    fun `where the pace doesn't tell what heart rate to expect, both are only told`() {
        assertEquals(Kind.FASTER_SAME_HEART, kind(run(9, pace = 330, hr = 150)))
        assertEquals(Kind.HEART_HIGHER, kind(run(9, pace = 330, hr = 157)))
    }

    @Test
    fun `only earlier workouts like it count`() {
        assertEquals(Kind.TOO_FEW, WorkoutStory.of(run(3), history).kind)
        assertEquals(Kind.TOO_FEW, WorkoutStory.of(run(9, metres = 12_000), history).kind)
        assertEquals(Kind.TOO_FEW, WorkoutStory.of(run(9, sport = 2), history).kind)
        assertEquals(10, WorkoutStory.alike(run(40), (1..30).map { run(it) }).size)
    }

    @Test
    fun `a workout ribbon has its own scale and breaks where nothing was read`() {
        val efforts = (0 until 2700 step 10).filter { it !in 1000 until 1500 }.map { DayRibbon.Effort(1000L + it, 120 + it / 60, null) }
        val day = DayRibbon.workout(LocalDate.of(2026, 12, 1), 1000, 3700, efforts, usualHr = 140)
        assertEquals(30, day.step)
        assertEquals(90, day.slots.size)
        assertTrue(day.slots.first().pulse!! < 0 && day.slots.last().pulse!! > 0)
        assertFalse(day.slots[40].read)
        // Minute readings make slots of a minute, not every other one empty.
        val sparse = DayRibbon.workout(LocalDate.of(2026, 12, 1), 0, 1200, (0 until 20).map { DayRibbon.Effort(it * 60L, 120, null) }, null)
        assertTrue(sparse.slots.all { it.read })
        assertNull(DayRibbon.workout(LocalDate.of(2026, 12, 1), 0, 600, emptyList(), null).readUntil)
    }

    @Test
    fun `one night is cut out of the day`() {
        val slots = (0L until 10).map { DayRibbon.Slot(it * 600, null, 0.0, null, 0, true) }
        val cut = DayRibbon.Day(LocalDate.of(2026, 12, 1), 0, 6000, slots, emptyList()).between(1200, 3000)
        assertEquals(listOf(1200L, 1800L, 2400L), cut.slots.map { it.start })
        assertEquals(1200L to 3000L, cut.start to cut.end)
    }
}
