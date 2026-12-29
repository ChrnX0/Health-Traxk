package club.touchtech.openmemeband.health

import android.content.Context
import android.database.sqlite.SQLiteDatabaseCorruptException
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** What becomes of the app when somebody reads a damaged page of the history. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class BackAfterDamageTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val handler = Thread.getDefaultUncaughtExceptionHandler()

    /** What ended the app. */
    private val ends = CopyOnWriteArrayList<Throwable>()
    private var inFront = true
    private var startedOver = 0
    private lateinit var store: HealthStore

    @Before
    fun open() {
        // What a test before this one damaged is long past, though the clock starts anew with each.
        ShadowSystemClock.advanceBy(Duration.ofHours(++tests))
        Thread.setDefaultUncaughtExceptionHandler { _, error -> ends += error }
        BackAfterDamage.install(context, inFront = { inFront }, startOver = { startedOver++ })
        store = HealthStore(context)
        store.putMinutes(0, List(3_000) { MinuteSample(1_790_000_100L + it * 60, steps = 7) })
    }

    @After
    fun close() {
        store.close()
        Thread.setDefaultUncaughtExceptionHandler(handler)
    }

    private fun damage() = LaidOut(store).run { damage(rows("minutes").keys.elementAt(2)) }

    /** A part of the app does [work], and nobody there expects an error. */
    private fun inTheApp(work: () -> Unit) = Thread(work).apply { start() }.join()

    private fun read() = inTheApp { store.readableDatabase.rawQuery("SELECT sum(steps) FROM minutes", null).use { it.moveToFirst() } }

    @Test
    fun `it opens again by itself, but not twice in a row`() {
        damage()
        read()
        assertEquals(listOf(SQLiteDatabaseCorruptException::class), ends.map { it::class })
        assertEquals(1, startedOver)
        read()
        assertEquals("it is mended", 1, ends.size)
        damage()
        read()
        assertEquals("another page so soon", listOf(2, 1), listOf(ends.size, startedOver))
    }

    @Test
    fun `when two fall at once it is still open again before it ends`() {
        val order = CopyOnWriteArrayList<String>()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> order += "ends: ${error.message}" }
        lateinit var second: Thread
        BackAfterDamage.install(context, inFront = { true }, startOver = {
            second = Thread { error("the second") }.apply { start() }
            while (second.isAlive && second.state != Thread.State.BLOCKED) Thread.sleep(1)
            order += "opens again"
        })
        damage()
        inTheApp {
            runCatching { store.readableDatabase.rawQuery("SELECT sum(steps) FROM minutes", null).use { it.moveToFirst() } }
            error("the first")
        }
        second.join()
        assertEquals(listOf("opens again", "ends: the first", "ends: the second"), order)
    }

    @Test
    fun `with nobody in front of it, it ends as any other app`() {
        inFront = false
        damage()
        read()
        assertEquals(listOf(1, 0), listOf(ends.size, startedOver))
    }

    @Test
    fun `for any other error too`() {
        inTheApp { error("something else") }
        assertEquals(listOf(1, 0), listOf(ends.size, startedOver))
        // Nor for one that comes long after the damage.
        damage()
        assertTrue(runCatching { store.readableDatabase.rawQuery("SELECT sum(steps) FROM minutes", null).use { it.moveToFirst() } }.isFailure)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
        inTheApp { error("something else") }
        assertEquals(listOf(2, 0), listOf(ends.size, startedOver))
    }

    private companion object {
        var tests = 0L
    }
}
