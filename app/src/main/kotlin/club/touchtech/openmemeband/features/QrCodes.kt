package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.JsonFile
import club.touchtech.openmemeband.health.objects
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandCode
import club.touchtech.openmemeband.protocol.features.BandCodes
import club.touchtech.openmemeband.protocol.features.clip
import club.touchtech.openmemeband.protocol.rules.Elapsed
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** A code kept for the band: its text and kind (a zxing format name), and the name shown for it. */
data class SavedCode(val id: String, val name: String, val text: String, val format: String, val rev: Int = 1) {
    /** The band's picture of it; null if it no longer fits (never expected for a saved code). */
    val band: BandCode? by lazy { CodeImages.encode(text, format).getOrNull() }
}

/**
 * The codes for the QR codes band app (bandapp/qr). They're kept here in app storage, and the band
 * app keeps its own copy so they show with the phone away. Each time the app starts it says hello;
 * we send the list (ids, names, revisions) and it asks for the codes it lacks (bandapp/README.md).
 *
 * Code texts and names are never logged: logs say how many.
 */
class QrCodes(
    private val context: Context,
    private val link: BandAppLink,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) : BandAppLink.Handler {
    private val file = JsonFile("qr_codes.json")
    private val lock = Mutex()

    private val _codes = MutableStateFlow<List<SavedCode>>(emptyList())
    val codes: StateFlow<List<SavedCode>> = _codes.asStateFlow()

    private class Asked(val id: String, val at: Long)

    /** A code to open once the band app says hello. */
    @Volatile private var asked: Asked? = null

    @Volatile private var lastHello = 0L

    /** When a hello last got the list. */
    @Volatile private var lastAnswer = 0L

    private var lists = 0
    private var sent = 0
    private var needed = 0
    private var shows = 0

    /** What was added before the file was read stays, after what the file has. */
    private val loading = scope.launch(io) {
        val saved = load()
        _codes.update { now -> saved + now.filter { code -> saved.none { it.id == code.id } } }
    }

    init {
        link.register(APP, this)
    }

    fun installed(): BandApp? = link.installed(APP)

    val full: Boolean get() = _codes.value.size >= BandCodes.MAX_CODES

    /** Adds a code at the end. False when the list is full. */
    fun add(name: String, text: String, format: String): Boolean {
        if (full) return false
        val code = SavedCode(UUID.randomUUID().toString().replace("-", "").take(ID_LEN), clean(name), text, format)
        change { it + code }
        return true
    }

    fun rename(id: String, name: String) = change { list -> list.map { if (it.id == id) it.copy(name = clean(name)) else it } }

    /** Removes [id]; returns it and where it was, for Undo. */
    fun delete(id: String): Pair<SavedCode, Int>? {
        val list = _codes.value
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return null
        val code = list[i]
        change { it.filterNot { c -> c.id == id } }
        return code to i
    }

    fun restore(code: SavedCode, index: Int) = change { list ->
        if (list.any { it.id == code.id }) list else list.toMutableList().apply { add(index.coerceIn(0, size), code) }
    }

    fun reorder(ids: List<String>) = change { list ->
        val byId = list.associateBy { it.id }
        ids.mapNotNull { byId[it] } + list.filter { it.id !in ids }
    }

    /** Opens the band app on [id]. False when the app isn't on the band or the band isn't connected. */
    fun showOnBand(id: String): Boolean {
        if (installed() == null) return false
        val show = Asked(id, clock())
        asked = show
        shows++
        if (!link.open(APP)) {
            asked = null
            return false
        }
        // Already running, it won't say hello again: send the list and the code after a moment.
        // Still starting, it hears none of this: they go again with its hello.
        scope.launch {
            delay(SHOW_FALLBACK_MS)
            if (asked === show) sendList(show)
        }
        return true
    }

    override fun onConnected() = Unit

    override fun onMessage(payload: ByteArray) {
        val msg = runCatching { JSONObject(payload.decodeToString()) }.getOrNull() ?: return
        when (msg.optString("t")) {
            "hello" -> {
                lastHello = clock()
                val show = asked?.takeIf { Elapsed.within(lastHello, it.at, SHOW_WAIT_MS) }
                asked = null
                // The app repeats hello until it's welcomed; one list is enough.
                if (!Elapsed.within(lastHello, lastAnswer, HELLO_DEBOUNCE_MS) || show != null) {
                    if (sendList(show)) lastAnswer = lastHello
                }
            }
            "need" -> {
                val ids = msg.optJSONArray("i") ?: return
                val wanted = (0 until ids.length()).map { ids.optString(it) }.toSet()
                needed += wanted.size
                LogBook.i("QR codes band app asks for ${wanted.size} codes")
                scope.launch { sendCodes(wanted) }
            }
        }
    }

    /** Sends the list, and which code to open. False when it can't be sent now. */
    private fun sendList(show: Asked? = null): Boolean {
        val list = _codes.value
        val c = JSONArray()
        val wrist = context.wristText
        list.forEach { c.put(JSONObject().put("i", it.id).put("n", wrist.name(it.name)).put("r", it.rev)) }
        if (!link.send(APP, JSONObject().put("t", "list").put("l", bandAppLanguage(context)).put("c", c).toString())) return false
        lists++
        LogBook.i("QR codes: sent the list of ${list.size} to the band app")
        if (show != null && list.any { it.id == show.id }) link.send(APP, JSONObject().put("t", "show").put("i", show.id).toString())
        return true
    }

    private suspend fun sendCodes(ids: Set<String>) {
        _codes.value.filter { it.id in ids }.forEach { code ->
            val band = code.band ?: return@forEach
            val msg = JSONObject()
                .put("t", "code").put("i", code.id).put("r", code.rev)
                .put("k", band.kind.wire).put("w", band.width).put("h", band.height).put("g", band.hex)
            if (CodeImages.isBarcode(code.format)) msg.put("x", code.text)
            if (link.send(APP, msg.toString())) sent++
            delay(CODE_GAP_MS)
        }
    }

    private fun change(edit: (List<SavedCode>) -> List<SavedCode>) {
        _codes.update(edit)
        // The list is read inside the lock, so two quick changes can't save the older one last.
        scope.launch(io) {
            // Saving before the file was read would write over the codes in it.
            loading.join()
            lock.withLock { save(_codes.value) }
        }
        // The band app is probably still open: send it the change now rather than at its next start.
        if (Elapsed.within(clock(), lastHello, LIVE_MS)) sendList()
    }

    /** A damaged entry costs only itself; a file that can't be read at all is set aside ([JsonFile]). */
    private fun load(): List<SavedCode> = runCatching {
        file.read(context).objects("codes") { o ->
            SavedCode(o.getString("id"), o.optString("name"), o.getString("text"), o.getString("format"), o.optInt("rev", 1))
        }
    }.onFailure { LogBook.w("QR codes: couldn't read the saved list (${it.javaClass.simpleName})") }.getOrDefault(emptyList())

    private fun save(list: List<SavedCode>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("text", it.text).put("format", it.format).put("rev", it.rev)) }
        runCatching { file.edit(context) { it.put("codes", arr) } }
            .onFailure { LogBook.w("QR codes: couldn't save the list (${it.javaClass.simpleName})") }
    }

    private fun clean(name: String) = name.trim().replace(Regex("\\s+"), " ").clip(BandCodes.NAME_MAX)

    fun report(): List<String> = listOf(
        "QR codes: ${_codes.value.size} saved, band app ${if (installed() != null) "installed" else "not installed"}; $lists lists sent, $needed asked for, $sent codes sent, $shows shows",
    )

    companion object {
        const val APP = "${BandAppLink.OUR_PREFIX}.qr"
        private const val ID_LEN = 10
        private const val HELLO_DEBOUNCE_MS = 1_500L
        private const val SHOW_FALLBACK_MS = 2_500L

        /** How long the band may take to open the app for a code. Later, it was opened for something else. */
        private const val SHOW_WAIT_MS = 15_000L
        private const val CODE_GAP_MS = 150L
        private const val LIVE_MS = 10 * 60_000L
    }
}
