package club.touchtech.openmemeband.ui.band

import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.MapsNavigation
import club.touchtech.openmemeband.features.Picture
import club.touchtech.openmemeband.features.QrCodes
import club.touchtech.openmemeband.features.StyleChoice
import club.touchtech.openmemeband.features.TraxkBandApp
import club.touchtech.openmemeband.features.stylesOf
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.FaceStyle
import club.touchtech.openmemeband.protocol.features.FaceStyles
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.ui.LocalOpenSheets
import club.touchtech.openmemeband.ui.appIsSeen
import club.touchtech.openmemeband.ui.components.AdaptiveCards
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.ReadWhileOpen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.TextWithAction
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.features.tellsEndOf
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun FacesAppsScreen(vm: FacesAppsViewModel = viewModel(), setup: SetupViewModel = viewModel()) {
    val navigator = nav
    val faces by vm.faces.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val job by vm.job.collectAsStateWithLifecycle()
    val jobFrom by vm.jobFrom.collectAsStateWithLifecycle()
    val fileName by vm.fileName.collectAsStateWithLifecycle()
    val bundledNav by vm.bundledNav.collectAsStateWithLifecycle()
    val bundledQr by vm.bundledQr.collectAsStateWithLifecycle()
    val bundledTraxk by vm.bundledTraxk.collectAsStateWithLifecycle()
    val previews by vm.facePreviews.collectAsStateWithLifecycle()
    val appIcons by vm.appIcons.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val seen by androidx.compose.ui.platform.LocalContext.current.lastSeen.value.collectAsStateWithLifecycle()
    val lastBattery = (link as? club.touchtech.openmemeband.data.LinkState.Connected)?.battery?.levelPercent ?: seen.battery
    val setupState by setup.state.collectAsStateWithLifecycle()
    val refused by vm.readRefused.collectAsStateWithLifecycle()
    val (phase, retry) = rememberListPhase(link, setupState.isReady, faces != null && apps != null, refused)
    val connect = rememberConnectAction(setup)
    val styles by vm.faceStyles.collectAsStateWithLifecycle()
    val hidden by vm.hiddenFaces.collectAsStateWithLifecycle()
    val proven by vm.proven.collectAsStateWithLifecycle()
    // The face, and the style it had before the first change made on this page.
    var styleBefore by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    var confirmFace by retain { mutableStateOf<WatchFace?>(null) }
    var askedBack by retain { mutableStateOf<WatchFace?>(null) }
    var confirmApp by retain { mutableStateOf<BandApp?>(null) }
    val working = job is FileJob.Working
    val changing = (job as? FileJob.Working)?.style
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // The progress card is at the top; bring it into view when an install starts from further down.
    val installNav: () -> Unit = {
        vm.installBundled(bundledNav, Route.FacesApps)
        scope.launch { list.animateScrollToItem(0) }
    }
    val installQr: () -> Unit = {
        vm.installBundled(bundledQr, Route.FacesApps)
        scope.launch { list.animateScrollToItem(0) }
    }
    val installTraxk: () -> Unit = {
        vm.installBundled(bundledTraxk, Route.FacesApps)
        scope.launch { list.animateScrollToItem(0) }
    }
    val bringBack = { face: WatchFace ->
        vm.bringBack(face, Route.FacesApps)
        scope.launch { list.animateScrollToItem(0) }
        Unit
    }
    CollectBandMessages(vm.messages)
    ReadWhileOpen(phase == ListPhase.READY) { vm.readAgain() }

    val pickFace = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.installFace(it, Route.FacesApps) } }
    val pickApp = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.installApp(it, Route.FacesApps) } }

    PushedScreen(title = stringResource(R.string.band_row_faces), onBack = { navigator.back() }, state = list) {
        if (job != FileJob.Idle && changing == null && jobFrom == Route.FacesApps) item(key = "job") { JobCard(job, fileName, vm::clearResult) }
        val f = faces
        val a = apps
        if (phase != ListPhase.READY || f == null || a == null) {
            item {
                ListStateCard(stringResource(R.string.band_row_faces), phase, onConnect = connect) {
                    vm.refresh()
                    retry()
                }
            }
            // It is made on the phone, with or without the band.
            item(key = "photo-face") { PhotoFaceRow { navigator.push(Route.PhotoFace) } }
            return@PushedScreen
        }

        item(key = "faces-head") { ListHeading(stringResource(R.string.fa_faces), stringResource(R.string.band_on_band, f.size)) }
        item(key = "faces") {
            if (f.isEmpty()) {
                Footnote(stringResource(R.string.fa_none))
            } else {
                val anyRemovable = f.any { it.canRemove }
                RowGroup {
                    f.forEachIndexed { i, face ->
                        row {
                            val choices = stylesOf(face, styles)
                            FaceRow(
                                face,
                                index = i,
                                preview = previews[face.id],
                                styles = choices.orEmpty().size,
                                // A change of style is over in a moment, and shows where it was asked for.
                                enabled = !working || changing != null,
                                reserveDelete = anyRemovable,
                                onUse = { vm.setFace(face, Route.FacesApps) },
                                onDelete = { confirmFace = face },
                            )
                            if (face.current) StyleChoices(face, choices, styleBefore?.takeIf { it.first == face.id }?.second, changing, BandListKeys.FACE_STYLE in proven, enabled = !working) { style ->
                                val now = face.look.style
                                if (styleBefore?.first != face.id && now != null) styleBefore = face.id to now
                                vm.setStyle(face, style, Route.FacesApps)
                            }
                        }
                    }
                }
            }
        }

        if (hidden.isNotEmpty()) item(key = "hidden-faces") {
            HiddenFaces(hidden, proven = BandListKeys.FACE_BACK in proven, enabled = !working || changing != null) { face ->
                if (BandListKeys.FACE_BACK in proven || BandListKeys.PHOTO_FACE in proven) bringBack(face) else askedBack = face
            }
        }

        item(key = "photo-face") { PhotoFaceRow { navigator.push(Route.PhotoFace) } }

        item(key = "apps-head") { ListHeading(stringResource(R.string.band_apps_title), null) }
        item(key = "apps") {
            if (a.isEmpty()) {
                Footnote(stringResource(R.string.fa_none))
            } else {
                RowGroup {
                    a.forEach { app ->
                        row {
                            if (app.packageName == MapsNavigation.NAV_APP) {
                                OurAppRow(
                                    app, bundledNav, appIcons[app.packageName], R.drawable.ic_navigation,
                                    name = stringResource(R.string.band_nav_app_name),
                                    sub = stringResource(R.string.band_nav_app_settings),
                                    enabled = !working,
                                    onOpen = { navigator.push(Route.Navigation) },
                                    onUpdate = installNav,
                                )
                            } else if (app.packageName == QrCodes.APP) {
                                OurAppRow(
                                    app, bundledQr, appIcons[app.packageName], R.drawable.ic_qr_code,
                                    name = stringResource(R.string.qrc_title),
                                    sub = stringResource(R.string.qrc_app_open),
                                    enabled = !working,
                                    onOpen = { navigator.push(Route.QrCodes) },
                                    onUpdate = installQr,
                                )
                            } else if (app.packageName == TraxkBandApp.APP) {
                                OurAppRow(
                                    app, bundledTraxk, appIcons[app.packageName], R.drawable.ic_watch,
                                    name = stringResource(R.string.traxk_band_title),
                                    sub = stringResource(R.string.traxk_band_open),
                                    enabled = !working,
                                    onOpen = { navigator.push(Route.TraxkBand) },
                                    onUpdate = installTraxk,
                                )
                            } else {
                                AppRow(app, appIcons[app.packageName], enabled = !working) { confirmApp = app }
                            }
                        }
                    }
                }
            }
        }
        val suggestNav = bundledNav != null && a.none { it.packageName == MapsNavigation.NAV_APP }
        val suggestQr = bundledQr != null && a.none { it.packageName == QrCodes.APP }
        val suggestTraxk = bundledTraxk != null && a.none { it.packageName == TraxkBandApp.APP }
        if (suggestNav || suggestQr || suggestTraxk) {
            item(key = "suggested-head") { SectionTitle(stringResource(R.string.band_suggested)) }
            item(key = "suggested") {
                RowGroup {
                    if (suggestTraxk) row {
                        SuggestedAppRow(
                            stringResource(R.string.traxk_band_title), stringResource(R.string.traxk_band_desc),
                            appIcons[TraxkBandApp.APP], R.drawable.ic_watch, enabled = !working, onInstall = installTraxk,
                        )
                    }
                    if (suggestNav) row {
                        SuggestedAppRow(
                            stringResource(R.string.band_nav_app_name), stringResource(R.string.band_nav_app_desc),
                            appIcons[MapsNavigation.NAV_APP], R.drawable.ic_navigation, enabled = !working, onInstall = installNav,
                        )
                    }
                    if (suggestQr) row {
                        SuggestedAppRow(
                            stringResource(R.string.qrc_title), stringResource(R.string.qrc_app_desc),
                            appIcons[QrCodes.APP], R.drawable.ic_qr_code, enabled = !working, onInstall = installQr,
                        )
                    }
                }
            }
        }
        item(key = "install") {
            AdaptiveCards(
                { modifier ->
                    PillButton(
                        stringResource(R.string.band_install_face),
                        { pickFace.launch(arrayOf("*/*")) },
                        modifier,
                        large = true,
                        enabled = !working,
                        icon = R.drawable.ic_upload_file,
                    )
                },
                { modifier ->
                    PillButton(
                        stringResource(R.string.band_install_app),
                        { pickApp.launch(arrayOf("*/*")) },
                        modifier,
                        style = PillStyle.OUTLINED,
                        large = true,
                        enabled = !working,
                        icon = R.drawable.ic_upload_file,
                        content = Omb.colors.primary,
                    )
                },
            )
        }
        // Only when the band is too low for big files.
        if ((lastBattery ?: 100) <= 20) item(key = "battery") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
                Icon(painterResource(R.drawable.ic_battery_charging), null, Modifier.size(16.dp), tint = Omb.colors.textSecondary)
                Text(stringResource(R.string.band_battery_note), style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight), color = Omb.colors.textSecondary)
            }
        }
    }

    confirmFace?.let { face ->
        val question = when {
            !cameWithTheBand(face) -> R.string.fa_delete_face_q
            !vm.canComeBack(face) -> R.string.fa_delete_built_in_q
            BandListKeys.FACE_BACK in proven -> R.string.own_face_delete_proven
            else -> R.string.own_face_delete_unproven
        }
        ConfirmDialog(
            question = stringResource(question, faceName(face)),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                vm.deleteFace(face, Route.FacesApps)
                confirmFace = null
            },
            onDismiss = { confirmFace = null },
        )
    }
    askedBack?.let { face ->
        FirstOne(
            onInstall = {
                askedBack = null
                bringBack(face)
            },
            onDismiss = { askedBack = null },
        )
    }
    confirmApp?.let { app ->
        ConfirmDialog(
            question = stringResource(R.string.fa_remove_app_q, app.name.ifBlank { app.packageName }),
            confirm = stringResource(R.string.fa_remove),
            onConfirm = {
                vm.uninstallApp(app, Route.FacesApps)
                confirmApp = null
            },
            onDismiss = { confirmApp = null },
        )
    }
}

