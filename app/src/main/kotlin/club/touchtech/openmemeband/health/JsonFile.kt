package club.touchtech.openmemeband.health

import android.content.Context
import android.util.AtomicFile
import club.touchtech.openmemeband.diagnostics.LogBook
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * A small JSON file of things the user entered. Writing replaces it whole or not at all, and a file that
 * can't be read is set aside as "[name].damaged" rather than overwritten by the next change.
 */
internal class JsonFile(private val name: String) {
    private val _changes = MutableStateFlow(0L)

    /** Bumps after every write, so screens can reload. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    private fun file(context: Context) = File(context.filesDir, name)

    @Synchronized
    fun read(context: Context): JSONObject {
        val target = file(context)
        if (!target.isFile && !File(target.path + ".bak").isFile) return JSONObject()
        return try {
            JSONObject(AtomicFile(target).readFully().decodeToString())
        } catch (e: Exception) {
            // Only the kind of error: the message could quote what the user wrote.
            LogBook.w("$name can't be read (${e.javaClass.simpleName}); set aside")
            if (target.isFile) target.copyTo(File(target.path + ".damaged"), overwrite = true)
            target.delete()
            JSONObject()
        }
    }

    /** Reads, lets [change] edit the root object, and writes it back. */
    @Synchronized
    fun edit(context: Context, change: (JSONObject) -> Unit) {
        val root = read(context)
        change(root)
        val atomic = AtomicFile(file(context))
        val out = atomic.startWrite()
        try {
            out.write(root.toString().toByteArray())
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw e
        }
        _changes.value += 1
    }
}

internal fun JSONObject.intOrNull(key: String): Int? = if (has(key) && !isNull(key)) optInt(key) else null

internal fun JSONObject.longOrNull(key: String): Long? = if (has(key) && !isNull(key)) optLong(key) else null

/** The objects in the array under [key], leaving out any entry that [read] can't make sense of. */
internal fun <T : Any> JSONObject.objects(key: String, read: (JSONObject) -> T?): List<T> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let { o -> runCatching { read(o) }.getOrNull() } }
}
