package club.touchtech.openmemeband.ui.band

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.FacePhoto
import club.touchtech.openmemeband.features.PhotoDraft
import club.touchtech.openmemeband.protocol.features.FaceClock
import club.touchtech.openmemeband.protocol.features.FaceDesign
import club.touchtech.openmemeband.protocol.features.FaceExtra
import club.touchtech.openmemeband.protocol.features.FacePlace
import club.touchtech.openmemeband.protocol.features.PhotoCrop
import club.touchtech.openmemeband.protocol.features.PhotoFace
import club.touchtech.openmemeband.protocol.features.PhotoTurns
import club.touchtech.openmemeband.ui.components.EvenColumns
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.WideSegmented
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.switched
import club.touchtech.openmemeband.ui.settings.ChoiceLabel
import club.touchtech.openmemeband.ui.settings.ChoicePills
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.abs

/** Less than this has no room for the buttons beside the band. */
private val ROOM_BESIDE = 290.dp

/** The band's screen on the page. Its height is most of a phone's window, so what is chosen under it is still in view. */
private val SCREEN_WIDTH = 124.dp

private const val ASPECT = FaceDesign.WIDTH.toFloat() / FaceDesign.HEIGHT

/** One step of the zoom buttons, and of what a screen reader moves, in screens. */
private const val ZOOM_STEP = 1.25
private const val MOVE_STEP = 0.25

/** The band's screen with the photo that is looked at, and beside it all the photos and what can be done with this one. [onPick] asks for more. */
@Composable
internal fun PhotoFaceEditor(draft: PhotoDraft, vm: PhotoFaceViewModel, onPick: () -> Unit) {
    val chosen by vm.chosen.collectAsStateWithLifecycle()
    val adding by vm.adding.collectAsStateWithLifecycle()
    val seen by vm.seen.collectAsStateWithLifecycle()
    val photo = draft.looked(chosen)
    BoxWithConstraints(Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp)) {
        val beside = maxWidth >= ROOM_BESIDE && !largeText
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                FaceOnBand(photo, draft.photos, seen) { edit -> photo?.let { vm.frame(it.file, edit) } }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (photo != null) PhotoTiles(draft.photos, photo, vm, adding, onPick)
                    if (beside) Tools(draft.photos, photo, vm, adding, onPick)
                }
            }
            if (!beside) Tools(draft.photos, photo, vm, adding, onPick)
        }
    }
}

/** What can be done with [photo], or the way to the first ones. */
@Composable
private fun Tools(photos: List<FacePhoto>, photo: FacePhoto?, vm: PhotoFaceViewModel, adding: Boolean, onPick: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (photo == null) {
        Text(stringResource(R.string.photo_face_empty), style = Omb.text.body, color = Omb.colors.text)
        PillButton(stringResource(R.string.photo_face_choose), onPick, large = true, enabled = !adding, icon = R.drawable.ic_image)
        return@Column
    }
    EvenColumns(2, gap = 8.dp, stretch = true) {
        fun closer(times: Double): PhotoCrop.(Int, Int) -> PhotoCrop = { width, height -> closer(times, 0.5, 0.5, width, height) }
        Steps(
            R.string.photo_face_zoom,
            Step(R.drawable.ic_remove, R.string.photo_face_further, photo.framed(closer(1 / ZOOM_STEP)) != null) { vm.frame(photo.file, closer(1 / ZOOM_STEP)) },
            Step(R.drawable.ic_add, R.string.photo_face_closer, photo.framed(closer(ZOOM_STEP)) != null) { vm.frame(photo.file, closer(ZOOM_STEP)) },
        )
        if (photos.size > 1) Steps(
            R.string.photo_face_order,
            Step(R.drawable.ic_chevron_left, R.string.photo_face_earlier, photo != photos.first()) { vm.move(photo.file, -1) },
            Step(R.drawable.ic_chevron_right, R.string.photo_face_later, photo != photos.last()) { vm.move(photo.file, 1) },
        )
    }
    PillButton(stringResource(R.string.photo_face_remove), { vm.remove(photo.file) }, Modifier.inLine(), style = PillStyle.TEXT, icon = R.drawable.ic_delete_outline)
}

private class Step(@DrawableRes val icon: Int, @StringRes val name: Int, val enabled: Boolean, val onClick: () -> Unit)

