package club.touchtech.openmemeband.features

import android.content.Context
import android.graphics.Bitmap
import club.touchtech.openmemeband.data.drawn
import club.touchtech.openmemeband.data.orNothing
import club.touchtech.openmemeband.data.withFolder
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import club.touchtech.openmemeband.protocol.features.FaceImage
import club.touchtech.openmemeband.protocol.features.FacePreview
import club.touchtech.openmemeband.protocol.features.FaceStyle
import club.touchtech.openmemeband.protocol.features.FaceStyles
import club.touchtech.openmemeband.protocol.features.WatchFace
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** A saved PNG; [version] changes whenever it is rewritten. */
data class Picture(val file: File, val version: Long = System.nanoTime())

/** One of the styles of a face, with its picture when the file has one that we can read. */
data class StyleChoice(val style: FaceStyle, val picture: Picture? = null)

/**
 * The styles that [face] can be given from here, in the band's order, with [read] being those of the files that went through this app. Null when it has
 * some that the app doesn't know: no file told them, or the band has another version of the face.
 */
fun stylesOf(face: WatchFace, read: Map<String, List<StyleChoice>>): List<StyleChoice>? {
    if (!face.look.editable) return emptyList()
    val known = read[face.id] ?: FaceStyles.builtIn(face.id).map(::StyleChoice).ifEmpty { return null }
    val now = face.look.style
    return known.takeIf { now.isNullOrEmpty() || known.any { it.style.name == now } }
}

/**
 * Pictures for faces and band apps, kept as PNGs under the app's files dir. The band can't send
 * them (docs/protocol/face-previews.md), so they come only from files that pass through this app:
 * the preview inside a face .bin, keyed by face ID, and the icon inside an .rpk, keyed by package.
 * The styles of a face come from its .bin too, each with its own picture. Nothing here talks to the band or the network.
 */
class FacePreviews(context: Context, scope: CoroutineScope) {
    private val faceDir = File(context.filesDir, "face-previews")
    private val appDir = File(faceDir, "apps")
    private val styleDir = File(faceDir, "styles")

    private val _faces = MutableStateFlow<Map<String, Picture>>(emptyMap())

    /** Face ID → its preview PNG. A saved picture gets a new [Picture.version], so the UI reloads it. */
    val faces: StateFlow<Map<String, Picture>> = _faces.asStateFlow()

    private val _styles = MutableStateFlow<Map<String, List<StyleChoice>>>(emptyMap())

    /** Face ID → the styles in its file, in the file's order. Empty when the file names none. */
    val styles: StateFlow<Map<String, List<StyleChoice>>> = _styles.asStateFlow()

    private val _apps = MutableStateFlow<Map<String, Picture>>(emptyMap())

