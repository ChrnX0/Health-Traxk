package club.touchtech.openmemeband.tv

import club.touchtech.openmemeband.protocol.tv.TvFault
import club.touchtech.openmemeband.protocol.tv.TvKey
import club.touchtech.openmemeband.protocol.tv.TvState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** The hand on the remote control: which keys reach the TV, when, and what is said of those that don't. */
@OptIn(ExperimentalCoroutinesApi::class)
class TvRemoteTest {
    private val sala = SavedTv("sala", "TV da sala", "192.168.0.20", keys = listOf("0a", "0b"))
    private val quarto = SavedTv("quarto", "TV do quarto", "192.168.0.21", keys = listOf("0c", "0d"))

    /** The TVs of a house, and the remote control of them. */
    private inner class House(test: TestScope) {
        val door = PretendDoor { test.currentTime }
        var current: SavedTv? = sala
        var barred: TvTrouble? = null
        val awake = mutableListOf<Long>()
        val remote = TvRemote({ current }, test.backgroundScope, door, barred = { barred }, awake = { awake += it })
        var opensIn by door::opensIn
        var fault by door::fault
        val visits get() = door.visits
        val tries get() = door.tries
        val got get() = door.got
        val keys get() = door.keys
        val last get() = door.last
    }

    private fun house(body: suspend TestScope.(House) -> Unit) = runTest { body(House(this)) }

    /** Asks for the key now and leaves the answer for later. */
    private fun TestScope.press(house: House, key: TvKey): Deferred<TvTrouble?> = async(start = CoroutineStart.UNDISPATCHED) { house.remote.press(key) }

    private fun TestScope.hold(house: House, key: TvKey): Deferred<TvTrouble?> = async(start = CoroutineStart.UNDISPATCHED) { house.remote.hold(key) }

    // --- a touch ---

    @Test
    fun `a key pressed with nothing open opens the TV and goes`() = house { house ->
        assertNull(house.remote.press(TvKey.OK))
        assertEquals(listOf("OK"), house.keys)
        assertNull(house.remote.press(TvKey.BACK))
        assertEquals(listOf("OK", "BACK"), house.keys)
        assertEquals(1, house.visits.size, "the same connection for both")
    }

    @Test
    fun `keys pressed while the TV opens go in the order they were pressed`() = house { house ->
        val answers = listOf(TvKey.RIGHT, TvKey.RIGHT, TvKey.OK, TvKey.DOWN).map { press(house, it) }
        runCurrent()
        assertEquals(emptyList(), house.keys)
        assertEquals(listOf(null, null, null, null), answers.map { it.await() })
        assertEquals(listOf("RIGHT", "RIGHT", "OK", "DOWN"), house.keys)
        assertEquals(1, house.tries.size)
    }

    @Test
    fun `a key doesn't overtake one that is still on its way`() = house { house ->
        house.remote.press(TvKey.UP)
        house.door.takes = { if (it == TvKey.RIGHT) 80 else 0 }
        listOf(TvKey.RIGHT, TvKey.OK).map { press(house, it) }.forEach { assertNull(it.await()) }
        assertEquals(listOf("UP", "RIGHT", "OK"), house.keys)
    }

    @Test
    fun `a key that waited four seconds is thrown away for good`() = house { house ->
        house.opensIn = 5_000
        val power = press(house, TvKey.POWER)
        advanceTimeBy(3_990)
        assertFalse(power.isCompleted)
        advanceTimeBy(20)
        assertEquals(TvTrouble.LATE, power.await())
        advanceTimeBy(20_000)
        assertEquals(emptyList(), house.keys, "nobody wants the TV to turn off by itself later")
        assertNull(house.remote.press(TvKey.UP), "the TV answered in the end, and takes the next one")
        assertEquals(1, house.tries.size)
    }

    @Test
    fun `a key that is already old has only what is left of its four seconds`() = house { house ->
        house.opensIn = 1_000
        assertEquals(TvTrouble.LATE, house.remote.press(TvKey.POWER, withinMs = 900))
        assertEquals(900, currentTime)
        assertEquals(TvTrouble.LATE, house.remote.press(TvKey.POWER, withinMs = 0))
        assertNull(house.remote.press(TvKey.UP, withinMs = 200))
        assertEquals(listOf("UP"), house.keys)
    }

