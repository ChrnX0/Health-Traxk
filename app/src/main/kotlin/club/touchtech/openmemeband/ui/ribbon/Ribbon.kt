package club.touchtech.openmemeband.ui.ribbon

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.DayRibbon.MomentKind
import club.touchtech.openmemeband.ui.band.locale
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbColors
import club.touchtech.openmemeband.ui.today.chargeText
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.today.title
import club.touchtech.openmemeband.ui.workouts.sportName

/** Below, at and above the user's normal. Each stays at 3:1 or more on its own background. */
internal data class RibbonColors(val low: Color, val normal: Color, val high: Color, val unknown: Color) {
    fun of(pulse: Double?): Color = when {
        pulse == null -> unknown
        pulse < 0 -> lerp(normal, low, -pulse.toFloat())
        else -> lerp(normal, high, pulse.toFloat())
    }
}

/** The ribbon's colours for the theme in use: the heart's red above the normal, blue below it, sand in between. */
@Composable
internal fun ribbonColors(): RibbonColors = ribbonColors(Omb.colors)

internal fun ribbonColors(c: OmbColors) =
    if (c.isDark) RibbonColors(c.water, Color(0xFFB9A58C), c.heart, Color(0xFF8A968F)) else RibbonColors(c.water, Color(0xFF8C7654), c.heart, Color(0xFF737E78))

/** [at] places a moment along the ribbon. [across] draws it lying down, with time running to the right. */
internal fun DrawScope.drawRibbon(day: DayRibbon.Day, colors: RibbonColors, across: Boolean = false, at: (Long) -> Float) {
    val breadth = if (across) size.height else size.width
    // On a narrow ribbon everything shrinks together.
    val fit = (breadth / 96.dp.toPx()).coerceAtMost(1f)
    fun point(along: Float, side: Float) = if (across) Offset(along, breadth - side) else Offset(side, along)
    fun x(s: DayRibbon.Slot) = breadth / 2 + (s.depth ?: 0.0).toFloat() * 24.dp.toPx() * fit
    fun half(s: DayRibbon.Slot) = (2.5.dp.toPx() + s.movement.toFloat() * 30.dp.toPx() + if (s.depth != null) 2.dp.toPx() else 0f) * fit
    fun middle(s: DayRibbon.Slot) = at(s.start + day.step / 2)
    day.slots.forEachIndexed { i, a ->
        if (!a.read) return@forEachIndexed
        val y = middle(a)
        val b = day.slots.getOrNull(i + 1)?.takeIf { it.read }
        if (b == null) {
            // A reading with nothing on either side has no ribbon to be part of.
            if (day.slots.getOrNull(i - 1)?.read != true) {
                val step = at(a.start + day.step) - at(a.start)
                drawCircle(colors.of(a.pulse), maxOf(2.5.dp.toPx(), half(a).coerceAtMost(step)), point(y, x(a)))
            }
            return@forEachIndexed
        }
        val next = middle(b)
        val path = Path().apply {
            point(y, x(a) - half(a)).let { moveTo(it.x, it.y) }
            point(next, x(b) - half(b)).let { lineTo(it.x, it.y) }
            point(next, x(b) + half(b)).let { lineTo(it.x, it.y) }
            point(y, x(a) + half(a)).let { lineTo(it.x, it.y) }
            close()
        }
        val pulse = a.pulse?.let { p -> b.pulse?.let { (p + it) / 2 } ?: p } ?: b.pulse
        val color = colors.of(pulse)
        drawPath(path, color)
        // Covers the hairline antialiasing leaves between neighbours.
        drawPath(path, color, style = Stroke(1f))
    }
}

/** "Walk, 1,200 steps in 14 min". */
@Composable
internal fun momentText(m: DayRibbon.Moment, sport: Int): String {
    val minutes = m.minutes
    val length = formatMinutes(minutes)
    return when (m.kind) {
        MomentKind.SLEEP -> stringResource(R.string.ribbon_line_sleep, length)
        MomentKind.NAP -> stringResource(R.string.ribbon_line_nap, length)
        MomentKind.WORKOUT -> stringResource(R.string.ribbon_line_workout, sportName(sport), length)
        MomentKind.WALK -> stringResource(R.string.ribbon_line_walk, "%,d".format(locale(), m.steps), length)
        MomentKind.PULSE_HIGH -> stringResource(R.string.ribbon_line_pulse, length)
        MomentKind.NO_READING -> m.missing?.let { missing ->
            val why = stringResource(missing.why.title)
            missing.chargeText()?.let { stringResource(R.string.ribbon_line_missing_charge, why, length, it) } ?: stringResource(R.string.ribbon_line_missing, why, length)
        } ?: stringResource(R.string.ribbon_line_gap, length)
    }
}

@Composable
internal fun RibbonLegend(@StringRes shape: Int = R.string.ribbon_legend_shape) {
    val colors = ribbonColors()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            colors.low to R.string.ribbon_legend_low,
            colors.normal to R.string.ribbon_legend_normal,
            colors.high to R.string.ribbon_legend_high,
            colors.unknown to R.string.ribbon_legend_unknown,
        ).forEach { (color, text) ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.width(20.dp).height(20.dp)) { Canvas(Modifier.fillMaxSize()) { drawCircle(color, 7.dp.toPx()) } }
                Text(stringResource(text), style = Omb.text.rowSub, color = Omb.colors.text)
            }
        }
        Text(stringResource(shape), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    }
}