/** The way to the face that the person makes of their own photos. */
@Composable
private fun PhotoFaceRow(onOpen: () -> Unit) = RowGroup {
    row { NavRow(stringResource(R.string.photo_face_row), stringResource(R.string.photo_face_row_sub), icon = R.drawable.ic_image, onClick = onOpen) }
}

@Composable
private fun ListHeading(title: String, count: String?) {
    BothEnds(
        Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
        start = { WholeText(title, Omb.text.cardTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() }) },
        end = { if (count != null) Text(count, style = Omb.text.meta, color = Omb.colors.textSecondary) },
    )
}

/**
 * Install progress, or how the last install went. A finished result clears itself: its colour
 * drains from right to left as the timer runs (longer for a failure, and as long as the phone's
 * accessibility settings ask for), and the X clears it straight away. When the card can't be seen
 * as the result comes, the app's short message tells it instead.
 */
@Composable
internal fun JobCard(job: FileJob, fileName: String?, onClear: () -> Unit) {
    val c = Omb.colors
    val (bg, fg) = when (job) {
        is FileJob.Failed -> c.roseContainer to c.onRoseContainer
        is FileJob.Done -> c.mintContainer to c.onMintContainer
        else -> c.primaryContainer to c.onPrimaryContainer
    }
    val finished = job as? FileJob.Finished
    val a11y = LocalAccessibilityManager.current
    val base = if (job is FileJob.Failed) FAILED_SHOWN_MS else DONE_SHOWN_MS
    val total = a11y?.calculateRecommendedTimeoutMillis(base, containsIcons = true, containsText = true, containsControls = true) ?: base
    // A setting that asks for very long timeouts means: let me close it myself.
    val timed = finished != null && total <= MAX_AUTO_MS
    // The timer runs from when the result came in, so leaving the screen and coming back doesn't restart it.
    val remaining = if (timed) total - (SystemClock.elapsedRealtime() - finished!!.at) else total
    val left = remember(job) { Animatable((remaining.toFloat() / total).coerceIn(0f, 1f)) }
    val clear by rememberUpdatedState(onClear)
    LaunchedEffect(job) {
        if (!timed) return@LaunchedEffect
        if (remaining > 0) {
            launch { left.animateTo(0f, tween(remaining.toInt(), easing = LinearEasing)) }
            // Not the animation's end: with animations off in Android that comes at once.
            delay(remaining)
        }
        clear()
    }
    // Ran out while you were elsewhere: it's going, so don't flash it.
    if (timed && remaining <= 0) return
    val features: FeaturesViewModel = viewModel()
    // It goes away by itself, so it tells only with someone there and no sheet over it.
    val seen = LocalOpenSheets.current.isEmpty() && appIsSeen()
    Column(
        Modifier
            .tellsEndOf(FeaturesViewModel.FILES_JOB, features, seen)
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .drawBehind {
                if (finished != null) {
                    drawRect(bg.copy(alpha = DRAINED_ALPHA))
                    drawRect(bg, size = Size(size.width * left.value, size.height))
                } else {
                    drawRect(bg)
                }
            }
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                val title = when (job) {
                    is FileJob.Working -> if (!job.install) job.step else fileName?.let { stringResource(R.string.band_installing_named, it) } ?: stringResource(R.string.band_installing)
                    is FileJob.Done -> if (job.install) stringResource(R.string.band_install_done) else job.message
                    is FileJob.Failed -> if (job.install) stringResource(R.string.band_install_failed) else job.message
                    FileJob.Idle -> ""
                }
                // No hyphen where a line ends: it would look like part of the file's name.
                Text(title, style = Omb.text.rowTitle.copy(hyphens = Hyphens.None), color = fg)
                val sub = when (job) {
                    is FileJob.Working -> job.progress?.let { stringResource(R.string.band_step_percent, job.step, (it * 100).roundToInt()) } ?: job.step
                    is FileJob.Done -> job.message
                    is FileJob.Failed -> job.message
                    FileJob.Idle -> ""
                }
                if (sub != title) Text(sub, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = fg)
            }
            if (job !is FileJob.Working) {
                val clear = stringResource(R.string.band_clear)
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(c.surface).clickable(role = Role.Button, onClick = onClear).semantics { contentDescription = clear },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_close), null, Modifier.size(20.dp), tint = c.text)
                }
            }
        }
        if (job is FileJob.Working) ProgressBar(job.progress, c.primary, c.surface)
    }
}

