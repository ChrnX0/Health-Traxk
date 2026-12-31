package club.touchtech.openmemeband.ui.today

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.FigureText
import club.touchtech.openmemeband.ui.components.OnFirstLine
import club.touchtech.openmemeband.ui.components.TextWithIcon
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.nameOfCell
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.LocalDate

/** Previous / next arrows for a detail screen's top bar; next is greyed on the period holding today. */
@Composable
fun PeriodArrows(period: Period, canPrevious: Boolean, canNext: Boolean, onShift: (Int) -> Unit) {
    val (prev, next) = when (period) {
        Period.DAY -> R.string.today_prev_day to R.string.today_next_day
        Period.WEEK -> R.string.today_prev_week to R.string.today_next_week
        Period.MONTH -> R.string.today_prev_month to R.string.today_next_month
    }
    ArrowButton(R.drawable.ic_chevron_left, stringResource(prev), enabled = canPrevious) { onShift(-1) }
    ArrowButton(R.drawable.ic_chevron_right, stringResource(next), enabled = canNext) { onShift(1) }
}

@Composable
private fun ArrowButton(@DrawableRes icon: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description }
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = Omb.colors.text)
    }
}

/** A card of a detail page. */
@Composable
fun DetailCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().chartCard(OmbShapes.group).clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

/** "By hour" on the left, a note ("Peak 1,520 at 14:00") or a legend on the right. */
@Composable
fun CardHeader(title: String, note: String? = null) = TextWithSide(
    Modifier.fillMaxWidth(), gap = 8.dp, below = 0.dp, oneLine = largeText, under = Alignment.Start,
    side = { if (note != null) Text(note, style = Omb.text.note, color = Omb.colors.textSecondary) },
) {
    WholeText(title, style = Omb.text.cardTitle, color = Omb.colors.text)
}

/** A small figure card in a 2-up grid (Distance, Active calories…), with what there is to say of the figure [under] it. */
@Composable
fun StatCard(@DrawableRes icon: Int, label: String, value: String?, modifier: Modifier = Modifier, tint: Color = Omb.colors.primary, under: @Composable () -> Unit = {}) {
    val c = Omb.colors
    Column(
        modifier.clip(OmbShapes.tile).background(c.surfaceContainer).saidAsOne().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TextWithIcon(icon, tint, label, Omb.text.chip, c.text, Modifier.nameOfCell(), size = 16.dp)
        FigureText(value, Omb.text.figureM, c.text)
        under()
    }
}

/** An outlined link to a settings page or sheet ("Measuring and alerts"). */
@Composable
fun SettingsLink(@DrawableRes icon: Int, title: String, subtitle: String, onClick: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(OmbShapes.group)
            .border(1.dp, c.textSecondary.copy(alpha = 0.3f), OmbShapes.group)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = c.primary)
        TextWithSide(Modifier.weight(1f), gap = 14.dp, side = { Chevron() }) {
            Column {
                WholeText(title, style = Omb.text.rowTitle, color = c.text)
                WholeText(subtitle, style = Omb.text.rowSub, color = c.textSecondary)
            }
        }
    }
}

/** One spot reading taken on the band ("Stress check on the band · 34"). */
@Composable
fun SpotCard(title: String, time: String, value: String) {
    val c = Omb.colors
    TextWithSide(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).saidAsOne().padding(horizontal = 16.dp, vertical = 14.dp),
        side = { Text(value, style = Omb.text.figureS, color = c.text) },
    ) {
        Column {
            WholeText(title, style = Omb.text.rowTitle, color = c.text)
            WholeText(time, style = Omb.text.rowSub, color = c.textSecondary)
        }
    }
}

/** A rounded icon disc (row leads). */
@Composable
fun Disc(@DrawableRes icon: Int, container: Color, content: Color, size: Dp = 36.dp, radius: Dp = 12.dp, iconSize: Dp = 20.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(radius)).background(container), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(iconSize), tint = content)
    }
}

/** The "nothing recorded" card on a detail screen. When it is [explained], what follows says why, and no sync would bring it. */
@Composable
fun NoDataCard(title: String = stringResource(R.string.h_no_data_title), explained: Boolean = false) {
    if (explained) EmptyCard(title) else EmptyCard(title, stringResource(R.string.h_no_data_body))
}

/** A legend entry: swatch and label. */
@Composable
fun LegendItem(color: Color, label: String, line: Boolean = false) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OnFirstLine(Omb.text.note) { Swatch(color, line = line) }
        Text(label, style = Omb.text.note, color = Omb.colors.textSecondary)
    }
}

