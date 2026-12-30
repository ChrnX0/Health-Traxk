package club.touchtech.openmemeband.ui.cpap

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.PausePulse
import club.touchtech.openmemeband.ui.components.WholeLines
import club.touchtech.openmemeband.ui.theme.Omb

/** The least that the height of the chart stands for, in beats a minute, so that a steady pulse doesn't look like it swings. */
private const val LEAST_SPAN = 20f

/** Beats further apart than this, in ms, have nothing drawn between them. */
private const val HOLE_MS = 4_000L

/** The pulse around one pause, with the pause shaded, and under it from how many to how many beats a minute it went. */
@Composable
internal fun PauseTrace(pulse: PausePulse) = Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val c = Omb.colors
    val points = pulse.points
    if (points.isEmpty()) {
        WholeLines(stringResource(R.string.cpap_pulse_none), style = Omb.text.rowSub, color = c.textSecondary)
        return@Column
    }
    val low = points.minOf { it.bpm }
    val high = points.maxOf { it.bpm }
    Canvas(Modifier.fillMaxWidth().height(56.dp)) {
        val span = maxOf((high - low).toFloat(), LEAST_SPAN)
        val middle = (high + low) / 2f
        val pad = 3.dp.toPx()
        fun x(at: Long) = size.width * (at - pulse.from) / (pulse.to - pulse.from)
        fun y(bpm: Int) = size.height / 2 - (bpm - middle) / span * (size.height - 2 * pad)
        val wide = maxOf(x(pulse.pauseTo) - x(pulse.pauseFrom), 2.dp.toPx())
        drawRect(c.textSecondary.copy(alpha = 0.22f), Offset(x(pulse.pauseFrom), 0f), Size(wide, size.height))
        val line = Path()
        points.forEachIndexed { i, point ->
            if (i == 0 || point.atMs - points[i - 1].atMs > HOLE_MS) line.moveTo(x(point.atMs), y(point.bpm)) else line.lineTo(x(point.atMs), y(point.bpm))
        }
        drawPath(line, c.text, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    WholeLines(stringResource(R.string.cpap_pulse_range, low, high), style = Omb.text.rowSub, color = c.textSecondary)
}
