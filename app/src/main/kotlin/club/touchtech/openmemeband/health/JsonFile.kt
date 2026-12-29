package club.touchtech.openmemeband.health

import android.content.Context
import android.util.AtomicFile
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.data.isNoRoom
import club.touchtech.openmemeband.diagnostics.LogBook
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * A small JSON file of things the user entered, or of notes the app keeps. Writing replaces it whole or not at all, and a file that
 * can't be read is set aside as "[name].damaged" rather than overwritten by the next change. What the phone has no room for stays here, where
 * all who read it find it, until it can be written ([Unsaved]).
 */
internal class JsonFile(private val name: String) : Unsaved.Keeper {
    private val _changes = MutableStateFlow(0L)

    /** Bumps after every write, so screens can reload. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    /** What is newer than its file. */
    private var unsaved: Pair<File, JSONObject>? = null

    private fun file(context: Context) = File(context.filesDir, name)

    @Synchronized
    fun read(context: Context): JSONObject {
        val target = file(context)
        unsaved?.let { (its, root) -> if (its == target) return JSONObject(root.toString()) }
        if (!target.isFile && !File(target.path + ".bak").isFile) return JSONObject()
        return try {
            val text = AtomicFile(target).readFully().decodeToString()
            // Some older versions wrote only the list, with nothing around it.
            if (text.startsWith("[")) JSONObject().put(LIST, JSONArray(text)) else JSONObject(text)
        } catch (e: Exception) {
            // Only the kind of error: the message could quote what the user wrote.
            LogBook.w("$name can't be read (${e.javaClass.simpleName}); set aside")
            // Under another name rather than copied, for which a full phone has no room.
            val aside = File(target.path + ".damaged").apply { delete() }
            if (!target.renameTo(aside)) target.delete()
            JSONObject()
        }
    }

    /**
     * Gives what [make] makes of the file, which is read again only once it is another: by [edit], or put there by another hand. For what
     * grows by the day and many ask for, some of them while a page is drawn: a diary of five years takes milliseconds and megabytes at each
     * reading. All who ask are given the same one, so nobody may change it.
     */
    fun <T> kept(make: (JSONObject) -> T): (Context) -> T {
        var last: Pair<List<Any>, T>? = null
        return { context ->
            synchronized(this) {
                val edition = file(context).let { listOf(it.path, changes.value, it.lastModified(), it.length()) }
                (last?.takeIf { it.first == edition } ?: (edition to make(read(context))).also { last = it }).second
            }
        }
    }

    /** Reads, lets [change] edit the root object, and writes it back. */
    @Synchronized
    fun edit(context: Context, change: (JSONObject) -> Unit) {
        val root = read(context)
        change(root)
        store(file(context), root)
        _changes.value += 1
    }

    override suspend fun write() = again()

    @Synchronized
    private fun again() {
        unsaved?.let { (target, root) -> store(target, root) }
    }

    private fun store(target: File, root: JSONObject) {
        val atomic = AtomicFile(target)
        try {
            val out = atomic.startWrite()
            try {
                out.write(root.toString().toByteArray())
                atomic.finishWrite(out)
            } catch (e: IOException) {
                atomic.failWrite(out)
                throw e
            }
            unsaved = null
            Unsaved.written(this)
        } catch (e: IOException) {
            if (unsaved == null) LogBook.w("$name can't be written, and is kept in memory until it can (${if (e.isNoRoom()) "no room" else e.javaClass.simpleName})")
            unsaved = target to root
            Unsaved.waits(this, e)
        }
    }

    /** Leaves nothing behind, not even a copy set aside earlier. */
    @Synchronized
    fun delete(context: Context) {
        unsaved = null
        Unsaved.written(this)
        listOf("", ".bak", ".new", ".damaged").forEach { File(file(context).path + it).delete() }
        _changes.value += 1
    }

    /** Takes away a copy that was set aside earlier, where only a part of what the file holds is to go: it may hold that part too. */
    fun forgetDamaged(context: Context) {
        File(file(context).path + ".damaged").delete()
    }

    companion object {
        /** Where the list goes in a file that holds nothing else. */
        const val LIST = "list"
    }
}

internal fun JSONObject.intOrNull(key: String): Int? = if (has(key) && !isNull(key)) optInt(key) else null

internal fun JSONObject.longOrNull(key: String): Long? = if (has(key) && !isNull(key)) optLong(key) else null

/** The objects in the array under [key], leaving out any entry that [read] can't make sense of. */
internal fun <T : Any> JSONObject.objects(key: String, read: (JSONObject) -> T?): List<T> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let { o -> runCatching { read(o) }.getOrNull() } }
}
