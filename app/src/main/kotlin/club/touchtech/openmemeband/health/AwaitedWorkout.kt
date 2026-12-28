package club.touchtech.openmemeband.health

import android.content.Context
import android.os.SystemClock
import androidx.core.content.edit
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.delayWithSleep
import club.touchtech.openmemeband.diagnostics.LogBook
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Has the record of a workout that the wrist ended fetched, and tells the screens that it is on its way.
 *
 * The band says "finished" before it writes the record down, and never says when that is done. A real one had none after 5 s, and had
 * it when next asked, 6 minutes later. So it is asked again and again, often at first, until the record is here.
 *
 * It says the same of a workout that it throws away for being too short. What may be such a one is looked for too, but not promised.
 * See docs/protocol/spec-activity-sleep-workouts.md §7.4.
 */
class AwaitedWorkout(
    context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val store: HealthStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Asks the band for its files. */
    private val bring: () -> Unit,
) {
    /** What the screens may say of [workout]. */
    data class State(
        val workout: PhoneGps.Ended,
        /** It took so long that nobody asks only for it any more: it comes with one of the regular syncs, if at all. */
        val late: Boolean = false,
        /** The band keeps none of fewer metres, and this may have been such a one. */
        val leastMetres: Int? = null,
    )

    private class Awaited(val workout: PhoneGps.Ended) {
        private val began = SystemClock.elapsedRealtime()
        var asked = 0

        /** For how long it has been looked for with the band in reach. */
        @Volatile var looked = 0L

        override fun toString() = "${(SystemClock.elapsedRealtime() - began) / 1000} s, asked for $asked times"
    }

    /** The one whose record is still to come, whether [state] tells of it or not. */
    private var awaited: Awaited? = null
    private var search: Job? = null
    private val prefs = context.getSharedPreferences("last_live_workout", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state.asStateFlow()

    /** One is over, or given up. Whatever was awaited before comes with the same files. */
    @Synchronized
    fun begin(ended: PhoneGps.Ended) {
        prefs.edit { remove(TOOK) }
        val one = Awaited(ended)
        awaited = one
        _state.value = atFirst(ended)
        search(one)
        // The band has no record yet as it says the end. Of one whose end came out later it may be here already.
        if (ended.at == null) scope.launch { onSynced() }
    }

    /** The band has one going. If the one awaited was only taken for over, it is that one. */
    @Synchronized
    fun goesOn() {
        if (awaited?.workout?.sure == false) drop()
    }

    /** The band is back, and its files are being asked for. */
    @Synchronized
    fun onConnected() {
        awaited?.let(::search)
    }

    @Synchronized
    fun onDisconnected() {
        search?.cancel()
    }

    /** Something new is in the store: it may be the record. */
    suspend fun onSynced() {
        val one = synchronized(this) { awaited } ?: return
        val from = one.workout.since - CLOCKS_APART_S
        // The workout before may have ended as this one began. Its own record begins with it, or goes on well past where that was heard.
        val here = withContext(io) {
            store.workoutsIn(from, Long.MAX_VALUE).any { it.fromBand && (!one.workout.fromStart || it.start >= from || it.end > one.workout.since + CLOCKS_APART_S) }
        }
        if (here) arrived(one)
    }

    @Synchronized
    private fun arrived(one: Awaited) {
        if (awaited !== one) return
        LogBook.i("Workout: its record is here after $one")
        prefs.edit { putString(TOOK, "here after $one") }
        drop()
    }

    /** Someone wants to see it now. */
    fun look() {
        synchronized(this) { awaited }?.let(::ask)
    }

    /** The person has read it. The record is fetched all the same. */
    fun close() {
        _state.value = null
    }

    private fun drop() {
        search?.cancel()
        awaited = null
        _state.value = null
    }

    /** What to say of [ended] while there is hope: nothing of one that the band surely threw away. */
    private fun atFirst(ended: PhoneGps.Ended): State? {
        val seconds = ended.seconds ?: return State(ended)
        val metres = ended.sport?.let(Sports::leastMetres)
        return when {
            metres == null -> State(ended).takeIf { seconds >= LEAST_S }
            else -> State(ended, leastMetres = metres.takeIf { seconds < SLOW_S })
        }
    }

    /**
     * The longer it takes the less often the band is asked, and in the end no more, however often it comes and goes: it may have thrown
     * the workout away, and the hub syncs after each login anyway.
     */
    private fun search(one: Awaited) {
        search?.cancel()
        // Out of reach there is nobody to ask, see [onConnected].
        if (!connection.isReady) return
        search = scope.launch {
            while (one.looked < LATE_MS) {
                val from = SystemClock.elapsedRealtime()
                try {
                    delayWithSleep((one.looked / 3).coerceIn(SOON_MS, SELDOM_MS), lookMillis = SOON_MS)
                } finally {
                    // Cut short by a lost link it counts as well, or a band that never stays for long would be waited for without end.
                    one.looked += SystemClock.elapsedRealtime() - from
                }
                ask(one)
            }
            late(one)
        }
    }

    private fun ask(one: Awaited) {
        synchronized(this) {
            if (awaited !== one) return
            one.asked++
        }
        bring()
    }

    /** One that was too short from the start isn't coming. Of any other in a sport by distance, only now does that seem likely. */
    @Synchronized
    private fun late(one: Awaited) {
        if (awaited !== one || _state.value?.late == true) return
        _state.update { s -> s?.takeIf { it.leastMetres == null }?.copy(late = true, leastMetres = one.workout.sport?.let(Sports::leastMetres)) }
    }

    /** How long the band took. Nothing of the workout itself. */
    @Synchronized
    fun report(): String = "Record of the last workout from the wrist: ${awaited?.let { "awaited for $it" } ?: prefs.getString(TOOK, null) ?: "none awaited"}"

    private companion object {
        const val TOOK = "record"

        /** How far the clocks of the band and the phone may be apart: the phone sets the band's each time they connect. */
        const val CLOCKS_APART_S = 10L

        /** The band keeps none under this, but for the sports where metres count, see [Sports.leastMetres]. */
        const val LEAST_S = 60

        /** Nobody is so slow that this wasn't enough for the metres that count. */
        const val SLOW_S = 120

        const val SOON_MS = 5_000L
        const val SELDOM_MS = 60_000L
        const val LATE_MS = 10 * 60_000L
    }
}
