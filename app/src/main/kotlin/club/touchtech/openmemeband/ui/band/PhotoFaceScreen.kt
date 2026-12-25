package club.touchtech.openmemeband.ui.band

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.PhotoFaces
import club.touchtech.openmemeband.protocol.features.PhotoFace
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.OmbDialog
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.ReadWhileOpen
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch

/**
 * A watch face of the person's own photos: which photos, what is seen of each, what goes on them and how they take turns, with the band's screen
 * drawn as it will be. What is made here stays, with or without the band. After the first one is on the wrist, the page asks whether it came out
 * right, and offers the way back to the face from before.
 */
@Composable
fun PhotoFaceScreen(vm: PhotoFaceViewModel = viewModel(), files: FacesAppsViewModel = viewModel()) {
    val navigator = nav
    val draft by vm.draft.collectAsStateWithLifecycle()
    val proven by vm.proven.collectAsStateWithLifecycle()
    val former by vm.former.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val faces by files.faces.collectAsStateWithLifecycle()
    val job by files.job.collectAsStateWithLifecycle()
    val jobFrom by files.jobFrom.collectAsStateWithLifecycle()
    val fileName by files.fileName.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val working = job is FileJob.Working
    val ours = faces?.firstOrNull { connected && it.id == PhotoFaces.ID }
    val worn = ours?.current == true && !working
    val before = faces?.firstOrNull { it.id == former }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var asking by rememberSaveable { mutableStateOf(false) }
    CollectBandMessages(vm.messages)
    CollectBandMessages(files.messages)

    // The band's list of faces says whether ours is on the wrist, and what the face from before is called.
    LaunchedEffect(connected) { if (connected && faces == null) files.refresh() }
    ReadWhileOpen(ours != null) { files.readAgain() }

    val some = rememberLauncherForActivityResult(remember { PickMultipleVisualMedia(PhotoFace.MOST) }, vm::add)
    val one = rememberLauncherForActivityResult(remember { PickVisualMedia() }) { picture -> vm.add(listOfNotNull(picture)) }
    val pick = { room: Int ->
        // The phone's list for more than one photo doesn't take a limit of one.
        if (room == 1) one.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) else some.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly, maxItems = room, isOrderedSelection = true))
    }
    val install = {
        files.installPhotoFace(Route.PhotoFace)
        // How it goes is told at the top.
        scope.launch { list.animateScrollToItem(0) }
        Unit
    }

    Box(Modifier.fillMaxSize()) {
        PushedScreen(
            title = stringResource(R.string.photo_face_title),
            onBack = { navigator.back() },
            actions = { if (!proven) TestingSeal() },
            state = list,
        ) {
            val made = draft ?: return@PushedScreen
            if (job != FileJob.Idle && jobFrom == Route.PhotoFace) item(key = "job") { JobCard(job, fileName, files::clearResult) }
            if (worn && !proven) item(key = "right") {
                IsItRight(
                    wrong = stringResource(if (before != null) R.string.photo_face_wrong_back else R.string.photo_face_wrong_other),
                    onRight = { vm.proved() },
                    onWrong = { if (before != null) files.setFace(before, Route.PhotoFace) else navigator.push(Route.FacesApps) },
                )
            }
            item(key = "photos") { PhotoFaceEditor(made, vm) { pick(PhotoFace.MOST - made.photos.size) } }
            item(key = "look") { PhotoFaceLook(made, vm) }
            if (!connected && made.photos.isNotEmpty()) item(key = "connect") { ConnectFirstStateRow(stringResource(R.string.photo_face_connect)) }
            if (worn && proven && before != null) item(key = "back") {
                PillButton(stringResource(R.string.photo_face_back, faceName(before)), onClick = { files.setFace(before, Route.PhotoFace) }, Modifier.fillMaxWidth(), style = PillStyle.TONAL)
            }
            item(key = "how") {
                val notes = listOfNotNull(R.string.photo_face_note_photos, R.string.photo_face_note_again, R.string.photo_face_note_format.takeIf { !proven })
                Explain(*notes.map { stringResource(it) }.toTypedArray(), modifier = Modifier.onPage(), label = stringResource(R.string.ux_how_it_works))
            }
            item(key = "end") { Spacer(Modifier.height(72.dp)) }
        }
        if (!draft?.photos.isNullOrEmpty()) ExtendedFab(
            stringResource(R.string.photo_face_install),
            R.drawable.ic_upload_file,
            onClick = {
                when {
                    !connected -> vm.sayAway()
                    working -> vm.sayBusy()
                    proven -> install()
                    else -> asking = true
                }
            },
            modifier = Modifier.align(Alignment.BottomEnd),
            dimmed = !connected || working,
        )
    }

    if (asking) FirstOne(
        onInstall = {
            asking = false
            install()
        },
        onDismiss = { asking = false },
    )
}

/** Asked while a face made here is on the wrist and nobody has said yet whether such a face comes out right. */
@Composable
private fun IsItRight(wrong: String, onRight: () -> Unit, onWrong: () -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.sunContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.photo_face_right), style = Omb.text.rowTitle, color = c.onSunContainer)
            Text(stringResource(R.string.photo_face_right_sub), style = Omb.text.rowSub, color = c.onSunContainer)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.wrist_yes), onRight, container = c.onSunContainer, content = c.sunContainer)
            PillButton(wrong, onWrong, style = PillStyle.OUTLINED, content = c.onSunContainer)
        }
    }
}

/** What can go wrong with the first face made here that a band takes, and what to do then. */
@Composable
internal fun FirstOne(onInstall: () -> Unit, onDismiss: () -> Unit) = OmbDialog(
    onDismiss = onDismiss,
    title = { Text(stringResource(R.string.photo_face_first), style = Omb.text.cardTitle, color = Omb.colors.text) },
    confirmButton = { PillButton(stringResource(R.string.band_install), onInstall, style = PillStyle.TEXT) },
    dismissButton = { PillButton(stringResource(R.string.cancel), onDismiss, style = PillStyle.TEXT) },
) {
    listOf(R.string.photo_face_first_none, R.string.photo_face_first_risk, R.string.photo_face_first_spare).forEach {
        Text(stringResource(it), style = Omb.text.body, color = Omb.colors.text)
    }
}
