package club.touchtech.openmemeband.ui.labs

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.LabStore
import club.touchtech.openmemeband.protocol.labs.LabGroup
import club.touchtech.openmemeband.protocol.labs.LabMarker
import club.touchtech.openmemeband.protocol.labs.LabResult
import club.touchtech.openmemeband.protocol.labs.LabSign
import club.touchtech.openmemeband.protocol.labs.Labs
import club.touchtech.openmemeband.ui.AppMessages
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SearchField
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.lists.PickDateDialog
import club.touchtech.openmemeband.ui.lists.PickerField
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.text.Normalizer
import java.time.LocalDate
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale

/**
 * One result, noted or changed. [open] is the id of the one to change, or 0 for a new one, which first asks what test it is. [day] is the collection that
 * a new one is offered for. A new one can be followed by another at once: a report has many, all of one day.
 */
@Composable
internal fun LabSheet(open: Long, day: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Read again after each save: "save and note another" stays on this sheet.
    val changed by LabStore.changes.collectAsStateWithLifecycle()
    val all = remember(changed) { LabStore.all(context) }
    val editing = if (open == 0L) null else LabStore.all(context).firstOrNull { it.id == open }
    var marker by rememberSaveable { mutableStateOf(editing?.marker.orEmpty()) }
    var name by rememberSaveable { mutableStateOf(editing?.name.orEmpty()) }
    var chosen by rememberSaveable { mutableStateOf(editing != null) }
    var date by rememberSaveable { mutableLongStateOf(editing?.day ?: day) }

    OmbSheet(onDismiss) {
        if (!chosen) {
            PickTest(all, onPick = { m, n ->
                marker = m
                name = n
                chosen = true
            })
            Cancel(onDismiss)
        } else {
            Entry(
                editing, marker, name, date,
                onDate = { date = it },
                onOtherTest = { chosen = false },
                onAnother = {
                    marker = ""
                    name = ""
                    chosen = false
                },
                onDismiss = onDismiss,
            )
        }
    }
}

/** Without accents and capitals, so that "calcio" finds "Cálcio". */
private fun plain(text: String, locale: Locale) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase(locale).trim()

private val LabGroup.title: Int
    get() = when (this) {
        LabGroup.BLOOD_COUNT -> R.string.labs_group_blood
        LabGroup.SUGAR -> R.string.labs_group_sugar
        LabGroup.FATS -> R.string.labs_group_fats
        LabGroup.KIDNEYS -> R.string.labs_group_kidneys
        LabGroup.LIVER -> R.string.labs_group_liver
        LabGroup.THYROID -> R.string.labs_group_thyroid
        LabGroup.VITAMINS -> R.string.labs_group_vitamins
        LabGroup.OTHER -> R.string.labs_group_other
    }

/** What test it is: one of those noted before, one the app knows, or any other by the name that is typed. */
@Composable
private fun PickTest(all: List<LabResult>, onPick: (marker: String, name: String) -> Unit) {
    val resources = LocalResources.current
    val locale = uiLocale()
    var search by rememberSaveable { mutableStateOf("") }
    SheetHead(stringResource(R.string.labs_which))
    SearchField(search, { search = it.take(MAX_NAME) }, stringResource(R.string.labs_search))
    val wanted = plain(search, locale)
    fun fits(marker: String, name: String) = wanted.isEmpty() || plain(resources.labName(marker, name), locale).contains(wanted)
    val before = all.asReversed().distinctBy { it.test }.filter { fits(it.marker, it.name) }.sortedBy { plain(resources.labName(it.marker, it.name), locale) }
    if (before.isNotEmpty()) {
        SectionTitle(stringResource(R.string.labs_noted_before))
        RowGroup { before.forEach { one -> row { NavRow(resources.labName(one.marker, one.name)) { onPick(one.marker, one.name) } } } }
    }
    val noted = before.mapTo(HashSet()) { it.marker }
    LabGroup.entries.forEach { group ->
        val markers = LabMarker.entries.filter { it.group == group && it.key !in noted && fits(it.key, "") }
        if (markers.isEmpty()) return@forEach
        SectionTitle(stringResource(group.title))
        RowGroup { markers.forEach { m -> row { NavRow(stringResource(m.title)) { onPick(m.key, "") } } } }
    }
    val typed = search.trim()
    // A name that the app knows is not noted a second time as one of the person's.
    val known = LabMarker.entries.any { plain(resources.getString(it.title), locale) == wanted } || all.any { plain(resources.labName(it.marker, it.name), locale) == wanted }
    if (typed.isNotEmpty() && !known) LineButton(stringResource(R.string.labs_add_named, typed), { onPick("", typed) }, icon = R.drawable.ic_add)
}

