package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore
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

/** What follows a login: a line in the history of the connections and, a few seconds later, the sync. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class EachLoginTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()

    @After
    fun forget() = ConnectionHistoryStore.clear(context)

    /** Nine seconds later the hub has asked for the files of the day. The sync has threads of its own, and the hub waits for one that was cut short. */
    private fun TestScope.assertRead(login: Int) {
        advanceTimeBy(9_000)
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
}
