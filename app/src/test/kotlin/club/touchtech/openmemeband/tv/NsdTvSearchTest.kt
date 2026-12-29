package club.touchtech.openmemeband.tv

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import java.net.InetAddress
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What Android says of the TVs of the house, made into a list. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class NsdTvSearchTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val android get() = shadowOf(context.getSystemService(NsdManager::class.java))
    private val finders get() = android.getDiscoveryListeners(TYPE).orEmpty()
    private val finder get() = finders.single()
    private val told = mutableListOf<List<FoundTv>>()

    private fun service(name: String, vararg hosts: String, bt: String? = null) = NsdServiceInfo().apply {
        serviceName = name
        serviceType = TYPE
        hostAddresses = hosts.map(InetAddress::getByName)
        bt?.let { setAttribute("bt", it) }
    }

    private fun TestScope.look() = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { NsdTvSearch(context).around().toList(told) }

    private fun asked(name: String) = android.getResolveListeners(service(name)).orEmpty()

    @Test
    fun `TVs come up as Android finds out where they are`() = runTest {
        look()
        finder.onServiceFound(service("Sala de estar"))
        finder.onServiceFound(service("Quarto"))
        assertEquals("one question at a time", listOf(1, 0), listOf("Sala de estar", "Quarto").map { asked(it).size })
        asked("Sala de estar").single().onServiceResolved(service("Sala de estar", "fe80::1", "192.168.0.20", bt = "aa:bb:cc:dd:ee:01"))
        assertEquals(listOf(FoundTv("Sala de estar", "192.168.0.20", "AA:BB:CC:DD:EE:01")), told.last())
        asked("Quarto").single().onServiceResolved(service("Quarto", "192.168.0.21"))
        assertEquals(listOf("Sala de estar" to "AA:BB:CC:DD:EE:01", "Quarto" to null), told.last().map { it.name to it.mac })
        finder.onServiceLost(service("Sala de estar"))
        assertEquals(listOf("Quarto"), told.last().map { it.name })
    }

    @Test
    fun `a TV that Android can't place at first is asked about again`() = runTest {
        look()
        finder.onServiceFound(service("Sala"))
        asked("Sala").single().onResolveFailed(service("Sala"), NsdManager.FAILURE_INTERNAL_ERROR)
        finder.onServiceFound(service("Quarto"))
        asked("Quarto").single().onServiceResolved(service("Quarto", "192.168.0.21"))
        assertEquals("the others don't wait for it", listOf("Quarto"), told.last().map { it.name })
        advanceTimeBy(1_500)
        asked("Sala").last().onServiceResolved(service("Sala", "192.168.0.20"))
        assertEquals(listOf("Quarto", "Sala"), told.last().map { it.name })
    }

    @Test
    fun `an answer that never comes doesn't stop the search`() = runTest {
        look()
        finder.onServiceFound(service("Sala"))
        finder.onServiceFound(service("Quarto"))
        assertEquals(0, asked("Quarto").size)
        advanceTimeBy(4_500)
        asked("Quarto").single().onServiceResolved(service("Quarto", "192.168.0.21"))
        assertEquals(listOf("Quarto"), told.last().map { it.name })
    }

    @Test
    fun `nobody looking, Android stops looking`() = runTest {
        val looking = look()
        assertEquals(1, finders.size)
        looking.cancel()
        assertEquals(0, finders.size)
    }

    @Test
    fun `a search that Android refuses ends`() = runTest {
        val looking = look()
        finder.onStartDiscoveryFailed(TYPE, NsdManager.FAILURE_INTERNAL_ERROR)
        assertTrue(looking.isCompleted)
        assertEquals(emptyList<List<FoundTv>>(), told)
    }

    @Test
    @Config(sdk = [37])
    fun `without the permission no search begins, which would open a window of Android's`() = runTest {
        val looking = look()
        assertTrue(looking.isCompleted)
        assertEquals(0, finders.size)
    }

    @Test
    @Config(sdk = [29])
    fun `an older phone is told to listen, and only while somebody looks`() = runTest {
        val wifi = shadowOf(context.getSystemService(WifiManager::class.java))
        val looking = look()
        assertEquals(1, wifi.activeLockCount)
        looking.cancel()
        assertEquals(0, wifi.activeLockCount)
    }

    private companion object {
        const val TYPE = "_androidtvremote2._tcp"
    }
}
