package club.touchtech.openmemeband.diagnostics

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    private const val FILE_NAME = "connection_history.json"
    private const val MAX_EVENTS = 120

    private val _changes = MutableStateFlow(0L)

    /** Bumps after every write, so a page left open can read the list again. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    private fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun list(context: Context): List<Event> {
        val target = file(context)
        if (!target.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(target.readText())
            (0 until arr.length()).mapNotNull { index ->
                val obj = arr.optJSONObject(index) ?: return@mapNotNull null
                Event(
                    timestampMillis = obj.optLong("ts", 0L),
                    connected = obj.optBoolean("connected", false),
                    note = obj.optString("note", ""),
                )
            }
        }.getOrDefault(emptyList()).let(::withoutRepeats)
    }

    /**
     * Older versions wrote one drop several times. Newest first, so of drops in a row the last here is the real one;
     * the next [record] writes the list back without the others.
     */
    private fun withoutRepeats(newestFirst: List<Event>) =
        newestFirst.filterIndexed { i, ev -> ev.connected || newestFirst.getOrNull(i + 1)?.connected != false }

    @Synchronized
    fun record(context: Context, connected: Boolean, note: String = "") {
        val entry = Event(System.currentTimeMillis(), connected, note.take(120))
        write(context, (listOf(entry) + list(context)).take(MAX_EVENTS))
    }

    @Synchronized
    fun prune(context: Context, oldest: Long) {
        val all = list(context)
        val kept = all.filter { it.timestampMillis >= oldest }
        if (kept.size < all.size) write(context, kept)
    }

    private fun write(context: Context, updated: List<Event>) {
        val arr = JSONArray()
        updated.forEach { ev ->
            arr.put(
                JSONObject()
                    .put("ts", ev.timestampMillis)
                    .put("connected", ev.connected)
                    .put("note", ev.note),
            )
        }
        val target = file(context)
        val tmp = File(target.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(arr.toString(2))
        tmp.renameTo(target)
        _changes.value += 1
    }

    @Synchronized
    fun clear(context: Context) {
        val target = file(context)
        if (target.exists()) target.delete()
        _changes.value += 1
    }
}
