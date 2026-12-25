package club.touchtech.openmemeband.ui.trends

import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.dateRange
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.ActivitySyncer
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.InfoButton
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.QualityMark
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.lineHeight
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.ago
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.today.shortDay
import club.touchtech.openmemeband.ui.today.timeFormat
import club.touchtech.openmemeband.ui.today.weekdayLetter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** The UI locale, read so Compose recomposes when it changes. */
@Composable
@ReadOnlyComposable
internal fun uiLocale(): Locale = LocalConfiguration.current.locales[0]

@Composable
internal fun bandConnected(): Boolean {
    val link by LocalContext.current.bandManager.link.collectAsStateWithLifecycle()
    return link is LinkState.Connected
}

/** "7h 24m" / "28m", as the designs write durations. */
@Composable
internal fun hm(minutes: Int): String = formatMinutes(minutes)

@Composable
internal fun clock(seconds: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    timeFormat().format(Instant.ofEpochSecond(seconds).atZone(zone))

/** "Synced 4 min ago" (or lower-case, to follow another phrase); ticks every half minute. */
@Composable
internal fun syncText(status: ActivitySyncer.Status, lower: Boolean): String {
    val now = rememberMillis(30_000L)
    val last = status.lastSyncMillis
    return when {
        status.running -> stringResource(if (lower) R.string.trends_syncing_lower else R.string.trends_syncing)
        status.interrupted -> stringResource(R.string.traxk_sync_interrupted)
        last == null -> stringResource(if (lower) R.string.trends_never_synced_lower else R.string.trends_never_synced)
        else -> {
            stringResource(if (lower) R.string.trends_synced_lower else R.string.trends_synced, ago(last, now, short = true))
        }
    }
}

/**
 * A tile's title: 18 dp icon and a 15/800 label, the icon on the label's first line. In one of two tiles side by side it is as tall as the title
 * [beside] it, which may have one line more: the figures under the two are at one height.
 */
@Composable
internal fun TileTitle(@DrawableRes icon: Int, label: String, iconTint: Color, labelColor: Color = iconTint, beside: String? = null) {
    val style = Omb.text.tileLabel
    val measurer = rememberTextMeasurer()
    // With large text the two are one under the other.
    val other = beside.takeUnless { largeText }
    val asTall = Modifier.layout { title, constraints ->
        val own = title.measure(constraints)
        val room = Constraints(maxWidth = if (constraints.hasBoundedWidth) (constraints.maxWidth - (TITLE_ICON + TITLE_GAP).roundToPx()).coerceAtLeast(0) else Constraints.Infinity)
        layout(own.width, maxOf(own.height, other?.let { measurer.measure(it, style, constraints = room).size.height } ?: 0)) { own.placeRelative(0, 0) }
    }
    Row(asTall, horizontalArrangement = Arrangement.spacedBy(TITLE_GAP)) {
        Box(Modifier.height(lineHeight(style)), contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, Modifier.size(TITLE_ICON), tint = iconTint) }
        Text(label, style = style, color = labelColor)
    }
}

private val TITLE_ICON = 18.dp
private val TITLE_GAP = 6.dp

/** A card's [TileTitle] with its [quality]. */
@Composable
internal fun SealedTitle(@DrawableRes icon: Int, label: String, iconTint: Color, quality: MetricQuality?) = SealedTitle(quality) { TileTitle(icon, label, iconTint, Omb.colors.text) }

/** A card's [title] with its [quality] at the end of the line, or under it where the line has no room for both. */
@Composable
internal fun SealedTitle(quality: MetricQuality?, title: @Composable () -> Unit) =
    TextWithSide(Modifier.fillMaxWidth(), gap = 8.dp, oneLine = true, under = Alignment.Start, side = { Box { quality?.let { QualityMark(it) } } }, texts = title)

/**
 * The top of a card: [texts], which are its title and its figure, the [level] that says the figure in a word, and the button that explains
 * what [about] is, all three on the title's line. Where that has no room for the level, it goes under the texts.
 */
@Composable
internal fun TopWithLevel(about: String, onInfo: () -> Unit, level: @Composable () -> Unit = {}, texts: @Composable ColumnScope.() -> Unit) {
    val line = lineHeight(Omb.text.tileLabel)
    // The level is taller than the title. It rises over it, into the card's margin, and the title stands where those of the other cards do.
    val over = ((LEVEL_HEIGHT - line) / 2).coerceAtLeast(0.dp)
    val raised = Modifier.layout { top, constraints ->
        val all = top.measure(constraints)
        layout(all.width, all.height - over.roundToPx()) { all.placeRelative(0, -over.roundToPx()) }
    }
    Row(raised.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextWithSide(Modifier.weight(1f), gap = 6.dp, oneLine = true, beside = Alignment.Top, under = Alignment.Start, side = level) {
            Column(Modifier.saidAsOne().padding(top = over), verticalArrangement = Arrangement.spacedBy(8.dp), content = texts)
        }
        Box(Modifier.padding(top = over).height(line), contentAlignment = Alignment.Center) {
            InfoButton(stringResource(R.string.info_about, about), Omb.colors.textSecondary, onInfo)
        }
    }
}

/** How tall the word is that says a figure, at the usual text size. */
internal val LEVEL_HEIGHT = 28.dp

/** The tiles' figure: Bricolage 28. */
internal val tileFigure get() = Omb.text.figureL.copy(fontSize = 28.sp, letterSpacing = (-0.025).em)

/** What a card's figure is counted in, written small beside it. */
@Composable
internal fun FigureUnit(unit: String, modifier: Modifier) = Text(unit, modifier, style = Omb.text.meta.copy(fontWeight = FontWeight.Bold), color = Omb.colors.textSecondary)

