package club.touchtech.openmemeband.data

import android.database.sqlite.SQLiteFullException
import java.io.IOException
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What changed and couldn't be written, nearly always because the phone has no room left. The app goes on with it from memory, and it is
 * written as soon as that is possible. Until then it is lost if the app closes, so the person is told ([state]).
 */
internal object Unsaved {
    /** Holds something that isn't written yet, and writes it when asked. */
    fun interface Keeper {
        suspend fun write()
    }

    /** [noRoom]: the phone is full. Otherwise it refused for another reason, and room wouldn't help. */
    data class State(val noRoom: Boolean)

    private val waiting = MutableStateFlow(emptyMap<Keeper, State?>())

    /** Null when all is written. */
    val state: Flow<State?> = waiting.map { all -> all.values.filterNotNull().let { told -> told.firstOrNull { it.noRoom } ?: told.firstOrNull() } }
        .distinctUntilChanged()

    fun waits(keeper: Keeper, error: IOException) = waits(keeper, error.isNoRoom())

    fun waits(keeper: Keeper, noRoom: Boolean) = waiting.update { it + (keeper to State(noRoom)) }

    /** Like [waits], for what isn't the person's: they lose nothing by it, so nobody is told. */
    fun owes(keeper: Keeper) = waiting.update { it + (keeper to null) }

    fun written(keeper: Keeper) = waiting.update { it - keeper }

    /** One that still can't be written doesn't hold the others. */
    suspend fun tryAgain() = waiting.value.keys.forEach { keeper ->
        try {
            keeper.write()
        } catch (e: IOException) {
            waits(keeper, e)
        }
    }

    /** Tries again by itself while something waits: room comes back without a word. */
    fun start(scope: CoroutineScope) = scope.launch {
        waiting.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { some ->
            while (some) {
                delay(1.minutes)
                tryAgain()
            }
        }
    }
}

/** Android gives the reason as text, inside or as the cause: "write failed: ENOSPC (No space left on device)". */
internal fun Throwable.isNoRoom(): Boolean = generateSequence(this) { it.cause }.any { error ->
    error is SQLiteFullException || NO_ROOM.any { it in error.message.orEmpty() }
}

private val NO_ROOM = listOf("No space left on device", "ENOSPC", "Disk quota exceeded", "EDQUOT")
