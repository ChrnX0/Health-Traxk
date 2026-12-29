package club.touchtech.openmemeband.features

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.drawn
import club.touchtech.openmemeband.data.isNoRoom
import club.touchtech.openmemeband.data.orNothing
import club.touchtech.openmemeband.data.withFolder
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.JsonFile
import club.touchtech.openmemeband.health.objects
import club.touchtech.openmemeband.protocol.features.FaceClock
import club.touchtech.openmemeband.protocol.features.FaceDesign
import club.touchtech.openmemeband.protocol.features.FaceExtra
import club.touchtech.openmemeband.protocol.features.FaceImage
import club.touchtech.openmemeband.protocol.features.FacePlace
import club.touchtech.openmemeband.protocol.features.FaceSource
import club.touchtech.openmemeband.protocol.features.FaceStyles
import club.touchtech.openmemeband.protocol.features.FaceWords
import club.touchtech.openmemeband.protocol.features.PhotoCrop
import club.touchtech.openmemeband.protocol.features.PhotoFace
import club.touchtech.openmemeband.protocol.features.PhotoTurns
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.ui.today.ShortDate
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.UUID
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** A photo in the app's keeping, of [width] by [height] points, and what is seen of it. */
data class FacePhoto(val file: String, val width: Int, val height: Int, val crop: PhotoCrop = PhotoCrop())

/** A watch face in the making: its photos, in their order, and what goes on them. */
data class PhotoDraft(
    val photos: List<FacePhoto> = emptyList(),
    val look: PhotoFace = PhotoFace(FaceClock.LINE, FacePlace.BOTTOM, colour = Color.WHITE, setOf(FaceExtra.DATE), PhotoTurns.MINUTE, asleep = true),
)

/**
 * The watch face that the person makes of their own photos. The app keeps a copy of each photo, no bigger than the band can use and with nothing in
 * it but the picture, so a face can be changed after the photo left the gallery. Everything stays in the app's own files.
 */