/** [name] between two round buttons that go one step to each side. */
@Composable
private fun Steps(@StringRes name: Int, less: Step, more: Step) = Row(Modifier.fillMaxWidth().clip(OmbShapes.button).background(Omb.colors.surface), verticalAlignment = Alignment.CenterVertically) {
    StepButton(less)
    Text(stringResource(name), Modifier.weight(1f), style = Omb.text.chip, color = Omb.colors.text, textAlign = TextAlign.Center)
    StepButton(more)
}

@Composable
private fun StepButton(step: Step) {
    val name = stringResource(step.name)
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(enabled = step.enabled, role = Role.Button, onClick = step.onClick).semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(step.icon), null, Modifier.size(22.dp), tint = Omb.colors.primary.copy(alpha = if (step.enabled) 1f else 0.35f))
    }
}

// ------------------------------------------------------------------ The band's screen

/** The band as it will look with [photo], which moves under a finger. [onFrame] changes what is seen of it. */
@Composable
private fun FaceOnBand(photo: FacePhoto?, photos: List<FacePhoto>, picture: ImageBitmap?, onFrame: (PhotoCrop.(width: Int, height: Int) -> PhotoCrop) -> Unit) {
    val name = if (photo == null) stringResource(R.string.photo_face_preview_empty) else stringResource(R.string.photo_face_preview, photos.indexOf(photo) + 1, photos.size)
    // What a finger does, for who can't see where to put it.
    val ways = listOf(
        stringResource(R.string.photo_face_see_left) to Offset(1f, 0f), stringResource(R.string.photo_face_see_right) to Offset(-1f, 0f),
        stringResource(R.string.photo_face_see_top) to Offset(0f, 1f), stringResource(R.string.photo_face_see_bottom) to Offset(0f, -1f),
    ).mapNotNull { (label, way) ->
        val edit: PhotoCrop.(Int, Int) -> PhotoCrop = { width, height -> dragged(way.x * MOVE_STEP, way.y * MOVE_STEP, width, height) }
        if (photo?.framed(edit) == null) null else CustomAccessibilityAction(label) {
            onFrame(edit)
            true
        }
    }
    val shape = RoundedCornerShape(50)
    Box(Modifier.clip(shape).background(Omb.colors.text).padding(3.dp)) {
        Box(
            Modifier
                .size(SCREEN_WIDTH, SCREEN_WIDTH / ASPECT)
                .clip(shape)
                .background(Color.Black)
                .semantics {
                    contentDescription = name
                    role = Role.Image
                    customActions = ways
                }
                .then(if (photo == null) Modifier else Modifier.framedByFingers(photo, onFrame)),
        ) {
            picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Medium) }
        }
    }
}

