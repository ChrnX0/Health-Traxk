package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.diagnostics.LogBook

/**
 * Changes to the history that nobody could tell again: a workout recorded by the phone, its way, a night put right by hand. On a full phone they wait
 * in memory, in the order in which they were made, until there is room. What the band still has needs none of this: it is asked for again.
 */
internal class OwedToHistory(private val store: HealthStore) : Unsaved.Keeper {
    private val changes = ArrayDeque<HealthStore.() -> Unit>()

    /** See [whenRoom]. */
    fun make(change: HealthStore.() -> Unit): Unit = synchronized(changes) {
        if (!makeAll() || !made(change)) changes += change
    }

    /** Makes what waits, in its order, as far as there is room. Returns whether nothing waits any more. */
    fun makeAll(): Boolean = synchronized(changes) {
        while (changes.isNotEmpty()) {
            try {
                if (!made(changes.first())) return false
            } catch (e: RuntimeException) {
                // It would only fail again, and hold the others.
                LogBook.w("A change to the history that waited couldn't be made", e)
            }
            changes.removeFirst()
        }
        Unsaved.written(this)
        true
    }

    override suspend fun write() {
        makeAll()
    }

    /** False when the phone couldn't write it. Any other failure is of the change itself. */
    private fun made(change: HealthStore.() -> Unit): Boolean = try {
        store.change()
        true
    } catch (e: SQLiteException) {
        if (!e.isOfThePhone) throw e
        if (changes.isEmpty()) LogBook.w("The history can't be written, and what changes waits in memory", e)
        Unsaved.waits(this, noRoom = e is SQLiteFullException)
        false
    }
}

/**
 * Makes a [change] that nobody could tell again, at once or as soon as the phone has room for it: see [OwedToHistory]. It has to bear being made
 * from its beginning once more, and never inside a transaction, for it waits its turn after those of the others.
 */
internal fun HealthStore.whenRoom(change: HealthStore.() -> Unit) = owed.make(change)
