package club.touchtech.openmemeband.diagnostics

import android.content.Context
import club.touchtech.openmemeband.health.JsonFile
import club.touchtech.openmemeband.health.objects
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local ring-buffer of Bluetooth connection state transitions (connected / disconnected / reason)
 * to help diagnose drop patterns across screen-off, distance, or workouts.
 * Idea 008: Connection history. Excluded from backups.
 */
internal object ConnectionHistoryStore {
    data class Event(
        val timestampMillis: Long,
        val connected: Boolean,
        val note: String = "",
    )

    /** Notes the app writes on every connection and disconnection; they say no more than the state itself. */
    val PLAIN_NOTES = setOf("ready", "disconnected")

    private const val MAX_EVENTS = 120

    private val file = JsonFile("connection_history.json")

    /** Bumps after every write, so a page left open can read the list again. */
    val changes: StateFlow<Long> get() = file.changes

    fun list(context: Context): List<Event> = events(file.read(context))

    private fun events(root: JSONObject): List<Event> = withoutRepeats(
        root.objects(JsonFile.LIST) { Event(it.optLong("ts", 0L), it.optBoolean("connected", false), it.optString("note", "")) },
    )

    /**
     * Older versions wrote one drop several times. Newest first, so of drops in a row the last here is the real one;
     * the next [record] writes the list back without the others.
     */
    private fun withoutRepeats(newestFirst: List<Event>) =
        newestFirst.filterIndexed { i, ev -> ev.connected || newestFirst.getOrNull(i + 1)?.connected != false }

    fun record(context: Context, connected: Boolean, note: String = "") {
        val entry = Event(System.currentTimeMillis(), connected, note.take(120))
        change(context) { (listOf(entry) + it).take(MAX_EVENTS) }
    }

    fun prune(context: Context, oldest: Long) {
        if (list(context).any { it.timestampMillis < oldest }) change(context) { all -> all.filter { it.timestampMillis >= oldest } }
    }

    private fun change(context: Context, change: (List<Event>) -> List<Event>) = file.edit(context) { root ->
        val events = change(events(root)).map { JSONObject().put("ts", it.timestampMillis).put("connected", it.connected).put("note", it.note) }
        root.put(JsonFile.LIST, JSONArray(events))
    }

    fun clear(context: Context) = file.delete(context)
}