    @Test
    fun `Power is not sent to a TV that isn't as it was for whoever pressed it`() = house { house ->
        assertNull(house.remote.press(TvKey.POWER, wasOn = false), "it is on by now, as they wanted")
        assertEquals(emptyList(), house.keys)
        assertNull(house.remote.press(TvKey.POWER, wasOn = true))
        assertEquals(listOf("POWER"), house.keys)
        house.last.says(TvState(on = false))
        assertNull(house.remote.press(TvKey.POWER, wasOn = true))
        assertEquals(1, house.keys.size)
        assertNull(house.remote.press(TvKey.POWER, wasOn = false))
        assertNull(house.remote.press(TvKey.POWER))
        assertEquals(3, house.keys.size)
    }

    @Test
    fun `keys that waited for a TV that didn't answer share the bad news, and the next one tries again`() = house { house ->
        house.fault = TvFault.AWAY
        val waiting = List(5) { press(house, TvKey.DOWN) }
        assertEquals(List(5) { TvTrouble.AWAY }, waiting.map { it.await() })
        assertEquals(1, house.tries.size, "one try for the five")
        assertEquals(RemoteState.Failed(TvTrouble.AWAY), house.remote.state.value)
        house.fault = null
        assertNull(house.remote.press(TvKey.UP))
        assertEquals(listOf("UP"), house.keys)
    }

    @Test
    fun `each refusal is told by its reason`() = house { house ->
        for ((fault, why) in listOf(
            TvFault.AWAY to TvTrouble.AWAY, TvFault.ANOTHER_TV to TvTrouble.AWAY, TvFault.NOT_UNDERSTOOD to TvTrouble.AWAY,
            TvFault.UNKNOWN_PHONE to TvTrouble.PAIR_AGAIN,
        )) {
            house.fault = fault
            assertEquals(why, house.remote.press(TvKey.UP), "$fault")
            assertEquals(RemoteState.Failed(why), house.remote.state.value)
        }
    }

    @Test
    fun `with no TV or no way to one nothing is tried`() = house { house ->
        house.current = null
        assertEquals(TvTrouble.NO_TV, house.remote.press(TvKey.UP))
        house.current = sala
        house.barred = TvTrouble.PERMISSION
        assertEquals(TvTrouble.PERMISSION, house.remote.press(TvKey.UP))
        house.barred = TvTrouble.NO_NETWORK
        assertEquals(TvTrouble.NO_NETWORK, house.remote.press(TvKey.UP))
        assertEquals(emptyList(), house.tries)
        house.barred = null
        assertNull(house.remote.press(TvKey.UP))
    }

    @Test
    fun `a TV that fell silent is not trusted with a key`() = house { house ->
        house.remote.press(TvKey.UP)
        val dead = house.last
        dead.quiet = 7_100
        assertNull(house.remote.press(TvKey.DOWN))
        assertEquals(2, house.visits.size, "it was opened again first")
        assertTrue(dead.closed)
        house.last.quiet = 6_900
        assertNull(house.remote.press(TvKey.DOWN))
        assertEquals(2, house.visits.size)
    }

    @Test
    fun `a key that the network refuses is told and not sent again`() = house { house ->
        house.remote.press(TvKey.UP)
        house.last.broken = true
        assertEquals(TvTrouble.AWAY, house.remote.press(TvKey.OK))
        advanceTimeBy(30_000)
        assertEquals(listOf("UP"), house.keys, "it could open two things")
    }

    @Test
    fun `what a door does that nobody expects is a TV out of reach, not the end of the app`() = runTest {
        val remote = TvRemote({ sala }, backgroundScope, { throw IllegalStateException("odd") })
        assertEquals(TvTrouble.AWAY, remote.press(TvKey.UP))
    }

    // --- for how long ---

