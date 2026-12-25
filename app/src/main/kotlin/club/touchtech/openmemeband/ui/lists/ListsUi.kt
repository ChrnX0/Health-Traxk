package club.touchtech.openmemeband.ui.lists

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.then
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerFormatter
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.KeepFirst
import club.touchtech.openmemeband.ui.components.NoLineBreaks
import club.touchtech.openmemeband.ui.components.OmbTimePickerDialog
import club.touchtech.openmemeband.ui.components.OwnWindow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.asksFor
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.rememberHoistedTextFieldState
import club.touchtech.openmemeband.ui.components.saidWhenChanged
import club.touchtech.openmemeband.ui.components.typed
import club.touchtech.openmemeband.ui.components.wholeFrom
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.firstInText
import club.touchtech.openmemeband.ui.today.fullDate
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.Locale

/** The designs' filled text field (as in the reminder editor): container colour, rounded top, underline. It grows with what is typed, or the end of a long name would be out of sight. */
@Composable
internal fun FilledField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    /** The most characters its owner keeps. */
    max: Int = Int.MAX_VALUE,
) {
    val c = Omb.colors
    var focused by remember { mutableStateOf(false) }
    val line = if (focused) c.primary else c.textSecondary.copy(alpha = 0.5f)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .background(c.surfaceContainer)
            .drawBehind {
                val w = (if (focused) 2.dp else 1.dp).toPx()
                drawLine(line, Offset(0f, size.height - w / 2), Offset(size.width, size.height - w / 2), w)
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(label, Modifier.forTheEye(), style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = if (focused) c.primary else c.textSecondary)
        BasicTextField(
            state = rememberHoistedTextFieldState(value, onValue),
            inputTransformation = NoLineBreaks.then(KeepFirst(max)),
            textStyle = Omb.text.body.copy(fontSize = 17.sp, fontWeight = Omb.text.rowTitle.fontWeight, color = c.text).typed(),
            cursorBrush = SolidColor(c.primary),
            keyboardOptions = KeyboardOptions(capitalization = capitalization, keyboardType = keyboardType, imeAction = ImeAction.Done),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp)
                .asksFor(label)
                .onFocusChanged { focused = it.isFocused },
        )
    }
}

/** An outlined box that opens a picker ("Date / Mon 30 Nov"). */
@Composable
internal fun PickerField(label: String, value: String, @DrawableRes icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = Omb.colors
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .heightIn(min = 60.dp)
            .clip(shape)
            .border(BorderStroke(1.dp, c.textSecondary.copy(alpha = 0.5f)), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = c.primary)
        Column {
            Text(label, style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = c.textSecondary)
            Text(value, style = Omb.text.rowTitle.copy(fontSize = 16.sp), color = c.text)
        }
    }
}

/** "− 28 days +": a small stepper for a row's trailing slot. */
@Composable
internal fun Stepper(value: Int, range: IntRange, label: String, onChange: (Int) -> Unit) {
    val c = Omb.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        StepButton(R.drawable.ic_remove, stringResource(R.string.lists_less) + ", " + label, value > range.first) { onChange(value - 1) }
        Text(label, style = Omb.text.chip, color = c.text, textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 64.dp).saidWhenChanged())
        StepButton(R.drawable.ic_add, stringResource(R.string.lists_more) + ", " + label, value < range.last) { onChange(value + 1) }
    }
}

@Composable
private fun StepButton(@DrawableRes icon: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    val c = Omb.colors
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(c.surface.copy(alpha = if (enabled) 1f else 0.5f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = c.text.copy(alpha = if (enabled) 1f else 0.4f))
    }
}

/** A round icon button for a row's trailing slot (remove a contact, delete a period). */
@Composable
internal fun RowIconButton(@DrawableRes icon: Int, description: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = Omb.colors.textSecondary)
    }
}

/** A date picker dialog; [latest] limits how far ahead a date can be picked, and [years] which years are listed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickDateDialog(
    initial: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit, earliest: LocalDate? = null, latest: LocalDate? = null,
    years: IntRange = DatePickerDefaults.YearRange,
) = OwnWindow(onDismiss) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        yearRange = years,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                val d = Instant.ofEpochMilli(utcTimeMillis).atOffset(ZoneOffset.UTC).toLocalDate()
                return (earliest == null || !d.isBefore(earliest)) && (latest == null || !d.isAfter(latest))
            }
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            PillButton(stringResource(R.string.ok), {
                state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()) }
                onDismiss()
            }, style = PillStyle.TEXT)
        },
        modifier = Modifier.wholeFrom(CALENDAR_WIDTH),
        dismissButton = { PillButton(stringResource(R.string.cancel), onDismiss, style = PillStyle.TEXT) },
    ) { OmbDatePicker(state) }
}

/** What Android's calendar asks for. With the largest zoom of the screen there are 320. */
private val CALENDAR_WIDTH = 360.dp

/** The date picker with its heading in a size that fits the whole date; the default cuts "22 de dez. de 2026" short. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OmbDatePicker(state: DatePickerState) {
    val format = fullDate(uiLocale())
    // Its grid has fixed cells: past this size the days touch and the arrow to the next month is pushed out.
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) {
        DatePicker(
            state = state,
            // Lying down, the phone is lower than a month.
            modifier = Modifier.verticalScroll(rememberScrollState()),
            dateFormatter = remember { CalendarWords(DatePickerDefaults.dateFormatter()) },
            headline = {
                Text(
                    state.selectedDateMillis?.let { Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate().format(format) }.orEmpty(),
                    style = Omb.text.sheetTitle.copy(fontSize = 22.sp),
                    modifier = Modifier.padding(start = 24.dp, end = 12.dp, bottom = 12.dp),
                )
            },
        )
    }
}

/** The month over the days begins with a capital, as on the app's own pages: "Dezembro de 2026". */
@OptIn(ExperimentalMaterial3Api::class)
private class CalendarWords(private val words: DatePickerFormatter) : DatePickerFormatter by words {
    override fun formatMonthYear(monthMillis: Long?, locale: Locale): String? = words.formatMonthYear(monthMillis, locale)?.firstInText()
}

@Composable
internal fun PickTimeDialog(initial: LocalTime, is24: Boolean, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    OmbTimePickerDialog(
        hour = initial.hour,
        minute = initial.minute,
        is24Hour = is24,
        onPick = { h, m ->
            onPick(LocalTime.of(h, m))
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}
