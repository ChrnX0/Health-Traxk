package club.touchtech.openmemeband.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlin.properties.ReadOnlyProperty
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Settings that a full phone doesn't undo. The library drops a change that it can't write, and a switch would go back by itself; here it holds,
 * in memory, until it can be written ([Unsaved]).
 */
internal class KeptSettings(private val library: DataStore<Preferences>) : DataStore<Preferences>, Unsaved.Keeper {
    private val turn = Mutex()

    /** What was last asked for, from the first change that couldn't be written on: from then on it is never behind the library. */
    private val asked = MutableStateFlow<Preferences?>(null)

    override val data: Flow<Preferences> = library.data.combine(asked) { there, here -> here ?: there }.distinctUntilChanged()

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = turn.withLock {
        var wanted: Preferences? = null
        try {
            val stored = library.updateData { there -> transform(asked.value ?: there).also { wanted = it } }
            if (asked.value != null) asked.value = stored
            Unsaved.written(this)
            stored
        } catch (e: IOException) {
            // Without it the file couldn't even be read.
            val here = wanted ?: throw e
            asked.value = here
            Unsaved.waits(this, e)
            here
        }
    }

    override suspend fun write() {
        updateData { it }
    }
}

/** The settings called [name], the same ones for all who ask. */
internal fun keptSettings(name: String): ReadOnlyProperty<Context, DataStore<Preferences>> {
    val library = preferencesDataStore(name)
    var ours: KeptSettings? = null
    return ReadOnlyProperty { context, property ->
        synchronized(library) { ours ?: KeptSettings(library.getValue(context, property)).also { ours = it } }
    }
}
