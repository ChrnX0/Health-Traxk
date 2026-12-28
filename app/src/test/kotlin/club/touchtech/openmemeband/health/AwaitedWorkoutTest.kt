package club.touchtech.openmemeband.health

import android.content.Context
import android.os.SystemClock
import club.touchtech.openmemeband.data.FakeBandLink
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** The record of a workout that the wrist has ended, until it is here. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class AwaitedWorkoutTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()
    private lateinit var store: HealthStore

    /** When the band was asked for its files, in seconds since the class under test was made. */
    private val asked = mutableListOf<Int>()

    @Before
    fun prepare() {
        context.getSharedPreferences("last_live_workout", Context.MODE_PRIVATE).edit().clear().commit()
        context.deleteDatabase("health.db")
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    private fun TestScope.awaited(): AwaitedWorkout {
        val began = SystemClock.elapsedRealtime()
        return AwaitedWorkout(context, link, backgroundScope, store, StandardTestDispatcher(testScheduler)) { asked += ((SystemClock.elapsedRealtime() - began) / 1000).toInt() }
    }

    /** Moves the coroutines and the phone's clock together. What was begun just before begins before any time goes by. */
    private fun TestScope.pass(seconds: Int) {
        runCurrent()
        repeat(seconds) {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            advanceTimeBy(1_000)
            runCurrent()
        }
    }

    /** One of strength, of 97 minutes, whose start and end were heard. */
    private fun ended(sport: Int? = STRENGTH, fromStart: Boolean = true, seconds: Int? = 5_822, lostAt: Long? = null, sure: Boolean = true) =
        PhoneGps.Ended(sport, SINCE, fromStart, at = SINCE + 5_822, seconds, lostAt, sure)

    private fun record(start: Long, end: Long, confirmed: Boolean = false) = store.putWorkout(
        HealthStore.Workout(start, end, 0, STRENGTH, 8, (end - start).toInt(), null, 300, null, null, null, null, null, null, null, null, null, null),
        if (confirmed) HealthStore.CONFIRMED_FILE else "f$start",
    )

    @Test
    fun `the band is asked again and again until it has the record`() = runTest {
        val awaited = awaited()
        val workout = ended()
        awaited.begin(workout)
        assertEquals("said at once", AwaitedWorkout.State(workout), awaited.state.value)
        pass(50)
        assertEquals(listOf(5, 10, 15, 20, 27, 36, 48), asked)
        awaited.onSynced()
        assertEquals("nothing of it came yet", AwaitedWorkout.State(workout), awaited.state.value)
        // The band's clock may be a moment behind the phone's.
        record(SINCE - 1, SINCE + 5_821)
        awaited.onSynced()
        assertNull(awaited.state.value)
        pass(3_600)
        assertEquals("it is here", 7, asked.size)
    }

    @Test
    fun `after ten minutes only the syncs that come anyway look for it`() = runTest {
        val awaited = awaited()
        awaited.begin(ended())
        pass(590)
        assertFalse(awaited.state.value!!.late)
        assertTrue("never more than a minute apart: $asked", (listOf(0) + asked).zipWithNext { a, b -> b - a }.max() <= 61)
        pass(60)
        assertTrue(awaited.state.value!!.late)
        val times = asked.size
        pass(3_600)
        assertEquals(times, asked.size)
        record(SINCE, SINCE + 5_822)
        awaited.onSynced()
        assertNull(awaited.state.value)
    }

    @Test
    fun `out of reach nobody asks, and once the band is back it goes on`() = runTest {
        val awaited = awaited()
        awaited.begin(ended())
        pass(12)
        assertEquals(listOf(5, 10), asked)
        link.lose()
        awaited.onDisconnected()
        pass(1_200)
        assertEquals(listOf(5, 10), asked)
        assertFalse("it can't be late out of reach", awaited.state.value!!.late)
        link.isReady = true
        pass(20)
        assertEquals("the login has its own work first", listOf(5, 10), asked)
        awaited.onConnected()
        pass(11)
        // The two seconds before the link was lost count too: it had looked for 17 s by the first of these.
        assertEquals(listOf(5, 10, 1_237, 1_243), asked)
    }

    @Test
    fun `one that ended out of reach is asked for once the band is back`() = runTest {
        val awaited = awaited()
        link.isReady = false
        awaited.begin(ended(lostAt = SINCE + 600, sure = false))
        assertNotNull(awaited.state.value)
        pass(700)
        assertEquals(emptyList<Int>(), asked)
        link.isReady = true
        awaited.onConnected()
        pass(6)
        assertEquals(listOf(705), asked)
    }

    /** Each login has a sync of its own, which is enough for one that may never come. */
    @Test
    fun `one that was late isn't looked for anew after each login`() = runTest {
        val awaited = awaited()
        for (workout in listOf(ended(), ended(seconds = 45), ended(RUNNING, seconds = 1_500))) {
            awaited.begin(workout)
            pass(700)
            val state = awaited.state.value
            val times = asked.size
            repeat(3) {
                link.lose()
                awaited.onDisconnected()
                link.isReady = true
                awaited.onConnected()
                pass(700)
            }
            assertEquals("$workout", state, awaited.state.value)
            assertEquals("$workout", times, asked.size)
        }
    }

    @Test
    fun `a band that comes and goes is asked no more often than one that stays`() = runTest {
        val awaited = awaited()
        awaited.begin(ended())
        pass(700)
        val stayed = asked.size
        awaited.begin(ended())
        asked.clear()
        repeat(40) {
            pass(70)
            link.lose()
            awaited.onDisconnected()
            pass(30)
            link.isReady = true
            awaited.onConnected()
        }
        assertTrue("${asked.size} times, not $stayed", asked.size <= stayed)
        assertTrue(awaited.state.value!!.late)
    }

    /** Each time for less than the search waits by then: what it waited counts all the same, or the card would promise the record for ever. */
    @Test
    fun `a band that never stays for long isn't waited for without end`() = runTest {
        val awaited = awaited()
        awaited.begin(ended())
        repeat(30) {
            pass(35)
            link.lose()
            awaited.onDisconnected()
            pass(5)
            link.isReady = true
            awaited.onConnected()
        }
        assertTrue("$asked", awaited.state.value!!.late)
    }

    @Test
    fun `one that was only taken for over isn't awaited once it goes on`() = runTest {
        val awaited = awaited()
        awaited.begin(ended(sure = false))
        awaited.goesOn()
        assertNull(awaited.state.value)
        pass(60)
        assertEquals(emptyList<Int>(), asked)
        awaited.begin(ended())
        awaited.goesOn()
        assertNotNull("what goes on is another one", awaited.state.value)
        pass(6)
        assertEquals(1, asked.size)
    }

    @Test
    fun `the next one takes its place, and nobody asks twice as often`() = runTest {
        val awaited = awaited()
        awaited.begin(ended())
        pass(12)
        val next = PhoneGps.Ended(RUNNING, SINCE + 6_000, fromStart = true, at = SINCE + 6_900, seconds = 900)
        awaited.begin(next)
        assertEquals(next, awaited.state.value?.workout)
        pass(11)
        assertEquals(listOf(5, 10, 17, 22), asked)
        // The record of the first says nothing of the second.
        record(SINCE, SINCE + 5_822)
        awaited.onSynced()
        assertEquals(next, awaited.state.value?.workout)
    }

    @Test
    fun `the one before isn't taken for it, nor is one that the band never recorded`() = runTest {
        val awaited = awaited()
        awaited.begin(ended())
        // It ended as this one began, a moment later even by the band's clock.
        record(SINCE - 1_800, SINCE + 5)
        record(SINCE + 60, SINCE + 600, confirmed = true)
        awaited.onSynced()
        assertNotNull(awaited.state.value)
        record(SINCE + 2, SINCE + 5_822)
        awaited.onSynced()
        assertNull(awaited.state.value)
    }

    /** Begun a room away, where the band's word of it only got through a moment later. */
    @Test
    fun `one whose start was heard late is still the one awaited`() = runTest {
        val awaited = awaited()
        awaited.begin(ended())
        record(SINCE - 40, SINCE + 5_822)
        awaited.onSynced()
        assertNull(awaited.state.value)
    }

    /** The end of one that was over out of reach may come out only after the first sync of the login has brought its record. */
    @Test
    fun `one whose record is here before its end is known isn't awaited`() = runTest {
        val awaited = awaited()
        record(SINCE, SINCE + 5_822)
        awaited.begin(ended(seconds = null).copy(at = null))
        pass(1)
        assertNull(awaited.state.value)
        pass(700)
        assertEquals(emptyList<Int>(), asked)
    }

    /** The band has written nothing down yet as it says the end: what is here by then is of another one, whatever the clocks make of it. */
    @Test
    fun `a record that was here as the end was heard isn't its own`() = runTest {
        val awaited = awaited()
        record(SINCE + 100, SINCE + 400)
        awaited.begin(ended())
        pass(6)
        assertEquals(AwaitedWorkout.State(ended()), awaited.state.value)
        assertEquals(listOf(5), asked)
    }

    @Test
    fun `one whose start nobody heard is known by its end`() = runTest {
        val awaited = awaited()
        awaited.begin(ended(fromStart = false))
        record(SINCE - 9_000, SINCE - 7_000)
        awaited.onSynced()
        assertNotNull(awaited.state.value)
        record(SINCE - 3_000, SINCE + 200)
        awaited.onSynced()
        assertNull(awaited.state.value)
    }

    /** The wrist asks whether to end it all the same, says that it is over, and throws it away. Nothing tells the phone that. */
    @Test
    fun `one of less than a minute is looked for, but nobody says that it comes`() = runTest {
        val awaited = awaited()
        awaited.begin(ended(seconds = 45))
        assertNull(awaited.state.value)
        pass(50)
        assertEquals(listOf(5, 10, 15, 20, 27, 36, 48), asked)
        pass(700)
        assertNull("nor that it is late", awaited.state.value)
        awaited.begin(ended(seconds = 60))
        assertNotNull(awaited.state.value)
        awaited.begin(ended(fromStart = false, seconds = null))
        assertNotNull("nobody knows how long that one was", awaited.state.value)
    }

    @Test
    fun `a run that may have been too short for the band says so, and isn't awaited for ever`() = runTest {
        val awaited = awaited()
        awaited.begin(ended(RUNNING, seconds = 80))
        assertEquals(100, awaited.state.value?.leastMetres)
        pass(660)
        assertNull(awaited.state.value)

        awaited.begin(ended(SWIMMING, seconds = 80))
        assertEquals(10, awaited.state.value?.leastMetres)

        awaited.begin(ended(RUNNING, seconds = 1_500))
        assertNull("nobody goes that slowly", awaited.state.value!!.leastMetres)
        pass(660)
        assertEquals("but once it takes so long, that may be why", AwaitedWorkout.State(ended(RUNNING, seconds = 1_500), late = true, leastMetres = 100), awaited.state.value)

        awaited.begin(ended())
        pass(660)
        assertNull("no distance counts in strength", awaited.state.value!!.leastMetres)
    }

    @Test
    fun `closed by the person, it is fetched all the same`() = runTest {
        val awaited = awaited()
        awaited.begin(ended())
        pass(6)
        awaited.close()
        assertNull(awaited.state.value)
        pass(5)
        assertEquals(listOf(5, 10), asked)
        pass(700)
        assertNull("closed is closed", awaited.state.value)
        awaited.onConnected()
        assertNull(awaited.state.value)
    }

    @Test
    fun `whoever opens the app has it asked for at once`() = runTest {
        val awaited = awaited()
        awaited.look()
        assertEquals("there is none", emptyList<Int>(), asked)
        awaited.begin(ended())
        pass(700)
        val times = asked.size
        awaited.look()
        assertEquals(times + 1, asked.size)
        record(SINCE, SINCE + 5_822)
        awaited.onSynced()
        awaited.look()
        assertEquals(times + 1, asked.size)
    }

    /** No timer runs while the phone sleeps. */
    @Test
    fun `after the phone slept it is asked for within seconds`() = runTest {
        val awaited = awaited()
        awaited.begin(ended())
        pass(50)
        assertEquals(48, asked.last())
        ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(3))
        pass(5)
        assertTrue("$asked", asked.last() in 230..235)
    }

    @Test
    fun `the report says how long the band took`() = runTest {
        val awaited = awaited()
        assertEquals("Record of the last workout from the wrist: none awaited", awaited.report())
        awaited.begin(ended())
        pass(30)
        assertEquals("Record of the last workout from the wrist: awaited for 30 s, asked for 5 times", awaited.report())
        pass(7)
        record(SINCE, SINCE + 5_822)
        awaited.onSynced()
        assertEquals("Record of the last workout from the wrist: here after 37 s, asked for 6 times", awaited.report())
        assertEquals("and still says so when the app opens again", awaited.report(), awaited().report())
    }

    private companion object {
        const val SINCE = 1_798_000_000L
        const val STRENGTH = 308
        const val RUNNING = 1
        const val SWIMMING = 9
    }
}
