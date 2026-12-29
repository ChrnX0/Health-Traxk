package club.touchtech.openmemeband.tv

import club.touchtech.openmemeband.protocol.tv.SimulatedTv
import club.touchtech.openmemeband.protocol.tv.TvDial
import java.net.ConnectException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update

/** A house with the TVs that a test puts in it. Android's part, which finds them on the network and reaches their address, is played here. */
internal class PretendHouse : House, AutoCloseable {
    private val tvs = ConcurrentHashMap<String, SimulatedTv>()
    private val announced = MutableStateFlow<List<FoundTv>>(emptyList())
    private val asked = AtomicInteger()
    private val looking = AtomicInteger()

    @Volatile
    var barred: TvTrouble? = null

    /** How many times the app tried to connect to an address. */
    val dials: Int get() = asked.get()

    /** How many searches are going on. */
    val searches: Int get() = looking.get()

    /** Puts [tv] at [host], where it announces itself by its [name] on the network. */
    fun put(tv: SimulatedTv, host: String, name: String = tv.name): SimulatedTv {
        tvs[host] = tv
        announce(FoundTv(name, host, tv.mac))
        return tv
    }

    /** Something at [found]'s address says that it is a TV. */
    fun announce(found: FoundTv) = announced.update { all -> all.filter { it.host != found.host } + found }

    /** What is at [host] stops announcing itself, and still answers there. */
    fun hide(host: String) = announced.update { all -> all.filter { it.host != host } }

    /** Nothing is at [host] any more. */
    fun leave(host: String) {
        hide(host)
        tvs.remove(host)
    }

    override fun around(): Flow<List<FoundTv>> =
        if (barred == TvTrouble.PERMISSION) emptyFlow()
        else announced.dropWhile { it.isEmpty() }.onStart { looking.incrementAndGet() }.onCompletion { looking.decrementAndGet() }

    override fun barred(): TvTrouble? = barred

    override fun dial(host: String) = TvDial { port ->
        asked.incrementAndGet()
        (tvs[host] ?: throw ConnectException("nobody at $host")).dial.connect(port)
    }

    override fun close() = tvs.values.forEach { it.close() }
}
