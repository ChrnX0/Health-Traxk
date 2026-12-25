package club.touchtech.openmemeband.ui.pressure

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.data.ExternalDays
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.components.lineHeight
import club.touchtech.openmemeband.ui.settings.ChartDays
import club.touchtech.openmemeband.ui.settings.daysText
import club.touchtech.openmemeband.ui.settings.externalName
import club.touchtech.openmemeband.ui.settings.externalText
import club.touchtech.openmemeband.ui.settings.number
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.axisStyle

private val HEIGHT = 180.dp

/**
 * For each day or week a stroke from the lower number to the upper one, over a dashed line at each limit, whose number stands at its end. Both lines
 * always show: without them the strokes would only tell how they differ from each other. At least one of the [points] has a value.
 */
@Composable
internal fun PressureChart(points: List<ExternalDays.Point?>) {
    val c = Omb.colors
    val known = points.filterNotNull()
    val limits = listOf(HomePressure.SYSTOLIC_LIMIT, HomePressure.DIASTOLIC_LIMIT)
    val top = maxOf(known.maxOf { it.value }, limits.max().toDouble())
    val bottom = minOf(known.minOf { it.second ?: it.value }, limits.min().toDouble())
    val room = (top - bottom) * 0.1
    // How far down the chart a number is, from 0 to 1.
    fun down(v: Double) = ((top + room - v) / (top - bottom + 2 * room)).toFloat()
    val numbers = limits.map { number(it.toDouble(), 0) }
    val style = axisStyle.copy(fontWeight = FontWeight.Bold)
    val gutter = labelWidth(numbers, style) + 6.dp
    val line = lineHeight(style)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row {
            ChartScrub(
                slots = points.size,
                name = externalName(PRESSURE),
                tip = { i -> points[i]?.let { "${daysText(it)}$DOT${externalText(PRESSURE, it.value, it.second)}" } },
                modifier = Modifier.weight(1f).height(HEIGHT),
                guide = c.text,
            ) { picked ->
                Canvas(Modifier.fillMaxSize()) {
                    val dashes = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
                    limits.forEach {
                        val y = size.height * down(it.toDouble())
                        drawLine(c.textSecondary.copy(alpha = 0.7f), Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = dashes)
                    }
                    val slot = size.width / points.size
                    val width = (slot * 0.5f).coerceIn(2.dp.toPx(), 7.dp.toPx())
                    points.forEachIndexed { i, p ->
                        if (p == null) return@forEachIndexed
                        val x = slot * (i + 0.5f)
                        val ends = listOf(p.value, p.second ?: p.value).map { Offset(x, size.height * down(it)) }
                        drawLine(c.heart.dimmedUnless(picked == i, picked != null), ends[0], ends[1], width, StrokeCap.Round)
                    }
                }
            }
            Box(Modifier.width(gutter).height(HEIGHT)) {
                limits.forEachIndexed { i, limit ->
                    val says = stringResource(R.string.bp_limit, limit)
                    val from = (HEIGHT * down(limit.toDouble()) - line / 2).coerceIn(0.dp, HEIGHT - line)
                    Text(numbers[i], Modifier.align(Alignment.TopEnd).offset(y = from).semantics { contentDescription = says }, style = style, color = c.textSecondary)
                }
            }
        }
        ChartDays(points, Modifier.padding(end = gutter))
    }
}
