package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.RestTimes.Choice
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Exercise
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RestTimesTest {
    /** The choices made one after the other: the exercise, whether it was after a warm-up, and the seconds. */
    private fun chosen(vararg choices: Triple<String, Boolean, Int>) =
        choices.fold(emptyList<Choice>()) { all, (exercise, warmUp, seconds) -> RestTimes.chosen(all, exercise, warmUp, seconds) }

    @Test
    fun `it is a minute and a half until one is chosen`() {
        assertEquals(90, RestTimes.after(emptyList(), "Supino", warmUp = false))
        assertEquals(90, RestTimes.after(emptyList(), "Supino", warmUp = true))
    }

    @Test
    fun `each exercise keeps its own, and one without takes the last chosen`() {
        val choices = chosen(Triple("Supino", false, 180), Triple("Rosca ", false, 60))
        assertEquals(180, RestTimes.after(choices, " supino", warmUp = false), "whatever the case and the spaces")
        assertEquals(60, RestTimes.after(choices, "Rosca", warmUp = false))
        assertEquals(60, RestTimes.after(choices, "Remada", warmUp = false))
        val again = RestTimes.chosen(choices, "supino", warmUp = false, seconds = 120)
        assertEquals(120, RestTimes.after(again, "Supino", warmUp = false))
        assertEquals(120, RestTimes.after(again, "Remada", warmUp = false), "chosen again it is the last one")
        assertEquals(2, again.size, "one for each")
    }

    @Test
    fun `after a warm-up it is another one, and that of the other sets until it is chosen`() {
        val choices = chosen(Triple("Supino", false, 180), Triple("Rosca", false, 120))
        assertEquals(180, RestTimes.after(choices, "Supino", warmUp = true))
        val warm = RestTimes.chosen(choices, "Supino", warmUp = true, seconds = 60)
        assertEquals(60, RestTimes.after(warm, "Supino", warmUp = true))
        assertEquals(180, RestTimes.after(warm, "Supino", warmUp = false), "a warm-up says nothing of the others")
        assertEquals(60, RestTimes.after(warm, "Rosca", warmUp = true), "the last chosen after a warm-up")
        assertEquals(120, RestTimes.after(warm, "Remada", warmUp = false))
    }

    private fun session(day: Int, vararg exercises: Pair<String, List<Entry>>) =
        Session("${day * 86_400L}", day * 86_400L, exercises.map { (name, sets) -> Exercise(name, sets) })

    private val before = session(
        1,
        "Supino" to listOf(Entry(10, 20.0, 86_460, warmUp = true), Entry(8, 60.0, 86_520), Entry(6, 62.5, 86_700)),
        "Rosca" to listOf(Entry(12, 14.0, 86_900)),
    )
    private val start = 3 * 86_400L

    private fun next(vararg exercises: Pair<String, List<Entry>>, at: Long = start + 60 * exercises.sumOf { it.second.size }, log: List<Session> = listOf(before)) =
        RestTimes.next(log + session(3, *exercises), start, at)?.let { (exercise, set) -> "$exercise ${set.reps}x${set.kg}${if (set.warmUp) " warm-up" else ""}" }

    @Test
    fun `nobody rests after a set written down once the session was over`() {
        val over = StrengthLog.addLater(session(3, "Supino" to listOf(Entry(8, 60.0, start + 60))), "Supino", Entry(8, 60.0, start + 9000))
        assertNull(RestTimes.last(over))
        assertNull(RestTimes.next(listOf(before, over), start, over.end))
        val again = StrengthLog.add(over, "Rosca", Entry(12, 14.0, start + 9000))
        assertEquals("Rosca", RestTimes.last(again)?.exercise, "until another one is done")
    }

    @Test
    fun `nobody rests once they said that they are done`() {
        val session = session(3, "Supino" to listOf(Entry(8, 60.0, start + 60)))
        assertEquals("Supino", RestTimes.last(session)?.exercise)
        val done = StrengthLog.finish(session, start + 80)
        assertNull(RestTimes.last(done))
        assertNull(RestTimes.next(listOf(before, done), session.start, start + 60))
    }

    @Test
    fun `the rest under way is the one after the last set written down, of whichever exercise`() {
        fun last(vararg exercises: Pair<String, List<Entry>>) = RestTimes.last(session(3, *exercises))?.let { (exercise, set) -> "$exercise ${set.reps}" }
        val curl = Entry(12, 14.0, start + 180)
        assertEquals("Rosca 12", last("Supino" to listOf(Entry(8, 60.0, start + 60)), "Rosca" to listOf(curl)))
        assertEquals("Supino 6", last("Supino" to listOf(Entry(8, 60.0, start + 60), Entry(6, 60.0, start + 240)), "Rosca" to listOf(curl)), "back to the first")
        assertEquals("Supino 6", last("Supino" to listOf(Entry(8, 60.0, start + 60), Entry(6, 60.0, start + 60))), "two of one second, as the wrist may say them")
        assertNull(last(), "nothing is written down")
    }

    @Test
    fun `what comes after a rest is the next set of the last time`() {
        val warm = Entry(10, 20.0, start + 60, warmUp = true)
        assertEquals("Supino 8x60.0", next("Supino" to listOf(warm)))
        assertEquals("Supino 6x62.5", next("Supino" to listOf(warm, Entry(8, 60.0, start + 120))))
        assertEquals("Rosca 12x14.0", next("Supino" to listOf(warm, Entry(8, 60.0, start + 120), Entry(6, 62.5, start + 180))))
    }

    @Test
    fun `with nothing left of the last time, or none, it is another one like the last`() {
        val all = arrayOf("Supino" to listOf(Entry(10, 20.0, start + 60, warmUp = true), Entry(8, 60.0, start + 120), Entry(6, 62.5, start + 180)), "Rosca" to listOf(Entry(11, 15.0, start + 240)))
        assertEquals("Rosca 11x15.0", next(*all))
        assertEquals("Prancha 40xnull", next("Prancha" to listOf(Entry(40, null, start + 60)), log = emptyList()))
    }

    @Test
    fun `nothing comes after a rest that is over by another set, or whose set is gone`() {
        val sets = "Supino" to listOf(Entry(8, 60.0, start + 60), Entry(8, 60.0, start + 120))
        assertEquals("Rosca 12x14.0", next(sets, at = start + 120))
        assertNull(next(sets, at = start + 60), "another set came since")
        assertNull(next(sets, at = start + 180), "it was taken out")
        assertNull(next(), "nothing is written down")
        assertNull(RestTimes.next(listOf(before), start, start + 60), "the session is gone")
    }

    @Test
    fun `the session may be known by another start than the one it has by now`() {
        val page = start + 30
        val session = session(3, "Supino" to listOf(Entry(8, 60.0, start + 60))).copy(starts = listOf(page))
        assertEquals("Supino", RestTimes.next(listOf(before, session), page, start + 60)?.exercise)
    }
}
