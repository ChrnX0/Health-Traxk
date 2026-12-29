package club.touchtech.openmemeband.ui.band

import club.touchtech.openmemeband.protocol.tv.TvState
import club.touchtech.openmemeband.tv.RemoteState
import club.touchtech.openmemeband.tv.TvTrouble
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What the page of the TVs asks by itself while it is open, and how often. */
@OptIn(ExperimentalCoroutinesApi::class)
class TvWatchTest {
    private var barred: TvTrouble? = null
    private var hasTv = true
    private var state: RemoteState = RemoteState.Ready(TvState(on = true))

    /** When the TV was asked, in seconds since the page opened. */
    private val asked = mutableListOf<Long>()
    private var looks = 0

    private fun TestScope.watch() = TvWatch({ looks++; barred }, { hasTv }, { state }, { asked += currentTime / 1000 }) { currentTime }

    private fun TestScope.opened() = watch().also { watch ->
        backgroundScope.launch { watch.follow() }
        runCurrent()
    }

    @Test
    fun `the connection stays open with the page, though it closes a minute after its last use`() = runTest {
        opened()
        assertEquals(listOf(0L), asked)
        advanceTimeBy(5 * 60_000)
        assertEquals(List(10) { it * 30L }, asked)
    }

    @Test
    fun `a TV that doesn't answer, or refuses the phone, is left alone until somebody asks`() = runTest {
        for (why in listOf(TvTrouble.AWAY, TvTrouble.PAIR_AGAIN)) {
            asked.clear()
            state = RemoteState.Failed(why)
            opened()
            advanceTimeBy(10 * 60_000)
            assertEquals(1, asked.size, "$why")
        }
    }

    @Test
    fun `out of the Wi-Fi nothing is asked, and back in it the TV is, within two seconds`() = runTest {
        barred = TvTrouble.NO_NETWORK
        val watch = opened()
        assertEquals(TvTrouble.NO_NETWORK, watch.barred)
        advanceTimeBy(60_000)
        assertEquals(emptyList<Long>(), asked)
        barred = null
        advanceTimeBy(2_001)
        assertNull(watch.barred)
        assertEquals(1, asked.size)
        barred = TvTrouble.PERMISSION
        advanceTimeBy(2_000)
        assertEquals(TvTrouble.PERMISSION, watch.barred)
        barred = null
        advanceTimeBy(2_000)
        assertEquals(2, asked.size)
    }

    /** The Wi-Fi went and came between two looks, and the TV was asked just then. */
    @Test
    fun `a network that was gone for a moment isn't what the page goes on saying`() = runTest {
        opened()
        advanceTimeBy(3_000)
        for ((i, why) in listOf(TvTrouble.NO_NETWORK, TvTrouble.PERMISSION).withIndex()) {
            state = RemoteState.Failed(why)
            advanceTimeBy(2_000)
            assertEquals(2 + i, asked.size, "$why")
            state = RemoteState.Ready(TvState(on = true))
            advanceTimeBy(4_000)
        }
    }

    @Test
    fun `it looks at once when told to`() = runTest {
        barred = TvTrouble.PERMISSION
        val watch = opened()
        barred = null
        watch.lookAgain()
        runCurrent()
        assertNull(watch.barred)
        assertEquals(listOf(0L), asked)
        assertEquals(2, looks)
    }

    @Test
    fun `a TV that is paired with the page open is asked, and before it nobody is`() = runTest {
        hasTv = false
        opened()
        advanceTimeBy(20_000)
        assertEquals(emptyList<Long>(), asked)
        hasTv = true
        advanceTimeBy(2_000)
        assertEquals(1, asked.size)
    }

    @Test
    fun `what is known from another time isn't told as of now`() = runTest {
        val watch = watch()
        assertFalse(watch.looked)
        backgroundScope.launch { watch.follow() }
        runCurrent()
        assertTrue(watch.looked)
    }
}
