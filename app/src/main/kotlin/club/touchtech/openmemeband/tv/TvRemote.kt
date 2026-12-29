package club.touchtech.openmemeband.tv

import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.tv.TvException
import club.touchtech.openmemeband.protocol.tv.TvFault
import club.touchtech.openmemeband.protocol.tv.TvKey
import club.touchtech.openmemeband.protocol.tv.TvPress
import club.touchtech.openmemeband.protocol.tv.TvState
import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/** Why the TV doesn't obey. */
enum class TvTrouble {
    /** None was paired yet. */
    NO_TV,

    /** Android asks for a permission before an app talks to devices of the house. */
    PERMISSION,

    /** The phone isn't on a network of the house. */
    NO_NETWORK,

    /** It doesn't answer, or stopped answering. */
    AWAY,

    /** It doesn't let this phone in, or this phone lost what the TV knew it by. */
    PAIR_AGAIN,

    /** The key waited too long and was thrown away. */
    LATE,
}

/** How things stand between this phone and the TV in use. */
sealed interface RemoteState {
    /** Nobody has the remote in hand. */
    data object Resting : RemoteState
    data object Connecting : RemoteState
    data class Ready(val tv: TvState) : RemoteState
    data class Failed(val why: TvTrouble) : RemoteState
}

/** A TV that let this phone in. */
internal interface OpenTv {
    val state: TvState

    /** How long neither side has said anything. */
    fun quietMs(): Long

    /** Throws [IOException] when the connection has ended. */
    suspend fun press(key: TvKey, press: TvPress)

    /** Tells each change of [state], and returns when the connection is over, whichever side ended it. */
    suspend fun listen(onState: (TvState) -> Unit)

    suspend fun close()
}

/** Lets this phone in to a TV. */
internal fun interface TvDoor {
    /** Takes seconds when the TV doesn't answer. Throws [TvException]. */
    suspend fun open(tv: SavedTv): OpenTv
}

/**
 * The hand on the remote control: one connection to the TV in use, made when somebody picks the remote up and ended a while after they
 * leave it. Keys go in the order they were pressed. One that can't go soon is thrown away, for nobody wants the TV to turn off by itself
 * later, and none is ever sent twice: if it isn't known to have gone, whoever pressed it is told, and decides.
 */
