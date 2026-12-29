package club.touchtech.openmemeband.tv

import android.content.Context
import android.net.ConnectivityManager
import android.net.InetAddresses
import android.net.Network
import android.net.NetworkCapabilities
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import club.touchtech.openmemeband.protocol.tv.TvDial
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException

/** Connects to an address of the house by the network of the house, also when the phone sends the rest by a VPN or by mobile data. */
internal class LanDial(private val context: Context, private val waitMs: Int = 2_500) {
    fun to(host: String) = TvDial { port ->
        if (!InetAddresses.isNumericAddress(host)) throw UnknownHostException("not an address")
        val socket = Socket()
        try {
            // Android forbids it under some VPNs, and there is no such network on the phone's own hotspot. The common way may still get there.
            home()?.let { runCatching { it.bindSocket(socket) } }
            socket.connect(InetSocketAddress(InetAddresses.parseNumericAddress(host), port), waitMs)
            socket.also(::noticeSilence)
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw e
        }
    }

    private fun home(): Network? {
        val all = context.getSystemService(ConnectivityManager::class.java)

        @Suppress("DEPRECATION") // What replaced it tells of the networks one by one, later.
        return all.allNetworks.firstOrNull { network ->
            val can = all.getNetworkCapabilities(network) ?: return@firstOrNull false
            can.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                (can.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || can.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        }
    }

    /** A TV off the wall takes nothing in, and by itself the system would keep on sending for a quarter of an hour before it said so. */
    private fun noticeSilence(socket: Socket) {
        runCatching {
            ParcelFileDescriptor.fromSocket(socket).use { Os.setsockoptInt(it.fileDescriptor, OsConstants.IPPROTO_TCP, TCP_USER_TIMEOUT, SILENCE_MS) }
        }
    }

    private companion object {
        /** Linux's number for it, which Android doesn't publish. */
        const val TCP_USER_TIMEOUT = 18
        const val SILENCE_MS = 4_000
    }
}
