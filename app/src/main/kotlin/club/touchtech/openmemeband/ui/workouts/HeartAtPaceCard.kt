package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.HeartAtPace
import club.touchtech.openmemeband.protocol.activity.HeartDrift
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.standingOut
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.SealedTitle
import java.time.ZoneId
import kotlin.math.abs

/**
 * What the heart rate of a run says next to its pace: how far it was from what the pace usually asks for ([heart]), and how far it rose from one half
 * of the run to the other ([drift]). Either can be missing. On a [treadmill] nobody measured the way. [onMonths] opens the same count month by month.
 */
@Composable
internal fun HeartAtPaceCard(heart: HeartAtPace?, drift: HeartDrift?, treadmill: Boolean, zone: ZoneId, onMonths: () -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().chartCard(OmbShapes.group).clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SealedTitle(R.drawable.ic_favorite, stringResource(R.string.hpace_title), c.heart, null)
        if (heart != null) {
            Text(
                when {
                    !heart.differs -> stringResource(R.string.hpace_usual)
                    heart.beats < 0 -> stringResource(R.string.hpace_less, -heart.beats)
                    else -> stringResource(R.string.hpace_more, heart.beats)
                },
                style = Omb.text.figureS, color = c.text,
            )
            Note(stringResource(R.string.hpace_to_run, stringResource(R.string.workouts_value_pace, pace(heart.paceS))))
            AtThisPace(heart, zone)
            PillButton(stringResource(R.string.months_title), onMonths, style = PillStyle.TONAL)
        }
        if (drift != null) {
            if (heart != null) Text(stringResource(R.string.hpace_halves), style = Omb.text.chip, color = c.text)
            val told = when (drift.kind) {
                HeartDrift.Kind.RISES -> stringResource(R.string.hpace_rises, drift.beats)
                HeartDrift.Kind.KEEPS -> stringResource(R.string.hpace_keeps)
                HeartDrift.Kind.FALLS -> stringResource(R.string.hpace_falls, -drift.beats)
            }
            if (heart != null) Note(told) else Text(told, style = Omb.text.cardTitle, color = c.text)
            val cells = listOf(R.string.hpace_first to drift.first, R.string.hpace_second to drift.second).map { (label, half) ->
                Measure(stringResource(label), stringResource(R.string.workouts_value_bpm, half.bpm), stringResource(R.string.workouts_value_pace, pace(half.paceS)))
            }
            MeasureGrid(cells, maxColumns = 2, labelColor = c.textSecondary, valueColor = c.text, rowGap = 14.dp)
        }
        Explain(
            *listOfNotNull(
                stringResource(R.string.hpace_how_line),
                if (heart == null) null else stringResource(R.string.hpace_how_alike),
                if (heart == null) null else stringResource(R.string.hpace_how_day, HeartAtPace.DIFFERS),
                if (drift == null) null else stringResource(R.string.hpace_how_halves),
                if (treadmill) stringResource(R.string.hpace_how_treadmill) else null,
                stringResource(R.string.hpace_how_limits),
            ).toTypedArray(),
        )
    }
}

/** A dot for what each run comes to at the pace of this one, which is the last, over the usual and the band in which one day differs from another. */
@Composable
private fun AtThisPace(heart: HeartAtPace, zone: ZoneId) {
    val c = Omb.colors
    val title = stringResource(R.string.hpace_alike)
    val each = heart.each
    val dashes = c.textSecondary.copy(alpha = 0.7f)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // The usual is in the middle, and the furthest run touches the edge.
    val reach = each.maxOf { abs(it.bpm - heart.usual) }.coerceAtLeast(HeartAtPace.DIFFERS)
    Text(title, style = Omb.text.chip, color = c.text)
    ChartScrub(
        slots = each.size,
        name = title,
        tip = { i -> each.getOrNull(i)?.let { stringResource(R.string.workouts_value_level, dayName(it.start, zone), stringResource(R.string.workouts_value_bpm, it.bpm)) } },
        modifier = Modifier.fillMaxWidth(),
        mirrorInRtl = true,
    ) { picked ->
        Canvas(Modifier.fillMaxWidth().height(80.dp)) {
            val big = 6.dp.toPx()
            fun y(beats: Int) = size.height / 2 - (size.height / 2 - big) * beats / reach
            val band = y(1 - HeartAtPace.DIFFERS) - y(HeartAtPace.DIFFERS - 1)
            drawRoundRect(c.heart.copy(alpha = 0.14f), Offset(0f, (size.height - band) / 2), Size(size.width, band), CornerRadius(big))
            drawLine(dashes, Offset(0f, y(0)), Offset(size.width, y(0)), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(big, 4.dp.toPx())))
            each.forEachIndexed { i, run ->
                val strong = if (picked != null) i == picked else i == each.lastIndex
                val x = size.width * ((if (rtl) each.lastIndex - i else i) + 0.5f) / each.size
                drawCircle(c.heart.standingOut(i == each.lastIndex, i == picked, picked != null), if (strong) big else 4.dp.toPx(), Offset(x, y(run.bpm - heart.usual)))
            }
        }
    }
    LabelsAlong(listOf(dayName(each.first().start, zone), stringResource(R.string.wfall_this)), Omb.text.meta, c.textSecondary)
    Note(stringResource(R.string.wcal_usual, stringResource(R.string.workouts_value_bpm, heart.usual), counted(R.plurals.count_workouts, heart.others)))
    Note(stringResource(R.string.hpace_band, HeartAtPace.DIFFERS - 1))
}