/** One finger moves [photo], and two bring it closer. A finger that goes where the photo has no more to show is left to the page. */
@Composable
private fun Modifier.framedByFingers(photo: FacePhoto, onFrame: (PhotoCrop.(width: Int, height: Int) -> PhotoCrop) -> Unit): Modifier {
    val now by rememberUpdatedState(photo)
    val frame by rememberUpdatedState(onFrame)
    return pointerInput(photo.file) {
        fun dragged(by: Offset): PhotoCrop.(Int, Int) -> PhotoCrop = { width, height -> dragged(by.x / size.width.toDouble(), by.y / size.height.toDouble(), width, height) }
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var ours = false
            var way = Offset.Zero
            do {
                val event = awaitPointerEvent()
                val pan = event.calculatePan()
                if (!ours) {
                    // The page has begun to move with it.
                    if (event.changes.any { it.isConsumed }) break
                    way += pan
                    ours = event.changes.count { it.pressed } > 1
                    if (!ours && way.getDistance() > viewConfiguration.touchSlop) {
                        if (now.framed(dragged(if (abs(way.x) >= abs(way.y)) way.copy(y = 0f) else way.copy(x = 0f))) == null) break
                        ours = true
                    }
                }
                if (ours) {
                    val zoom = event.calculateZoom()
                    val middle = event.calculateCentroid(useCurrent = false)
                    if (zoom != 1f) frame { width, height -> closer(zoom.toDouble(), middle.x / size.width.toDouble(), middle.y / size.height.toDouble(), width, height) }
                    if (pan != Offset.Zero) frame(dragged(pan))
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }
}

// ------------------------------------------------------------------ The photos

/** All the photos in their order, the one that is looked at with a ring, and a place for more while there is room. */
@Composable
private fun PhotoTiles(photos: List<FacePhoto>, on: FacePhoto, vm: PhotoFaceViewModel, adding: Boolean, onPick: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val pictures by vm.tiles.collectAsStateWithLifecycle()
    Text(stringResource(R.string.photo_face_count, photos.size, PhotoFace.MOST), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    BoxWithConstraints(Modifier.selectableGroup()) {
        val columns = ((maxWidth + TILE_GAP) / (LEAST_TILE + TILE_GAP)).toInt().coerceAtLeast(3)
        val places: List<FacePhoto?> = if (photos.size < PhotoFace.MOST) photos + null else photos
        Column(verticalArrangement = Arrangement.spacedBy(TILE_GAP)) {
            places.chunked(columns).forEachIndexed { line, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(TILE_GAP)) {
                    row.forEachIndexed { i, photo ->
                        if (photo == null) AddTile(adding, Modifier.weight(1f), onPick)
                        else PhotoTile(pictures[photo.file], stringResource(R.string.photo_face_tile, line * columns + i + 1, photos.size), photo == on, Modifier.weight(1f)) { vm.choose(photo.file) }
                    }
                    if (row.size < columns) Spacer(Modifier.weight((columns - row.size).toFloat()))
                }
            }
        }
    }
}

private val TILE_GAP = 6.dp
private val LEAST_TILE = 38.dp

@Composable
private fun PhotoTile(picture: ImageBitmap?, name: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .then(if (on) Modifier.border(2.5.dp, c.primary, RoundedCornerShape(12.dp)).padding(4.5.dp) else Modifier)
            .selectable(selected = on, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name }
            .clip(RoundedCornerShape(if (on) 7.dp else 12.dp))
            .background(c.surface),
    ) {
        picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium) }
    }
}

@Composable
private fun AddTile(adding: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    val name = stringResource(R.string.photo_face_add)
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(c.primaryContainer)
            .clickable(enabled = !adding, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        if (adding) CircularProgressIndicator(Modifier.size(20.dp), color = c.onPrimaryContainer, strokeWidth = 2.5.dp)
        else Icon(painterResource(R.drawable.ic_add), null, Modifier.size(22.dp), tint = c.onPrimaryContainer)
    }
}

// ------------------------------------------------------------------ What goes on them

private enum class Part { CLOCK, DATA, TURNS }

/** The clock, the data and the turns of the photos, one at a time so that the band above stays in view. */
@Composable
internal fun PhotoFaceLook(draft: PhotoDraft, vm: PhotoFaceViewModel) {
    var part by rememberSaveable { mutableStateOf(Part.CLOCK) }
    Column(Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.padding(horizontal = 16.dp)) {
            val parts = listOf(Part.CLOCK to R.string.photo_face_tab_clock, Part.DATA to R.string.photo_face_tab_data, Part.TURNS to R.string.photo_face_tab_turns)
            WideSegmented(parts.map { (value, name) -> value to stringResource(name) }, part, track = Omb.colors.surface) { part = it }
        }
        when (part) {
            Part.CLOCK -> ClockPart(draft.look, vm)
            Part.DATA -> DataPart(draft.look, vm)
            Part.TURNS -> TurnsPart(draft, vm)
        }
    }
}

@Composable
private fun ClockPart(look: PhotoFace, vm: PhotoFaceViewModel) = Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Choice(R.string.photo_face_size) {
        ChoicePills(
            listOf(FaceClock.BIG to R.string.photo_face_size_big, FaceClock.LINE to R.string.photo_face_size_line, FaceClock.SMALL to R.string.photo_face_size_small).named(),
            look.clock,
        ) { clock -> vm.look { it.copy(clock = clock) } }
    }
    Choice(R.string.photo_face_place) {
        ChoicePills(
            listOf(FacePlace.TOP to R.string.photo_face_place_top, FacePlace.MIDDLE to R.string.photo_face_place_middle, FacePlace.BOTTOM to R.string.photo_face_place_bottom).named(),
            look.place,
        ) { place -> vm.look { it.copy(place = place) } }
    }
    Choice(R.string.photo_face_colour) { Colours(look.colour) { colour -> vm.look { it.copy(colour = colour) } } }
    val asleep by vm.asleep.collectAsStateWithLifecycle()
    fun turn(on: Boolean) = vm.look { it.copy(asleep = on) }
    ListRow(
        stringResource(R.string.photo_face_asleep),
        stringResource(R.string.photo_face_asleep_sub),
        Modifier.switched(look.asleep),
        onClick = { turn(!look.asleep) },
        leading = { SmallBand(asleep) },
        trailing = { OmbSwitch(null, look.asleep, { turn(it) }) },
    )
}