class TvRemote internal constructor(
    private val current: () -> SavedTv?,
    private val scope: CoroutineScope,
    private val door: TvDoor,
    /** What already stands between this phone and any TV. */
    private val barred: () -> TvTrouble? = { null },
    /** Keeps the phone awake for so many milliseconds from now, or with 0 lets it sleep. */
    private val awake: (Long) -> Unit = {},
) {
    private val _state = MutableStateFlow<RemoteState>(RemoteState.Resting)
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    private val order = Mutex()
    private var visit: Visit? = null
    private var leaving: Job? = null
    private var grip: Grip? = null
    private var visits = 0
    private var sent = 0
    private var refused = 0

    /** Somebody has the remote in hand, or is looking at it. After a failure it tries again. */
    fun use() {
        pickUp()
    }

    /** Nobody has, for now: a wrist turns its screen off long before its owner is done. */
    fun putAway() = synchronized(this) { if (leaving?.isActive == true) stay(PUT_AWAY_MS) }

    /** Ends the connection now. */
    fun rest() = synchronized(this) {
        leaving?.cancel()
        awake(0)
        letGo()
        visit?.leave()
        visit = null
        _state.value = RemoteState.Resting
    }

    /**
     * Null when the key went to a TV that was listening. Waits for a TV that is being opened, but only for [withinMs]. Keys go in the order
     * of the calls. Power turns the TV on and off by turns, so it says how the TV was for whoever pressed it, if they knew: when that
     * changed in the meantime the TV already is as they wanted, and nothing is sent.
     */
    suspend fun press(key: TvKey, withinMs: Long = LATE_MS, wasOn: Boolean? = null): TvTrouble? {
        letGo()
        return pickUp().send(key, TvPress.TAP, withinMs, wasOn)
    }

    /**
     * A finger stays on [key]. To be said again at least once a second for as long as it does: the hold ends without it, so a wrist that
     * falls silent leaves nothing pressed. Null while the TV takes it.
     */
    suspend fun hold(key: TvKey, withinMs: Long = LATE_MS): TvTrouble? {
        val now = synchronized(this) {
            val visit = pickUp()
            grip?.takeIf { it.key == key && !it.left.isCompleted } ?: Grip(key, visit, withinMs).also { new ->
                grip?.left?.complete(Unit)
                grip = new
            }
        }
        now.goesOn()
        return now.why()
    }

    /** The finger left the key. */
    fun letGo() {
        synchronized(this) { grip.also { grip = null } }?.left?.complete(Unit)
    }

    private fun pickUp(): Visit = synchronized(this) {
        stay(IN_USE_MS)
        visit(asked = true)
    }

    private fun stay(ms: Long) {
        awake(ms)
        leaving?.cancel()
        leaving = scope.launch {
            delay(ms)
            // A TV that didn't answer has nothing open to end, and goes on being told as such until somebody tries it again.
            synchronized(this@TvRemote) { if (_state.value !is RemoteState.Failed) rest() }
        }
    }

    /** The connection there is to the TV in use, or a new one. */
    private fun visit(asked: Boolean): Visit {
        val tv = current()
        visit?.let { last ->
            if (last.tv?.id == tv?.id && last.lasts) return last.also { if (asked) it.again = true }
            last.leave()
        }
        return Visit(tv, asked).also {
            visit = it
            it.begin()
        }
    }

    /** One connection to [tv], from the first try to its end. [again] is whether it may be made once more by itself if it drops. */
    private inner class Visit(val tv: SavedTv?, var again: Boolean) {
        private val tried = CompletableDeferred<Unit>()

        @Volatile private var open: OpenTv? = null

        @Volatile private var why: TvTrouble? = null

        @Volatile private var over = false

        /** Still being opened, or open to a TV that isn't silent. */
        val lasts: Boolean get() = !over && (open?.let { it.quietMs() < SILENT_MS } ?: true)

        fun begin() {
            _state.value = RemoteState.Connecting
            visits++
            scope.launch {
                val trouble = enter()
                val came = synchronized(this@TvRemote) {
                    if (over) return@synchronized null
                    why = trouble
                    over = trouble != null
                    _state.value = open?.takeIf { trouble == null }?.let { RemoteState.Ready(it.state) } ?: RemoteState.Failed(trouble ?: TvTrouble.AWAY)
                    open
                }
                tried.complete(Unit)
                came?.listen { state -> synchronized(this@TvRemote) { if (!over) _state.value = RemoteState.Ready(state) } }
                if (came != null) dropped()
                open?.close()
            }
        }

        private suspend fun enter(): TvTrouble? {
            if (tv == null) return TvTrouble.NO_TV
            barred()?.let { return it }
            return try {
                open = door.open(tv)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogBook.i("TV remote: not let in (${(e as? TvException)?.fault ?: e.javaClass.simpleName})")
                if ((e as? TvException)?.fault == TvFault.UNKNOWN_PHONE) TvTrouble.PAIR_AGAIN else TvTrouble.AWAY
            }
        }

        /** The connection is over. If it wasn't this side's doing and the remote is still in use, it is made again. */
        private fun dropped() = synchronized(this@TvRemote) {
            if (!over) {
                over = true
                LogBook.i("TV remote: the connection dropped")
                if (again) visit(asked = false) else _state.value = RemoteState.Failed(TvTrouble.AWAY)
            }
        }

        fun leave() {
            over = true
            why = why ?: TvTrouble.AWAY
            tried.complete(Unit)
            open?.let { scope.launch { it.close() } }
        }

        suspend fun send(key: TvKey, press: TvPress, withinMs: Long = LATE_MS, wasOn: Boolean? = null): TvTrouble? {
            var mine = false
            try {
                withTimeoutOrNull(withinMs) {
                    order.lock()
                    mine = true
                    tried.await()
                } ?: return TvTrouble.LATE.also { refused++ }
                val tv = open?.takeIf { !over } ?: return (why ?: TvTrouble.AWAY).also { refused++ }
                if (wasOn == null || wasOn == tv.state.on) {
                    tv.press(key, press)
                    sent++
                }
                return null
            } catch (_: IOException) {
                refused++
                return TvTrouble.AWAY
            } finally {
                if (mine) order.unlock()
            }
        }
    }

    /** A key under a finger: arrows and volume go on by themselves, OK and Home are one long press, and the others a plain one. */
    private inner class Grip(val key: TvKey, private val visit: Visit, withinMs: Long) {
        val left = CompletableDeferred<Unit>()
        private val began = CompletableDeferred<Unit>()
        private var trouble: TvTrouble? = null
        private var silence: Job? = null

        init {
            // Begun at once, not left for later: a tap made right after would get in line first and reach the TV before this key.
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val long = key in LONG
                trouble = visit.send(key, if (long) TvPress.HOLD else TvPress.TAP, withinMs)
                began.complete(Unit)
                if (trouble == null && long) {
                    delay(LONG_MS)
                    left.await()
                    visit.send(key, TvPress.LET_GO)
                }
                while (trouble == null && key in GOES_ON) {
                    withTimeoutOrNull(REPEAT_MS) { left.await() }
                    if (left.isCompleted) break
                    trouble = visit.send(key, TvPress.TAP)
                }
            }
        }

        fun goesOn() {
            silence?.cancel()
            silence = scope.launch {
                delay(SILENCE_MS)
                left.complete(Unit)
            }
        }

        suspend fun why(): TvTrouble? {
            began.await()
            return trouble
        }
    }

    fun report(): List<String> = listOf("TV remote: $visits connections, $sent keys sent, $refused not sent, now ${_state.value.javaClass.simpleName}")

    internal companion object {
        private const val IN_USE_MS = 60_000L
        private const val PUT_AWAY_MS = 20_000L

        /** A key older than this is a surprise. */
        const val LATE_MS = 4_000L

        /** A TV speaks at least every 5 seconds. */
        private const val SILENT_MS = 7_000L

        private val GOES_ON = setOf(TvKey.UP, TvKey.DOWN, TvKey.LEFT, TvKey.RIGHT, TvKey.VOLUME_UP, TvKey.VOLUME_DOWN)
        private const val REPEAT_MS = 150L

        private val LONG = setOf(TvKey.OK, TvKey.HOME)

        /** Android calls it a long press after half a second. */
        private const val LONG_MS = 700L

        /** The wrist says twice in this time that the finger is still there. */
        private const val SILENCE_MS = 1_200L
    }
}
