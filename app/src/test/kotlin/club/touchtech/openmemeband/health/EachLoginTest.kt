package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * What follows a login: a line in the history of the connections and the sync, a few seconds later or, with somebody looking, at once.
 * JUnit 4, for Robolectric.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class EachLoginTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()

    @After
    fun forget() = ConnectionHistoryStore.clear(context)

    /** [within] so many seconds the hub has asked for the files of the day. The sync has threads of its own, and the hub waits for one that was cut short. */
    private fun TestScope.assertRead(login: Int = 1, within: Int = 9) {
        advanceTimeBy(within * 1_000L)
        runCurrent()
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (link.count("8/1") == 0 && System.nanoTime() < end) {
            Thread.sleep(5)
            runCurrent()
        }
        assertTrue("never read after login $login: ${link.commands}", link.count("8/1") > 0)
        link.sent.clear()
    }

    /** Of the states of a link whoever comes late sees only the last. Lost and ready again in between is a new login all the same, and may even be to another band. */
    @Test
    fun `a band that is lost and back before anybody looked is read again`() = runTest {
        link.state.value = LinkState.Connected(login = 1)
        val hub = HealthHub(context, link, backgroundScope)
        backgroundScope.launch { hub.followLogins() }
        assertRead(login = 1)
        link.state.value = LinkState.Waiting(LinkError.DISCONNECTED, null)
        link.state.value = LinkState.Connected(login = 2)
        assertRead(login = 2)
        assertEquals(listOf(true, false, true), ConnectionHistoryStore.list(context).map { it.connected })
    }

    /** The hub of a band that has just logged in, with nobody looking. */
    private fun TestScope.loggedIn(): HealthHub {
        link.state.value = LinkState.Connected(login = 1)
        val hub = HealthHub(context, link, backgroundScope)
        backgroundScope.launch { hub.followLogins() }
        runCurrent()
        return hub
    }

    /** What isn't to be sent is given a moment to show. */
    private fun TestScope.assertNotReadFor(seconds: Int) {
        advanceTimeBy(seconds * 1_000L)
        Thread.sleep(200)
        runCurrent()
        assertEquals("${link.commands}", 0, link.count("8/1"))
    }

    @Test
    fun `with nobody looking the settings go before the files of the day`() = runTest {
        loggedIn()
        assertNotReadFor(seconds = 7)
        assertRead(within = 2)
    }

    /** The page only asks for live numbers once it knows that the band is there. */
    @Test
    fun `whoever is looking has the files of the day at once`() = runTest {
        val hub = loggedIn()
        hub.watchLive(true)
        assertRead(within = 0)
    }

    @Test
    fun `whoever opens it meanwhile doesn't wait for the rest`() = runTest {
        val hub = loggedIn()
        assertNotReadFor(seconds = 3)
        hub.watchLive(true)
        assertRead(within = 0)
    }

    /** The link can be gone and back before a page is drawn again. */
    @Test
    fun `a page that never noticed that the band was gone has its live number back`() = runTest {
        var asked = 0
        link.onSend = { if (FakeBandLink.commandOf(it) == "8/45") asked++ }
        val hub = loggedIn()
        hub.watchLive(true)
        assertRead(login = 1, within = 0)
        assertEquals("once is enough", 1, asked)
        link.state.value = LinkState.Connected(login = 2)
        assertRead(login = 2, within = 0)
        assertEquals(2, asked)
    }

    /** Whoever tells of a loss does so from another thread. On a busy phone the band may be back by then, and what began with it goes on. */
    @Test
    fun `a loss that is told once the band is back ends nothing`() = runTest {
        val hub = loggedIn()
        hub.watchLive(true)
        assertRead(login = 1, within = 0)
        var told = false
        link.onSend = {
            if (FakeBandLink.commandOf(it) == "8/1" && !told) {
                told = true
                hub.onDisconnected()
            }
        }
        link.state.value = LinkState.Connected(login = 2)
        assertRead(login = 2, within = 0)
        // A sync that was cut short is given a moment to end.
        Thread.sleep(200)
        assertTrue("cut short: ${hub.syncer.status.value}", hub.syncer.status.value.running)
        link.state.value = LinkState.Connected(login = 3)
        assertRead(login = 3, within = 0)
        assertEquals(listOf(true, false, true, false, true), ConnectionHistoryStore.list(context).map { it.connected })
    }

    /** The first request may get lost among all that is said after a login. */
    @Test
    fun `a live number that doesn't come is soon asked for again, and then less often`() = runTest {
        link.state.value = LinkState.Connected(login = 1)
        var second = 0
        val asked = mutableListOf<Int>()
        link.onSend = { if (FakeBandLink.commandOf(it) == "8/45") asked += second }
        HealthHub(context, link, backgroundScope).watchLive(true)
        repeat(75) {
            second++
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            advanceTimeBy(1_000)
            runCurrent()
        }
        assertEquals(listOf(0, 10, 40, 70), asked)
    }
}