@Composable
private fun <T> List<Pair<T, Int>>.named(): List<Pair<T, String>> = map { (value, name) -> value to stringResource(name) }

@Composable
private fun Choice(@StringRes name: Int, options: @Composable () -> Unit) = Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    ChoiceLabel(stringResource(name))
    options()
}

private val COLOURS = listOf(
    0xFFFFFFFF.toInt() to R.string.photo_face_white, 0xFFFFE082.toInt() to R.string.photo_face_yellow, 0xFFFFB74D.toInt() to R.string.photo_face_orange,
    0xFFF48FB1.toInt() to R.string.photo_face_pink, 0xFF81D4FA.toInt() to R.string.photo_face_blue, 0xFFA5D6A7.toInt() to R.string.photo_face_green,
)

@Composable
private fun Colours(selected: Int, onSelect: (Int) -> Unit) = Row(Modifier.selectableGroup()) {
    val c = Omb.colors
    COLOURS.forEach { (colour, word) ->
        val name = stringResource(word)
        val on = colour == selected
        Box(
            Modifier.weight(1f).heightIn(min = 48.dp).selectable(selected = on, role = Role.RadioButton) { onSelect(colour) }.semantics { contentDescription = name },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(38.dp)
                    .then(if (on) Modifier.border(2.5.dp, c.primary, CircleShape) else Modifier)
                    .padding(5.dp)
                    .clip(CircleShape)
                    .background(Color(colour))
                    // White on a white card.
                    .border(1.dp, c.textSecondary.copy(alpha = 0.5f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (on) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp), tint = Color.Black)
            }
        }
    }
}

/** The band asleep, beside the switch of what it shows then. */
@Composable
private fun SmallBand(picture: ImageBitmap?, width: Dp = 26.dp) {
    val shape = RoundedCornerShape(50)
    Box(Modifier.size(width, width / ASPECT).clip(shape).background(Color.Black).border(1.dp, Omb.colors.textSecondary, shape)) {
        picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Medium) }
    }
}

@Composable
private fun DataPart(look: PhotoFace, vm: PhotoFaceViewModel) = Column {
    listOf(
        FaceExtra.DATE to R.string.photo_face_date, FaceExtra.BATTERY to R.string.traxk_band_state_battery,
        FaceExtra.STEPS to R.string.h_steps, FaceExtra.HEART_RATE to R.string.photo_face_heart,
    ).forEach { (extra, name) ->
        SwitchListRow(stringResource(name), checked = extra in look.extras) { on -> vm.look { it.copy(extras = if (on) it.extras + extra else it.extras - extra) } }
    }
    Text(stringResource(R.string.photo_face_data_note), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
}

@Composable
private fun TurnsPart(draft: PhotoDraft, vm: PhotoFaceViewModel) {
    if (draft.photos.size < 2) {
        Text(stringResource(R.string.photo_face_turns_one), Modifier.padding(horizontal = 16.dp), style = Omb.text.body, color = Omb.colors.text)
        return
    }
    Column(Modifier.selectableGroup()) {
        listOf(
            Triple(PhotoTurns.MINUTE, R.string.photo_face_turns_minute, R.string.photo_face_turns_minute_sub),
            Triple(PhotoTurns.DAY, R.string.photo_face_turns_day, R.string.photo_face_turns_day_sub),
            Triple(PhotoTurns.DAILY, R.string.photo_face_turns_daily, R.string.photo_face_turns_daily_sub),
            Triple(PhotoTurns.BY_HAND, R.string.photo_face_turns_hand, R.string.photo_face_turns_hand_sub),
        ).forEach { (turns, name, sub) ->
            val on = draft.look.turns == turns
            ListRow(
                stringResource(name),
                stringResource(sub),
                Modifier.selectable(selected = on, role = Role.RadioButton) { vm.look { it.copy(turns = turns) } },
                // The words keep their lines when the mark comes and goes.
                trailing = { Box(Modifier.size(24.dp)) { if (on) Icon(painterResource(R.drawable.ic_check), null, tint = Omb.colors.primary) } },
            )
        }
    }
}
