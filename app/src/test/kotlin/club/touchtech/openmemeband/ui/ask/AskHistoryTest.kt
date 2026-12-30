package club.touchtech.openmemeband.ui.ask

import android.content.Context
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putWorkout
import club.touchtech.openmemeband.protocol.ask.Answers
import club.touchtech.openmemeband.protocol.ask.QuestionReader
import club.touchtech.openmemeband.protocol.ask.Sports
import club.touchtech.openmemeband.protocol.ask.Understood
import club.touchtech.openmemeband.ui.overview.HealthFacts
import club.touchtech.openmemeband.ui.overview.MadeLife
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The history on the phone as the questions read it: the same figures as the overview, for any stretch of time. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class AskHistoryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val zone get() = ZoneId.systemDefault()
    private val today get() = LocalDate.now(zone)
    private lateinit var store: HealthStore
    private val life get() = MadeLife(store)

    @Before
    fun open() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        context.deleteDatabase("health.db")
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    private fun history() = AskHistory(context, store, null, 190, DailyGoal.DEFAULTS, today, zone)

    private fun ran(back: Long, sport: Int, seconds: Int, metres: Int?) = life.at(back, "07:00").let {
        store.putWorkout(
            HealthStore.Workout(it, it + seconds, life.offset(it), sport, sport, seconds, metres, 300, 140, 165, null, null, null, null, 25, null, 60, null),
            "w$it",
        )
    }

    @Test
    fun `an empty phone has nothing, and every question still gets an answer`() {
        val history = history()
        assertEquals(null, history.begun)
        askAll(history)
    }

    @Test
    fun `each number of the overview is the same when a question asks for it`() {
        life.whole()
        store.notifyChanged()
        val facts = HealthFacts.read(context, store, null, 190, today, zone)
        val history = history()
        val since = today.toEpochDay() - 55
        assertTrue(facts.known.size > 10)
        facts.known.forEach { known ->
            val expected = known.days.filter { it.day >= since }.associate { it.day to it.value }
            val found = history.days(known.kind.key, known.source, since, today.toEpochDay()).associate { it.day to it.value }
            assertEquals("${known.kind.key} of ${known.source}", expected, found)
        }
    }

    @Test
    fun `a nap is told in minutes, on a day with a night and on one with nothing else`() {
        life.night(1)
        fun nap(back: Long, minutes: Int) = life.at(back, "14:00").let { store.putSleep(HealthStore.Sleep(it, it + minutes * 60L, life.offset(it), null, null, null, null, null, null, null, true), emptyList(), "nap$back") }
        nap(1, 30)
        nap(3, 50)
        val now = today.toEpochDay()
        assertEquals(mapOf(now - 3 to 50.0, now - 1 to 30.0), history().days("naps", null, now - 7, now).associate { it.day to it.value })
    }

    @Test
    fun `it reaches as far back as there is anything, and tells what the overview does not`() {
        for (back in 0L..200) life.night(back)
        for (back in 1L..10) life.worn(back)
        ran(150, 1, 1_800, 5_000)
        ran(3, 3, 1_500, 4_000)
        ran(2, 6, 3_600, 20_000)
        val history = history()
        val now = today.toEpochDay()
        assertEquals("the first night began the evening before", now - 201, history.begun)
        assertEquals(201, history.days("sleep", null, null, now).size)
        assertEquals(setOf(7 * 60.0), history.days("wake", null, null, now).map { it.value }.toSet())
        assertEquals(10, history.days("hr_max", null, now - 10, now - 1).size)
        assertTrue(history.sources("light").single().days > 150)

        val (long, treadmill, ride) = history.workouts
        assertTrue(long.isOf(Sports.RUN) && treadmill.isOf(Sports.RUN) && treadmill.isOf(Sports.TREADMILL) && ride.isOf(Sports.RIDE))
        assertTrue(!ride.isOf(Sports.RUN) && !ride.onFoot && long.onFoot)
        assertEquals(360.0, long.pace!!, 0.0)
        assertEquals("a ride's pace comes from its time and distance", 180.0, ride.pace!!, 0.0)
        askAll(history)
    }

    /** Every example the reader is tested with, asked of this phone: none may throw, whatever is missing. */
    private fun askAll(history: AskHistory) {
        val answers = Answers(history)
        var asked = 0
        for ((file, language) in listOf("pt" to QuestionReader.PORTUGUESE, "en" to QuestionReader.ENGLISH)) {
            val reader = QuestionReader(language).knowing(history.names)
            var before: Understood.Asked? = null
            File("../protocol/src/test/resources/ask/$file.txt").readLines().map { it.substringBefore("=>").trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { text ->
                val read = reader.read(text, history.now, before) as? Understood.Asked ?: return@forEach
                read.questions.forEach {
                    try {
                        answers.of(it)
                    } catch (e: Exception) {
                        throw AssertionError("asking \"$text\"", e)
                    }
                    asked++
                }
                before = read
            }
        }
        assertTrue("$asked asked", asked > 1_000)
    }
}