private const val DONE_SHOWN_MS = 6_000L
private const val FAILED_SHOWN_MS = 10_000L
private const val MAX_AUTO_MS = 120_000L

/** How much of a result card's colour stays once its timer has drained it. */
private const val DRAINED_ALPHA = 0.4f

/** A rounded progress bar; with no progress known it shows a short sliver. */
@Composable
private fun ProgressBar(progress: Float?, fill: Color, track: Color) {
    Box(Modifier.fillMaxWidth().padding(end = 4.dp).height(8.dp).clip(CircleShape).background(track)) {
        Box(Modifier.fillMaxWidth((progress ?: 0.08f).coerceIn(0.04f, 1f)).height(8.dp).clip(CircleShape).background(fill))
    }
}

/** The colour of a face with no preview: primary for the current one, else cycling. */
@Composable
internal fun faceSwatch(index: Int, current: Boolean): Color {
    val c = Omb.colors
    if (current) return c.primary
    val swatches = listOf(c.mintContainer, c.sunContainer, c.roseContainer, c.primaryContainer)
    return swatches[index % swatches.size]
}

@Composable
private fun FaceRow(
    face: WatchFace,
    index: Int,
    preview: Picture?,
    /** How many can be chosen here. */
    styles: Int,
    enabled: Boolean,
    reserveDelete: Boolean,
    onUse: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = Omb.colors
    val swatch = faceSwatch(index, face.current)
    val name = faceName(face)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 84.dp).padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // A little band: the preview from the face's own file, or just its colours.
        FaceThumb(
            picture = preview,
            current = face.current,
            swatch = swatch,
            contentDescription = stringResource(R.string.band_preview_of, name),
            tones = FaceStyles.tones(face),
        )
        val buttons = @Composable {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (face.current) {
                    Row(
                        Modifier.heightIn(min = 32.dp).clip(OmbShapes.label).background(c.primary).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = c.onPrimary)
                        Text(stringResource(R.string.band_in_use), style = Omb.text.chip, color = c.onPrimary)
                    }
                } else {
                    PillButton(stringResource(R.string.fa_use), onUse, Modifier.heightIn(min = 32.dp), style = PillStyle.OUTLINED, enabled = enabled, content = c.primary)
                    if (face.canRemove) {
                        TrashButton(stringResource(R.string.alarms_delete), enabled, onDelete)
                    } else if (reserveDelete) {
                        Spacer(Modifier.size(44.dp))
                    }
                }
            }
        }
        TextWithSide(Modifier.weight(1f), gap = 14.dp, side = buttons) {
            Column {
                Text(name, style = Omb.text.rowTitle, color = c.text)
                val sub = when {
                    face.current -> stringResource(R.string.band_current_face)
                    !face.canRemove || cameWithTheBand(face) -> stringResource(R.string.band_built_in)
                    face.name.isBlank() -> stringResource(R.string.band_face_no_name)
                    else -> null
                }
                // Those of the face in use are right below.
                val more = if (styles > 1 && !face.current) counted(R.plurals.band_styles, styles) else null
                val line = listOfNotNull(sub, more).joinToString("\u00A0· ")
                if (line.isNotEmpty()) Text(line, style = Omb.text.rowSub, color = c.textSecondary)
            }
        }
    }
}

