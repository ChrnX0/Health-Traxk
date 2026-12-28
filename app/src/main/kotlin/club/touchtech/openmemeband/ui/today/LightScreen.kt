package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.LightDay
import club.touchtech.openmemeband.protocol.activity.LightMovement
import club.touchtech.openmemeband.protocol.features.LightMovementSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.band.rememberNow
import club.touchtech.openmemeband.ui.components.DataTableSheet
import club.touchtech.openmemeband.ui.components.EvenColumns
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureText
import club.touchtech.openmemeband.ui.components.OmbTopBar
import club.touchtech.openmemeband.ui.components.PageCards
import club.touchtech.openmemeband.ui.components.PageColumn
import club.touchtech.openmemeband.ui.components.TableButton
import club.touchtech.openmemeband.ui.components.TableRow
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.nameOfCell
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import club.touchtech.openmemeband.ui.theme.goTo
import club.touchtech.openmemeband.ui.trends.SealedTitle
import java.time.LocalDate
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** The light and the movement of a day, and under it the two weeks up to it. */
@Composable
internal fun LightScreen(day: LocalDate?, vm: LightViewModel = viewModel()) {
    val navigator = nav
    val today = currentDate()
    val still = LocalReduceMotion.current
    val title = stringResource(R.string.light_title)
    PageColumn(title, Modifier.background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        // A fresh pager, should the screen stay open past midnight.
        key(today) {
            val pager = rememberPagerState(initialPage = Period.DAY.pageOf(day ?: today, today)) { Period.DAY.pages }
            val scope = rememberCoroutineScope()
            val shown = Period.DAY.startAt(pager.currentPage, today)
            val show: (LocalDate) -> Unit = { date -> scope.launch { pager.goTo(Period.DAY.pageOf(date, today), still) } }
            Shows(shown)
            OmbTopBar(
                title = title,
                onBack = { navigator.back() },
                subtitle = dayName(shown),
                actions = {
                    PeriodArrows(Period.DAY, canPrevious = pager.currentPage > 0, canNext = shown < today) { step -> show(shown.plusDays(step.toLong())) }
                },
            )
            HorizontalPager(pager, Modifier.page(), key = { it }, verticalAlignment = Alignment.Top) { page ->
                DayPage(vm, Period.DAY.startAt(page, today), today, show)
            }
        }
    }
}

@Composable
private fun DayPage(vm: LightViewModel, date: LocalDate, today: LocalDate, onDay: (LocalDate) -> Unit, features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val day = lightDayOf(date, vm)
    val weeksFlow = remember(date) { vm.weeks(date) }
    val weeks by weeksFlow.collectAsStateWithLifecycle(remember(date) { vm.cachedWeeks(date) })
    val band by features.bandSettings.collectAsStateWithLifecycle()
    val measuring = band[SettingKind.LIGHT_AND_MOVEMENT]?.let { LightMovementSettings.read(it).enabled }
    // The hour under way, when this day has one.
    val hour = rememberNow(60_000L).hour.takeIf { date == today }
    var table by rememberSaveable { mutableStateOf(false) }
    PageCards {
        val d = day ?: return@PageCards
        val light = d.light
        if (light == null) {
            item(key = "empty") { EmptyCard(measuring) }
        } else {
            item(key = "light") { LightCard(light) }
            item(key = "chart") { LightChartCard(d, light) }
            if (light.quality.usable) item(key = "levels") { LevelsCard(light.levels) }
        }
        d.night?.let { night -> item(key = "night") { NightLightCard(d, night) } }
        if (d.movement.any { it != null }) item(key = "movement") { MovementCard(d, hour) }
        if (light != null) item(key = "table") { TableButton({ table = true }) }
        weeks?.let { twoWeeks(it, today, onDay) }
        item(key = "option") {
            val state = when (measuring) {
                true -> R.string.control_on
                false -> R.string.settings_off
                null -> R.string.light_on_sub
            }
            SettingsLink(R.drawable.ic_settings, stringResource(R.string.light_on), stringResource(state)) {
                navigator.turnTo(Route.SettingsSub(SettingsPage.LIGHT_MOVEMENT))
            }
        }
    }
    if (table && day?.light != null) HoursTable(day, hour) { table = false }
}

