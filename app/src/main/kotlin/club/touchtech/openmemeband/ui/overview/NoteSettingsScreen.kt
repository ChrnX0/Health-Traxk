package club.touchtech.openmemeband.ui.overview

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.AskAiPrefs
import club.touchtech.openmemeband.health.AssistantVault
import club.touchtech.openmemeband.health.DailySummary
import club.touchtech.openmemeband.health.DailySummaryStore
import club.touchtech.openmemeband.health.DayNoteStore
import club.touchtech.openmemeband.health.NoteNotice
import club.touchtech.openmemeband.health.SleepAssistant
import club.touchtech.openmemeband.health.SleepAssistantProvider
import club.touchtech.openmemeband.protocol.overview.DayNotes
import club.touchtech.openmemeband.ui.alerts.rememberNoticeAccess
import club.touchtech.openmemeband.ui.ask.AskAiSheet
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.settings.SettingsSwitchRow
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.dayName
import java.time.LocalDate
import kotlin.math.ceil

/** What the notes do on their own or through an AI, each switch with what it does. Apart from the notes, which are read every day. */
@Composable
internal fun NoteSettingsScreen(model: OverviewViewModel = viewModel(), health: HealthViewModel = viewModel(), linked: LinksViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val state by model.state.collectAsStateWithLifecycle()
    val links by linked.state.collectAsStateWithLifecycle()
    var ai by remember { mutableStateOf(AskAiPrefs.on(context)) }
    var daily by remember { mutableStateOf(DailySummary.enabled(context)) }
    var authorizing by rememberSaveable { mutableStateOf(false) }
    var history by rememberSaveable { mutableStateOf(false) }
    val dailyChanged by DailySummaryStore.changes.collectAsStateWithLifecycle()
    val summaries = remember(dailyChanged) { DailySummaryStore.all(context) }
    KeepOthersUpToDate(health)
    val overview = state?.overview
    // What the daily summary would send today, shown before it is allowed.
    val sent = if (authorizing && overview != null) {
        portrait(overview, DayNotes.pick(overview, DayNoteStore.all(context)), links.orEmpty()).mapIndexed { i, item -> "[${i + 1}] ${item.text}" }.joinToString("\n\n")
    } else ""
    PushedScreen(stringResource(R.string.notes_settings), onBack = { navigator.back() }) {
        card("notice") { RowGroup { row { NoteNoticeRow() } } }
        card("ai-switch") {
            RowGroup {
                row {
                    SwitchListRow(stringResource(R.string.ask_ai_switch), stringResource(R.string.notes_ai_switch_sub), ai) {
                        ai = it
                        AskAiPrefs.setOn(context, it)
                    }
                }
            }
        }
        card("daily") {
            RowGroup {
                row {
                    val keyGone = daily && !AssistantVault.hasKey(context, SleepAssistantProvider.CLAUDE)
                    SwitchListRow(stringResource(R.string.daily_switch), stringResource(if (keyGone) R.string.daily_no_key else R.string.daily_switch_sub), daily) { on ->
                        // Turning it on sends nothing yet: first what leaves is shown.
                        if (on) authorizing = true else {
                            DailySummary.setEnabled(context, false)
                            daily = false
                        }
                    }
                }
                if (summaries.isNotEmpty()) row { NavRow(stringResource(R.string.daily_history), spent(summaries), R.drawable.ic_event_note) { history = true } }
            }
        }
    }
    if (history) DailyHistorySheet(summaries) { history = false }
    if (authorizing && overview != null) {
        AskAiSheet(
            sent.ifEmpty { stringResource(R.string.notes_ai_nothing) },
            onSend = { model, key ->
                authorizing = false
                if (SleepAssistant.valid(key, model)) {
                    DailySummary.setEnabled(context, true, model)
                    daily = true
                    DailySummary.sendNow(context)
                }
            },
            onDismiss = { authorizing = false },
            note = stringResource(R.string.daily_sheet_note), instructions = stringResource(R.string.notes_ai_instructions),
            repeats = stringResource(R.string.daily_allow),
        )
    }
}

/** What the sendings may have cost at most, all together. */
@Composable
private fun spent(summaries: List<DailySummaryStore.Sent>): String =
    stringResource(R.string.daily_spent, counted(R.plurals.daily_count, summaries.size), ceil(summaries.sumOf { it.costUsd } * 100) / 100)

/** Everything that went on its own, word for word, and what came back of it. */
@Composable
private fun DailyHistorySheet(summaries: List<DailySummaryStore.Sent>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    OmbSheet(onDismiss = onDismiss) {
        SheetHead(stringResource(R.string.daily_history), stringResource(R.string.daily_history_note))
        summaries.forEach { entry ->
            SettingsCard(dayName(LocalDate.ofEpochDay(entry.day))) {
                Text(entry.sent, style = Omb.text.footnote, color = Omb.colors.text)
                val kept = entry.kept
                when {
                    kept == null -> BodyNote(entry.status?.let { stringResource(R.string.traxk_ai_http, it) } ?: stringResource(R.string.daily_no_answer))
                    kept.messages.isEmpty() -> BodyNote(stringResource(R.string.notes_ai_none))
                    else -> kept.messages.forEach { BodyNote(stringResource(R.string.daily_said, it.text)) }
                }
            }
        }
        LineButton(stringResource(R.string.daily_erase), {
            DailySummaryStore.clear(context)
            onDismiss()
        }, erases = true)
    }
}

/** Whether a note is told without the app being opened. Asks Android for its permission when turned on. */
@Composable
private fun NoteNoticeRow() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(NoteNotice.enabled(context)) }
    val access = rememberNoticeAccess(NoteNotice::allowed)
    SettingsSwitchRow(
        stringResource(R.string.notes_notice_switch),
        stringResource(if (enabled && !access.given) R.string.notes_notice_need_permission else R.string.notes_notice_sub),
        checked = enabled && access.given,
    ) { on ->
        NoteNotice.setEnabled(context, on)
        enabled = on
        // Blocked in Android, by the permission or the channel: it asks, or opens where that is undone.
        if (on && !access.given) access.ask(true)
    }
}