/**
 * The styles of the face in use, with the one on the wrist marked; a tap puts another on. [before] is the one to go back to, and [changing] the one that
 * the band is being asked for. With [choices] unknown it says how to choose without the app.
 */
@Composable
private fun StyleChoices(
    face: WatchFace,
    choices: List<StyleChoice>?,
    before: String?,
    changing: String?,
    proven: Boolean,
    enabled: Boolean,
    onPick: (FaceStyle) -> Unit,
) {
    val c = Omb.colors
    val place = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
    if (choices == null) return Text(stringResource(R.string.band_styles_note), place, style = Omb.text.rowSub, color = c.textSecondary)
    if (choices.size < 2) return
    fun placeOf(style: String?) = choices.indexOfFirst { it.style.name == style }
    val now = placeOf(face.look.style)
    val old = placeOf(before)
    Column(place, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            val own = choices.getOrNull(now)?.style?.ownName
            val text = when {
                now < 0 -> counted(R.plurals.band_styles, choices.size)
                own == null -> stringResource(R.string.band_style_of, now + 1, choices.size)
                else -> stringResource(R.string.band_style_named_of, own, now + 1, choices.size)
            }
            Text(text, style = Omb.text.chip, color = c.text)
            if (!proven) TestingSeal()
        }
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEachIndexed { i, choice ->
                StyleTile(choice, i + 1, on = i == now, changing = choice.style.name == changing, enabled) { onPick(choice.style) }
            }
        }
        if (old >= 0 && old != now) {
            val style = choices[old].style
            PillButton(
                stringResource(R.string.band_style_back, style.ownName ?: "${old + 1}"),
                { onPick(style) },
                style = PillStyle.OUTLINED,
                enabled = enabled || changing != null,
                content = c.primary,
            )
        }
    }
}