    @Test
    fun `the TV is left alone a minute after the last touch`() = house { house ->
        house.remote.press(TvKey.UP)
        advanceTimeBy(50_000)
        house.remote.press(TvKey.UP)
        advanceTimeBy(59_000)
        assertFalse(house.last.closed)
        assertEquals(RemoteState.Ready(TvState(true, 18, 25)), house.remote.state.value)
        advanceTimeBy(1_500)
        assertTrue(house.last.closed)
        assertEquals(RemoteState.Resting, house.remote.state.value)
        assertEquals(1, house.visits.size)
        assertNull(house.remote.press(TvKey.UP), "and picked up again")
    }

    @Test
    fun `put away it is left alone soon, and picked up again it stays`() = house { house ->
        house.remote.press(TvKey.UP)
        house.remote.putAway()
        advanceTimeBy(15_000)
        assertFalse(house.last.closed, "the wrist may only have turned its screen off")
        house.remote.use()
        advanceTimeBy(40_000)
        assertFalse(house.last.closed)
        house.remote.putAway()
        advanceTimeBy(20_500)
        assertTrue(house.last.closed)
        house.remote.putAway()
        advanceTimeBy(60_000)
        assertEquals(1, house.tries.size, "putting it away opens nothing")
    }

    @Test
    fun `putting away a remote that nobody picked up wakes nothing`() = house { house ->
        house.remote.putAway()
        advanceTimeBy(60_000)
        assertEquals(emptyList(), house.awake)
    }

    @Test
    fun `the phone is kept awake for as long as the remote is in use`() = house { house ->
        house.remote.press(TvKey.UP)
        assertEquals(60_000, house.awake.last())
        house.remote.putAway()
        assertEquals(20_000, house.awake.last())
        house.remote.rest()
        assertEquals(0, house.awake.last(), "and not a second more")
    }

    // --- what the TV does ---

    @Test
    fun `what the TV says is told as it happens`() = house { house ->
        assertEquals(RemoteState.Resting, house.remote.state.value)
        house.remote.use()
        runCurrent()
        assertEquals(RemoteState.Connecting, house.remote.state.value)
        advanceTimeBy(301)
        assertEquals(RemoteState.Ready(TvState(true, 18, 25)), house.remote.state.value)
        house.last.says(TvState(true, 19, 25))
        assertEquals(RemoteState.Ready(TvState(true, 19, 25)), house.remote.state.value)
        house.last.says(TvState(false, 19, 25))
        assertEquals(RemoteState.Ready(TvState(false, 19, 25)), house.remote.state.value)
    }

    @Test
    fun `a connection that drops in use is made again by itself, once for each touch`() = house { house ->
        house.remote.press(TvKey.UP)
        house.last.hangUp()
        advanceTimeBy(1_000)
        assertEquals(2, house.visits.size)
        assertEquals(RemoteState.Ready(TvState(true, 18, 25)), house.remote.state.value)
        house.last.hangUp()
        advanceTimeBy(10_000)
        assertEquals(2, house.visits.size, "a TV that hangs up each time isn't called without end")
        assertEquals(RemoteState.Failed(TvTrouble.AWAY), house.remote.state.value)
        assertNull(house.remote.press(TvKey.UP))
        house.last.hangUp()
        advanceTimeBy(1_000)
        assertEquals(4, house.visits.size)
    }

    @Test
    fun `a connection that drops with nobody there is let go`() = house { house ->
        house.remote.press(TvKey.UP)
        advanceTimeBy(61_000)
        assertEquals(RemoteState.Resting, house.remote.state.value)
        advanceTimeBy(60_000)
        assertEquals(1, house.tries.size)
    }

    @Test
    fun `a TV that didn't answer is told as such until somebody tries it again`() = house { house ->
        house.fault = TvFault.AWAY
        assertEquals(TvTrouble.AWAY, house.remote.press(TvKey.UP))
        advanceTimeBy(600_000)
        assertEquals(RemoteState.Failed(TvTrouble.AWAY), house.remote.state.value, "whoever looks at it would take it for a TV nobody called yet")
        assertEquals(1, house.tries.size)
        house.remote.use()
        assertEquals(RemoteState.Connecting, house.remote.state.value)
        advanceTimeBy(600_000)
        assertEquals(RemoteState.Failed(TvTrouble.AWAY), house.remote.state.value)
        assertEquals(2, house.tries.size)
        house.remote.rest()
        assertEquals(RemoteState.Resting, house.remote.state.value, "a TV forgotten has nothing to tell")
    }