/** On a day without a minute measured: what is missing is the option, as far as this app knows, unless the band says that it is on. */
@Composable
private fun EmptyCard(measuring: Boolean?) = DetailCard {
    Text(stringResource(R.string.h_no_data_title), style = Omb.text.cardTitle, color = Omb.colors.text)
    Text(stringResource(if (measuring == true) R.string.h_no_data_body else R.string.light_off), style = Omb.text.body, color = Omb.colors.textSecondary)
}

@Composable
private fun LightCard(light: LightMovement.Day) {
    val c = Omb.colors
    val clock = rememberClock()
    DetailCard {
        SealedTitle(R.drawable.ic_light_mode, stringResource(R.string.light_got), c.energy, light.quality)
        if (light.quality.usable) {
            val brightest = light.brightest
            // Nought all day long is not brighter at one hour than at another.
            val brightestAt = if (brightest.light > 0) stringResource(R.string.light_brightest_at, clock.at(brightest.time)) else stringResource(R.string.light_brightest)
            FigureOf(formatMinutes(light.brightMinutes), stringResource(R.string.light_of_bright), c.text, size = 48)
            val firstBright = light.firstBright?.let { stringResource(R.string.light_first_bright) to clock.at(it) }
            HeroStats(c.text, *listOfNotNull(firstBright, brightestAt to luxText(brightest.light)).toTypedArray())
        } else {
            Text(stringResource(R.string.light_few), style = Omb.text.body, color = c.textSecondary)
        }
        Explain(
            stringResource(R.string.light_how_lux), stringResource(R.string.light_how_bright),
            stringResource(R.string.light_how_wrist), stringResource(R.string.light_how_compare),
        )
    }
}

private val CHART_HEIGHT = 140.dp

/** The top of a chart of light, in [LOG] parts of a power of ten: 100,000 lux, more than the band can say. */
internal const val LIGHT_TOP = 5_000
private const val LOG = 1_000

/** Half of the quarter of an hour that each point of the line stands for. */
private const val HALF = 450

/** How far up the chart [lux] is: each fifth of it is light ten times as strong, so that a dark bedroom and the midday sun fit in one drawing. */
internal fun lightOnChart(lux: Int): Int = (log10(lux + 1.0) * LOG).roundToInt()

