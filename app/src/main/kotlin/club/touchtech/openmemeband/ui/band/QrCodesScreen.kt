package club.touchtech.openmemeband.ui.band

import androidx.annotation.StringRes
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.Shared
import club.touchtech.openmemeband.SharedToApp
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.CodeImages
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.QrCodes
import club.touchtech.openmemeband.features.SavedCode
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandCode
import club.touchtech.openmemeband.protocol.features.BandCodes
import club.touchtech.openmemeband.protocol.features.CodeKind
import club.touchtech.openmemeband.ui.bandsettings.DragHandle
import club.touchtech.openmemeband.ui.bandsettings.ReorderColumn
import club.touchtech.openmemeband.ui.bandsettings.rememberReorderScroll
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SheetButtons
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

private const val CODES = "codes"

/**
 * QR codes for the QR codes band app: add them from a picture, typed text or a Wi-Fi network,
 * reorder, rename, delete, and open one on the band. The band app itself (install, update, remove)
 * sits at the top while it's missing and at the bottom once it's there.
 */
@Composable
fun QrCodesScreen(vm: QrCodesViewModel = viewModel(), files: FacesAppsViewModel = viewModel()) {
    val navigator = nav
    val codes by vm.codes.collectAsStateWithLifecycle()
    val found by vm.found.collectAsStateWithLifecycle()
    val reading by vm.reading.collectAsStateWithLifecycle()
    val apps by files.apps.collectAsStateWithLifecycle()
    val bundled by files.bundledQr.collectAsStateWithLifecycle()
    val job by files.job.collectAsStateWithLifecycle()
    val jobFrom by files.jobFrom.collectAsStateWithLifecycle()
    val fileName by files.fileName.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val working = job is FileJob.Working
    val app = apps?.firstOrNull { it.packageName == QrCodes.APP }
    val list = rememberLazyListState()
    CollectBandMessages(vm.messages)
    CollectBandMessages(files.messages)

    var adding by rememberSaveable { mutableStateOf(false) }
    // Text shared from another app, to start the add sheet with.
    var sharedText by rememberSaveable { mutableStateOf<String?>(null) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = codes.firstOrNull { it.id == editingId }
    var confirmRemove by remember { mutableStateOf(false) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? -> uri?.let(vm::readPicture) }

    // The band's app list is read on demand; read it here so Install / Update show.
    LaunchedEffect(connected) { if (connected && apps == null) files.refresh() }
    // Shared from another app: it takes the place of what was open here, also of what was shared before.
    val shared by SharedToApp.pending.collectAsStateWithLifecycle()
    LaunchedEffect(shared) {
        val s = SharedToApp.consume() ?: return@LaunchedEffect
        editingId = null
        confirmRemove = false
        vm.dismissFound()
        sharedText = (s as? Shared.Text)?.text
        adding = s is Shared.Text
        if (s is Shared.Picture) vm.readPicture(s.uri)
    }

    val subtitle = when {
        codes.isEmpty() -> null
        else -> pluralStringResource(R.plurals.qrc_row_count, codes.size, codes.size)
    }

    Box(Modifier.fillMaxSize()) {
        PushedScreen(title = stringResource(R.string.qrc_title), onBack = { navigator.back() }, subtitle = subtitle, state = list) {
            if (job != FileJob.Idle && jobFrom == Route.QrCodes) item(key = "job") { JobCard(job, fileName, files::clearResult) }
            if (apps != null && app == null) item(key = "install") { InstallCard(bundled, busy = working) { files.installBundled(bundled, Route.QrCodes) } }
            if (reading) item(key = "reading") { ReadingRow() }
            if (codes.isEmpty()) {
                item(key = "empty") { EmptyCard() }
            } else {
                item(key = CODES) {
                    val reorder = rememberReorderScroll(list, CODES)
                    Box(reorder.itemModifier) {
                        ReorderColumn(
                            items = codes,
                            key = { it.id },
                            canDrag = { codes.size > 1 },
                            move = { order, from, to -> order.toMutableList().apply { add(to, removeAt(from)) } },
                            onChange = { order -> vm.reorder(order.map { it.id }) },
                            scroll = reorder,
                        ) { code, r ->
                            CodeRow(code, onClick = { editingId = code.id }) { if (codes.size > 1) DragHandle(code.name, r) }
                        }
                    }
                }
                if (app != null) item(key = "note") { Footnote(stringResource(R.string.qrc_synced_note)) }
            }
            if (app != null) {
                item(key = "app-head") { SectionTitle(stringResource(R.string.qrc_on_band)) }
                item(key = "app") { BandAppGroup(app, bundled, enabled = !working, onUpdate = { files.installBundled(bundled, Route.QrCodes) }, onRemove = { confirmRemove = true }) }
            }
            item { Spacer(Modifier.height(72.dp)) }
        }
        ExtendedFab(
            stringResource(R.string.qrc_add),
            R.drawable.ic_add,
            onClick = { if (vm.full) vm.sayFull() else adding = true },
            modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars).padding(end = 16.dp, bottom = 24.dp),
            dimmed = codes.size >= BandCodes.MAX_CODES,
        )
    }

    // With a key of its own: a second text shared would go on with the fields of the first.
    if (adding) {
        key(sharedText) {
            AddCodeSheet(
                initial = sharedText,
                vm = vm,
                onPicture = {
                    adding = false
                    sharedText = null
                    pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onDone = {
                    adding = false
                    sharedText = null
                },
            )
        }
    }
    found?.let { draft -> FoundSheet(draft, vm, onDone = { vm.dismissFound() }) }
    editing?.let { code ->
        EditSheet(
            code = code,
            canShow = app != null && connected,
            why = if (!connected) R.string.qrc_show_offline else R.string.qrc_show_no_app,
            onShow = { vm.showOnBand(code) },
            onSave = { name -> vm.rename(code, name) },
            onDelete = { vm.delete(code) },
            onDismiss = { editingId = null },
        )
    }
    if (confirmRemove && app != null) {
        ConfirmDialog(
            question = stringResource(R.string.qrc_remove_q),
            confirm = stringResource(R.string.fa_remove),
            onConfirm = {
                confirmRemove = false
                files.uninstallApp(app, Route.QrCodes)
            },
            onDismiss = { confirmRemove = false },
        )
    }
}

// ------------------------------------------------------------------ Pieces

@Composable
private fun CodeRow(code: SavedCode, onClick: () -> Unit, handle: @Composable () -> Unit) {
    val c = Omb.colors
    val type = CodeType.of(code.text, code.format)
    val detail = codeDetail(type, code.text)?.takeIf { it != code.name }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(onClick = onClick).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CodeThumb(code.band, 44.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(code.name.ifBlank { stringResource(type.label) }, style = Omb.text.rowTitle, color = c.text)
            TypeAndDetail(type, detail, 6.dp)
        }
        handle()
    }
}

