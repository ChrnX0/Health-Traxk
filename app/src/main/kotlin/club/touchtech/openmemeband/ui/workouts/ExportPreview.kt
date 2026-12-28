package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RouteExport
import club.touchtech.openmemeband.health.shownDistance
import club.touchtech.openmemeband.protocol.fit.ExportFields
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.theme.Omb

/** What the file will hold, shown before it leaves the app (idea 062). [route] already has the privacy choices applied. */
@Composable
internal fun ExportPreviewSheet(
    w: HealthStore.Workout,
    route: List<HealthStore.Point>,
    samples: List<HealthStore.Sample>,
    format: RouteExport.Format,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Omb.colors
    val content = ExportFields.Content(
        points = route.size,
        altitude = route.any { it.alt != null },
        heartRate = samples.any { it.hr != null },
        speed = samples.any { it.speed != null },
        cadence = samples.any { it.cadence != null },
        distance = w.shownDistance() != null || route.size > 1,
        calories = w.kcal != null,
        heartRateSummary = w.avgHr != null || w.maxHr != null,
        climb = w.ascentM != null || w.descentM != null,
    )
    val kind = when (format) {
        RouteExport.Format.GPX -> ExportFields.Format.GPX
        RouteExport.Format.TCX -> ExportFields.Format.TCX
        RouteExport.Format.FIT -> ExportFields.Format.FIT
    }
    val fields = ExportFields.of(kind, content)
    val absent = ExportFields.Field.entries.filter { it !in fields }
    OmbSheet(onDismiss) {
        SheetHead(stringResource(R.string.traxk_export_preview_title, format.name))
        val points = counted(R.plurals.traxk_route_preview_count, route.size)
        if (route.size > 1) {
            RouteDrawing(
                points = route,
                line = c.primary,
                startDot = c.onMintContainer,
                endDot = c.error,
                stroke = 3.dp,
                dot = 5.dp,
                inset = 12.dp,
                description = points,
                modifier = Modifier.fillMaxWidth().height(180.dp),
            )
        }
        Text(points, style = Omb.text.body, color = c.text)
        Text(stringResource(R.string.traxk_export_preview_has, fields.map { stringResource(it.label()) }.joinToString(", ")), style = Omb.text.body, color = c.text)
        if (absent.isNotEmpty()) {
            Text(stringResource(R.string.traxk_export_preview_lacks, absent.map { stringResource(it.label()) }.joinToString(", ")), style = Omb.text.rowSub, color = c.textSecondary)
        }
        val empty = format == RouteExport.Format.GPX && route.isEmpty()
        Text(
            stringResource(if (empty) R.string.traxk_export_preview_empty else R.string.traxk_export_preview_note),
            style = Omb.text.meta,
            color = c.textSecondary,
        )
        SheetFoot(
            stringResource(R.string.workouts_share_as, format.name),
            {
                onDismiss()
                onShare()
            },
            enabled = !empty,
        ) { Cancel(onDismiss) }
    }
}

private fun ExportFields.Field.label(): Int = when (this) {
    ExportFields.Field.START -> R.string.traxk_field_start
    ExportFields.Field.SPORT -> R.string.traxk_field_sport
    ExportFields.Field.DURATION -> R.string.traxk_field_duration
    ExportFields.Field.DISTANCE -> R.string.traxk_field_distance
    ExportFields.Field.CALORIES -> R.string.traxk_field_calories
    ExportFields.Field.HEART_RATE_SUMMARY -> R.string.traxk_field_hr_summary
    ExportFields.Field.CLIMB -> R.string.traxk_field_climb
    ExportFields.Field.TIME_ZONE -> R.string.traxk_field_zone
    ExportFields.Field.LOCATION -> R.string.traxk_field_location
    ExportFields.Field.ALTITUDE -> R.string.traxk_field_altitude
    ExportFields.Field.HEART_RATE -> R.string.traxk_field_hr
    ExportFields.Field.SPEED -> R.string.traxk_field_speed
    ExportFields.Field.CADENCE -> R.string.traxk_field_cadence
}
