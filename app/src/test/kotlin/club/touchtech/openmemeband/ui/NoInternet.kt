package club.touchtech.openmemeband.ui

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/** A phone with no internet, whatever the computer has: all that the app asks for goes to a port where nobody listens, and is refused at once. */
internal object NoInternet : ProxySelector() {
    private val nobody = Proxy(Proxy.Type.HTTP, InetSocketAddress(InetAddress.getLoopbackAddress(), 9))

    override fun select(uri: URI): List<Proxy> = listOf(nobody)

    override fun connectFailed(uri: URI, address: SocketAddress, reason: IOException) = Unit
}