/** The code on white, as the band shows it (barcodes upright, as on paper). */
@Composable
private fun CodePicture(code: BandCode?, modifier: Modifier = Modifier, label: String? = null) {
    val desc = label ?: stringResource(R.string.qrc_preview)
    Canvas(modifier.background(Color.White).semantics { contentDescription = desc }) {
        code ?: return@Canvas
        val bits = BandCodes.bits(code.width, code.height, code.hex)
        if (code.kind == CodeKind.MATRIX) {
            val cell = minOf(size.width / code.width, size.height / code.height)
            val left = (size.width - cell * code.width) / 2
            val top = (size.height - cell * code.height) / 2
            for (y in 0 until code.height) for (x in 0 until code.width) {
                if (bits[x, y]) drawRect(Color.Black, Offset(left + x * cell, top + y * cell), Size(cell + 0.5f, cell + 0.5f))
            }
        } else {
            // The band turns barcodes a quarter; on the phone they read left to right.
            val cell = size.width / code.height
            for (y in 0 until code.height) {
                if (bits[0, y]) drawRect(Color.Black, Offset(y * cell, size.height * 0.1f), Size(cell + 0.5f, size.height * 0.8f))
            }
        }
    }
}

@Composable
private fun CodeThumb(code: BandCode?, size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(Color.White).padding(3.dp)) {
        CodePicture(code, Modifier.fillMaxSize())
    }
}