/** The [name] of a part of a whole, with the [color] that it has in the bar or the chart above. */
@Composable
internal fun PartName(name: String, color: Color) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    OnFirstLine(Omb.text.rowTitle) { Swatch(color) }
    WholeText(name, style = Omb.text.rowTitle, color = Omb.colors.text)
}

/**
 * What there is to [tell] of a part of a whole, with the [color] that it has in the bar or the chart above, where it may be a [line].
 * What has none there keeps its room, so that the names of all of them begin on one line.
 */
@Composable
internal fun OfPart(color: Color?, line: Boolean = false, tell: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().saidAsOne(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OnFirstLine(Omb.text.rowTitle) { Swatch(color ?: Color.Transparent, line = line) }
        tell()
    }

/**
 * One part of a whole, under the ShareBar that shares it out: its [name] with the [color] it has there, what there is to say [about] it and [under] that,
 * and its [figure] at the end of the row, or with large text of the name's line.
 */
@Composable
internal fun PartLine(name: String, color: Color, about: String? = null, figure: String? = null, under: @Composable () -> Unit = {}) =
    OfPart(color) {
        val c = Omb.colors
        val title = @Composable { WholeText(name, style = Omb.text.rowTitle, color = c.text) }
        val value = @Composable { if (figure != null) Text(figure, style = Omb.text.figureS, color = c.text) }
        // At the top, so that the name keeps to the line of its colour where the figure is the taller of the two.
        TextWithSide(Modifier.weight(1f), gap = 8.dp, below = 0.dp, beside = Alignment.Top, side = { if (!largeText) value() }) {
            Column {
                if (largeText && figure != null) BothEnds(start = title, end = value) else title()
                if (about != null) WholeText(about, style = Omb.text.rowSub, color = c.textSecondary)
                under()
            }
        }
    }

/** One day of a week chart. */
data class WeekBar(val date: LocalDate, val value: Int?, val color: Color)

/**
 * The "This week" bars: up to [height] tall, scaled to the week's best day (or the goal, when the
 * goal line shows). Days without a value get a flat 6 dp stub. With [tip], touching a bar shows
 * what [tip] says about that day.
 */
@Composable
fun WeekBars(
    bars: List<WeekBar>,
    selected: LocalDate,
    height: Dp,
    description: String,
    goal: Int? = null,
    goalColor: Color? = null,
    tip: (@Composable (WeekBar) -> String?)? = null,
) {
    val c = Omb.colors
    val top = (listOfNotNull(bars.mapNotNull { it.value }.maxOrNull(), goal.takeIf { goalColor != null }).maxOrNull() ?: 1).coerceAtLeast(1)
    val gap = 8.dp
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChartScrub(
            slots = if (tip == null) 0 else bars.size,
            name = description,
            tip = { i -> bars.getOrNull(i)?.let { tip?.invoke(it) } },
            modifier = Modifier.fillMaxWidth(),
            mirrorInRtl = true,
        ) { picked ->
            Box(Modifier.fillMaxWidth().height(height)) {
                Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Bottom) {
                    bars.forEachIndexed { i, b ->
                        if (b.value == null || b.value <= 0) {
                            Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(c.textSecondary.copy(alpha = 0.2f)))
                        } else {
                            val h = (height * (b.value / top.toFloat())).coerceAtLeast(10.dp)
                            Box(Modifier.weight(1f).height(h).clip(RoundedCornerShape(10.dp)).background(b.color.dimmedUnless(i == picked, picked != null)))
                        }
                    }
                }
                if (goal != null && goalColor != null) {
                    Canvas(Modifier.fillMaxWidth().height(height)) {
                        val y = size.height * (1 - goal / top.toFloat())
                        drawLine(goalColor, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            bars.forEach { b ->
                val isSelected = b.date == selected
                Text(
                    weekdayLetter(b.date),
                    style = if (isSelected) Omb.text.tag else Omb.text.meta,
                    color = if (isSelected) c.primary else c.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).forTheEye(),
                )
            }
        }
    }
}

/** A translucent band behind a chart, from [from] to [to] seconds of the day (the SpO₂ sleep span). */
@Composable
fun SpanBehind(from: Int, to: Int, color: Color, height: Dp) {
    Canvas(Modifier.fillMaxWidth().height(height)) {
        val x0 = size.width * from / 86_400f
        val x1 = size.width * to / 86_400f
        if (x1 > x0) drawRoundRect(color, Offset(x0, 0f), Size(x1 - x0, size.height), CornerRadius(10.dp.toPx()))
    }
}