    // --- another TV ---

    @Test
    fun `another TV chosen takes the place of the one that was open`() = house { house ->
        house.remote.press(TvKey.UP)
        val first = house.last
        house.current = quarto
        assertNull(house.remote.press(TvKey.OK))
        assertTrue(first.closed)
        assertEquals("quarto", house.last.tv.id)
        assertEquals(1, house.visits.count { !it.closed })
    }

    @Test
    fun `a TV that opens after another was chosen is closed at once and commands nothing`() = house { house ->
        house.opensIn = 2_000
        val lost = press(house, TvKey.POWER)
        runCurrent()
        house.current = quarto
        house.opensIn = 100
        assertNull(house.remote.press(TvKey.UP))
        assertEquals(TvTrouble.AWAY, lost.await())
        advanceTimeBy(5_000)
        assertEquals(listOf("UP"), house.keys)
        assertEquals(listOf("quarto"), house.visits.filterNot { it.closed }.map { it.tv.id })
        assertEquals(RemoteState.Ready(TvState(true, 18, 25)), house.remote.state.value)
    }

    @Test
    fun `a key that waits for the TV left behind is answered at once, and holds up none for the new one`() = house { house ->
        house.opensIn = 3_000
        val old = press(house, TvKey.UP)
        runCurrent()
        house.opensIn = 100
        house.current = quarto
        val new = press(house, TvKey.OK)
        advanceTimeBy(150)
        assertEquals(listOf(TvTrouble.AWAY, null), listOf(old, new).map { if (it.isCompleted) it.await() else TvTrouble.LATE })
        assertEquals("quarto" to listOf("OK"), house.last.tv.id to house.keys)
    }

    @Test
    fun `what the TV left behind still says is not taken for the new one's`() = house { house ->
        house.remote.press(TvKey.OK)
        house.current = quarto
        house.remote.press(TvKey.OK)
        val now = house.remote.state.value
        house.visits.first().says(TvState(on = false))
        assertEquals(now, house.remote.state.value)
    }

    @Test
    fun `what was learned of the TV in the meantime doesn't make it another`() = house { house ->
        house.remote.press(TvKey.UP)
        house.current = sala.copy(host = "192.168.0.99", name = "Sala")
        house.remote.press(TvKey.UP)
        assertEquals(1, house.visits.size)
    }

    @Test
    fun `a TV forgotten while in use is closed and gets nothing more`() = house { house ->
        house.remote.press(TvKey.UP)
        house.current = null
        house.remote.rest()
        runCurrent()
        assertTrue(house.last.closed)
        assertEquals(RemoteState.Resting, house.remote.state.value)
        assertEquals(TvTrouble.NO_TV, house.remote.press(TvKey.UP))
    }

    // --- a finger that stays ---

    /** The wrist says that the finger is still there every [everyMs], for [forMs], and then that it left. */
    private suspend fun TestScope.finger(house: House, key: TvKey, forMs: Long, everyMs: Long = 700) {
        val end = currentTime + forMs
        while (currentTime < end) {
            hold(house, key)
            delay(minOf(everyMs, end - currentTime))
        }
    }

    @Test
    fun `a held arrow goes on for as long as the finger stays, and stops with it`() = house { house ->
        house.remote.press(TvKey.HOME)
        house.got.clear()
        val from = currentTime
        finger(house, TvKey.DOWN, forMs = 3_000)
        house.remote.letGo()
        val times = house.got.map { it.first - from }
        assertEquals(20, times.size, "one every 150 ms: $times")
        assertEquals(0, times.first())
        advanceTimeBy(5_000)
        assertEquals(20, house.got.size, "none after the finger left")
        assertEquals(setOf("DOWN"), house.keys.toSet())
    }

