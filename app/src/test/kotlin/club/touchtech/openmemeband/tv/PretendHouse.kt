package club.touchtech.openmemeband.tv

import club.touchtech.openmemeband.protocol.tv.SimulatedTv
import club.touchtech.openmemeband.protocol.tv.TvDial
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update

/**
 * A house with the TVs that a test puts in it. Android's part, which finds them on the network and reaches their address, is played here. Whether the
 * phone [lacksPermission] is asked for each time.
 */
internal class PretendHouse(private val lacksPermission: () -> Boolean = { false }) : House, AutoCloseable {
    private val tvs = ConcurrentHashMap<String, SimulatedTv>()
    private val others = ConcurrentHashMap<String, ServerSocket>()
    private val announced = MutableStateFlow<List<FoundTv>>(emptyList())
    private val asked = AtomicInteger()
    private val seen = AtomicInteger()
    private val looking = AtomicInteger()
    private val begun = AtomicInteger()

    @Volatile
    var barred: TvTrouble? = null

    /** While it isn't null, whatever is spoken to takes until it is down to zero to answer, and so does the phone that is asked about its network. */
    @Volatile
    var slow: CountDownLatch? = null

    /** How many times the app tried to connect to an address. */
    val dials: Int get() = asked.get()

    /** How many times it looked whether it may and can reach the network. */
    val looks: Int get() = seen.get()

    /** How many searches are going on. */
    val searches: Int get() = looking.get()

    /** How many there have been. */
    val searched: Int get() = begun.get()

    /** Puts [tv] at [host], where it announces itself by its [name] on the network, or doesn't when it is null. */
    fun put(tv: SimulatedTv, host: String, name: String? = tv.name): SimulatedTv {
        tvs[host] = tv
        if (name != null) announce(FoundTv(name, host, tv.mac))
        return tv
    }

    /** At [host] is something that has no idea of a remote control, such as a printer with a page of its own. */
    fun putOther(host: String) {
        val page = ServerSocket(0, 20, InetAddress.getLoopbackAddress())
        others[host] = page
        thread(isDaemon = true, name = "no-tv") {
            while (true) runCatching { page.accept() }.getOrElse { return@thread }.use { asker ->
                runCatching {
                    asker.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray())
                    asker.shutdownOutput()
                    asker.getInputStream().readBytes()
                }
            }
        }
    }

    /** Something at [found]'s address says that it is a TV. */
    fun announce(found: FoundTv) = announced.update { all -> all.filter { it.host != found.host } + found }

    /** What is at [host] stops announcing itself, and still answers there. */
    fun hide(host: String) = announced.update { all -> all.filter { it.host != host } }

    /** Nothing is at [host] any more. */
    fun leave(host: String) {
        hide(host)
        tvs.remove(host)
        others.remove(host)?.close()
    }

    override fun around(): Flow<List<FoundTv>> =
        if (barred() == TvTrouble.PERMISSION) emptyFlow()
        else announced.dropWhile { it.isEmpty() }.onStart {
            begun.incrementAndGet()
            looking.incrementAndGet()
        }.onCompletion { looking.decrementAndGet() }

    override fun barred(): TvTrouble? {
        seen.incrementAndGet()
        slow?.await()
        return barred ?: TvTrouble.PERMISSION.takeIf { lacksPermission() }
    }

    override fun dial(host: String) = TvDial { port ->
        asked.incrementAndGet()
        slow?.await()
        others[host]?.let { Socket(it.inetAddress, it.localPort) } ?: tvs[host]?.dial?.connect(port) ?: throw ConnectException("nobody at $host")
    }

    override fun close() {
        slow?.countDown()
        tvs.values.forEach { it.close() }
        others.values.forEach { it.close() }
    }
}
