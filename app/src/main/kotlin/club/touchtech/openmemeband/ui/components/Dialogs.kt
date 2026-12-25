package club.touchtech.openmemeband.ui.components

import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.annotation.PluralsRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.ScrollField
import androidx.compose.material3.ScrollFieldDefaults
import androidx.compose.material3.ScrollFieldState
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerLayoutType
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.rememberScrollFieldState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * A consistent dialog in the app's style: surface container, group shape (28 dp), card title,
 * and pill actions. In a low window its title moves with the rest. A content that fits itself to the height it is given takes [scrolls] = false.
 */
@Composable
fun OmbDialog(
    onDismiss: () -> Unit,
    title: (@Composable () -> Unit)? = null,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    scrolls: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) = OwnWindow(onDismiss) {
    val low = lowWindow
    val name: (@Composable () -> Unit)? = title?.let { { ProvideTextStyle(Omb.text.cardTitle, it) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = OmbShapes.group,
        containerColor = Omb.colors.surface,
        titleContentColor = Omb.colors.text,
        textContentColor = Omb.colors.text,
        title = name.takeUnless { low },
        text = {
            val moves = if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier
            Column(Modifier.fillMaxWidth().then(moves), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // As far from the rest as where it stays in place.
                if (low && name != null) Box(Modifier.padding(bottom = 4.dp)) { name() }
                content()
            }
        },
        confirmButton = confirmButton,
        dismissButton = dismissButton,
    )
}

/**
 * The "?" of a card, which opens an explanation. It takes the room of its 18 dp sign alone, for that to stand in line with the texts and at the
 * edge of what is under it; the round button of 32 dp lies over what is around.
 */
@Composable
fun InfoButton(description: String, tint: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(18.dp)
            .requiredSize(32.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_help_outline), null, Modifier.size(18.dp), tint = tint.copy(alpha = 0.72f))
    }
}

/** One labelled section inside an [OmbInfoDialog] (e.g. "What it is", "How to read it"). */
data class InfoSection(val heading: String, val body: String)

/**
 * An explanation dialog for a metric: icon + title, plain-language sections in a calm container,
 * and a single dismiss action.
 */
@Composable
fun OmbInfoDialog(
    @DrawableRes icon: Int,
    title: String,
    sections: List<InfoSection>,
    onDismiss: () -> Unit,
) {
    val c = Omb.colors
    OmbDialog(
        onDismiss = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconTile(icon, size = 36.dp)
                Text(title, style = Omb.text.cardTitle, color = c.text)
            }
        },
        confirmButton = { PillButton(stringResource(R.string.ok), onDismiss) },
    ) {
        sections.forEach { section ->
            Column(
                Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(section.heading.uppercase(), style = Omb.text.eyebrow, color = c.primary)
                Text(section.body, style = Omb.text.body, color = c.text)
            }
        }
    }
}

/** One consistent dialog that asks for a time, used across Alerts, Band settings, Lists and Settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmbTimePickerDialog(
    hour: Int,
    minute: Int,
    onPick: (hour: Int, minute: Int) -> Unit,
    onDismiss: () -> Unit,
    is24Hour: Boolean = DateFormat.is24HourFormat(LocalContext.current),
) {
    val state = rememberTimePickerState(hour.coerceIn(0, 23), minute.coerceIn(0, 59), is24Hour = is24Hour)
    val low = lowWindow
    val title = @Composable { Text(stringResource(R.string.set_pick_time), style = Omb.text.cardTitle, color = Omb.colors.text) }
    OmbDialog(
        onDismiss = onDismiss,
        title = title.takeUnless { low },
        confirmButton = { PillButton(stringResource(R.string.ok), { onPick(state.hour, state.minute) }, style = PillStyle.TEXT) },
        dismissButton = { PillButton(stringResource(R.string.cancel), onDismiss, style = PillStyle.TEXT) },
        scrolls = false,
    ) {
        if (low) UnderTitle(title, least = WHEEL_LEAST) { TimeChoice(state) } else TimeChoice(state)
    }
}

/** The [content] with its [title] over it, or alone where that would leave it less than its [least] height. */
@Composable
private fun UnderTitle(title: @Composable () -> Unit, least: Dp, content: @Composable () -> Unit) =
    Layout(listOf(title, content), Modifier.fillMaxWidth()) { (titles, contents), room ->
        val head = titles.single().measure(room.copy(minHeight = 0))
        val under = head.height + 16.dp.roundToPx()
        val both = room.maxHeight - under >= least.roundToPx()
        val top = if (both) under else 0
        val body = contents.single().measure(room.copy(minHeight = 0, maxHeight = room.maxHeight - top))
        layout(room.maxWidth, top + body.height) {
            if (both) head.placeRelative(0, 0)
            body.placeRelative(0, top)
        }
    }

