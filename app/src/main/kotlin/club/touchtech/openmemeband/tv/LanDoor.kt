package club.touchtech.openmemeband.tv

import club.touchtech.openmemeband.protocol.tv.TvDial
import club.touchtech.openmemeband.protocol.tv.TvException
import club.touchtech.openmemeband.protocol.tv.TvFault
import club.touchtech.openmemeband.protocol.tv.TvIdentity
import club.touchtech.openmemeband.protocol.tv.TvKey
import club.touchtech.openmemeband.protocol.tv.TvPress
import club.touchtech.openmemeband.protocol.tv.TvSession
import club.touchtech.openmemeband.protocol.tv.TvState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A TV that announces on the network that it takes a remote control. Typed in by hand it has only an address. */
data class FoundTv(
    /** Its name on the network, which its owner may have chosen. */
    val name: String?,
    val host: String,
    /** Its Bluetooth address, or null when it doesn't tell. */
    val mac: String? = null,
)

/** Whether [found] is this TV, wherever on the network it is by now. */
internal fun SavedTv.isAt(found: FoundTv): Boolean = if (mac != null && found.mac != null) mac == found.mac else found.name != null && found.name == service

internal fun interface TvSearch {
    /** The TVs on the network, as they appear and go away, for as long as somebody collects. It ends at once when it can't look. */
    fun around(): Flow<List<FoundTv>>
}

/** Over the network of the house: where the TV was last and, if it isn't there any more, wherever it announces itself. */
internal class LanDoor(
    private val store: TvStore,
    private val search: TvSearch,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val searchMs: Long = 2_500,
    private val dial: (host: String) -> TvDial,
) : TvDoor {
    override suspend fun open(tv: SavedTv): OpenTv {
        val me = withContext(io) { store.identity() } ?: throw TvException(TvFault.UNKNOWN_PHONE, "this phone lost its secret")
        return try {
            enter(tv, tv.host, me)
        } catch (e: TvException) {
            if (e.fault != TvFault.AWAY && e.fault != TvFault.ANOTHER_TV) throw e
            enter(tv, whereIs(tv)?.takeIf { it != tv.host } ?: throw e, me)
        }
    }

    private suspend fun enter(tv: SavedTv, host: String, me: TvIdentity): OpenTv = withContext(io) {
        // The code typed proved the key it showed while pairing. Here it may show another, which is taken the first time and must stay the same.
        val known = if (tv.keys.size < 2) emptyList() else tv.keys.map { it.hexToByteArray() }
        val session = TvSession.open(dial(host), me, known)
        store.learned(tv.id, host, if (tv.keys.size < 2) tv.keys + session.key.toHexString() else tv.keys)
        LanTv(session)
    }

    private inner class LanTv(private val session: TvSession) : OpenTv {
        override val state: TvState get() = session.state
        override fun quietMs(): Long = session.quietMs()
        override suspend fun press(key: TvKey, press: TvPress) = withContext(io) { session.press(key, press) }
        override suspend fun listen(onState: (TvState) -> Unit) = withContext(io) { session.listen(onState = onState) }
        override suspend fun close() = withContext(io) { session.close() }
    }

    private suspend fun whereIs(tv: SavedTv): String? = withTimeoutOrNull(searchMs) {
        search.around().mapNotNull { around -> around.firstOrNull { tv.isAt(it) } }.firstOrNull()?.host
    }
}
