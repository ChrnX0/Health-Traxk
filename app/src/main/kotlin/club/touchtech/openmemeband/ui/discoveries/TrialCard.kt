package club.touchtech.openmemeband.ui.discoveries

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.DiscoveryStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.SelfTrial
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbDialog
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.health.metricName
import club.touchtech.openmemeband.ui.lists.Stepper
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.startOfRange

/** Past nights whose "did I follow it" can still be corrected. */
private const val NIGHTS_TO_MARK = 3
private const val DEFAULT_BLOCKS = 8
private const val DEFAULT_RUN = 2

/** Diary tags someone can choose to do or not on a given night. Alcohol and illness are left out on purpose. */
internal val CHOOSABLE = listOf(
    SleepDiaryStore.Factor.CAFFEINE,
    SleepDiaryStore.Factor.SCREEN,
    SleepDiaryStore.Factor.LATE_WORKOUT,
    SleepDiaryStore.Factor.NAP,
)

/** Nights with and without something, in an order drawn by lot, and what they add up to at the end. */
@Composable
internal fun TrialCard(state: DiscoveriesViewModel.State, model: DiscoveriesViewModel) = SettingsCard(stringResource(R.string.disc_trial_title)) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val readings = state.findings.history.readings
    val (over, running) = state.saved.trials.partition { SelfTrial.isOver(it.plan, readings[it.plan.metric].orEmpty(), state.tonight - 1) }
    if (running.isEmpty()) {
        BodyNote(stringResource(R.string.disc_trial_intro))
        Explain(stringResource(R.string.disc_trial_why_draw))
    }
    running.forEach { trial ->
        RunningTrial(trial, state.tonight, model)
        LineButton(stringResource(R.string.disc_trial_stop), { deleting = trial.id })
    }
    over.asReversed().forEach { trial ->
        TrialResult(trial, SelfTrial.evaluate(trial.plan, readings[trial.plan.metric].orEmpty(), trial.notFollowed))
        LineButton(stringResource(R.string.disc_trial_delete), { deleting = trial.id }, erases = true)
    }
    if (running.isEmpty()) PillButton(stringResource(R.string.disc_trial_new), { creating = true })

    if (creating) {
        NewTrialSheet(onDismiss = { creating = false }) { factor, metric, blocks, run ->
            creating = false
            model.startTrial(factor, metric, blocks, run)
        }
    }
    deleting?.let { id ->
        OmbDialog(
            onDismiss = { deleting = null },
            title = { Text(stringResource(R.string.disc_trial_delete_title), style = Omb.text.cardTitle) },
            confirmButton = {
                PillButton(stringResource(R.string.disc_trial_delete), {
                    deleting = null
                    model.deleteTrial(id)
                }, style = PillStyle.TEXT, content = Omb.colors.onRoseContainer)
            },
            dismissButton = { PillButton(stringResource(R.string.cancel), { deleting = null }, style = PillStyle.TEXT) },
        ) { BodyNote(stringResource(R.string.disc_trial_delete_body)) }
    }
}

@Composable
private fun side(factor: String, with: Boolean): String =
    stringResource(if (with) R.string.disc_trial_with else R.string.disc_trial_without, factorName(factor, inside = true))

@Composable
private fun RunningTrial(trial: DiscoveryStore.Trial, tonight: Long, model: DiscoveriesViewModel) {
    val nights = trial.plan.nights
    val next = nights.firstOrNull { it.day == tonight }
    val done = nights.count { it.day < tonight }
    if (next != null) {
        Finding(
            stringResource(R.string.disc_trial_tonight, side(trial.factor, next.withFactor)),
            stringResource(R.string.disc_trial_progress, done + 1, nights.size, metricName(trial.plan.metric, inside = true)),
        )
    } else {
        Finding(stringResource(R.string.disc_trial_waiting))
    }
    nights.filter { it.day < tonight }.takeLast(NIGHTS_TO_MARK).asReversed().forEach { night ->
        SwitchListRow(
            stringResource(R.string.disc_trial_followed),
            stringResource(R.string.disc_dated, nightText(night.day), side(trial.factor, night.withFactor)),
            checked = night.day !in trial.notFollowed,
            margin = 0.dp,
        ) { model.setFollowed(trial, night.day, it) }
    }
    BodyNote(stringResource(R.string.disc_trial_no_peeking))
}

