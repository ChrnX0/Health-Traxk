package club.touchtech.openmemeband.ui.today

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.ReadinessFeedbackStore
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.ReadinessFeedback
import club.touchtech.openmemeband.ui.LocalSnackbar
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.LocalDate
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** What each input was worth this morning and how much of the score it makes up, so the number can be checked. */
@Composable
internal fun ReadinessParts(score: Readiness.Score) {
    val c = Omb.colors
    val total = score.parts.sumOf { it.weight }.coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        score.parts.forEach { part ->
            val name = stringResource(readinessFactorName(part.factor))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
            }
        }
    }
}

/**
 * "Does this match how you feel?" and, once enough mornings disagreed the same way, the change of weights
 * that would have matched better. Nothing changes until the user takes it, and it can be undone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReadinessFeedbackRow(date: LocalDate, score: Readiness.Score) {
    val c = Omb.colors
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val day = date.toEpochDay()
    val changes by ReadinessFeedbackStore.changes.collectAsStateWithLifecycle()
    val answer = remember(changes, day) { ReadinessFeedbackStore.answer(context, day) }
    val proposal = remember(changes) { ReadinessFeedbackStore.proposal(context) }

    fun setWeights(weights: Map<Readiness.Factor, Int>?) {
        ReadinessFeedbackStore.setWeights(context, weights, LocalDate.now().toEpochDay())
        HealthStore.get(context).notifyChanged()
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.ready_ask), style = Omb.text.body, color = c.text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ReadinessFeedback.Felt.entries.forEach { felt ->
                val on = answer == felt
                val label = stringResource(
                    when (felt) {
                        ReadinessFeedback.Felt.BETTER -> R.string.ready_better
                        ReadinessFeedback.Felt.SAME -> R.string.ready_same
                        ReadinessFeedback.Felt.WORSE -> R.string.ready_worse
                    },
                )
                PillButton(
                    label,
                    { ReadinessFeedbackStore.setAnswer(context, day, score, felt.takeIf { !on }) },
                    style = if (on) PillStyle.FILLED else PillStyle.TONAL,
                    icon = if (on) R.drawable.ic_check else null,
                )
            }
        }
        if (proposal != null) {
            Column(
                Modifier.fillMaxWidth().clip(OmbShapes.small).background(c.surface).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(stringResource(R.string.ready_offer, proposal.disagreed, proposal.answers), style = Omb.text.tileLabel, color = c.text)
                Text(
                    stringResource(
                        R.string.ready_offer_why,
                        counted(R.plurals.count_points, proposal.points),
                        stringResource(readinessFactorName(proposal.from)),
                        stringResource(readinessFactorName(proposal.to)),
                    ),
                    style = Omb.text.body,
                    color = c.textSecondary,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(stringResource(R.string.ready_apply), {
                        val before = ReadinessFeedbackStore.weights(context)
                        setWeights(proposal.weights)
                        scope.launch {
                            val result = snackbar.showSnackbar(
                                resources.getString(R.string.ready_applied),
                                resources.getString(R.string.band_undo),
                                duration = SnackbarDuration.Long,
                            )
                            if (result == SnackbarResult.ActionPerformed) setWeights(before)
                        }
                    })
                    PillButton(
                        stringResource(R.string.ready_not_now),
                        { ReadinessFeedbackStore.turnDown(context, LocalDate.now().toEpochDay()) },
                        style = PillStyle.TEXT,
                    )
                }
            }
        }
    }
}

@StringRes
internal fun readinessFactorName(factor: Readiness.Factor): Int = when (factor) {
    Readiness.Factor.HRV -> R.string.traxk_ready_hrv
    Readiness.Factor.SLEEP -> R.string.traxk_ready_sleep
    Readiness.Factor.RESTING_HR -> R.string.traxk_ready_resting
    Readiness.Factor.LOAD -> R.string.traxk_ready_load
}