/**
 * A style by its picture or, when there is none, by its [number] on what is known of its colours. Its name is for screen readers: the one in use has it
 * written above.
 */
@Composable
private fun StyleTile(choice: StyleChoice, number: Int, on: Boolean, changing: Boolean, enabled: Boolean, onPick: () -> Unit) {
    val c = Omb.colors
    val name = choice.style.ownName ?: stringResource(R.string.band_style_number, number)
    val asking = stringResource(R.string.traxk_file_styling)
    val tones = choice.style.tones
    // Drawn as a little band, and not as a box with only its number.
    val onBand = choice.picture != null || tones.isNotEmpty()
    val mark = @Composable {
        if (changing) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(c.surface), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(20.dp), color = c.primary, strokeWidth = 2.dp)
            }
        } else if (choice.picture == null) {
            // Black or white, whichever is easier to read there: never below 4.5:1.
            val ink = tones.firstOrNull()?.let { if (tone(it).luminance() > 0.179f) Color.Black else Color.White } ?: if (on) c.onPrimary else c.text
            Text("$number", Modifier.clearAndSetSemantics {}, style = Omb.text.chip, color = ink)
        }
    }
    Box(
        Modifier
            .defaultMinSize(48.dp, 48.dp)
            .clip(OmbShapes.small)
            .then(if (onBand) Modifier else Modifier.background(if (on) c.primary else c.surface))
            .selectable(selected = on, enabled = enabled, role = Role.RadioButton) { if (!on) onPick() }
            .semantics {
                contentDescription = name
                if (changing) stateDescription = asking
            },
        contentAlignment = Alignment.Center,
    ) {
        if (choice.picture == null && tones.isNotEmpty()) {
            FaceThumb(null, current = on, swatch = c.surface, screenWidth = 40.dp, tones = tones, mark = mark)
        } else {
            if (choice.picture != null) FaceThumb(choice.picture, current = on, swatch = c.surface, screenWidth = 40.dp)
            mark()
        }
        if (on && onBand) {
            Icon(
                painterResource(R.drawable.ic_check),
                null,
                Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).size(22.dp).clip(CircleShape).background(c.onPrimary).padding(2.dp).clip(CircleShape)
                    .background(c.primary).padding(2.dp),
                tint = c.onPrimary,
            )
        }
    }
}