@Composable
private fun LightChartCard(day: LightDay, light: LightMovement.Day) {
    val c = Omb.colors
    val clock = rememberClock()
    val start = day.date.atStartOfDay(currentZone()).toEpochSecond()
    val shade = c.sleep.copy(alpha = 0.22f)
    val limit = c.textSecondary.copy(alpha = 0.6f)
    val points = remember(day) { day.lux.map { (second, lux) -> second to lightOnChart(lux) } }
    val limits = listOf(LightMovement.BRIGHT_LUX, LightMovement.EVENING_LUX)
    val names = limits.map(::formatInt)
    val gutter = labelWidth(names, Omb.text.meta) + 8.dp
    val line = with(LocalDensity.current) { Omb.text.meta.fontSize.toDp() } * 1.4f
    DetailCard {
        CardHeader(stringResource(R.string.today_through_day))
        Row {
            Box(Modifier.width(gutter).height(CHART_HEIGHT)) {
                limits.forEachIndexed { i, lux ->
                    val top = CHART_HEIGHT * (1 - lightOnChart(lux) / LIGHT_TOP.toFloat()) - line / 2
                    Text(names[i], Modifier.padding(top = top).forTheEye(), style = Omb.text.meta, color = c.textSecondary, maxLines = 1)
                }
            }
            ChartWithAxis(c.textSecondary, Modifier.weight(1f)) {
                Box {
                    day.asleep.forEach { SpanBehind((it.start - start).coerceAtLeast(0).toInt(), (it.end - start).coerceAtMost(86_400).toInt(), shade, CHART_HEIGHT) }
                    DayLine(
                        listOf(LineSeries(points, c.energy, gap = readingGap(points), range = c.energy.copy(alpha = 0.3f), bucket = 2 * HALF)),
                        0f, LIGHT_TOP.toFloat(), CHART_HEIGHT, stringResource(R.string.light_day_chart),
                        referenceColor = limit,
                        limits = limits.map { lightOnChart(it).toFloat() },
                        marks = listOfNotNull(light.brightest.takeIf { it.light > 0 }?.let { DayMark((it.time - start).toInt(), lightOnChart(it.light), filled = true) }),
                        lead = gutter,
                    ) { second, _ ->
                        val from = second - HALF
                        val to = second + HALF
                        val within = day.lux.filter { it.first in from until to }.map { it.second }
                        val hours = stringResource(R.string.today_time_range, clock.ofDay(day.date, from), clock.ofDay(day.date, to))
                        stringResource(R.string.today_sub, hours, luxText(within.min(), within.max()))
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LegendItem(limit, stringResource(R.string.light_line_bright, names[0]), line = true)
            LegendItem(limit, stringResource(R.string.light_line_evening, names[1]), line = true)
            if (day.asleep.isNotEmpty()) LegendItem(shade, stringResource(R.string.stand_key_asleep))
        }
        Explain(stringResource(R.string.light_how_line), stringResource(R.string.light_how_scale))
    }
}

/** One hue, stronger with the light. On the card of each theme these four are apart enough to be told from one another. */
private val LEVEL_ALPHAS = listOf(0.53f, 0.68f, 0.84f, 1f)
private val LEVEL_NAMES = listOf(R.string.light_level_dark, R.string.light_level_low, R.string.light_level_medium, R.string.light_level_bright)

@Composable
private fun LevelsCard(minutes: List<Int>) {
    val c = Omb.colors
    val colors = LEVEL_ALPHAS.map { c.energy.copy(alpha = it) }
    val ends = LightMovement.LEVEL_ENDS
    DetailCard {
        CardHeader(stringResource(R.string.light_levels), stringResource(R.string.light_awake))
        ShareBar(minutes.zip(colors) { of, color -> of.toFloat() to color }, 16.dp, 3.dp, roundEach = false)
        LEVEL_NAMES.forEachIndexed { i, name ->
            val range = when (i) {
                0 -> stringResource(R.string.light_lux_up_to, formatInt(ends[0]))
                ends.size -> stringResource(R.string.light_lux_from, formatInt(ends[i - 1] + 1))
                else -> luxText(ends[i - 1] + 1, ends[i])
            }
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Swatch(colors[i], size = 14.dp)
                TextWithSide(
                    Modifier.weight(1f), gap = 8.dp, below = 0.dp,
                    side = { Text(formatMinutes(minutes[i]), style = Omb.text.rowTitle.copy(fontWeight = FontWeight.Bold), color = c.text) },
                ) {
                    Column {
                        WholeText(stringResource(name), style = Omb.text.rowTitle, color = c.text)
                        WholeText(range, style = Omb.text.rowSub, color = c.textSecondary)
                    }
                }
            }
        }
        Explain(stringResource(R.string.light_how_levels))
    }
}

/** The light of the [night] that [day] began with and of the hours before it. On the night's own page [onDay] opens the whole day. */
@Composable
internal fun NightLightCard(day: LightDay, night: LightMovement.Night, clock: Clock = rememberClock(), onDay: (() -> Unit)? = null) {
    val c = Omb.colors
    DetailCard {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SealedTitle(R.drawable.ic_light_mode, stringResource(R.string.light_night), c.energy, night.quality)
            if (onDay == null) {
                val hours = stringResource(R.string.today_asleep_range, clock.at(day.slept.first().start), clock.at(day.slept.last().end))
                Text(hours, style = noteStyle(), color = c.textSecondary)
            }
        }
        EvenColumns(if (largeText) 1 else 2, gap = 12.dp) {
            StretchColumn(stringResource(R.string.light_evening, (LightMovement.EVENING_SECONDS / 3_600).toInt()), night.evening, LightMovement.EVENING_LUX, null)
            StretchColumn(stringResource(R.string.stand_key_asleep), night.asleep, LightMovement.ASLEEP_LUX, clock)
        }
        Explain(stringResource(R.string.light_how_median), stringResource(R.string.light_how_recommended))
        if (onDay != null) TextButton(onClick = onDay, Modifier.inLine()) { Text(stringResource(R.string.light_whole_day)) }
    }
}

/** The light of some hours beside the [most] recommended for them, and with a [clock] when it was at its strongest. */
@Composable
private fun StretchColumn(name: String, light: LightMovement.Stretch?, most: Int, clock: Clock?) {
    val c = Omb.colors
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, Modifier.nameOfCell(), style = noteStyle(), color = c.textSecondary)
        FigureText(light?.let { luxText(it.median) }, OmbType.figureM, c.text, told = true)
        val says = when {
            light == null -> stringResource(R.string.active_few)
            light.above == 0 -> stringResource(R.string.light_never_above, luxText(most))
            else -> {
                val above = stringResource(R.string.light_above, luxText(most), formatMinutes(light.above))
                if (clock == null) above else stringResource(R.string.light_brightest_then, above, luxText(light.brightest.light), clock.at(light.brightest.time))
            }
        }
        Text(says, style = Omb.text.rowSub, color = c.textSecondary)
    }
}