@Composable
internal fun InstallCard(
    bundled: BundledApp?,
    busy: Boolean,
    title: String = stringResource(R.string.qrc_install_title),
    body: String = stringResource(R.string.qrc_install_body),
    missing: String = stringResource(R.string.qrc_install_missing),
    onInstall: () -> Unit,
) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.mintContainer).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = Omb.text.cardTitle, color = c.onMintContainer)
            Text(
                if (bundled != null) body else missing,
                style = Omb.text.rowSub,
                color = c.onMintContainer,
            )
            if (bundled != null) {
                PillButton(stringResource(R.string.band_install), onInstall, enabled = !busy, icon = R.drawable.ic_upload_file, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun EmptyCard() {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconTile(R.drawable.ic_qr_code, size = 56.dp)
        Text(stringResource(R.string.qrc_empty_title), style = Omb.text.cardTitle, color = c.text)
        Text(stringResource(R.string.qrc_empty_body), style = Omb.text.rowSub, color = c.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun ReadingRow() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(18.dp), color = Omb.colors.primary, strokeWidth = 2.dp)
        Text(stringResource(R.string.qrc_reading), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    }
}

/** Version, Update (when this APK has a newer one) and Remove. */
@Composable
internal fun BandAppGroup(
    app: BandApp,
    bundled: BundledApp?,
    enabled: Boolean,
    onUpdate: () -> Unit,
    onRemove: () -> Unit,
    @DrawableRes icon: Int = R.drawable.ic_qr_code,
    updateSub: String = stringResource(R.string.qrc_update_sub),
    removeSub: String = stringResource(R.string.qrc_remove_sub),
) {
    val c = Omb.colors
    val update = navUpdateAvailable(app, bundled)
    RowGroup {
        row {
            val code = app.versionCode
            ListRow(
                title = stringResource(R.string.qrc_version),
                subtitle = when {
                    code == null -> null
                    bundled != null && bundled.manifest.versionCode == code -> stringResource(R.string.bandsettings_nav_version_value, bundled.manifest.versionName, code)
                    else -> stringResource(R.string.bandsettings_nav_build, code)
                },
                leading = { IconTile(icon) },
            )
        }
        if (update && bundled != null) {
            row {
                ListRow(
                    title = stringResource(R.string.qrc_update, bundled.manifest.versionName),
                    subtitle = updateSub,
                    enabled = enabled,
                    onClick = onUpdate,
                    leading = { IconTile(R.drawable.ic_sync) },
                    trailing = { PillButton(stringResource(R.string.band_update), onUpdate, enabled = enabled) },
                )
            }
        }
        if (app.canRemove) {
            row {
                ListRow(
                    title = stringResource(R.string.qrc_remove),
                    subtitle = removeSub,
                    enabled = enabled,
                    onClick = onRemove,
                    leading = { IconTile(R.drawable.ic_delete_outline, container = c.roseContainer, content = c.onRoseContainer) },
                )
            }
        }
    }
}

// ------------------------------------------------------------------ Sheets

@Composable
private fun EditSheet(code: SavedCode, canShow: Boolean, @StringRes why: Int, onShow: () -> Unit, onSave: (String) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    var name by rememberSaveable { mutableStateOf(code.name) }
    var confirmDelete by remember { mutableStateOf(false) }
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.qrc_edit_title), style = BandType.sheetTitle, color = c.text)
        code.band?.let { PreviewPanel(it) }
        TypeLine(code.text, code.format)
        CodeField(stringResource(R.string.qrc_field_name), name, { name = it }, capitalization = KeyboardCapitalization.Sentences, max = BandCodes.NAME_MAX)
        PillButton(
            stringResource(R.string.qrc_show_on_band),
            {
                onShow()
                onDismiss()
            },
            Modifier.fillMaxWidth(),
            style = PillStyle.OUTLINED,
            large = true,
            enabled = canShow,
            icon = R.drawable.ic_watch,
            content = c.primary,
        )
        if (!canShow) Text(stringResource(why), style = Omb.text.rowSub, color = c.textSecondary)
        SheetButtons(
            leading = {
                PillButton(stringResource(R.string.alarms_delete), { confirmDelete = true }, large = true, style = PillStyle.TEXT, content = c.onRoseContainer)
            },
        ) {
            PillButton(stringResource(R.string.cancel), onDismiss, large = true, style = PillStyle.TEXT)
            PillButton(
                stringResource(R.string.qrc_save),
                {
                    onSave(name)
                    onDismiss()
                },
                large = true,
                enabled = name.isNotBlank(),
            )
        }
    }
    if (confirmDelete) {
        ConfirmDialog(
            question = stringResource(R.string.qrc_delete_q, code.name),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                confirmDelete = false
                onDelete()
                onDismiss()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** The code at about the size and shape the band shows it, with a note when it'll be small there. */
@Composable
internal fun PreviewPanel(code: BandCode) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val shape = RoundedCornerShape(20.dp)
        val mod = if (code.kind == CodeKind.MATRIX) Modifier.width(200.dp).aspectRatio(1f) else Modifier.fillMaxWidth().height(110.dp)
        Box(mod.clip(shape).background(Color.White).padding(10.dp)) { CodePicture(code, Modifier.fillMaxSize()) }
        if (code.modulePx < SMALL_PX) Text(stringResource(R.string.qrc_small_warning), style = Omb.text.meta, color = Omb.colors.textSecondary)
    }
}

