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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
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
import club.touchtech.openmemeband.ui.components.QualityMark
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.ago
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.Instant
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

/** A tile's title: 18 dp icon and a 15/800 label. */
@Composable
internal fun TileTitle(@DrawableRes icon: Int, label: String, iconTint: Color, labelColor: Color = iconTint) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = iconTint)
        Text(label, style = Omb.text.tileLabel, color = labelColor)
    }
}

/** A card's [TileTitle] with its [quality]. */
@Composable
internal fun SealedTitle(@DrawableRes icon: Int, label: String, iconTint: Color, quality: MetricQuality?) = SealedTitle(quality) { TileTitle(icon, label, iconTint, Omb.colors.text) }

/** A card's [title] with its [quality] at the end of the line, or under it where the line has no room for both. */
@Composable
internal fun SealedTitle(quality: MetricQuality?, title: @Composable () -> Unit) =
    TextWithSide(Modifier.fillMaxWidth(), gap = 8.dp, oneLine = true, under = Alignment.Start, side = { Box { quality?.let { QualityMark(it) } } }, texts = title)

/**
 * The top of a card: [texts], which are its title and its figure, the [level] that says the figure in a word, and the button that explains
 * what [about] is. Where the title's line has no room for the level, it goes under them.
 */
@Composable
internal fun TopWithLevel(about: String, level: @Composable () -> Unit, onInfo: () -> Unit, texts: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        // As tall as the button, for the word to stay level with it.
        val side: @Composable () -> Unit = { Box(Modifier.heightIn(min = 32.dp), contentAlignment = Alignment.Center) { level() } }
        TextWithSide(Modifier.weight(1f), gap = 6.dp, oneLine = true, beside = Alignment.Top, under = Alignment.Start, side = side) {
            Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp), content = texts)
        }
        InfoButton(stringResource(R.string.info_about, about), Omb.colors.textSecondary, onInfo)
    }
}

/** The tiles' figure: Bricolage 28. */
internal val tileFigure get() = Omb.text.figureL.copy(fontSize = 28.sp, letterSpacing = (-0.025).em)

/**
 * A row of bottom-aligned bars, one per day. A day without data gets a faint stub. When [barWidth]
 * is set the bars have that width (SpO₂ dots), otherwise they share the row.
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
    barWidth: Dp? = null,
    tapToPick: Boolean = true,
    /** The place of the one bar to tell from the others, drawn in [strong]. */
    chosen: Int? = null,
    strong: Color = Color.Unspecified,
    tip: (@Composable (Int) -> String?)? = null,
) {
    val width = if (barWidth == null) Modifier.fillMaxWidth() else Modifier
    val bars: @Composable (Modifier, Int?) -> Unit = { rowModifier, picked ->
        Row(rowModifier.height(height).then(width), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Bottom) {
            values.forEachIndexed { i, v ->
                val h = if (v == null) 4.dp else (height * scale(v).coerceIn(0.08f, 1f))
                val shape = RoundedCornerShape(corner)
                val w = if (barWidth != null) Modifier.width(barWidth) else Modifier.weight(1f)
                Box(w.height(h).clip(shape).background(if (v == null) stub else (if (i == chosen) strong else color(v)).dimmedUnless(i == picked, picked != null)))
            }
        }
    }
    if (tip == null) {
        bars(modifier, null)
    } else {
        // Nothing to read on any day: no hold either (it would dim the app over an empty chart).
        ChartScrub(slots = if (values.all { it == null }) 0 else values.size, name = name, tip = tip, modifier = modifier.then(width), tapToPick = tapToPick, mirrorInRtl = true) { picked ->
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

/** "Wed · 8,412" (a week) or "3 Dec · 8,412" (a month): what a touched day of a trends chart says. */
@Composable
internal fun dayTip(t: Trends, index: Int, value: String?): String? {
    val day = t.days.getOrNull(index) ?: return null
    if (value == null) return null
    val locale = uiLocale()
    val name = if (t.range == TrendRange.WEEK) {
        day.date.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, locale)
    } else {
        ShortDate.DAY.format(locale).format(day.date)
    }
    return stringResource(R.string.today_sub, name, value)
}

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