@Composable
private fun TrialResult(trial: DiscoveryStore.Trial, result: SelfTrial.Result) {
    val metric = trial.plan.metric
    val title = stringResource(R.string.disc_trial_pair, factorName(trial.factor), metricName(metric, inside = true))
    val effect = result.effect
    if (effect == null) {
        Finding(title, stringResource(R.string.disc_trial_not_enough, result.blocks, SelfTrial.MIN_BLOCKS))
        return
    }
    val high = difference(metric, effect.high)
    val answer = stringResource(
        when (result.answer) {
            SelfTrial.Answer.RAISES -> R.string.disc_trial_raises
            SelfTrial.Answer.LOWERS -> R.string.disc_trial_lowers
            SelfTrial.Answer.NO_REAL_DIFFERENCE -> R.string.disc_trial_no_difference
            SelfTrial.Answer.UNKNOWN, SelfTrial.Answer.NOT_ENOUGH -> R.string.disc_trial_unknown
        },
        difference(metric, effect.value),
        startOfRange(difference(metric, effect.low), high),
        high,
        counted(R.plurals.count_nights, effect.nights),
        factorName(trial.factor, inside = true),
        amount(metric, result.matters ?: 0.0, fine = true),
    )
    Finding(title, if (result.notFollowed > 0) answer + "\n" + counted(R.plurals.disc_trial_skipped, result.notFollowed) else answer)
}

@Composable
private fun NewTrialSheet(onDismiss: () -> Unit, onStart: (String, NightMetric, Int, Int) -> Unit) {
    // An empty key is "something else", written by the user.
    var key by rememberSaveable { mutableStateOf(CHOOSABLE.first().key) }
    var own by rememberSaveable { mutableStateOf("") }
    var metric by rememberSaveable { mutableStateOf(NightMetric.SLEEP_MINUTES) }
    var blocks by rememberSaveable { mutableIntStateOf(DEFAULT_BLOCKS) }
    var run by rememberSaveable { mutableIntStateOf(DEFAULT_RUN) }
    val factor = key.ifEmpty { own.trim() }
    OmbSheet(onDismiss) {
        SheetHead(stringResource(R.string.disc_trial_new))
        SettingsCard(stringResource(R.string.disc_trial_pick_factor)) {
            ChoicePills(CHOOSABLE.map { it.key to factorName(it.key) } + ("" to stringResource(R.string.disc_trial_other)), key) { key = it }
        }
        if (key.isEmpty()) OmbField(stringResource(R.string.disc_trial_own), own, { own = it })
        BodyNote(stringResource(R.string.disc_trial_safety))
        SettingsCard(stringResource(R.string.disc_trial_pick_metric)) {
            ChoicePills(NightMetric.entries.map { it to metricName(it) }, metric) { metric = it }
        }
        SettingsCard(stringResource(R.string.disc_trial_pick_run)) {
            ChoicePills((1..3).map { it to it.toString() }, run) { run = it }
        }
        RowGroup {
            row {
                ListRow(stringResource(R.string.disc_trial_pick_blocks), stringResource(R.string.disc_trial_pick_blocks_sub), trailing = {
                    Stepper(blocks, SelfTrial.MIN_BLOCKS..SelfTrial.MAX_BLOCKS, blocks.toString()) { blocks = it }
                })
            }
        }
        BodyNote(stringResource(R.string.disc_trial_length, 2 * run * blocks))
        SheetFoot(stringResource(R.string.disc_trial_start), { onStart(factor, metric, blocks, run) }, enabled = factor.isNotEmpty()) { Cancel(onDismiss) }
    }
}
