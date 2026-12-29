package club.touchtech.openmemeband.health

import android.content.Context
import android.database.sqlite.SQLiteFullException
import club.touchtech.openmemeband.protocol.activity.FeltEffort.Answer
import club.touchtech.openmemeband.protocol.activity.FeltEffort.Given
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.ui.putStrength
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The number that the person gives to each workout. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class FeltEffortStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val file get() = File(context.filesDir, "felt_effort.json")
    private val given get() = FeltEffortStore.given(context)
    private val answers get() = FeltEffortStore.answers(context)

    private val run = Span(1_000, 4_600)
    private val ride = Span(9_000, 12_600)

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    @Test
    fun `a workout has one number, which can be changed and taken back`() {
        FeltEffortStore.rate(context, run, 7, now = 5_000)
        FeltEffortStore.rate(context, ride, 0, now = 13_000)
        FeltEffortStore.rate(context, run, 8, now = 14_000)
        assertEquals("rest is an answer too", setOf(Given(run, 8), Given(ride, 0)), given.toSet())
        FeltEffortStore.rate(context, run, null, now = 15_000)
        assertEquals(listOf(Given(ride, 0)), given)
    }

    @Test
    fun `a workout left without a number keeps that as the answer, for nobody to ask again`() {
        FeltEffortStore.rate(context, run, 7, now = 5_000)
        FeltEffortStore.rate(context, run, null, now = 6_000)
        FeltEffortStore.rate(context, ride, null, now = 13_000)
        assertEquals(emptyList<Given>(), given)
        assertEquals(listOf(Answer(run, null, 6_000), Answer(ride, null, 13_000)), answers)
        FeltEffortStore.rate(context, ride, 4, now = 14_000)
        assertEquals(listOf(Answer(run, null, 6_000), Answer(ride, 4, 14_000)), answers)
    }

    @Test
    fun `a workout that is gone leaves no answer behind`() {
        FeltEffortStore.rate(context, run, 7, now = 5_000)
        FeltEffortStore.rate(context, ride, null, now = 13_000)
        FeltEffortStore.forget(context, Span(1_012, 4_580))
        assertEquals("the band's record of the same session", listOf(Answer(ride, null, 13_000)), answers)
        FeltEffortStore.forget(context, ride)
        assertEquals(emptyList<Answer>(), answers)
        val before = FeltEffortStore.changes.value
        FeltEffortStore.forget(context, run)
        assertEquals("no page has to read again", before, FeltEffortStore.changes.value)
    }

    @Test
    fun `a new number takes the place of the one given before the band's own record came`() {
        FeltEffortStore.rate(context, run, 7, now = 5_000)
        val own = Span(1_012, 4_580)
        FeltEffortStore.rate(context, own, 6, now = 6_000)
        assertEquals(listOf(Given(own, 6)), given)
        FeltEffortStore.rate(context, run, null, now = 7_000)
        assertEquals(emptyList<Given>(), given)
    }

    @Test
    fun `it is kept with when it was given`() {
        FeltEffortStore.rate(context, run, 7, now = 5_000)
        val kept = JSONObject(file.readText()).getJSONArray("ratings").getJSONObject(0)
        assertEquals(listOf(1_000L, 4_600L, 7L, 5_000L), listOf("start", "end", "rating", "at").map { kept.getLong(it) })
    }

    @Test
    fun `what isn't on the scale, or is of no workout, is left out`() {
        val wrong = listOf(
            """{"start":1000,"end":4600,"rating":11}""", """{"start":1000,"end":4600,"rating":-1}""", """{"start":0,"end":4600,"rating":5}""", """{"end":4600,"rating":5}""",
            """{"start":1000,"end":4600}""", """{"start":1000,"rating":5}""", """{"start":"x","end":4600,"rating":5}""", """{"start":1000,"end":4600,"rating":"x"}""", "7", "null",
        )
        file.writeText("""{"ratings":[${wrong.joinToString(",")},{"start":9000,"end":12600,"rating":10,"at":1}]}""")
        assertEquals(listOf(Given(ride, 10)), given)
        assertEquals("only the one without any number is an answer", listOf(Answer(run, null, 0), Answer(ride, 10, 1)), answers)
        file.writeText("not it")
        assertEquals(emptyList<Given>(), given)
    }

    @Test
    fun `what a newer version wrote beside a number stays`() {
        file.writeText("""{"ratings":[{"start":1000,"end":4600,"rating":6,"at":1,"mood":"good"}],"asked":[9]}""")
        FeltEffortStore.rate(context, ride, 3, now = 13_000)
        val root = JSONObject(file.readText())
        assertEquals("good", root.getJSONArray("ratings").getJSONObject(0).getString("mood"))
        assertEquals(9, root.getJSONArray("asked").getInt(0))
        assertEquals(setOf(Given(run, 6), Given(ride, 3)), given.toSet())
    }

    @Test
    fun `erasing the workouts of a time takes their numbers too`() {
        val now = System.currentTimeMillis() / 1000
        val (old, recent) = listOf(100, 3).map { days -> (now - days * 86_400L).let { Span(it, it + 3_600) } }
        FeltEffortStore.rate(context, old, 5)
        for (rating in listOf(7, null)) {
            FeltEffortStore.rate(context, recent, rating)
            val store = HealthStore(context)
            try {
                LocalRecords(context, store).delete(RecordKind.WORKOUTS, RecordTime.LAST_30D)
            } finally {
                store.close()
            }
            assertEquals("when a workout was, and how it felt, is a trace of it", listOf(old), answers.map { it.workout })
        }
    }

    @Test
    fun `a number stays with a workout that a full phone couldn't erase`() {
        val store = HealthStore(context)
        val workout = (System.currentTimeMillis() / 1000 - 86_400).let { Span(it, it + 3_600) }
        store.putStrength(workout.start, 3_600)
        FeltEffortStore.rate(context, workout, 7)
        FullHistory(store).fill()
        try {
            assertThrows(SQLiteFullException::class.java) { LocalRecords(context, store).delete(RecordKind.WORKOUTS, RecordTime.LAST_30D) }
            assertEquals(1, store.workouts().size)
            assertEquals(listOf(workout), answers.map { it.workout })
        } finally {
            store.close()
        }
    }
}