/**
 * The bars of a card of Histórico with its days under them, alike on all cards. They are of [hue], or each of its own [color]. On a [tile], which is
 * half as wide, they stand closer, and a tap opens its page: there a day is touched with a hold and a slide. [said] is a value as it is told then.
 */
@Composable
internal fun TrendBars(
    t: Trends,
    values: List<Int?>,
    name: String,
    hue: Color,
    scale: (Int) -> Float,
    height: Dp = 48.dp,
    tile: Boolean = false,
    color: (Int) -> Color = { hue },
    said: @Composable (Int) -> String = { it.toString() },
) {
    val gap = if (tile) { if (t.roomy) 4.dp else 1.5.dp } else if (t.roomy) 6.dp else 2.dp
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DayBars(
            values, name, height, gap, corner = if (t.roomy) 6.dp else 2.dp, scale = scale, color = color, stub = hue.copy(alpha = 0.15f), tapToPick = !tile,
        ) { i -> barTip(t, i, values.getOrNull(i)?.let { said(it) }) }
        AxisLabels(t, gap)
    }
}

/** How tall a line of an axis is, in times its letters. */
internal const val AXIS_LINE = 4 / 3f

/** What the days under a chart are written in. */
internal val axisStyle get() = Omb.text.meta.copy(lineHeight = AXIS_LINE.em)

/**
 * The days under a chart: for a week a letter for each, for a longer period its first, middle and last date. The bars of a week share the width with
 * [gap] between them; without one it is a line, which goes from one edge to the other.
 */
@Composable
internal fun AxisLabels(t: Trends, gap: Dp? = null) {
    val c = Omb.colors.textSecondary
    val week = t.range == TrendRange.WEEK
    val days = if (week) t.days.map { weekdayLetter(it.date) } else ShortDate.DAY.format(uiLocale()).let { f -> listOf(t.days.first(), t.days[t.days.size / 2], t.days.last()).map { f.format(it.date) } }
    if (week && gap != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            days.forEach { Text(it, Modifier.weight(1f).forTheEye(), style = axisStyle, color = c, textAlign = TextAlign.Center) }
        }
    } else {
        LabelsAlong(days, axisStyle, c)
    }
}

/**
 * A row of bottom-aligned bars, one per day, which share the width. A day without data gets a faint stub.
 *
 * With [tip] the bars can be touched: a tap, or a hold and slide, picks a day and shows what [tip]
 * says about it. [tapToPick] false keeps plain taps for the tile the chart sits on.
 */
@Composable
internal fun DayBars(
    values: List<Int?>,
    name: String,
    height: Dp,
    gap: Dp,
    corner: Dp,
    scale: (Int) -> Float,
    color: (Int) -> Color,
    stub: Color,
    modifier: Modifier = Modifier,
    tapToPick: Boolean = true,
    /** The place of the one bar to tell from the others, drawn in [strong]. */
    chosen: Int? = null,
    strong: Color = Color.Unspecified,
    tip: (@Composable (Int) -> String?)? = null,
) {
    val bars: @Composable (Modifier, Int?) -> Unit = { rowModifier, picked ->
        Row(rowModifier.height(height).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Bottom) {
            values.forEachIndexed { i, v ->
                val h = if (v == null) 4.dp else (height * scale(v).coerceIn(0.08f, 1f))
                val shape = RoundedCornerShape(corner)
                Box(Modifier.weight(1f).height(h).clip(shape).background(if (v == null) stub else (if (i == chosen) strong else color(v)).dimmedUnless(i == picked, picked != null)))
            }
        }
    }
    if (tip == null) {
        bars(modifier, null)
    } else {
        // Nothing to read on any day: no hold either (it would dim the app over an empty chart).
        ChartScrub(slots = if (values.all { it == null }) 0 else values.size, name = name, tip = tip, modifier = modifier.fillMaxWidth(), tapToPick = tapToPick, mirrorInRtl = true) { picked ->
            bars(Modifier, picked)
        }
    }
}

/** What a touched bar says: its day, or for a quarter the week it averages ("3 – 9 Dec · 8,412 a day"). */
@Composable
internal fun barTip(t: Trends, index: Int, value: String?): String? {
    if (t.range != TrendRange.QUARTER) return dayTip(t, index, value)
    val first = t.days.getOrNull(index * 7)?.date ?: return null
    if (value == null) return null
    return stringResource(R.string.today_sub, dateRange(first, first.plusDays(6)), stringResource(R.string.traxk_trend_week_avg, value))
}

/** "Wed 23 · 8,412" (a week) or "3 Dec · 8,412" (a month): what a touched day of a trends chart says. */
@Composable
internal fun dayTip(t: Trends, index: Int, value: String?): String? {
    val day = t.days.getOrNull(index) ?: return null
    if (value == null) return null
    return stringResource(R.string.today_sub, dayOf(t, day.date), value)
}

/** One of the days that the page is about, and says at its top: "Wed 23" of a week, "3 Dec" of a longer time. */
@Composable
internal fun dayOf(t: Trends, day: LocalDate, inside: Boolean = false): String =
    if (t.range == TrendRange.WEEK) shortDay(day, inside) else ShortDate.DAY.format(uiLocale()).format(day)

/** A 40 dp round arrow button (previous / next period or night). */
@Composable
internal fun RoundNav(@DrawableRes icon: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Omb.colors.surfaceContainer)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
            .alpha(if (enabled) 1f else 0.38f),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), description, Modifier.size(22.dp), tint = Omb.colors.text)
    }
}