    @Test
    fun `a held arrow stops by itself when the wrist falls silent`() = house { house ->
        house.remote.press(TvKey.HOME)
        house.got.clear()
        val from = currentTime
        assertNull(house.remote.hold(TvKey.DOWN))
        advanceTimeBy(30_000)
        val last = house.got.last().first - from
        assertTrue(last in 1_000L..1_200L, "the last one after $last ms")
    }

    @Test
    fun `a key pressed right after one that is held doesn't overtake it`() = house { house ->
        house.remote.press(TvKey.HOME)
        house.got.clear()
        // With no time between them, as when the band's words come in a bunch.
        val held = hold(house, TvKey.DOWN)
        val tapped = press(house, TvKey.OK)
        assertEquals(listOf(null, null), listOf(held.await(), tapped.await()))
        advanceTimeBy(5_000)
        assertEquals(listOf("DOWN", "OK"), house.keys)
    }

    @Test
    fun `a held OK is one long press, from the first word to the last`() = house { house ->
        house.remote.press(TvKey.HOME)
        house.got.clear()
        finger(house, TvKey.OK, forMs = 2_000)
        assertEquals(listOf("OK HOLD"), house.keys)
        house.remote.letGo()
        runCurrent()
        assertEquals(listOf("OK HOLD", "OK LET_GO"), house.keys)
    }

    @Test
    fun `a short hold of OK is still long enough for the TV to call it one`() = house { house ->
        house.remote.press(TvKey.HOME)
        house.got.clear()
        hold(house, TvKey.OK)
        runCurrent()
        house.remote.letGo()
        advanceTimeBy(5_000)
        assertEquals(listOf("OK HOLD", "OK LET_GO"), house.keys)
        assertEquals(700, house.got[1].first - house.got[0].first)
    }

    @Test
    fun `an OK held by a wrist that fell silent is let go`() = house { house ->
        house.remote.press(TvKey.HOME)
        house.got.clear()
        hold(house, TvKey.OK)
        advanceTimeBy(30_000)
        assertEquals(listOf("OK HOLD", "OK LET_GO"), house.keys)
    }

    @Test
    fun `a hold ends when another key is pressed or held`() = house { house ->
        house.remote.press(TvKey.HOME)
        house.got.clear()
        hold(house, TvKey.VOLUME_UP)
        advanceTimeBy(100)
        house.remote.press(TvKey.OK)
        advanceTimeBy(5_000)
        assertEquals(listOf("VOLUME_UP", "OK"), house.keys)
        hold(house, TvKey.UP)
        advanceTimeBy(100)
        hold(house, TvKey.DOWN)
        advanceTimeBy(100)
        house.remote.letGo()
        advanceTimeBy(5_000)
        assertEquals(listOf("VOLUME_UP", "OK", "UP", "DOWN"), house.keys)
    }

    @Test
    fun `a hold ends when the TV goes away, and says so to whoever asked`() = house { house ->
        house.fault = TvFault.AWAY
        assertEquals(TvTrouble.AWAY, house.remote.hold(TvKey.DOWN))
        house.remote.letGo()
        house.fault = null
        assertNull(house.remote.hold(TvKey.DOWN))
        house.last.broken = true
        val before = house.got.size
        advanceTimeBy(10_000)
        assertEquals(before, house.got.size)
        assertEquals(TvTrouble.AWAY, house.remote.hold(TvKey.DOWN), "the finger is still there and nothing happens")
    }

    @Test
    fun `a key with nothing to do when held is pressed once`() = house { house ->
        for (key in listOf(TvKey.POWER, TvKey.MUTE, TvKey.PLAY_PAUSE, TvKey.BACK)) {
            house.got.clear()
            finger(house, key, forMs = 3_000)
            house.remote.letGo()
            advanceTimeBy(3_000)
            assertEquals(listOf("$key"), house.keys)
        }
    }

    @Test
    fun `a finger that left before the TV opened leaves one press behind`() = house { house ->
        house.opensIn = 2_000
        val answer = hold(house, TvKey.VOLUME_UP)
        advanceTimeBy(500)
        house.remote.letGo()
        assertNull(answer.await())
        advanceTimeBy(5_000)
        assertEquals(listOf("VOLUME_UP"), house.keys)
    }
}
