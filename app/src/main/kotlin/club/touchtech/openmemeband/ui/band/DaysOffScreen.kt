package club.touchtech.openmemeband.ui.band

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.DaysOffFeed
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Delete
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.lists.PickDateDialog
import club.touchtech.openmemeband.ui.lists.PickerField
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.firstInText
import club.touchtech.openmemeband.ui.trends.FreeDaysSheet
import club.touchtech.openmemeband.ui.trends.freeNames
import java.time.LocalDate
import java.util.UUID

/**
 * The days somebody has off besides their week: the holidays of the country, and dates of their own. They are kept in the app,
 * and the band gets them when that is turned on here, for its alarms for working days and for days off.
 */
@Composable
fun DaysOffScreen(vm: DaysOffViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val proven by vm.proven.collectAsStateWithLifecycle()
    val changed by DaysOffStore.changes.collectAsStateWithLifecycle()
    val weekChanged by WorkWeekStore.changes.collectAsStateWithLifecycle()
    val onBand = remember(changed) { DaysOffStore.onBand(context) }
    val holidays = remember(changed) { DaysOffStore.holidays(context) }
    val own = remember(changed) { DaysOffStore.own(context) }
    val free = remember(weekChanged) { WorkWeekStore.free(context) }
    val today = currentDate()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var pickingWeek by rememberSaveable { mutableStateOf(false) }
    var optionalOpen by rememberSaveable { mutableStateOf(false) }

    @Composable
    fun Holidays(national: Boolean) = RowGroup {
        BrazilHoliday.entries.filter { it.national == national }.map { it to it.next(today) }.sortedBy { it.second }.forEach { (holiday, date) ->
            row { SwitchListRow(stringResource(holiday.title), dayName(date), holiday in holidays) { DaysOffStore.setHoliday(context, holiday, it) } }
        }
    }

    PushedScreen(stringResource(R.string.daysoff_title), onBack = { navigator.back() }, actions = { if (!proven) TestingSeal() }) {
        item(key = "band") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RowGroup {
                    row {
                        SwitchListRow(
                            stringResource(R.string.daysoff_on_band), daysOffStatus(vm), onBand,
                            // On a band without such alarms it can only be turned off.
                            enabled = onBand || state != DaysOffFeed.State.NOT_OFFERED,
                        ) { DaysOffStore.setOnBand(context, it) }
                    }
                }
                if (state == DaysOffFeed.State.REFUSED || state == DaysOffFeed.State.NO_ANSWER) {
                    PillButton(stringResource(R.string.band_retry), vm::retry, Modifier.fillMaxWidth(), style = PillStyle.TONAL)
                }
                if (onBand) Footnote(stringResource(R.string.daysoff_check))
            }
        }
        item(key = "own") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionTitle(stringResource(R.string.daysoff_own))
                if (own.isEmpty()) {
                    Footnote(stringResource(R.string.daysoff_own_none))
                } else {
                    RowGroup {
                        own.sortedBy { it.days.next(today) ?: LocalDate.MAX }.forEach { days ->
                            row { ListRow(days.name.ifEmpty { kindOf(days.days.works) }, describe(days, today), onClick = { editing = days.id }, trailing = { Chevron() }) }
                        }
                    }
                }
                PillButton(stringResource(R.string.daysoff_add), { editing = NEW }, Modifier.fillMaxWidth(), style = PillStyle.TONAL)
            }
        }
        item(key = "week") {
            RowGroup { row { NavRow(stringResource(R.string.jetlag_free_title), freeNames(free).firstInText()) { pickingWeek = true } } }
        }
        item(key = "national") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionTitle(stringResource(R.string.daysoff_national))
                Holidays(national = true)
            }
        }
        item(key = "optional") {
            val chosen = BrazilHoliday.entries.filter { !it.national && it in holidays }.map { stringResource(it.title) }
            FoldGroup(
                stringResource(R.string.daysoff_optional), chosen.joinToString().ifEmpty { stringResource(R.string.daysoff_optional_none) },
                R.drawable.ic_calendar_today, optionalOpen, { optionalOpen = !optionalOpen },
            ) {
                Footnote(stringResource(R.string.daysoff_optional_note))
                Holidays(national = false)
            }
        }
    }

    if (pickingWeek) FreeDaysSheet(free) { pickingWeek = false }
    editing?.let { id ->
        key(id) {
            OwnDaysSheet(
                own = own.firstOrNull { it.id == id },
                today = today,
                onSave = {
                    DaysOffStore.save(context, it)
                    editing = null
                },
                onDelete = {
                    DaysOffStore.delete(context, id)
                    editing = null
                },
                onDismiss = { editing = null },
            )
        }
    }
}

/** In place of an id: dates that aren't on the list yet. */
private const val NEW = ""

private fun BrazilHoliday.next(today: LocalDate): LocalDate = listOf(today.year, today.year + 1).map(::date).first { it >= today }

@Composable
private fun kindOf(works: Boolean): String = stringResource(if (works) R.string.daysoff_kind_work else R.string.daysoff_kind_off)

/** "Day off · 11–30 Jan · every year". */
@Composable
private fun describe(own: DaysOffStore.Own, today: LocalDate): String {
    val days = own.days
    val next = days.next(today)
    // A row with a name of its own says its kind before the dates.
    val named = own.name.isNotEmpty()
    return listOfNotNull(
        kindOf(days.works).takeIf { named },
        if (days.from == days.to) dayName(days.from, inside = named) else dateRange(days.from, days.to),
        if (days.everyYear) stringResource(R.string.daysoff_every_year) else null,
        if (next == null) stringResource(R.string.daysoff_over) else null,
    ).joinToString("\u00A0· ")
}

