package club.touchtech.openmemeband.tv

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

/** By which of the phone's networks a TV is reached. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class LanDialTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val networks get() = shadowOf(context.getSystemService(ConnectivityManager::class.java))
    private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    private val dial by lazy { LanDial(context, waitMs = 500) }

    @After
    fun off() = server.close()

    private fun network(id: Int, vararg transports: Int) = ShadowNetwork.newInstance(id).also { network ->
        val can = ShadowNetworkCapabilities.newInstance()
        transports.forEach { shadowOf(can).addTransportType(it) }
        if (NetworkCapabilities.TRANSPORT_VPN in transports) shadowOf(can).removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        networks.addNetwork(network, null)
        networks.setNetworkCapabilities(network, can)
    }

    @Test
    fun `a TV is reached by the Wi-Fi, whatever the phone uses for the rest`() {
        networks.clearAllNetworks()
        val mobile = network(1, NetworkCapabilities.TRANSPORT_CELLULAR)
        val vpn = network(2, NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_VPN)
        val wifi = network(3, NetworkCapabilities.TRANSPORT_WIFI)
        dial.to("127.0.0.1").connect(server.localPort).use { socket ->
            assertTrue(socket.isConnected)
            assertEquals(listOf(false, false, true), listOf(mobile, vpn, wifi).map { shadowOf(it).isSocketBound(socket) })
        }
    }

    @Test
    fun `without a Wi-Fi it goes the way there is, as on the phone's own hotspot`() {
        networks.clearAllNetworks()
        network(1, NetworkCapabilities.TRANSPORT_CELLULAR)
        dial.to("127.0.0.1").connect(server.localPort).use { assertTrue(it.isConnected) }
    }

    @Test
    @Config(shadows = [NotThisWay::class])
    fun `a Wi-Fi that Android keeps from the app, as some VPNs ask, doesn't stop it from trying`() {
        networks.clearAllNetworks()
        network(1, NetworkCapabilities.TRANSPORT_WIFI)
        dial.to("127.0.0.1").connect(server.localPort).use { assertTrue(it.isConnected) }
    }

    @Implements(Network::class)
    class NotThisWay : ShadowNetwork() {
        @Implementation
        override fun bindSocket(socket: Socket) = throw SocketException("Binding socket to network 100 failed: EPERM (Operation not permitted)")
    }

    @Test
    fun `an address where nobody answers is given up`() {
        server.close()
        assertThrows(IOException::class.java) { dial.to("127.0.0.1").connect(server.localPort) }
        val from = System.nanoTime()
        // Set apart for documentation: no machine has it.
        assertThrows(IOException::class.java) { dial.to("192.0.2.1").connect(6466) }
        assertTrue(System.nanoTime() - from < 5_000_000_000)
    }

    @Test
    fun `what isn't an address is not asked of the internet`() {
        assertThrows(IOException::class.java) { dial.to("tv.example.com").connect(server.localPort) }
    }
}