@Composable
private fun AppRow(app: BandApp, icon: Picture?, enabled: Boolean, onRemove: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Only apps installed from a file through this app have an icon we know; the rest get a tile.
        AppIcon(icon) { IconTile(R.drawable.ic_apps) }
        val end = @Composable {
            if (app.canRemove) {
                TrashButton(stringResource(R.string.fa_remove), enabled, onRemove)
            } else {
                Box(Modifier.padding(end = 8.dp)) {
                    IconChip(stringResource(R.string.band_built_in), R.drawable.ic_lock, c.surface, c.text, height = 28)
                }
            }
        }
        TextWithSide(Modifier.weight(1f), side = end) {
            Column {
                Text(app.name.ifBlank { app.packageName }, style = Omb.text.rowTitle, color = c.text)
                Text(app.packageName + (app.versionCode?.let { "\u00A0· v$it" } ?: ""), style = Omb.text.rowSub.copy(hyphens = Hyphens.None), color = c.textSecondary)
            }
        }
    }
}

/** True when the band's copy of one of our apps is older than the one inside this APK. */
internal fun navUpdateAvailable(installed: BandApp?, bundled: BundledApp?): Boolean {
    val have = installed?.versionCode ?: return false
    return bundled != null && have < bundled.manifest.versionCode
}

/** One of our own band apps: opens its screen; offers Update when this APK carries a newer one. */
@Composable
private fun OurAppRow(
    app: BandApp,
    bundled: BundledApp?,
    icon: Picture?,
    @DrawableRes fallback: Int,
    name: String,
    sub: String,
    enabled: Boolean,
    onOpen: () -> Unit,
    onUpdate: () -> Unit,
) {
    val c = Omb.colors
    val update = navUpdateAvailable(app, bundled)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clickable(onClick = onOpen)
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(icon) { IconTile(fallback) }
        TextWithAction(
            Modifier.weight(1f),
            action = { if (update) PillButton(stringResource(R.string.band_update), onUpdate, enabled = enabled, icon = R.drawable.ic_sync) },
        ) {
            Column {
                Text(name, style = Omb.text.rowTitle, color = c.text)
                Text(
                    if (update && bundled != null) stringResource(R.string.band_nav_app_update, bundled.manifest.versionName) else sub,
                    style = Omb.text.rowSub,
                    color = c.textSecondary,
                )
            }
        }
        if (!update) Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.textSecondary)
    }
}

/** "Suggested: Navigate" with Install, while the band doesn't have it. */
@Composable
private fun SuggestedAppRow(name: String, desc: String, icon: Picture?, @DrawableRes fallback: Int, enabled: Boolean, onInstall: () -> Unit) {
    ListRow(
        title = name,
        subtitle = desc,
        leading = { AppIcon(icon) { IconTile(fallback) } },
        trailing = { PillButton(stringResource(R.string.band_install), onInstall, enabled = enabled, icon = R.drawable.ic_upload_file) },
    )
}

@Composable
private fun TrashButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_delete_outline), null, Modifier.size(22.dp), tint = Omb.colors.text.copy(alpha = if (enabled) 1f else 0.4f))
    }
}