class PhotoFaces(
    private val context: Context,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val folder = File(context.filesDir, "photo-face")
    private val saved = JsonFile("photo_face.json")
    private val letters by lazy { FaceFont(context) }

    /** While a photo is written down and named in the draft, nobody clears the files that the draft doesn't name. */
    private val files = Mutex()

    private val _draft = MutableStateFlow<PhotoDraft?>(null)

    /** Null until it is read. */
    val draft: StateFlow<PhotoDraft?> = _draft.asStateFlow()

    private val _former = MutableStateFlow<String?>(null)

    /** The face that was on the wrist before one of these took its place, for the way back. */
    val former: StateFlow<String?> = _former.asStateFlow()

    fun tookThePlaceOf(face: String) {
        _former.value = face
        scope.launch(io) { saved.edit(context) { it.put("former", face) } }
    }

    init {
        scope.launch(io) {
            val read = runCatching(::load).onFailure { LogBook.w("The photo face can't be read", it) }.getOrDefault(PhotoDraft())
            _draft.value = read
            _draft.filterNotNull().collectLatest { now ->
                // A finger that drags a photo changes it many times a second.
                delay(SAVED_AFTER_MS)
                if (now != read || saved.changes.value > 0) save(now)
                files.withLock { clear() }
            }
        }
    }

    fun change(edit: (PhotoDraft) -> PhotoDraft) = _draft.update { it?.let(edit) }

    /** How many [pictures] stayed out, and whether it was the phone that had [noRoom] for them. */
    data class LeftOut(val pictures: Int, val noRoom: Boolean = false)

    /** Takes a copy of each of [pictures], as many as the face takes. */
    suspend fun add(pictures: List<Uri>): LeftOut = withContext(io) {
        draft.filterNotNull().first()
        var noRoom = false
        val out = pictures.count { picture ->
            files.withLock {
                val photo = if (draft.value!!.photos.size < PhotoFace.MOST) {
                    runCatching { copy(picture) }.onFailure {
                        LogBook.w("A photo for the face can't be copied (${it.javaClass.simpleName})")
                        noRoom = noRoom || it.isNoRoom()
                    }.getOrNull()
                } else {
                    null
                }
                photo?.let { change { draft -> draft.copy(photos = draft.photos + it) } } == null
            }
        }
        LeftOut(out, noRoom)
    }

    private fun copy(picture: Uri): FacePhoto {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, picture)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val width = info.size.width
            val height = info.size.height
            val share = minOf(1.0, ROOM * maxOf(FaceDesign.WIDTH.toDouble() / width, FaceDesign.HEIGHT.toDouble() / height), sqrt(MOST_POINTS / width / height))
            if (share < 1) decoder.setTargetSize((width * share).toInt().coerceAtLeast(1), (height * share).toInt().coerceAtLeast(1))
        }
        val whole = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(whole).apply {
            drawColor(Color.BLACK)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        val photo = FacePhoto("${UUID.randomUUID()}.jpg", whole.width, whole.height)
        val copy = File(folder, "next.tmp").withFolder().orNothing { file -> file.drawn { whole.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) } }
        check(copy.renameTo(File(folder, photo.file))) { "The copy wasn't kept" }
        return photo
    }

    private val looking = Mutex()

    /** The photo that was looked at last, and what was seen last of each. */
    private var open: Pair<String, Bitmap>? = null
    private val cuts = HashMap<String, Pair<PhotoCrop, FaceImage>>()

    /** [photo] as big as the band's screen, or null when it isn't there any more. */
    suspend fun cut(photo: FacePhoto): FaceImage? = withContext(io) {
        looking.withLock {
            cuts[photo.file]?.takeIf { it.first == photo.crop }?.let { return@withLock it.second }
            val bitmap = open?.takeIf { it.first == photo.file }?.second
                ?: File(folder, photo.file).takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }?.also { open = photo.file to it }
                ?: return@withLock null
            photo.crop.cut(bitmap.width, bitmap.height) { x, y, width, height -> IntArray(width * height).also { bitmap.getPixels(it, 0, width, x, y, width, height) } }
                .also { cuts[photo.file] = photo.crop to it }
        }
    }

    /** Lets go of the photos that were looked at, which are big. They are read again when somebody asks for them. */
    fun rest() {
        scope.launch(io) {
            looking.withLock {
                open = null
                cuts.clear()
            }
        }
    }

    /** The face with [photo], or without any, as the band shows it at the moment of [sample]. */
    suspend fun seen(photo: FacePhoto?, look: PhotoFace): FaceImage = withContext(Dispatchers.Default) {
        // Not the hour of a band asleep, which takes longer to draw than all the rest.
        FaceDesign.draw(style(photo?.let { cut(it) } ?: plain, look.copy(asleep = false)).shown, ::sample)
    }

    /** What stays on the screen while the band sleeps, whatever the photo. */
    suspend fun asleep(look: PhotoFace): FaceImage = withContext(Dispatchers.Default) { FaceDesign.draw(style(plain, look).asleep, ::sample) }

    private fun style(back: FaceImage, look: PhotoFace) = look.copy(turns = PhotoTurns.BY_HAND).styles(listOf(back), letters, words()) { "1" }.single()

    /** What the clock stands on while there is no photo. */
    private val plain by lazy {
        fun line(y: Int) = listOf(16, 8, 0).fold(0xFF) { colour, shift ->
            val (top, bottom) = (PLAIN_TOP shr shift and 0xFF) to (PLAIN_BOTTOM shr shift and 0xFF)
            (colour shl 8) or (top + (bottom - top) * y / (FaceDesign.HEIGHT - 1))
        }
        FaceImage(FaceDesign.WIDTH, FaceDesign.HEIGHT, IntArray(FaceDesign.WIDTH * FaceDesign.HEIGHT) { line(it / FaceDesign.WIDTH) })
    }

    /** The face as a file for the band, or null while it has no photo. */
    suspend fun file(): ByteArray? = withContext(io) {
        val made = draft.filterNotNull().first()
        val photos = made.photos.mapNotNull { cut(it) }.ifEmpty { return@withContext null }
        val styles = made.look.styles(photos, letters, words()) { context.getString(R.string.photo_face_style, it + 1) }
        FaceDesign(ID, context.getString(R.string.photo_face_name), version(), styles).file(::sample)
    }

    /**
     * A plain clock under the id and the version of [face]. It is a whole face, because the band reads all of a file before it looks at whose it is, and always
     * the same one, because it leaves the file where it came in: another each time would take more and more of its room.
     */
    suspend fun standIn(face: WatchFace): ByteArray = withContext(Dispatchers.Default) {
        val black = FaceImage(FaceDesign.WIDTH, FaceDesign.HEIGHT, IntArray(FaceDesign.WIDTH * FaceDesign.HEIGHT) { Color.BLACK })
        val clock = PhotoFace(FaceClock.SMALL, FacePlace.MIDDLE, Color.WHITE, extras = emptySet(), PhotoTurns.BY_HAND, asleep = false)
        FaceDesign(face.id, context.getString(R.string.own_face_plain), face.version, clock.styles(listOf(black), letters, words()) { STAND_IN_STYLE }).file(::sample)
    }

    /** Later ones are higher, so the band takes a new face in the place of the one before. */
    private fun version(): Int = ((clock() - FIRST_VERSION_MS) / 1000).toInt()

    private fun words(): FaceWords {
        val locale = context.resources.configuration.locales[0]
        fun word(name: String) = name.trimEnd('.')
        return FaceWords(
            weekdays = (0..6).map { word(DayOfWeek.SUNDAY.plus(it.toLong()).getDisplayName(TextStyle.SHORT, locale)) },
            months = Month.entries.map { word(it.getDisplayName(TextStyle.SHORT, locale)) },
            steps = context.getString(R.string.photo_face_steps),
            heartRate = context.getString(R.string.photo_face_pulse),
            monthFirst = ShortDate.monthFirst(locale),
        )
    }

    private fun load(): PhotoDraft {
        val root = saved.read(context)
        _former.value = root.optString("former").ifEmpty { null }
        val first = PhotoDraft()
        val extras = root.optJSONArray("extras")
        return PhotoDraft(
            photos = root.objects("photos") { photo ->
                val file = photo.getString("file")
                // The name of a file of ours, and not a way to some other.
                if (File(file).name != file || !File(folder, file).isFile) return@objects null
                val crop = PhotoCrop(photo.optDouble("x", 0.5).coerceIn(0.0, 1.0), photo.optDouble("y", 0.5).coerceIn(0.0, 1.0), photo.optDouble("zoom", 1.0).coerceAtLeast(1.0))
                FacePhoto(file, photo.getInt("width"), photo.getInt("height"), crop).takeIf { it.width > 0 && it.height > 0 }
            }.distinctBy { it.file }.take(PhotoFace.MOST),
            look = PhotoFace(
                clock = root.one("clock", first.look.clock),
                place = root.one("place", first.look.place),
                colour = root.optInt("colour", first.look.colour) or Color.BLACK,
                extras = if (extras == null) first.look.extras else FaceExtra.entries.filterTo(mutableSetOf()) { extra -> (0 until extras.length()).any { extras.optString(it) == extra.name } },
                turns = root.one("turns", first.look.turns),
                asleep = root.optBoolean("asleep", first.look.asleep),
            ),
        )
    }

    private inline fun <reified T : Enum<T>> JSONObject.one(key: String, otherwise: T): T = enumValues<T>().firstOrNull { it.name == optString(key) } ?: otherwise

    private fun save(draft: PhotoDraft) = saved.edit(context) { root ->
        val photos = JSONArray()
        for (photo in draft.photos) {
            photos.put(JSONObject().put("file", photo.file).put("width", photo.width).put("height", photo.height).put("x", photo.crop.x).put("y", photo.crop.y).put("zoom", photo.crop.zoom))
        }
        root.put("photos", photos)
        root.put("clock", draft.look.clock.name).put("place", draft.look.place.name).put("turns", draft.look.turns.name)
        root.put("colour", draft.look.colour).put("asleep", draft.look.asleep).put("extras", JSONArray(draft.look.extras.map { it.name }))
    }

    /** Deletes the photos that the draft doesn't have. */
    private suspend fun clear() {
        val kept = _draft.value?.photos.orEmpty().map { it.file }
        folder.listFiles().orEmpty().filter { it.name !in kept }.forEach { it.delete() }
        looking.withLock {
            cuts.keys.retainAll(kept.toSet())
            if (open?.first !in kept) open = null
        }
    }

    companion object {
        /** What the band knows the face by. It is always the same, so a new one goes in the place of the one before. */
        const val ID = "710026122401"

        /** What the only style of [standIn] is called. Those of the band's own faces have Chinese names. */
        private const val STAND_IN_STYLE = "1"

        /** Whether the band kept [standIn] instead of showing the face of its own that has this id. */
        fun isStandIn(face: WatchFace): Boolean = FaceStyles.isBuiltIn(face.id) && face.look.style == STAND_IN_STYLE

        /** 2026-01-01, in UTC. */
        private const val FIRST_VERSION_MS = 1_767_225_600_000L

        /** How much bigger than the screen a photo is kept, for who wants to see a part of it from nearer. */
        private const val ROOM = 3.0
        private const val MOST_POINTS = 4_000_000.0
        private const val QUALITY = 92
        private const val SAVED_AFTER_MS = 500L

        private const val PLAIN_TOP = 0x3E8E79
        private const val PLAIN_BOTTOM = 0x123F32

        /** The moment that the pictures of a face show. */
        fun sample(source: FaceSource): Int? = when (source) {
            FaceSource.HOUR, FaceSource.HOUR_OF_DAY -> 10
            FaceSource.MINUTE -> 9
            FaceSource.MONTH -> LocalDate.now().monthValue
            FaceSource.DAY -> LocalDate.now().dayOfMonth
            FaceSource.WEEKDAY -> LocalDate.now().dayOfWeek.value % 7
            FaceSource.BATTERY -> 72
            FaceSource.STEPS -> 8412
            FaceSource.HEART_RATE -> 68
            else -> null
        }
    }
}
