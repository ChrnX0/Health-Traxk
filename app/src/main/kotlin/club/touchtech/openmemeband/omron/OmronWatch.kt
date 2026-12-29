package club.touchtech.openmemeband.omron

import android.os.SystemClock
import club.touchtech.openmemeband.diagnostics.LogBook
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Whether what the device measures comes without anybody doing anything for it, as far as the phone can tell. */
internal fun OmronReader.State.comesByItself(watch: OmronWatch.State): Boolean = on && alone && trouble?.waitsForPerson != true && watch.trouble == null

/**
 * Has a device read by itself whenever it calls, once the person says so: with the app closed and the phone asleep. Android does the listening, for
 * that one device and in the way that costs least, and wakes the app when it hears it. What is added here is when to listen. A device goes on calling
 * for a while after it was read, so it is left alone for a minute, and for longer each time that it calls on with nothing new. And Android may end a
 * search without a word, so every hour it begins anew.
 */
internal class OmronWatch(
    private val reader: OmronReader,
    private val air: OmronAir,
    private val scope: CoroutineScope,
    /** Calls [rested] after this many milliseconds, waking the phone for it or not, and tells it both again. Null takes back what was set before. */
    private val alarm: (inMs: Long?, wakes: Boolean) -> Unit,
    /**
     * Tells the person, who may have the app closed, that it is no longer read until they do something about it. Null takes that back. Whoever tells
     * remembers what they told, for that has to outlive the app: the same again is nothing new.
     */
    private val tell: (OmronTrouble?) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Goes on while the phone sleeps. */
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class State(
        /** Android tells the app when the device calls. */
        val listening: Boolean = false,
        /** When it will listen again, by the phone's clock, in milliseconds. Null unless the device is left alone for a while. */
        val again: Long? = null,
        /** Why the phone can't listen. */
        val trouble: OmronTrouble? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** One at a time changes what follows: the device, the alarm, Bluetooth and the person may all come at once. */
    private val turns = Mutex()

    /** Until when the device is left alone. Like the other times here, it goes by [elapsed]. */
    private var restsUntil = 0L

    /** How long it was left alone the last time, twice as long as the time before. Zero once it slept or brought something new. */
    private var pause = 0L

    /** The same for a phone that can't listen, or that gives it up. Zero once it went on for a while, heard something or fails for another reason. */
    private var refusal = 0L

    /** Since when it is listened for, however many searches that took. */
    private var since: Long? = null

    /** When the last search began. */
    private var began: Long? = null

    /** The device was awake and couldn't be read, and had its second chance. */
    private var retried = false

    private val OmronReader.State.wanted: Boolean get() = on && alone && trouble?.mendsItself != false
    private val wanted: Boolean get() = reader.state.value.wanted
    private val justBegun: Boolean get() = began?.let { elapsed() - it < HURRY_MS } == true

    /** Goes on for as long as the app does. With no device paired it does nothing at all. */
    fun start() {
        scope.launch(io) {
            reader.state.first { it.paired }
            // A key that doesn't open is tried again after half an hour. Whoever pairs the device once more gives it another, and that one is tried at once.
            reader.state.map { Triple(it.wanted, it.alone, it.trouble == OmronTrouble.NOT_KEPT) }.distinctUntilChanged().collectLatest { (wanted) ->
                // What the app was started for may have come first, and then Bluetooth is no news until it changes.
                if (wanted) air.radio.withIndex().collect { turns.withLock { settle(anew = it.index > 0) } } else look()
            }
        }
    }

    /** The person is looking, or something changed that may stand in the way of listening no longer. */
    suspend fun look() = turns.withLock {
        // The last reading by hand may have found the key shut for a moment, while it is listened for or isn't.
        if (reader.state.value.trouble == OmronTrouble.NOT_KEPT) reader.address()
        settle(anew = false)
    }

    /** The time is up for which the device was to be left alone, which is worth waking the phone, or after which the search is to begin anew. */
    suspend fun rested(after: Long, woke: Boolean) = turns.withLock {
        // An app that Android closed in the meantime goes on from there, and has already begun a search by itself as it started.
        if (after in SHORT_MS..LONG_MS) if (woke) pause = maxOf(pause, after) else refusal = maxOf(refusal, longer(after))
        settle(anew = !justBegun)
    }

    private suspend fun settle(anew: Boolean) {
        val left = restsUntil - elapsed()
        when {
            !wanted -> stop()
            left > 0 -> alarm(left, true)
            anew || !_state.value.listening -> listen()
        }
    }

    private suspend fun listen() {
        try {
            val address = reader.address() ?: throw OmronError(OmronTrouble.NOT_KEPT, "the phone can't open the key")
            // The key has just opened, and with anything else that only the person can mend nobody listens. What may be in the way now passes by itself.
            tell(null)
            air.waitFor(reader.model, address)
        } catch (e: OmronError) {
            return cannot(e)
        }
        if (_state.value.trouble != null) LogBook.i("$reader: listens for it again")
        val hurried = justBegun
        began = elapsed()
        if (since == null) since = began
        _state.value = State(listening = true)
        alarm(if (hurried) HURRY_MS else BEAT_MS, false)
    }

    private fun cannot(e: OmronError) {
        air.stopWaiting(reader.model)
        val before = _state.value
        if (before.trouble != e.trouble) LogBook.w("$reader: can't listen for it (${e.message})")
        val afresh = if (before.listening) elapsed() - (began ?: 0) >= LONG_MS else before.trouble != null && before.trouble != e.trouble
        if (afresh) refusal = 0
        since = null
        _state.value = State(trouble = e.trouble)
        // Bluetooth says when it is back, and whoever allows it comes back to the page. Of these two nobody hears when they are over.
        val byItself = e.trouble == OmronTrouble.NO_SEARCH || e.trouble == OmronTrouble.NOT_KEPT
        if (byItself) refusal = maxOf(refusal, SHORT_MS)
        alarm(if (byItself) refusal else BEAT_MS, false)
        // Some phones can't open a key for a moment. Whoever is told at once would pair the device again for nothing.
        if (e.trouble == OmronTrouble.NOT_KEPT && refusal == LONG_MS) {
            tell(e.trouble)
            reader.keyLost()
        }
    }

    private fun longer(than: Long): Long = (than * 2).coerceIn(SHORT_MS, LONG_MS)

    /** Android gave up a search that it had taken. */
    suspend fun failed(e: OmronError) = turns.withLock {
        if (wanted && _state.value.listening) cannot(e)
    }

    /** Android heard the device call. */
    suspend fun heard(near: OmronNear) {
        turns.withLock {
            if (!wanted) return stop()
            // It was on its way as the search ended, or comes from somebody else's.
            if (restsUntil > elapsed() || !reader.knows(near)) return
            air.stopWaiting(reader.model)
            since?.let {
                val silence = elapsed() - it
                LogBook.i("$reader: it called, ${silence / 1_000} s after the phone began to listen")
                if (silence >= QUIET_MS) {
                    pause = 0
                    retried = false
                }
            }
            since = null
            refusal = 0
            rest(LOST_MS)
            _state.value = State()
        }
        // Somebody holds its button, to pair it with this app or another.
        val waits = near.call?.waitsForApp == true
        val new = if (waits) null else reader.readCalled(near)
        turns.withLock {
            if (!wanted) {
                stop()
                reader.state.value.run { if (alone) tell(trouble) }
                return
            }
            if (new == null && !waits && !retried) {
                // It is awake for a few seconds only, and nobody may measure again before tomorrow.
                retried = true
                restsUntil = 0
                return listen()
            }
            retried = false
            pause = if (waits || (new ?: 0) > 0) SHORT_MS else longer(pause)
            if (pause > SHORT_MS) LogBook.i("$reader: it calls on with nothing new, and is left alone for ${pause / 60_000} min")
            rest(pause)
            _state.value = State(again = now() + pause)
        }
    }

    private fun rest(ms: Long) {
        restsUntil = elapsed() + ms
        alarm(ms, true)
    }

    private fun stop() {
        air.stopWaiting(reader.model)
        alarm(null, false)
        restsUntil = 0
        pause = 0
        refusal = 0
        since = null
        retried = false
        _state.value = State()
        if (!reader.state.value.alone) tell(null)
    }

    /** For a diagnostic. Null while it isn't wanted. */
    fun report(): String? {
        val state = _state.value
        return when {
            !wanted -> null
            state.listening -> "listens for its call"
            state.trouble != null -> "can't listen: ${state.trouble.name.lowercase()}"
            state.again != null -> "leaves it alone for ${((state.again - now()).coerceAtLeast(0) + 59_999) / 60_000} min more"
            else -> "is at it"
        }
    }

    companion object {
        /** After a visit. A device goes on calling for a while, and nobody measures again so soon. */
        const val SHORT_MS = 60_000L

        /** At the most, for one that never stops calling. */
        const val LONG_MS = 30 * 60_000L

        /** Whoever calls after this long of silence was asleep: it isn't the same call that goes on. */
        const val QUIET_MS = 2 * 60_000L

        /** If the app ends in the middle of a visit, this brings it back to listening. */
        const val LOST_MS = 2 * 60_000L

        /** How long a search goes on before it begins anew. */
        const val BEAT_MS = 60 * 60_000L

        /** Android takes five searches in this time, and some phones let the next one hear nothing, without a word about it. */
        const val HURRY_MS = 31_000L
    }
}
