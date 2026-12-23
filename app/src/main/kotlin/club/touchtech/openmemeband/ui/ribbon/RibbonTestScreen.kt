package club.touchtech.openmemeband.ui.ribbon

import android.content.ClipData
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.RibbonTrial
import club.touchtech.openmemeband.protocol.activity.RibbonTrial.Format
import club.touchtech.openmemeband.protocol.activity.RibbonTrial.Topic
import club.touchtech.openmemeband.protocol.activity.RibbonTrial.Verdict
import club.touchtech.openmemeband.ui.band.locale
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.ribbon.RibbonTestViewModel.Step
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/**
 * Decides whether the ribbon deserves the home screen: the user's last 14 days, five seconds each, as a
 * ribbon or as a list, with questions the data can answer. Goes away once decided.
 */
@Composable
internal fun RibbonTestPage(vm: RibbonTestViewModel = viewModel()) {
    val navigator = nav
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val screenReader = remember { context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true }
    LaunchedEffect(screenReader) { vm.timed = !screenReader }
    val round = state.current

    PushedScreen(
        stringResource(R.string.ribbon_title),
        onBack = { navigator.back() },
        subtitle = if (state.step == Step.LOOKING || state.step == Step.ASKING) {
            stringResource(R.string.ribbon_progress, state.round + 1, state.rounds.size)
        } else {
            null
        },
    ) {
        when (state.step) {
            Step.LOADING -> item { BodyNote(stringResource(R.string.ribbon_loading)) }
            Step.INTRO -> {
                item {
                    SettingsCard(stringResource(R.string.ribbon_intro_title)) {
                        BodyNote(stringResource(R.string.ribbon_intro_body))
                        PillButton(stringResource(R.string.ribbon_start), vm::start, Modifier.fillMaxWidth(), large = true)
                    }
                }
                item { SettingsCard(stringResource(R.string.ribbon_legend_title)) { RibbonLegend() } }
                item { Footnote(stringResource(R.string.ribbon_privacy)) }
            }
            Step.LOOKING -> if (round != null) {
                item(key = "look-${state.round}") {
                    if (round.format == Format.RIBBON) DayRibbonView(round.day, state.sports) else DayListView(round.day, state.sports)
                }
                if (screenReader) {
                    item { PillButton(stringResource(R.string.ribbon_to_question), vm::ask, Modifier.fillMaxWidth(), large = true) }
                }
            }
            Step.ASKING -> round?.questions?.getOrNull(state.question)?.let { question ->
                item(key = "ask-${state.round}-${state.question}") { QuestionCard(question, vm::answer) }
            }
            Step.RESULT -> {
                item { ResultCard(state, vm) }
                item { Footnote(stringResource(R.string.ribbon_result_note)) }
                state.days.filter { it.coverage > 0 }.forEach { day ->
                    item(key = "day-${day.date}") {
                        SettingsCard(dateText(day.date)) {
                            DayRibbonView(day, state.sports)
                            DayListView(day, state.sports)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuestionCard(question: RibbonTrial.Question, onAnswer: (Int?) -> Unit) {
    val title = when (question.topic) {
        Topic.MOST_STEPS -> R.string.ribbon_ask_steps
        Topic.HIGHEST_PULSE -> R.string.ribbon_ask_pulse
        Topic.LONG_GAP -> R.string.ribbon_ask_gap
    }
    val options = if (question.topic == Topic.LONG_GAP) {
        listOf(1 to R.string.ribbon_yes, 0 to R.string.ribbon_no)
    } else {
        listOf(R.string.ribbon_dawn, R.string.ribbon_morning, R.string.ribbon_afternoon, R.string.ribbon_evening).mapIndexed { i, text -> i to text }
    }
    SettingsCard(stringResource(title)) {
        options.forEach { (value, text) ->
            PillButton(stringResource(text), { onAnswer(value) }, Modifier.fillMaxWidth(), style = PillStyle.TONAL, large = true)
        }
        PillButton(stringResource(R.string.ribbon_unsure), { onAnswer(null) }, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
    }
}

@Composable
private fun ResultCard(state: RibbonTestViewModel.State, vm: RibbonTestViewModel) {
    val ribbon = state.score(Format.RIBBON)
    val list = state.score(Format.LIST)
    val verdict = stringResource(
        when (RibbonTrial.verdict(ribbon, list)) {
            Verdict.RIBBON -> R.string.ribbon_won
            Verdict.LIST -> R.string.ribbon_lost
            Verdict.TIE -> R.string.ribbon_tie
            Verdict.TOO_FEW -> R.string.ribbon_too_few
        },
    )
    val scores = stringResource(R.string.ribbon_scores, ribbon.right, ribbon.asked, list.right, list.asked)
    val preference = when (state.preference) {
        Format.RIBBON -> stringResource(R.string.ribbon_prefers_ribbon)
        Format.LIST -> stringResource(R.string.ribbon_prefers_list)
        null -> null
    }
    val density = state.density?.let {
        stringResource(R.string.ribbon_density, it.coveragePercent, it.minutesWithHrPercent, it.minutesWithEnergyPercent)
    }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by rememberSaveable { mutableStateOf(false) }
    SettingsCard(verdict) {
        Text(scores, style = Omb.text.body, color = Omb.colors.text)
        if (density != null) BodyNote(density)
        Text(stringResource(R.string.ribbon_ask_preference), style = Omb.text.rowTitle, color = Omb.colors.text)
        listOf(Format.RIBBON to R.string.ribbon_prefers_ribbon, Format.LIST to R.string.ribbon_prefers_list).forEach { (format, text) ->
            PillButton(
                stringResource(text),
                { vm.prefer(format); copied = false },
                Modifier.fillMaxWidth(),
                style = if (state.preference == format) PillStyle.FILLED else PillStyle.TONAL,
            )
        }
        PillButton(
            stringResource(if (copied) R.string.ribbon_copied else R.string.ribbon_copy),
            {
                val text = listOfNotNull(verdict, scores, preference, density).joinToString("\n")
                scope.launch {
                    clipboard.setClipEntry(ClipData.newPlainText("", text).toClipEntry())
                    copied = true
                }
            },
            Modifier.fillMaxWidth(),
            style = PillStyle.OUTLINED,
            icon = R.drawable.ic_content_copy,
        )
        PillButton(stringResource(R.string.ribbon_again), vm::start, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
    }
}

@Composable
private fun dateText(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale(), "EEEE d MMMM"), locale()))
