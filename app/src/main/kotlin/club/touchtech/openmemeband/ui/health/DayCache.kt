package club.touchtech.openmemeband.ui.health

import android.os.SystemClock
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What a day pager shows per day, kept for the days last looked at so that going back to a day, or
 * on to one that was read ahead, shows it at once. Each entry remembers the store version it was
 * loaded at ([versions]) and is loaded again once the store has moved on, or once it is over a
 * minute old: some of what a day shows counts from the clock (hours of recovery left), not only
 * from what is stored. Today's page is read again every minute while it is watched, for the same
 * reason. What was loaded before midnight tells of a day that wasn't over, and is loaded again too.
 * [cached] still gives the old entry meanwhile.
 */
internal class DayCache<T : Any>(private val versions: StateFlow<Long>, private val load: (LocalDate) -> T) {
    private class Entry<T>(val version: Long, val loadedAt: Long, val loadedOn: LocalDate, val value: T)

    private val cache = object : LinkedHashMap<LocalDate, Entry<T>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LocalDate, Entry<T>>?) = size > KEPT
    }

    /** Who asks for a day that is being read waits for it, instead of reading it once more. The days beside it don't wait. */
    private val turns = List(8) { Mutex() }

    /** What's cached for [date], possibly from before the last sync; null if never loaded. */
    fun cached(date: LocalDate): T? = synchronized(cache) { cache[date]?.value }

    /** The day, loaded again whenever the store changes, and every minute while it is today. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun flow(date: LocalDate): Flow<T> = versions.flatMapLatest { version ->
        kotlinx.coroutines.flow.flow {
            emit(at(date, version))
            while (date == LocalDate.now()) {
                delay(FRESH_MS)
                emit(at(date, version))
            }
        }
    }.flowOn(Dispatchers.IO)

    /** Loads [date] now if it isn't there yet, so a page that opens on it has something to show. */
    suspend fun warm(date: LocalDate) {
        withContext(Dispatchers.IO) { at(date, versions.value) }
    }

    /** Loads [date] if nothing is known of it yet. What is known may be old: [flow] loads it again. */
    suspend fun know(date: LocalDate) {
        if (cached(date) == null) warm(date)
    }

    private suspend fun at(date: LocalDate, version: Long): T =
        fresh(date, version) ?: turns[Math.floorMod(date.toEpochDay(), turns.size)].withLock { fresh(date, version) ?: read(date, version) }

    private fun fresh(date: LocalDate, version: Long): T? =
        synchronized(cache) { cache[date] }
            ?.takeIf { it.version >= version && it.loadedOn == LocalDate.now() && SystemClock.elapsedRealtime() - it.loadedAt < FRESH_MS }?.value

    private fun read(date: LocalDate, version: Long): T {
        val now = SystemClock.elapsedRealtime()
        val today = LocalDate.now()
        val loaded = load(date)
        synchronized(cache) {
            // A slower load from before a sync must not replace what was read after it.
            val have = cache[date]
            if (have == null || have.version <= version) cache[date] = Entry(version, now, today, loaded)
        }
        return loaded
    }

    private companion object {
        const val KEPT = 24
        const val FRESH_MS = 60_000L
    }
}