    /** Package → its icon PNG. */
    val apps: StateFlow<Map<String, Picture>> = _apps.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            val faces = scan(faceDir) { isFaceId(it) }
            _faces.update { faces + it }
            val apps = scan(appDir) { isPackage(it) }
            _apps.update { apps + it }
            val styles = scanStyles()
            _styles.update { styles + it }
        }
    }

    /** Face ID → its picture as the band has it now, of the faces in [list]: that of the style in use, or else the one of the whole file. */
    fun asWorn(list: StateFlow<List<WatchFace>?>, scope: CoroutineScope): StateFlow<Map<String, Picture>> =
        combine(list, faces, styles, ::worn).stateIn(scope, SharingStarted.WhileSubscribed(5_000), worn(list.value, faces.value, styles.value))

    private fun worn(list: List<WatchFace>?, whole: Map<String, Picture>, styles: Map<String, List<StyleChoice>>): Map<String, Picture> =
        whole + list.orEmpty().mapNotNull { face -> styles[face.id]?.firstOrNull { it.style.name == face.look.style }?.picture?.let { face.id to it } }

    /**
     * Keeps what can be shown of [face] (a whole .bin) for [id]: its preview and its styles. Returns false when the file
     * has no preview we can read. Call off the main thread.
     */
    fun saveFace(id: String, face: ByteArray): Boolean {
        if (!isFaceId(id)) return false
        saveStyles(id, face)
        val image = FacePreview.decode(face)
        if (image == null) {
            LogBook.i("Face file has no preview we can read")
            return false
        }
        val file = draw(faceDir, id, image) ?: return false
        LogBook.i("Saved a face preview, ${image.width}×${image.height}")
        _faces.update { it + (id to Picture(file)) }
        return true
    }

    /** The styles of [face], in the place of the ones that an older file of [id] had. */
    private fun saveStyles(id: String, face: ByteArray) {
        forgetStyles(id)
        val choices = FaceStyles.read(face).take(MAX_STYLES).mapIndexed { i, style ->
            val picture = if (style.preview == 0) null else FacePreview.decodeBlock(face, style.preview)?.let { draw(styleDir, "$id-$i", it) }
            StyleChoice(style, picture?.let(::Picture))
        }
        val list = JSONArray()
        choices.forEach { list.put(JSONObject().put("name", it.style.name).put("colours", JSONArray(it.style.colours))) }
        if (write(styleDir, "$id.json") { it.writeText(list.toString()) } == null) return
        LogBook.i("Face file has ${choices.size} styles, ${choices.count { it.picture != null }} with a picture")
        _styles.update { it + (id to choices) }
    }

    private fun scanStyles(): Map<String, List<StyleChoice>> =
        styleDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().filter { isFaceId(it.name.removeSuffix(".json")) }.mapNotNull { file ->
            val id = file.name.removeSuffix(".json")
            runCatching {
                val list = JSONArray(file.readText())
                id to List(list.length()) { i ->
                    val style = list.getJSONObject(i)
                    val colours = style.getJSONArray("colours")
                    val picture = File(styleDir, "$id-$i.png").takeIf { it.isFile }
                    StyleChoice(FaceStyle(style.getString("name"), colours = List(colours.length(), colours::getInt)), picture?.let { Picture(it, it.lastModified()) })
                }
            }.onFailure { LogBook.w("Couldn't read the styles of a face", it) }.getOrNull()
        }.toMap()

    private fun forgetStyles(id: String) {
        _styles.update { it - id }
        styleDir.listFiles { f -> f.name == "$id.json" || f.name.startsWith("$id-") }.orEmpty().forEach { it.delete() }
    }

    /** Saves the icon inside [rpk] for [packageName]; false when it has none. Call off the main thread. */
    fun saveAppIcon(packageName: String, rpk: ByteArray): Boolean {
        if (!isPackage(packageName)) return false
        val png = BandFilesFormat.appIcon(rpk) ?: return false
        val file = write(appDir, "$packageName.png") { it.writeBytes(png) } ?: return false
        _apps.update { it + (packageName to Picture(file)) }
        return true
    }

    fun hasAppIcon(packageName: String): Boolean = packageName in _apps.value

    /** Forgets the pictures and the styles of [id], after the face left the band. What stands for it when its style has no picture goes first. */
    fun deleteFace(id: String) {
        if (!isFaceId(id)) return
        _faces.update { it - id }
        forgetStyles(id)
        File(faceDir, "$id.png").delete()
    }

    private fun draw(dir: File, key: String, image: FaceImage): File? {
        val bitmap = Bitmap.createBitmap(image.argb, image.width, image.height, Bitmap.Config.ARGB_8888)
        return write(dir, "$key.png") { file -> file.drawn { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }.also { bitmap.recycle() }
    }

    private inline fun write(dir: File, name: String, body: (File) -> Unit): File? = runCatching {
        val tmp = File(dir, "$name.tmp").withFolder().orNothing(body)
        val out = File(dir, name)
        if (!tmp.renameTo(out)) {
            out.delete()
            check(tmp.renameTo(out))
        }
        out
    }.onFailure { LogBook.w("Couldn't save what a file shows", it) }.getOrNull()

    private fun scan(dir: File, valid: (String) -> Boolean): Map<String, Picture> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".png") }.orEmpty()
            .associate { it.name.removeSuffix(".png") to Picture(it, it.lastModified()) }
            .filterKeys(valid)

    private companion object {
        /** No face seen so far has more than a dozen. */
        const val MAX_STYLES = 30

        // Keys become file names: only plain digits for faces and a Java-style package for apps.
        fun isFaceId(id: String) = id.length in 1..24 && id.all { it in '0'..'9' }
        fun isPackage(p: String) = p.length in 1..128 && !p.startsWith('.') && p.all { (it.isLetterOrDigit() && it.code < 128) || it == '.' || it == '_' || it == '-' }
    }
}
