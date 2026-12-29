package club.touchtech.openmemeband.ui.components

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.AppMessages
import club.touchtech.openmemeband.ui.LocalOpenSheets
import club.touchtech.openmemeband.ui.MessagesHost
import club.touchtech.openmemeband.ui.theme.Omb

/** The drag handle at the top of the designs' sheets: 36×4, text-secondary at 40%. */
@Composable
fun SheetHandle() {
    // The sheet makes its handle a button, which a screen reader would read as nothing.
    val name = stringResource(R.string.sheet_handle)
    Box(Modifier.fillMaxWidth().padding(top = 12.dp).semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
        Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(Omb.colors.textSecondary.copy(alpha = 0.4f)))
    }
}

/**
 * A modal bottom sheet in the designs' style: surface colour, 32 dp top corners, our handle,
 * 24 dp side padding. Opens fully (no half-open stop); the content scrolls when it is taller than
 * the screen. The app's messages show on it while it is in front. A screen reader says the title of its [SheetHead] as it opens, and again
 * when it goes on to something else.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmbSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) = OwnWindow(onDismiss) {
    val messages: AppMessages = viewModel()
    val open = LocalOpenSheets.current
    val me = remember { Any() }
    DisposableEffect(open) {
        open += me
        onDispose { open -= me }
    }
    val title = remember { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // Below the status bar from the start. Left to itself, the sheet makes room for the bar only once it gets there, which pushes down the
        // field being written in. With Android's animations off, nothing brings it back above the keyboard.
        // Material has one name for all of them, "Sheet", which this one takes the place of.
        modifier = Modifier.statusBarsPadding().semantics { if (title.value.isNotEmpty()) paneTitle = title.value },
        sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
        shape = OmbShapes.sheet,
        containerColor = Omb.colors.surface,
        contentColor = Omb.colors.text,
        dragHandle = { SheetHandle() },
    ) {
        Box {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberKeptScroll()).padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CompositionLocalProvider(LocalSheetTitle provides title) { content() }
            }
            // Over the title: it takes no room, so nothing moves under the finger, and what a sheet has to press is mostly at the bottom.
            if (open.lastOrNull() === me) MessagesHost(messages, Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp))
        }
    }
}

/** The title of the sheet that this stands on, for its [SheetHead] to say. Null on a page or in a window. */
private val LocalSheetTitle = staticCompositionLocalOf<MutableState<String>?> { null }

/** Whether this stands on a sheet, whose texts begin with its cards. On a page they begin a little inside the edge of the cards: see [onPage]. */
internal val onSheet: Boolean @Composable get() = LocalSheetTitle.current != null

/** What stands in a window over a sheet is on it no more. */
internal val offTheSheet = LocalSheetTitle provides null

/** What a sheet begins with: its title, which a screen reader can go to, which one it is [about], and right under them the [notes] on what it is for. */
@Composable
fun SheetHead(title: String, vararg notes: String?, eyebrow: String? = null, about: String? = null) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    LocalSheetTitle.current?.let { sheet -> SideEffect { sheet.value = title } }
    if (eyebrow != null) SheetLabel(eyebrow, Omb.colors.primary)
    WholeText(title, style = Omb.text.sheetTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() })
    if (about != null) WholeText(about, style = Omb.text.rowTitle, color = Omb.colors.text)
    notes.forEach { if (it != null) WholeText(it, style = Omb.text.body, color = Omb.colors.textSecondary) }
}

/** The small capitals over a title. */
@Composable
internal fun SheetLabel(text: String, color: Color, modifier: Modifier = Modifier) =
    WholeText(text.uppercase(), style = Omb.text.meta.copy(fontWeight = Omb.text.eyebrow.fontWeight, letterSpacing = Omb.text.eyebrow.letterSpacing), color = color, modifier = modifier)

/**
 * What a sheet ends with: the button for what it was opened, as wide as its cards, and under it the [Ways] out. One that saves or confirms has at least
 * [Cancel]. The colour of one that [erases] says so.
 */
@Composable
fun SheetFoot(
    action: String, onAction: () -> Unit, enabled: Boolean = true, erases: Boolean = false, @DrawableRes icon: Int? = null, ways: (@Composable () -> Unit)? = null,
) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val c = Omb.colors
    PillButton(
        action, onAction, Modifier.fillMaxWidth(), large = true, enabled = enabled, icon = icon,
        container = if (erases) c.onRoseContainer else null, content = if (erases) c.roseContainer else null,
    )
    if (ways != null) Ways(ways)
}

/** What else can be done at the end of a sheet or of a page, each a [WayOut]: two to a line while the words of each fit in half of it. */
@Composable
fun Ways(ways: @Composable () -> Unit) = EvenColumns(most = 2, gap = 8.dp, stretch = true, whole = true) { ways() }

@Composable
fun WayOut(text: String, erases: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) =
    PillButton(text, onClick, style = PillStyle.TEXT, enabled = enabled, content = if (erases) Omb.colors.onRoseContainer else null)

@Composable
fun Cancel(onCancel: () -> Unit) = WayOut(stringResource(R.string.cancel), onClick = onCancel)

/** Goes before [Cancel]: under the thumb is the one that changes nothing. */
@Composable
fun Delete(onDelete: () -> Unit) = WayOut(stringResource(R.string.alarms_delete), erases = true, onClick = onDelete)

/** What a permission sheet says. */
data class PermissionSpec(
    @DrawableRes val icon: Int,
    /** Small upper-case line above the title ("Needed to connect"). */
    val eyebrow: String,
    val title: String,
    val body: String,
    /** What allowing it makes possible; each gets a check mark. */
    val reasons: List<String>,
    /** A privacy reassurance under the list, with a shield. */
    val privacy: String?,
    val allowLabel: String,
    val laterLabel: String,
)

/** The body of a permission sheet, with what [more] there is to say before the buttons; put it in an [OmbSheet]. */
@Composable
fun PermissionSheetContent(spec: PermissionSpec, onAllow: () -> Unit, onLater: () -> Unit, more: @Composable () -> Unit = {}) {
    val c = Omb.colors
    Box(Modifier.size(64.dp).clip(RoundedCornerShape(22.dp)).background(c.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(painterResource(spec.icon), null, Modifier.size(30.dp), tint = c.onPrimaryContainer)
    }
    SheetHead(spec.title, spec.body, eyebrow = spec.eyebrow)
    if (spec.reasons.isNotEmpty()) {
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            spec.reasons.forEach { reason ->
                TextWithIcon(R.drawable.ic_check, c.primary, reason, Omb.text.chip.copy(fontWeight = Omb.text.rowTitle.fontWeight), c.text)
            }
        }
    }
    if (spec.privacy != null) PrivacyNote(spec.privacy)
    more()
    SheetFoot(spec.allowLabel, onAllow) { WayOut(spec.laterLabel, onClick = onLater) }
}

/** A permission sheet: explains why, then hands over to the system prompt on Allow. */
@Composable
fun PermissionSheet(spec: PermissionSpec, onAllow: () -> Unit, onDismiss: () -> Unit) {
    OmbSheet(onDismiss) { PermissionSheetContent(spec, onAllow = onAllow, onLater = onDismiss) }
}
