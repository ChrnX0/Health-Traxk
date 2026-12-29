package club.touchtech.openmemeband.ui.today

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.ReadinessFeedbackStore
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.ReadinessFeedback
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.ui.AppMessages
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OptionPill
import club.touchtech.openmemeband.ui.components.Options
import club.touchtech.openmemeband.ui.components.Pick
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.title
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What each input was worth this morning and how much of the score it makes up, with what was [measured] under it, so the number can be checked. */
@Composable
internal fun ReadinessParts(score: Readiness.Score, measured: @Composable (Readiness.Factor) -> String?) {
    val c = Omb.colors
    val total = score.parts.sumOf { it.weight }.coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        score.parts.forEach { part ->
            val name = stringResource(readinessFactorName(part.factor))
            Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // With enlarged text the score goes under the name instead of squeezing it.
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(name, style = Omb.text.meta, color = c.text)
                    Text(
                        stringResource(R.string.ready_part, part.score, (part.weight * 100f / total).roundToInt()),
                        style = Omb.text.meta,
                        color = c.textSecondary,
                    )
                }
                // The text above says the same.
                Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.surface).clearAndSetSemantics {}) {
                    Box(
                        Modifier.fillMaxWidth(part.score.coerceIn(0, 100) / 100f).fillMaxHeight().clip(CircleShape)
                            .background(if (part.score < Readiness.LOW_PART) c.onSunContainer.copy(alpha = 0.7f) else c.primary),
                    )
                }
                measured(part.factor)?.let { WholeText(it, style = Omb.text.rowSub, color = c.textSecondary) }
            }
        }
    }
}

/**
 * "Does this match how you feel?", what the answers are for and, once they ask for other weights by more than chance,
 * the change that would have matched better. Nothing changes until the user takes it, and it can be undone.
 */
@Composable
internal fun ReadinessFeedbackRow(date: LocalDate, score: Readiness.Score) {
    val c = Omb.colors
    // The app's: the way to undo stays for its time after the row is gone.
    val context = LocalContext.current.applicationContext
    val resources = LocalResources.current
    val messages: AppMessages = viewModel()
    val day = date.toEpochDay()
    val changes by ReadinessFeedbackStore.changes.collectAsStateWithLifecycle()
    val answer = remember(changes, day) { ReadinessFeedbackStore.answer(context, day) }
    // With the edition of the answers that it came of. The one before stays in sight until the new one is there.
    val found by produceState<Pair<Long, ReadinessFeedback.Outcome>?>(null, changes) {
        value = withContext(Dispatchers.IO) { changes to ReadinessFeedbackStore.outcome(context) }
    }

    fun setWeights(weights: Map<Readiness.Factor, Int>?) {
        ReadinessFeedbackStore.setWeights(context, weights, LocalDate.now().toEpochDay())
        HealthStore.get(context).notifyChanged()
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.ready_ask), style = Omb.text.body, color = c.text)
        Options {
            ReadinessFeedback.Felt.entries.forEach { felt ->
                val on = answer == felt
                val label = stringResource(
                    when (felt) {
                        ReadinessFeedback.Felt.BETTER -> R.string.ready_better
                        ReadinessFeedback.Felt.SAME -> R.string.ready_same
                        ReadinessFeedback.Felt.WORSE -> R.string.ready_worse
                    },
                )
                OptionPill(label, on, Pick.ONE_OR_NONE) { ReadinessFeedbackStore.setAnswer(context, day, score, felt.takeIf { !on }) }
            }
        }
        val (edition, outcome) = found ?: return@Column
        val offer = outcome.offer
        if (offer == null) {
            Text(nextLook(outcome), style = Omb.text.rowSub, color = c.textSecondary)
        } else {
            WeightsOffer(offer) { taken ->
                // A second tap finds the first one's weights, and would leave nothing to go back to.
                if (edition != ReadinessFeedbackStore.changes.value) return@WeightsOffer
                if (taken) {
                    val before = ReadinessFeedbackStore.weights(context)
                    setWeights(offer.weights)
                    messages.show(resources.getString(R.string.ready_applied), resources.getString(R.string.band_undo), SnackbarDuration.Long) { setWeights(before) }
                } else {
                    ReadinessFeedbackStore.turnDown(context, LocalDate.now().toEpochDay())
                }
            }
        }
    }
}

/** How many answers it still takes, and what came of those there were. */
@Composable
private fun nextLook(outcome: ReadinessFeedback.Outcome): String =
    if (outcome.looked == 0) pluralStringResource(R.plurals.ready_left, outcome.missing, outcome.missing)
    else pluralStringResource(R.plurals.ready_looked, outcome.missing, outcome.missing, outcome.agreed, outcome.looked)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeightsOffer(offer: ReadinessFeedback.Proposal, answered: (taken: Boolean) -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.small).background(c.surface).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.ready_offer, offer.disagreed, offer.answers), style = Omb.text.tileLabel, color = c.text)
        Text(
            stringResource(
                R.string.ready_offer_why,
                counted(R.plurals.count_points, offer.points),
                stringResource(readinessFactorName(offer.from)),
                stringResource(readinessFactorName(offer.to)),
            ),
            style = Omb.text.body,
            color = c.textSecondary,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.ready_apply), { answered(true) })
            PillButton(stringResource(R.string.ready_not_now), { answered(false) }, style = PillStyle.TEXT)
        }
    }
}

@StringRes
internal fun readinessFactorName(factor: Readiness.Factor): Int = when (factor) {
    Readiness.Factor.HRV -> NightMetric.HRV.title
    Readiness.Factor.SLEEP -> R.string.traxk_ready_sleep
    Readiness.Factor.RESTING_HR -> NightMetric.RESTING_HR.title
    Readiness.Factor.LOAD -> R.string.traxk_ready_load
}
