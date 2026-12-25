package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.TimelineZone
import club.touchtech.openmemeband.ui.theme.Omb

/** Shared toggle card for viewing travel sessions in origin vs current local timezone (item 015). It speaks of a night, or of a [workout]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimelineZoneToggleCard(
    context: TimelineZone.Context,
    mode: TimelineZone.Mode,
    workout: Boolean = false,
    onSelect: (TimelineZone.Mode) -> Unit,
) {
    if (!context.differsFromCurrent) return
    val c = Omb.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(OmbShapes.group)
            .background(c.surfaceContainer)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(if (workout) R.string.traxk_tz_workout_title else R.string.traxk_tz_title), style = Omb.text.cardTitle, color = c.text)
        Text(
            stringResource(R.string.traxk_tz_body, context.originLabel, context.currentLabel),
            style = Omb.text.rowSub,
            color = c.textSecondary,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilterChip(
                selected = mode == TimelineZone.Mode.ORIGIN,
                onClick = { onSelect(TimelineZone.Mode.ORIGIN) },
                label = { Text(stringResource(if (workout) R.string.traxk_tz_workout_origin else R.string.traxk_tz_origin, context.originLabel)) },
            )
            FilterChip(
                selected = mode == TimelineZone.Mode.CURRENT_LOCAL,
                onClick = { onSelect(TimelineZone.Mode.CURRENT_LOCAL) },
                label = { Text(stringResource(R.string.traxk_tz_local, context.currentLabel)) },
            )
        }
    }
}