private const val MAX_NAME = 60
private const val MAX_UNIT = 20
private const val MAX_NUMBER = 14

@Composable
private fun Entry(
    editing: LabResult?, marker: String, name: String, date: Long, onDate: (Long) -> Unit, onOtherTest: () -> Unit, onAnother: () -> Unit, onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val messages: AppMessages = viewModel()
    val locale = uiLocale()
    val comma = java.text.DecimalFormatSymbols.getInstance(locale).decimalSeparator == ','
    // Unit and reference as the last result of this test had them: a laboratory repeats them.
    val last = remember(marker, name) { editing ?: Labs.lastOf(LabStore.all(context), marker, name) }
    fun written(value: Double?) = value?.let { Labs.typed(it, comma) }.orEmpty()

    var sign by rememberSaveable(marker, name) { mutableStateOf(editing?.sign ?: LabSign.EXACT) }
    var value by rememberSaveable(marker, name) { mutableStateOf(written(editing?.value)) }
    var unit by rememberSaveable(marker, name) { mutableStateOf(last?.unit ?: LabMarker.of(marker)?.unit.orEmpty()) }
    var low by rememberSaveable(marker, name) { mutableStateOf(written(last?.low)) }
    var high by rememberSaveable(marker, name) { mutableStateOf(written(last?.high)) }
    var picking by rememberSaveable { mutableStateOf(false) }

    val read = Labs.number(value, comma)
    val from = Labs.number(low, comma)
    val to = Labs.number(high, comma)
    val crossed = from != null && to != null && from > to
    val wrong = stringResource(R.string.labs_not_number)
    fun error(text: String, number: Double?) = if (text.isNotBlank() && number == null) wrong else null

    val day = LocalDate.ofEpochDay(date)
    SheetHead(resources.labName(marker, name))
    if (editing == null) LineButton(stringResource(R.string.labs_other_test), onOtherTest)
    PickerField(stringResource(R.string.labs_date), dayName(day), R.drawable.ic_calendar_today, { picking = true }, Modifier.fillMaxWidth())
    ChoicePills(
        listOf(LabSign.EXACT to stringResource(R.string.labs_sign_exact), LabSign.UNDER to stringResource(R.string.labs_sign_under), LabSign.OVER to stringResource(R.string.labs_sign_over)),
        sign,
    ) { sign = it }
    // What the number was taken to be, where it has a mark that could be read two ways.
    val taken = read?.takeIf { value.any { c -> c == '.' || c == ',' } }?.let { stringResource(R.string.labs_read_as, labNumber(it, locale)) }
    OmbField(
        stringResource(R.string.labs_value), value, { value = it.take(MAX_NUMBER) }, hint = taken, error = error(value, read),
        keyboardType = KeyboardType.Decimal,
    )
    OmbField(stringResource(R.string.labs_unit), unit, { unit = it }, max = MAX_UNIT, capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None)
    SectionTitle(stringResource(R.string.labs_reference))
    OmbField(
        stringResource(R.string.labs_low), low, { low = it.take(MAX_NUMBER) }, error = error(low, from), keyboardType = KeyboardType.Decimal,
    )
    OmbField(
        stringResource(R.string.labs_high), high, { high = it.take(MAX_NUMBER) }, hint = stringResource(R.string.labs_reference_hint),
        error = error(high, to) ?: if (crossed) stringResource(R.string.labs_crossed) else null, keyboardType = KeyboardType.Decimal,
    )

    val ready = read != null && !crossed && error(low, from) == null && error(high, to) == null
    fun save() {
        val one = LabResult(editing?.id ?: 0, date, marker, name, read ?: return, sign, unit, from, to)
        val replaced = LabStore.put(context, one)
        val shown = resources.labName(marker, name)
        messages.show(resources.getString(if (replaced) R.string.labs_replaced else R.string.labs_saved, shown))
    }
    SheetFoot(stringResource(R.string.labs_save), {
        save()
        onDismiss()
    }, enabled = ready) {
        if (editing == null) {
            WayOut(stringResource(R.string.labs_save_another), enabled = ready) {
                save()
                onAnother()
            }
        } else {
            WayOut(stringResource(R.string.labs_delete), erases = true) {
                LabStore.remove(context, editing.id)
                onDismiss()
            }
        }
        Cancel(onDismiss)
    }
    if (picking) PickDateDialog(day, onPick = { onDate(it.toEpochDay()) }, onDismiss = { picking = false }, latest = currentDate())
}