/** Below this, scanning needs the band held close. */
private const val SMALL_PX = 4

/** The code's type badge and what it holds, under a preview. */
@Composable
private fun TypeLine(text: String, format: String) {
    val type = CodeType.of(text, format)
    TypeAndDetail(type, codeDetail(type, text), 8.dp)
}

/** A badge and the number, site or name that the code holds, which has a line of its own when it doesn't fit in the rest of this one. */
@Composable
private fun TypeAndDetail(type: CodeType, detail: String?, gap: Dp) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        TypeBadge(type)
        if (detail != null) Text(detail, style = Omb.text.rowSub.copy(hyphens = Hyphens.None), color = Omb.colors.textSecondary)
    }
}

/** A code read from a picture: check it and give it a name. */
@Composable
private fun FoundSheet(draft: CodeDraft, vm: QrCodesViewModel, onDone: () -> Unit) {
    val c = Omb.colors
    var name by rememberSaveable { mutableStateOf(suggestedName(draft.text, draft.format)) }
    var showPreview by remember { mutableStateOf(false) }
    val preview = remember(draft, showPreview) { if (showPreview) CodeImages.encode(draft.text, draft.format).getOrNull() else null }
    OmbSheet(onDone) {
        Text(stringResource(R.string.qrc_found_title), style = BandType.sheetTitle, color = c.text)
        TypeLine(draft.text, draft.format)
        PreviewToggle(showPreview) { showPreview = it }
        preview?.let { PreviewPanel(it) }
        CodeField(stringResource(R.string.qrc_field_name), name, { name = it }, capitalization = KeyboardCapitalization.Sentences, max = BandCodes.NAME_MAX)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f))
            PillButton(stringResource(R.string.cancel), onDone, large = true, style = PillStyle.TEXT)
            PillButton(stringResource(R.string.qrc_save), { if (vm.save(draft.copy(name = name))) onDone() }, large = true)
        }
    }
}
