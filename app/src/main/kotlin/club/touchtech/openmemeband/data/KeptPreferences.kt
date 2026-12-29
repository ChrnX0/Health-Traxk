package club.touchtech.openmemeband.data

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android writes the app's preferences by itself, some moments after a change, and says nothing when it can't: the change holds until the app
 * closes and is gone after that. Here each change is looked after until it is written ([Unsaved]).
 */
internal object KeptPreferences {
    private class Kept(private val context: Context, private val prefs: SharedPreferences) : Unsaved.Keeper, SharedPreferences.OnSharedPreferenceChangeListener {
        override fun onSharedPreferenceChanged(changed: SharedPreferences?, key: String?) = changedOnes.update { it + this }

        /** Asked to write nothing new, Android writes what it still owes, and says whether it could. */
        override suspend fun write() = withContext(Dispatchers.IO) {
            if (prefs.edit().commit()) Unsaved.written(this@Kept) else Unsaved.waits(this@Kept, noRoom = context.dataDir.usableSpace < ROOM)
        }
    }

    private val followed = ConcurrentHashMap<SharedPreferences, Kept>()
    private val changedOnes = MutableStateFlow(emptySet<Kept>())

    /** The same [prefs], looked after from now on. */
    fun follow(context: Context, prefs: SharedPreferences): SharedPreferences = prefs.also {
        // Android itself holds on to a listener only for as long as someone else does.
        followed.computeIfAbsent(it) { Kept(context, prefs).also(prefs::registerOnSharedPreferenceChangeListener) }
    }

    fun start(scope: CoroutineScope) = scope.launch {
        changedOnes.collect { some ->
            if (some.isEmpty()) return@collect
            // Android has its try first, and nearly always there is nothing left to write.
            delay(1.seconds)
            changedOnes.getAndUpdate { emptySet() }.forEach { it.write() }
        }
    }

    /** With less than this in bytes the phone counts as full: a file of preferences takes a block or two. */
    private const val ROOM = 65_536L
}
