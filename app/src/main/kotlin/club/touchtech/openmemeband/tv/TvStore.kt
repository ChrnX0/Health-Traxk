package club.touchtech.openmemeband.tv

import android.content.Context
import android.util.Base64
import club.touchtech.openmemeband.data.KeyVault
import club.touchtech.openmemeband.health.JsonFile
import club.touchtech.openmemeband.health.objects
import club.touchtech.openmemeband.protocol.tv.TvIdentity
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** A TV that this phone was paired with. */
data class SavedTv(
    val id: String,
    val name: String,
    /** Where it last answered. */
    val host: String,
    /** What finds it again when its address changes: its name on the network and its Bluetooth address. Null when nobody told them. */
    val service: String? = null,
    val mac: String? = null,
    /** What proves that it is this TV: the key it showed while pairing and, once it was used, the one it shows where it takes the remote's keys. */
    val keys: List<String>,
)

/** The paired TVs, and the one the wrist commands. */
data class Tvs(val list: List<SavedTv> = emptyList(), val current: SavedTv? = null)

/**
 * The TVs this phone may command, and who it is to them: one secret for all, sealed by [KeyVault]. Deliberately excluded from
 * `AppBackup.PATHS`: another phone has to pair with them by itself. There is one of these, for all changes to go through it.
 */
class TvStore(private val context: Context) {
    private val file = JsonFile("tvs.json")
    private val kept = file.kept { root ->
        val list = root.objects(TVS) { o ->
            val keys = o.getJSONArray("keys").let { a -> List(a.length()) { a.getString(it) } }
            SavedTv(o.getString("id"), o.getString("name"), o.getString("host"), o.textOrNull("service"), o.textOrNull("mac"), keys)
        }
        Tvs(list, list.firstOrNull { it.id == root.textOrNull(CURRENT) } ?: list.firstOrNull())
    }

    private val making = Any()

    /** Goes up with each change. */
    val changes: StateFlow<Long> get() = file.changes

    fun read(): Tvs = kept(context)

    /** Null when no TV was paired, and when the phone lost the key it was sealed with: then every TV has to be paired again. */
    internal fun identity(): TvIdentity? = file.read(context).textOrNull(ME)?.let(KeyVault::open)
        ?.let { sealed -> runCatching { Base64.decode(sealed, Base64.NO_WRAP) }.getOrNull() }?.let(TvIdentity::decode)

    /** The one there is or, failing that, a new one, which takes a moment. Throws when the phone can't seal it: then no TV should be asked for a code. */
    internal fun identityForPairing(): TvIdentity = synchronized(making) {
        // One at a time: of two made at once a TV could learn the one that isn't kept. A lock of its own, so that [change] never waits that long.
        identity() ?: TvIdentity.create(NAME).also { new ->
            val sealed = KeyVault.seal(Base64.encodeToString(new.encoded(), Base64.NO_WRAP))
            file.edit(context) { it.put(ME, sealed) }
        }
    }

    /**
     * Adds [tv], or puts it in the place of the same one paired before, and makes it the one in use. On the wrist it is nothing but its name, so that
     * a second "Chromecast" is called "Chromecast 2".
     */
    fun keep(tv: SavedTv) = change { tvs ->
        val before = tvs.list.firstOrNull { it.isAlso(tv) }
        val taken = tvs.list.mapNotNull { if (it === before) null else it.name }
        val name = generateSequence(1) { it + 1 }.map { if (it == 1) tv.name else "${tv.name} $it" }.first { it !in taken }
        val now = tv.copy(id = before?.id ?: tv.id, name = name)
        Tvs(if (before == null) tvs.list + now else tvs.list.map { if (it === before) now else it }, now)
    }

    /** The last one takes the secret along: nothing of a remote control stays in the phone. */
    fun forget(id: String) = change { tvs -> tvs.copy(list = tvs.list.filter { it.id != id }) }

    fun choose(id: String) = change { tvs -> tvs.copy(current = tvs.list.firstOrNull { it.id == id } ?: tvs.current) }

    /** Where the TV [id] answered, and the keys it is known by. */
    fun learned(id: String, host: String, keys: List<String>) = change { tvs ->
        val list = tvs.list.map { if (it.id == id) it.copy(host = host, keys = keys) else it }
        Tvs(list, list.firstOrNull { it.id == tvs.current?.id })
    }

    @Synchronized
    private fun change(edit: (Tvs) -> Tvs) {
        val before = read()
        val after = edit(before)
        if (after == before) return
        file.edit(context) { root ->
            root.put(CURRENT, after.current?.id)
            root.put(TVS, JSONArray(after.list.map { tv ->
                JSONObject().put("id", tv.id).put("name", tv.name).put("host", tv.host).put("service", tv.service).put("mac", tv.mac).put("keys", JSONArray(tv.keys))
            }))
            if (after.list.isEmpty()) root.remove(ME)
        }
    }

    /** A TV that was reset has new keys and the same Bluetooth address. One whose address was typed in may be known only by its key. */
    private fun SavedTv.isAlso(other: SavedTv) = (mac != null && mac == other.mac) || keys.firstOrNull() == other.keys.firstOrNull()

    private fun JSONObject.textOrNull(key: String): String? = optString(key).ifEmpty { null }

    companion object {
        /** What a TV may show as the name of its remote control. Never the person's, nor the phone's, which often has it. */
        internal const val NAME = "Health Traxk"
        private const val ME = "me"
        private const val CURRENT = "current"
        private const val TVS = "tvs"
    }
}