/** Where the list of days off stands on the band, in one sentence. */
@Composable
internal fun daysOffStatus(vm: DaysOffViewModel): String {
    val state by vm.state.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val changed by DaysOffStore.changes.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val year = currentDate().year
    val onBand = remember(changed) { DaysOffStore.onBand(context) }
    return when (state) {
        DaysOffFeed.State.OFF -> stringResource(R.string.daysoff_state_off)
        // The band tells it with its alarms, a moment after it connects.
        DaysOffFeed.State.UNKNOWN -> when (rememberListPhase(link, ready = true, loaded = false).first) {
            ListPhase.LOADING -> stringResource(R.string.set_reading)
            ListPhase.DIDNT_ANSWER -> stringResource(R.string.control_not_answered)
            else -> awayText(R.string.daysoff_state_unknown)
        }
        DaysOffFeed.State.NOT_OFFERED -> stringResource(R.string.daysoff_state_not_offered)
        DaysOffFeed.State.WAITING -> stringResource(
            when {
                link is LinkState.Connected -> R.string.daysoff_state_sending
                onBand -> R.string.daysoff_state_waiting
                else -> R.string.daysoff_state_leaving
            },
        )
        DaysOffFeed.State.ON_BAND -> stringResource(R.string.daysoff_state_on_band, year.toString(), (year + 1).toString())
        DaysOffFeed.State.REFUSED -> stringResource(R.string.daysoff_state_refused)
        DaysOffFeed.State.NO_ANSWER -> stringResource(R.string.daysoff_state_no_answer)
    }
}

@get:StringRes
private val BrazilHoliday.title: Int
    get() = when (this) {
        BrazilHoliday.NEW_YEAR -> R.string.daysoff_new_year
        BrazilHoliday.CARNIVAL_MONDAY -> R.string.daysoff_carnival_monday
        BrazilHoliday.CARNIVAL_TUESDAY -> R.string.daysoff_carnival_tuesday
        BrazilHoliday.ASH_WEDNESDAY -> R.string.daysoff_ash_wednesday
        BrazilHoliday.GOOD_FRIDAY -> R.string.daysoff_good_friday
        BrazilHoliday.TIRADENTES -> R.string.daysoff_tiradentes
        BrazilHoliday.LABOUR_DAY -> R.string.daysoff_labour_day
        BrazilHoliday.CORPUS_CHRISTI -> R.string.daysoff_corpus_christi
        BrazilHoliday.INDEPENDENCE -> R.string.daysoff_independence
        BrazilHoliday.APARECIDA -> R.string.daysoff_aparecida
        BrazilHoliday.ALL_SOULS -> R.string.daysoff_all_souls
        BrazilHoliday.REPUBLIC -> R.string.daysoff_republic
        BrazilHoliday.BLACK_AWARENESS -> R.string.daysoff_black_awareness
        BrazilHoliday.CHRISTMAS_EVE -> R.string.daysoff_christmas_eve
        BrazilHoliday.CHRISTMAS -> R.string.daysoff_christmas
        BrazilHoliday.NEW_YEARS_EVE -> R.string.daysoff_new_years_eve
    }

/** The editor of [own], or of new dates that start on [today]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OwnDaysSheet(own: DaysOffStore.Own?, today: LocalDate, onSave: (DaysOffStore.Own) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    var works by rememberSaveable { mutableStateOf(own?.days?.works ?: false) }
    var name by rememberSaveable { mutableStateOf(own?.name.orEmpty()) }
    var from by rememberSaveable { mutableStateOf(own?.days?.from ?: today) }
    var to by rememberSaveable { mutableStateOf(own?.days?.to ?: today) }
    var everyYear by rememberSaveable { mutableStateOf(own?.days?.everyYear ?: false) }
    var pickingFrom by rememberSaveable { mutableStateOf(false) }
    var pickingTo by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val id = rememberSaveable { own?.id ?: UUID.randomUUID().toString() }
    val draft = DaysOffStore.Own(id, name.trim(), MarkedDays(from, to, works, everyYear))

    OmbSheet(onDismiss) {
        SheetHead(stringResource(if (own == null) R.string.daysoff_new else R.string.daysoff_edit))
        ChoicePills(listOf(false, true).map { it to kindOf(works = it) }, works) { works = it }
        OmbField(stringResource(R.string.daysoff_name), name, { name = it }, max = NAME_MAX)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PickerField(stringResource(R.string.daysoff_from), dayName(from), R.drawable.ic_calendar_today, { pickingFrom = true }, Modifier.fillMaxWidth())
            PickerField(stringResource(R.string.daysoff_to), dayName(to), R.drawable.ic_calendar_today, { pickingTo = true }, Modifier.fillMaxWidth())
        }
        RowGroup { row { SwitchListRow(stringResource(R.string.daysoff_repeat), checked = everyYear) { everyYear = it } } }
        SheetFoot(stringResource(R.string.alarms_save), { onSave(draft) }, enabled = draft != own) {
            if (own != null) Delete { confirmDelete = true }
            Cancel(onDismiss)
        }
    }

    if (pickingFrom) {
        PickDateDialog(from, {
            // The same number of days, from another start.
            to = it.plusDays(to.toEpochDay() - from.toEpochDay())
            from = it
        }, { pickingFrom = false })
    }
    if (pickingTo) PickDateDialog(to, { to = it }, { pickingTo = false }, earliest = from)
    if (confirmDelete) {
        ConfirmDialog(stringResource(R.string.daysoff_delete_q), stringResource(R.string.alarms_delete), onConfirm = onDelete, onDismiss = { confirmDelete = false })
    }
}

private const val NAME_MAX = 40
