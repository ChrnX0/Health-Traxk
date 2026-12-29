package club.touchtech.openmemeband.ui.band

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.features.FacePhoto
import club.touchtech.openmemeband.features.PhotoDraft
import club.touchtech.openmemeband.protocol.features.FaceImage
import club.touchtech.openmemeband.protocol.features.PhotoCrop
import club.touchtech.openmemeband.protocol.features.PhotoFace
import club.touchtech.openmemeband.protocol.features.PhotoTurns
import club.touchtech.openmemeband.ui.noRoom
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The photo called [file], or the first when it is none of these. */
internal fun PhotoDraft.looked(file: String?): FacePhoto? = photos.firstOrNull { it.file == file } ?: photos.firstOrNull()

/** The photo after [edit] of what is seen of it, or null when that shows nothing else. */
internal fun FacePhoto.framed(edit: PhotoCrop.(width: Int, height: Int) -> PhotoCrop): FacePhoto? {
    val next = crop.edit(width, height)
    // What is seen, and not the numbers of the crop: near the edge of a photo its middle can be anywhere.
    val (before, after) = crop.area(width, height) to next.area(width, height)
    val moved = maxOf(abs(before.left - after.left), abs(before.top - after.top), abs(before.width - after.width))
    return if (moved > LEAST_POINTS) copy(crop = next) else null
}

/** The page that makes a watch face of the person's own photos. What is made is kept by [club.touchtech.openmemeband.features.PhotoFaces]. */
class PhotoFaceViewModel(application: Application) : BandScreenViewModel(application) {
    private val made = hub.photoFaces

    /** Null until it is read. */
    val draft: StateFlow<PhotoDraft?> = made.draft

    /** The face that was on the wrist before one made here. */
    val former: StateFlow<String?> = made.former

    /** Whether somebody has seen a face made here come out right on a band. */
    val proven: StateFlow<Boolean> = hub.settingMemory.records.map { BandListKeys.PHOTO_FACE in it.proven }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(KEPT_MS), BandListKeys.PHOTO_FACE in hub.settingMemory.records.value.proven)

    private val _chosen = MutableStateFlow<String?>(null)

    /** The file of the photo that is looked at, for [looked]. */
    val chosen: StateFlow<String?> = _chosen.asStateFlow()

    private val _adding = MutableStateFlow(false)

    /** Copies of photos are being made. */
    val adding: StateFlow<Boolean> = _adding.asStateFlow()

    /** The screen of the band with the photo that is looked at. A finger asks for more of them than can be drawn, and the last one is what counts. */
    val seen: StateFlow<ImageBitmap?> = combine(draft.filterNotNull(), chosen) { draft, file -> draft.looked(file) to draft.look.copy(turns = PhotoTurns.BY_HAND) }
        .shown { (photo, look) -> made.seen(photo, look).bitmap() }

    /** The same screen with the band asleep. */
    val asleep: StateFlow<ImageBitmap?> = draft.filterNotNull().map { it.look.copy(turns = PhotoTurns.BY_HAND) }.shown { made.asleep(it).bitmap() }

    private fun <T> Flow<T>.shown(draw: suspend (T) -> ImageBitmap): StateFlow<ImageBitmap?> =
        distinctUntilChanged().conflate().map { draw(it) }.onCompletion { made.rest() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(KEPT_MS), null)

    /** The middle of what is seen of each photo, by its file. */
    val tiles: StateFlow<Map<String, ImageBitmap>> = channelFlow {
        val done = HashMap<String, Pair<PhotoCrop, ImageBitmap>>()
        draft.filterNotNull().map { it.photos }.distinctUntilChanged().collectLatest { photos ->
            // The one under a finger can wait until the finger stops.
            if (photos.any { done[it.file]?.first?.equals(it.crop) == false }) delay(TILE_AFTER_MS)
            done.keys.retainAll(photos.mapTo(HashSet()) { it.file })
            for (photo in photos) {
                if (done[photo.file]?.first == photo.crop) continue
                done[photo.file] = photo.crop to (made.cut(photo) ?: continue).run { bitmap(from = (height - width) / 2, lines = width) }
                send(done.mapValues { it.value.second })
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(KEPT_MS), emptyMap())

    private fun FaceImage.bitmap(from: Int = 0, lines: Int = height): ImageBitmap =
        Bitmap.createBitmap(argb, from * width, width, width, lines, Bitmap.Config.ARGB_8888).asImageBitmap()

    fun choose(file: String) {
        _chosen.value = file
    }

    /** Goes on with the page closed: the photos were chosen. */
    fun add(pictures: List<Uri>) {
        if (pictures.isEmpty() || _adding.value) return
        _adding.value = true
        viewModelScope.launch {
            try {
                val before = draft.filterNotNull().first().photos.map { it.file }
                val room = PhotoFace.MOST - before.size
                val out = made.add(pictures.take(room))
                draft.value?.photos?.firstOrNull { it.file !in before }?.let { choose(it.file) }
                val left = listOf(out.pictures)
                if (out.noRoom) say(getApplication<Application>().noRoom(R.plurals.no_room_for_photos, left, out.pictures))
                else if (out.pictures > 0) say(BandMessage(R.plurals.photo_face_left_out, left, quantity = out.pictures))
                if (pictures.size > room) say(R.string.photo_face_full)
            } finally {
                _adding.value = false
            }
        }
    }

    /** Takes a photo out. The one that comes to its place is looked at next. */
    fun remove(file: String) {
        val photos = draft.value?.photos.orEmpty()
        val place = photos.indexOfFirst { it.file == file }
        if (place < 0) return
        (photos.getOrNull(place + 1) ?: photos.getOrNull(place - 1))?.let { choose(it.file) }
        made.change { draft -> draft.copy(photos = draft.photos.filter { it.file != file }) }
    }

    /** Moves a photo [by] places. */
    fun move(file: String, by: Int) {
        choose(file)
        made.change { draft ->
            val from = draft.photos.indexOfFirst { it.file == file }
            if (from < 0 || from + by !in draft.photos.indices) draft else draft.copy(photos = draft.photos.toMutableList().apply { add(from + by, removeAt(from)) })
        }
    }

    /** Changes what is seen of a photo. */
    fun frame(file: String, edit: PhotoCrop.(width: Int, height: Int) -> PhotoCrop) =
        made.change { draft -> draft.copy(photos = draft.photos.map { if (it.file == file) it.framed(edit) ?: it else it }) }

    fun look(edit: (PhotoFace) -> PhotoFace) = made.change { it.copy(look = edit(it.look)) }

    /** The person saw it right on the band. */
    fun proved() = hub.settingMemory.proved(BandListKeys.PHOTO_FACE)

    fun sayBusy() = say(R.string.traxk_file_busy)

    private companion object {
        const val KEPT_MS = 5_000L
        const val TILE_AFTER_MS = 150L
    }
}

/** Less than this, in points of the photo, isn't seen. */
private const val LEAST_POINTS = 0.001
