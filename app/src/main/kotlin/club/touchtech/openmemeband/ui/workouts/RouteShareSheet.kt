package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.RouteExport
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.theme.Omb

@Composable
internal fun RouteShareSheet(
    start: Long,
    format: RouteExport.Format,
    onDismiss: () -> Unit,
    health: HealthViewModel = viewModel(),
) {
    val snapshot by produceState<RouteExport.Snapshot?>(null, start) { value = health.routeSnapshot(start) }
    var radius by remember(start) { mutableStateOf<Int?>(300) }
    val prepared = snapshot
    val segments = remember(prepared, radius) { prepared?.preview(radius).orEmpty() }
    val visible = remember(segments) { segments.flatten() }
    val breaks = remember(segments) { segments.drop(1).mapTo(mutableSetOf()) { it.first().time } }
    val c = Omb.colors
    OmbSheet(onDismiss = onDismiss) {
        Text(stringResource(R.string.traxk_route_share_title, format.extension.uppercase()), style = Omb.text.sheetTitle, color = c.text)
        if (prepared != null && prepared.route.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (choice in listOf(0, 150, 300, 500, null)) {
                    val label = when (choice) {
                        null -> stringResource(R.string.traxk_route_no_positions)
                        0 -> stringResource(R.string.traxk_route_full)
                        else -> stringResource(R.string.traxk_route_radius, choice)
                    }
                    FilterChip(selected = choice == radius, onClick = { radius = choice }, label = { Text(label) })
                }
            }
        }
        if (visible.size >= 2) {
            RouteDrawing(
                points = visible, line = c.primary, startDot = c.primary, endDot = c.onPrimaryContainer,
                stroke = 2.dp, dot = 3.dp, inset = 12.dp,
                description = stringResource(R.string.traxk_route_preview_count, visible.size),
                modifier = Modifier.fillMaxWidth().height(130.dp).clip(OmbShapes.tile).background(c.surfaceContainer),
                breaks = breaks,
            )
        }
        if (prepared != null) {
            Text(
                if (visible.isEmpty()) stringResource(R.string.traxk_route_no_positions)
                else stringResource(R.string.traxk_route_preview_count, visible.size),
                style = Omb.text.rowSub, color = c.textSecondary,
            )
            Text(stringResource(R.string.traxk_route_share_note), style = Omb.text.rowSub, color = c.textSecondary)
            if (format == RouteExport.Format.GPX && visible.size < 2) {
                Text(stringResource(R.string.traxk_route_gpx_requires_geography), style = Omb.text.rowSub, color = c.textSecondary)
            }
        }
        PillButton(
            stringResource(R.string.traxk_route_share_action),
            {
                if (prepared != null) {
                    health.shareRoute(prepared, format, segments)
                    onDismiss()
                }
            },
            Modifier.fillMaxWidth(), enabled = prepared != null && (format != RouteExport.Format.GPX || visible.size >= 2), large = true,
        )
    }
}
