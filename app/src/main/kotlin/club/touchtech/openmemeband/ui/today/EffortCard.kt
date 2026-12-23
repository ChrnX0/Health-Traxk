package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.EffortDay
import club.touchtech.openmemeband.protocol.activity.DayEffort
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.QualityMark
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.TileTitle
import club.touchtech.openmemeband.ui.trends.hm

/** How hard the whole day was on the heart, against the part of this person's own days that suits this morning. */
@Composable
internal fun EffortCard(day: EffortDay, isToday: Boolean, onProfile: () -> Unit) {
    val c = Omb.colors
    val effort = day.effort
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.surfaceContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { TileTitle(R.drawable.ic_bolt, stringResource(R.string.effort_title), c.move, c.text) }
            if (effort != null) QualityMark(effort.quality)
        }
        if (effort == null) {
            Text(stringResource(R.string.effort_no_zones), style = Omb.text.body, color = c.textSecondary)
            PillButton(stringResource(R.string.effort_open_profile), onProfile, style = PillStyle.TONAL)
            return@Column
        }
        if (!effort.quality.usable) {
            Text(stringResource(R.string.effort_not_enough), style = Omb.text.body, color = c.textSecondary)
        } else {
            Text(counted(R.plurals.effort_points, effort.points), style = Omb.text.figureL, color = c.text)
            Text(verdict(effort.points, day, isToday), style = Omb.text.body, color = c.text)
        }
        if (day.recent.any { it != null }) EffortBars(day)
        if (effort.quality.usable) ZoneTimes(effort)
        val why = when (day.target?.level) {
            Readiness.Level.TAKE_IT_EASY -> R.string.effort_why_easy
            Readiness.Level.STEADY -> R.string.effort_why_steady
            Readiness.Level.READY -> R.string.effort_why_ready
            null -> if (day.target != null) R.string.effort_why_unknown else null
        }
        if (why != null) Text(stringResource(why), style = Omb.text.rowSub, color = c.textSecondary)
        // What wasn't measured adds nothing, so a day with holes was at least this hard.
        if (effort.quality.usable && effort.quality.grade != MetricQuality.Grade.GOOD) {
            Text(stringResource(R.string.effort_partial, effort.quality.coveragePercent), style = Omb.text.rowSub, color = c.textSecondary)
        }
        Explain(stringResource(R.string.effort_how_points), stringResource(R.string.effort_how_target), stringResource(R.string.effort_how_limits))
    }
}

@Composable
private fun verdict(points: Int, day: EffortDay, isToday: Boolean): String {
    val target = day.target ?: return (DayEffort.MIN_TARGET_DAYS - day.validDays).coerceAtLeast(1)
        .let { pluralStringResource(R.plurals.effort_days_missing, it, it) }
    val range = stringResource(R.string.effort_range, target.low, target.high)
    return when (DayEffort.progress(points, target)) {
        DayEffort.Progress.BELOW ->
            if (isToday) stringResource(R.string.effort_below_today, target.low - points, range) else stringResource(R.string.effort_below, range)
        DayEffort.Progress.WITHIN -> stringResource(R.string.effort_within, range)
        DayEffort.Progress.ABOVE -> stringResource(R.string.effort_above, range)
    }
}

/** The last two weeks, this day at the end in full colour, with what to aim for as a band behind it. */
@Composable
private fun EffortBars(day: EffortDay) {
    val c = Omb.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val top = maxOf(day.recent.maxOf { it?.points ?: 0 }, day.target?.high ?: 0, 1)
    val known = day.recent.dropLast(1).mapNotNull { it?.points }
    val spoken = when {
        known.isEmpty() -> ""
        known.min() == known.max() -> counted(R.plurals.effort_bars_spoken_same, known.max())
        else -> stringResource(R.string.effort_bars_spoken, known.min(), known.max())
    }
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = spoken }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(64.dp)) {
            val gap = 5.dp.toPx()
            val wide = (size.width - gap * (day.recent.size - 1)) / day.recent.size
            fun y(points: Int) = size.height * (1 - points.toFloat() / top)
            day.target?.let { t ->
                drawRoundRect(c.move.copy(alpha = 0.16f), Offset(0f, y(t.high)), Size(size.width, (y(t.low) - y(t.high)).coerceAtLeast(2.dp.toPx())), CornerRadius(6.dp.toPx()))
            }
            day.recent.forEachIndexed { i, e ->
                val slot = if (rtl) day.recent.lastIndex - i else i
                val tall = if (e == null) 3.dp.toPx() else (size.height - y(e.points)).coerceAtLeast(3.dp.toPx())
                val color = when {
                    e == null -> c.textSecondary.copy(alpha = 0.2f)
                    i == day.recent.lastIndex -> c.move
                    else -> c.move.copy(alpha = 0.45f)
                }
                drawRoundRect(color, Offset(slot * (wide + gap), size.height - tall), Size(wide, tall), CornerRadius(4.dp.toPx()))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LegendItem(c.move.copy(alpha = 0.45f), stringResource(R.string.effort_legend_days))
            if (day.target != null) LegendItem(c.move.copy(alpha = 0.16f), stringResource(R.string.effort_legend_target))
        }
    }
}

/** Where the points came from: the time in each zone, the harder the darker. */
@Composable
private fun ZoneTimes(effort: DayEffort) {
    val c = Omb.colors
    val zones = effort.zoneSeconds.withIndex().filter { it.value >= 60 }
    if (zones.isEmpty()) {
        Text(stringResource(R.string.effort_no_zone_time), style = Omb.text.rowSub, color = c.textSecondary)
        return
    }
    Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        zones.forEach { (i, seconds) -> Box(Modifier.weight(seconds.toFloat()).height(10.dp).background(shade(i))) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        zones.forEach { (i, seconds) -> LegendItem(shade(i), stringResource(R.string.effort_zone_time, i + 1, hm(seconds / 60))) }
    }
}

@Composable
private fun shade(zone: Int): Color = Omb.colors.move.copy(alpha = 0.28f + 0.18f * zone)