@Composable
private fun MovementCard(day: LightDay, now: Int?) {
    val c = Omb.colors
    val clock = rememberClock()
    val hours = day.movement
    val most = hours.maxOf { it ?: 0 }
    DetailCard {
        CardHeader(
            stringResource(R.string.light_movement),
            if (most > 0) stringResource(R.string.today_peak_at, formatInt(most), clock.hour(hours.indexOf(most))) else null,
        )
        ChartWithAxis(c.textSecondary) {
            val bars = hourBars(hours, now, ahead = c.textSecondary.copy(alpha = 0.2f), none = c.move.copy(alpha = 0.3f)) { c.move }
            Bars(bars, 120.dp, stringResource(R.string.light_movement_hours)) { hour ->
                if (now != null && hour > now) null else hourTip(clock, hour, hours[hour]?.let(::formatInt) ?: stringResource(R.string.today_no_readings))
            }
        }
        day.light?.takeIf { it.quality.usable }?.movement?.let { Text(stringResource(R.string.light_movement_average, formatInt(it)), style = Omb.text.body, color = c.text) }
        Explain(stringResource(R.string.light_how_movement))
    }
}

/** The hours of [day] in words, up to the one of [now]. */
@Composable
private fun HoursTable(day: LightDay, now: Int?, onDismiss: () -> Unit) {
    val clock = rememberClock()
    val start = day.date.atStartOfDay(currentZone())
    val lux = remember(day, start) { day.lux.groupBy({ start.plusSeconds(it.first.toLong()).hour }) { it.second } }
    val rows = (0..(now ?: 23)).map { hour ->
        val parts = listOfNotNull(
            lux[hour]?.let { stringResource(R.string.light_row_light, luxText(it.min(), it.max())) },
            day.movement[hour]?.let { stringResource(R.string.light_row_movement, formatInt(it)) },
        )
        TableRow(clock.hour(hour), if (parts.isEmpty()) stringResource(R.string.today_no_readings) else parts.joinToString("\u00A0· "))
    }
    DataTableSheet(stringResource(R.string.today_by_hour), rows, onDismiss)
}

/** "120 lux", or "120 to 22,000 lux" for light that changed. */
@Composable
internal fun luxText(low: Int, high: Int = low): String = when {
    low < high -> stringResource(R.string.light_lux_range, formatInt(low), formatInt(high))
    low >= LightMovement.MOST_LUX -> stringResource(R.string.light_lux_from, formatInt(low))
    else -> stringResource(R.string.light_lux, formatInt(low))
}