/** Material's clock, standing or lying down, where all of it has room: the sizes of its parts are fixed. Elsewhere two wheels. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeChoice(state: TimePickerState) = BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    val clock = when {
        maxHeight >= 396.dp -> TimePickerLayoutType.Vertical
        maxHeight >= 256.dp && maxWidth >= 508.dp -> TimePickerLayoutType.Horizontal
        else -> null
    }
    if (clock == null) TimeWheels(state, Modifier.height(maxHeight.coerceAtMost(WHEEL_MOST))) else {
        // Past this font size the numbers of the clock touch.
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) { TimePicker(state, layoutType = clock) }
    }
}

/** A wheel shows the number it is at and a good part of those beside it, or both of them whole. */
private val WHEEL_LEAST = 120.dp
private val WHEEL_MOST = 156.dp

/** Hours and minutes to turn with a finger, which stand at what is picked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeWheels(state: TimePickerState, modifier: Modifier) {
    val halves = !state.is24hour
    val hours = rememberScrollFieldState(if (halves) 12 else 24, if (halves) state.hour % 12 else state.hour)
    val minutes = rememberScrollFieldState(60, state.minute)
    LaunchedEffect(hours, minutes) {
        snapshotFlow { hours.selectedOption to minutes.selectedOption }.collect { (hour, minute) ->
            state.hour = if (halves && state.hour >= 12) hour + 12 else hour
            state.minute = minute
        }
    }
    // An hour is written from the left in every language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(modifier.widthIn(max = 300.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Wheel(hours, stringResource(R.string.set_pick_hours), R.plurals.count_hours, digits = if (halves) 1 else 2) { if (halves && it == 0) 12 else it }
            Text(":", style = Omb.text.figureL, color = Omb.colors.text)
            Wheel(minutes, stringResource(R.string.set_pick_minutes), R.plurals.count_minutes, digits = 2) { it }
            if (halves) HalfOfDay(state)
        }
    }
}

/** A screen reader is told the [name] of the wheel and what it is at, as "7 hours". */
@Composable
private fun RowScope.Wheel(state: ScrollFieldState, name: String, @PluralsRes said: Int, digits: Int, number: (Int) -> Int) {
    val resources = LocalResources.current
    ScrollField(
        state = state,
        contentDescription = name,
        modifier = Modifier.weight(1f).fillMaxHeight(),
        colors = ScrollFieldDefaults.colors(containerColor = Omb.colors.surfaceContainer),
        fieldAccessibilityDescription = { resources.counted(said, number(it)) },
    ) { index, selected, _ ->
        Text(
            number(index).toString().padStart(digits, '0'),
            style = if (selected) Omb.text.figureL else Omb.text.figureM,
            color = if (selected) Omb.colors.primary else Omb.colors.textSecondary,
        )
    }
}

/** AM over PM. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HalfOfDay(state: TimePickerState) {
    val c = Omb.colors
    val name = DateTimeFormatter.ofPattern("a", LocalConfiguration.current.locales[0])
    Column(Modifier.width(64.dp).selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (start in listOf(0, 12)) {
            val on = state.hour / 12 * 12 == start
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(OmbShapes.inner)
                    .background(if (on) c.primary else c.surfaceContainer)
                    .selectable(selected = on, role = Role.RadioButton) { state.hour = start + state.hour % 12 },
                contentAlignment = Alignment.Center,
            ) {
                Text(LocalTime.of(start, 0).format(name), style = Omb.text.chip, color = if (on) c.onPrimary else c.text)
            }
        }
    }
}
