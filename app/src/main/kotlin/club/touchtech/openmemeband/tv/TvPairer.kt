package club.touchtech.openmemeband.tv

import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.tv.PairedTv
import club.touchtech.openmemeband.protocol.tv.TvDial
import club.touchtech.openmemeband.protocol.tv.TvException
import club.touchtech.openmemeband.protocol.tv.TvFault
import club.touchtech.openmemeband.protocol.tv.TvPairing
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Why a TV wasn't paired. */
enum class PairingTrouble {
    PERMISSION,
    NO_NETWORK,

    /** Nothing answers at its address. */
    AWAY,

    /** The TV took its code off the screen, or this phone gave it up. */
    CODE_GONE,

    /** Something answers, and not as a TV with Google TV or Android TV does. */
    NOT_A_TV,

    /** This phone can't keep a secret safe. */
    PHONE,
}

/** How far the pairing with a TV is. */
sealed interface Pairing {
    data object None : Pairing

    /** The TV was asked to show a code. */
    data class Asking(val tv: FoundTv) : Pairing

    /** The code is on the TV. [wrong] is about the last one typed, and [checking] while one is being tried. */
    data class Code(val tv: FoundTv, val checking: Boolean = false, val wrong: Boolean = false) : Pairing
    data class Failed(val tv: FoundTv, val why: PairingTrouble) : Pairing
    data class Done(val tv: SavedTv) : Pairing
}

/** Pairs with one TV at a time: the TV shows a code, and the person types it on the phone. */
class TvPairer internal constructor(
    private val store: TvStore,
    private val scope: CoroutineScope,
    private val barred: () -> TvTrouble?,
    private val onPaired: () -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** How long a code may stay on the TV with nobody typing it. */
    private val patienceMs: Long = 5 * 60_000L,
    private val dial: (host: String) -> TvDial,
) {
    private val _state = MutableStateFlow<Pairing>(Pairing.None)
    val state: StateFlow<Pairing> = _state.asStateFlow()
    private var now: Talk? = null

    /** Asks [tv] to show its code, in the place of any other. */
    fun begin(tv: FoundTv) = synchronized(this) {
        end()
        now = Talk(tv).also { it.start() }
    }

    /** What was typed. Without effect when no TV shows a code. */
    fun code(typed: String) = synchronized(this) { now?.typed(typed) ?: Unit }

    /** Gives up, which takes the code off the TV. */
    fun stop() = synchronized(this) {
        end()
        _state.value = Pairing.None
    }

    private fun end() {
        now?.leave()
        now = null
    }

    private inner class Talk(private val tv: FoundTv) {
        private var pairing: TvPairing? = null
        private var code = CompletableDeferred<String>()
        private var left = false

        fun start() {
            _state.value = Pairing.Asking(tv)
            scope.launch(io) {
                tell(run())
                pairing?.close()
            }
        }

        fun typed(code: String) {
            if (_state.value is Pairing.Code && this.code.complete(code)) _state.value = Pairing.Code(tv, checking = true)
        }

        fun leave() {
            left = true
            code.cancel()
            // Closing waits for nobody, but the main thread may not touch the network at all.
            scope.launch(io) { pairing?.close() }
        }

        private fun tell(state: Pairing) = synchronized(this@TvPairer) { if (!left) _state.value = state }

        private suspend fun run(): Pairing {
            when (barred()) {
                TvTrouble.PERMISSION -> return Pairing.Failed(tv, PairingTrouble.PERMISSION)
                TvTrouble.NO_NETWORK -> return Pairing.Failed(tv, PairingTrouble.NO_NETWORK)
                else -> Unit
            }
            val me = runCatching { store.identityForPairing() }.getOrElse {
                LogBook.w("TV pairing: no safe place for the secret (${it.javaClass.simpleName})")
                return Pairing.Failed(tv, PairingTrouble.PHONE)
            }
            return try {
                val pairing = TvPairing.start(dial(tv.host), me, TvStore.NAME)
                if (synchronized(this@TvPairer) { this.pairing = pairing; left }) return Pairing.None
                tell(Pairing.Code(tv))
                Pairing.Done(keep(finish(pairing)))
            } catch (e: TvException) {
                LogBook.i("TV pairing: ${e.fault}")
                Pairing.Failed(tv, when (e.fault) {
                    TvFault.AWAY -> PairingTrouble.AWAY
                    TvFault.CODE_GONE, TvFault.WRONG_CODE -> PairingTrouble.CODE_GONE
                    TvFault.NOT_UNDERSTOOD, TvFault.UNKNOWN_PHONE, TvFault.ANOTHER_TV -> PairingTrouble.NOT_A_TV
                })
            }
        }

        /** Takes one code after the other while the TV still shows its own. */
        private suspend fun finish(pairing: TvPairing): PairedTv {
            while (true) {
                val typed = withTimeoutOrNull(patienceMs) { code.await() } ?: throw TvException(TvFault.CODE_GONE, "nobody typed it")
                try {
                    return pairing.finish(typed)
                } catch (e: TvException) {
                    if (e.fault != TvFault.WRONG_CODE || !pairing.open) throw e
                    synchronized(this@TvPairer) {
                        if (left) return@synchronized
                        code = CompletableDeferred()
                        _state.value = Pairing.Code(tv, wrong = true)
                    }
                }
            }
        }

        private fun keep(paired: PairedTv): SavedTv {
            val name = tv.name ?: paired.name.ifBlank { null } ?: "TV"
            store.keep(SavedTv(UUID.randomUUID().toString(), name, tv.host, tv.name, paired.mac ?: tv.mac, listOf(paired.key.toHexString())))
            LogBook.i("TV pairing: done")
            onPaired()
            return checkNotNull(store.read().current)
        }
    }
}
