package club.touchtech.openmemeband.ui.today

import club.touchtech.openmemeband.protocol.activity.BodyEnergy
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.ActiveWeek
import club.touchtech.openmemeband.protocol.activity.TodayCardOrder
import club.touchtech.openmemeband.health.Counted
import club.touchtech.openmemeband.health.LightDay
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.ui.components.FigureWithNotes
import club.touchtech.openmemeband.ui.components.InfoChip
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.AdaptiveCards
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.health.DayData
import club.touchtech.openmemeband.ui.health.SleepNight
import club.touchtech.openmemeband.health.NightScore
import club.touchtech.openmemeband.health.recordedSleepMinutes
import club.touchtech.openmemeband.protocol.activity.MissingReadings
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import java.time.LocalDate
import java.time.LocalTime

/** SpO2 below this counts as low (the designs' "Below 93%"). */
const val SPO2_LOW = 93

/** Two tiles that share a row when one follows the other. */
private val SIDE_BY_SIDE = setOf("oxygen", "stress")

private val HEALTH_TILES = SIDE_BY_SIDE + "energy" + "heart"

/**
 * The tiles of a day in the user's [order], row by row. Not every band sends its [energy], [light] is measured only when asked for, and
 * a tile that is always empty only takes room.
 */
internal fun tileRows(order: List<String>, hidden: Set<String>, energy: Boolean, light: Boolean): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    for (tile in TodayCardOrder.normalize(order)) {
        val above = rows.lastOrNull()?.singleOrNull()
        when {
            tile in hidden || (tile == "energy" && !energy) || (tile == "light" && !light) -> Unit
            tile in SIDE_BY_SIDE && above in SIDE_BY_SIDE -> rows[rows.lastIndex] = listOf(above!!, tile)
            else -> rows += listOf(tile)
        }
    }
    return rows
}

/** What the tiles have to show of a day: [data] as it is stored, with what the band is [live] sending or [counted] last. */
internal class TileData(
    val data: DayData, val extras: DayExtras?, val live: RealtimeStats?, val counted: Counted?, val isToday: Boolean, val standingGoal: Int, val light: LightDay?,
)

/** One of the [tileRows]. */
@Composable
internal fun TileRow(tiles: List<String>, day: TileData) {
    if (tiles.size == 2) AdaptiveCards({ DayTile(tiles[0], day, it) }, { DayTile(tiles[1], day, it) }) else DayTile(tiles.single(), day, Modifier.fillMaxWidth())
}

@Composable
private fun DayTile(tile: String, day: TileData, modifier: Modifier) {
    val d = day.data
    when (tile) {
        "sleep" -> SleepSummary(d.date, day.extras?.night, day.extras?.inputs?.sleepMin, day.extras?.nightScore, day.extras?.noNight)
        "activity" -> StepsTile(d, day.live, day.isToday, day.standingGoal)
        "active" -> ActiveTile(d.date, modifier)
        "light" -> day.light?.let { LightTile(it, modifier) }
        "energy" -> remember(d) { BodyEnergy.of(d.energy) }?.let { EnergyTile(d, it, modifier) }
        "heart" -> HeartTile(d, day.live?.heartRate, d.lastPulse(day.counted), modifier.height(IntrinsicSize.Min))
        "oxygen" -> Spo2Tile(d, modifier)
        "stress" -> StressTile(d, modifier)
    }
}

/** The day's measurements one under the other, each kind under its title. */
@Composable
internal fun HealthTiles(rows: List<List<String>>, day: TileData) {
    rows.forEachIndexed { i, row ->
        val tile = row.first()
        key(tile) {
            if (tile == "activity") SectionTitle(stringResource(R.string.traxk_activity_overview))
            if (tile in HEALTH_TILES && rows.getOrNull(i - 1)?.first() !in HEALTH_TILES) SectionTitle(stringResource(R.string.traxk_health_overview))
            TileRow(row, day)
        }
    }
}

/**
 * The round "open" mark of a tile , right after the tile's title.
 */
@Composable
fun TileChevron(tint: Color, size: Dp = 24.dp, icon: Dp = 18.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Omb.colors.surface),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(icon), tint = tint)
    }
}

@Composable
private fun Tile(color: Color, shape: Shape, modifier: Modifier, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxHeight().clip(shape).background(color).clickable(role = Role.Button, onClick = onClick).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun TileTitle(@DrawableRes icon: Int, label: String, tint: Color, labelColor: Color = tint) {
    Icon(painterResource(icon), null, Modifier.size(18.dp), tint = tint)
    Text(label, style = Omb.text.tileLabel, color = labelColor)
}

@Composable
private fun StepsTile(d: DayData, live: RealtimeStats?, isToday: Boolean, standingTarget: Int) {
    val c = Omb.colors
    val navigator = nav
    val steps = d.activity.withLive(live).steps
    val standing = listOfNotNull(d.standingHours, live?.standingHours).maxOrNull()
    Column(
        Modifier
            .fillMaxWidth()
            .chartCard(OmbShapes.tile)
            .clip(OmbShapes.tile)
            .background(c.surfaceContainer)
            .clickable(role = Role.Button) { navigator.push(Route.MetricDetail(Metric.STEPS)) }
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TileTitle(R.drawable.ic_directions_walk, stringResource(R.string.h_steps), c.water, c.text)
            }
            TileChevron(c.textSecondary)
        }
        FigureWithNotes(figure = { Text(steps?.let(::formatInt) ?: "—", style = OmbType.figureXL, color = c.text) }) {
            d.distanceM?.let { InfoChip(kmText(it, d.activity.distanceIsPartial), R.drawable.ic_straighten, content = c.text) }
            standing?.let {
                // Past the goal, "13 of 12 h" reads as a mistake.
                val stood = if (it > standingTarget) stringResource(R.string.truth_stood, it) else stringResource(R.string.today_stood, it, standingTarget)
                InfoChip(stood, R.drawable.ic_accessibility, content = c.text)
            }
        }
        val now = if (isToday) LocalTime.now().hour else null
        val bars = hourBars(d.hourlySteps, now, ahead = c.water.copy(alpha = 0.15f), none = c.water.copy(alpha = 0.3f)) { i ->
            if (i == now) c.water else c.water.copy(alpha = 0.65f)
        }
        val clock = rememberClock()
        // Hold and slide to read an hour; a plain tap still opens the steps screen.
        ChartWithAxis(c.textSecondary) {
            Bars(bars, 64.dp, stringResource(R.string.h_steps_by_hour), tapToPick = false) { h ->
                if (now != null && h > now) {
                    null
                } else {
                    val v = d.hourlySteps[h]
                    stringResource(R.string.today_sub, clock.hour(h), if (v != null) stepsText(v) else stringResource(R.string.today_nothing_recorded))
                }
            }
        }
    }
}

@Composable
private fun HeartTile(d: DayData, liveHr: Int?, last: Pair<Int, Int>?, modifier: Modifier) {
    val c = Omb.colors
    val navigator = nav
    val clock = rememberClock()
    val value = liveHr ?: last?.second
    Tile(c.surfaceContainer, OmbShapes.tile, modifier, onClick = { navigator.push(Route.MetricDetail(Metric.HEART_RATE)) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TileTitle(R.drawable.ic_favorite, stringResource(R.string.today_heart), c.heart, c.text)
            Spacer(Modifier.weight(1f))
            if (liveHr != null) Text(stringResource(R.string.today_live), style = Omb.text.meta, color = c.primary)
            TileChevron(c.textSecondary)
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(value?.toString() ?: "—", style = OmbType.figureL, color = c.text)
            if (value != null) Text(stringResource(R.string.today_bpm), style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight), color = c.text, modifier = Modifier.padding(bottom = 3.dp))
        }
        Sparkline(d.heartRate, c.heart, stringResource(R.string.h_heart_rate))
        Spacer(Modifier.weight(1f))
        val meta = when {
            liveHr == null && last != null -> stringResource(R.string.today_last_reading, clock.ofDay(d.date, last.first))
            d.restingHr != null && d.minHr != null && d.maxHr != null -> stringResource(R.string.today_heart_meta, d.restingHr, d.minHr, d.maxHr)
            d.restingHr != null -> stringResource(R.string.today_resting, d.restingHr)
            d.minHr != null && d.maxHr != null -> stringResource(R.string.today_range, d.minHr, d.maxHr)
            else -> stringResource(R.string.today_no_readings)
        }
        Text(meta, style = Omb.text.meta, color = c.textSecondary)
    }
}

/** Stress bands: 0–39 relaxed, 40–59 mild, 60–79 medium, 80+ high. */
@Composable
fun stressLevel(value: Int): String = stringResource(
    when {
        value < 40 -> R.string.today_stress_relaxed
        value < 60 -> R.string.today_stress_mild
        value < 80 -> R.string.today_stress_medium
        else -> R.string.today_stress_high
    },
)

@Composable
private fun StressTile(d: DayData, modifier: Modifier) {
    val c = Omb.colors
    val navigator = nav
    val avg = d.avgStress
    val last = d.stress.lastOrNull()?.second
    val value = avg ?: last
    Tile(c.surfaceContainer, OmbShapes.tile, modifier, onClick = { navigator.push(Route.MetricDetail(Metric.STRESS)) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TileTitle(R.drawable.ic_bolt, stringResource(R.string.h_stress), c.energy, c.text)
            Spacer(Modifier.weight(1f))
            TileChevron(c.textSecondary)
        }
        Text(value?.toString() ?: "—", style = OmbType.figureL, color = c.text)
        Sparkline(d.stress, c.energy, stringResource(R.string.h_stress))
        Spacer(Modifier.weight(1f))
        val min = d.extremes.lowestStress?.value
        val max = d.extremes.highestStress?.value
        val meta = when {
            value != null && min != null && max != null && min != max ->
                stringResource(R.string.today_stress_range_meta, stressLevel(value).replaceFirstChar { it.titlecase() }, min, max)
            value != null -> stressLevel(value).replaceFirstChar { it.titlecase() }
            else -> stringResource(R.string.today_no_readings)
        }
        Text(meta, style = Omb.text.meta, color = c.textSecondary)
    }
}

/** The band's body energy: what is left now, and where the day went. */
@Composable
private fun EnergyTile(d: DayData, energy: BodyEnergy, modifier: Modifier) {
    val c = Omb.colors
    val navigator = nav
    val clock = rememberClock()
    Tile(c.surfaceContainer, OmbShapes.tile, modifier, onClick = { navigator.push(Route.MetricDetail(Metric.ENERGY)) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TileTitle(R.drawable.ic_battery_charging, stringResource(R.string.truth_energy), c.move, c.text)
            Spacer(Modifier.weight(1f))
            TileChevron(c.textSecondary)
        }
        Text(energy.last.toString(), style = OmbType.figureL, color = c.text)
        Sparkline(d.energy, c.move, stringResource(R.string.truth_energy))
        Text(
            stringResource(R.string.truth_energy_meta, clock.ofDay(d.date, energy.lastSecond), energy.high, energy.low),
            style = Omb.text.meta,
            color = c.textSecondary,
        )
    }
}

/** What the day added to the week's active minutes, read apart from the rest of the day. */
@Composable
private fun ActiveTile(date: LocalDate, modifier: Modifier, active: ActiveViewModel = viewModel()) {
    val c = Omb.colors
    val navigator = nav
    val first = Period.WEEK.startOf(date)
    val week by remember(first) { active.week(first) }.collectAsStateWithLifecycle(remember(first) { active.cachedWeek(first) })
    val day = week?.days?.firstOrNull { it.date == date }?.minutes
    Tile(c.surfaceContainer, OmbShapes.tile, modifier, onClick = { navigator.push(Route.ActiveMinutes(date)) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TileTitle(R.drawable.ic_directions_run, stringResource(R.string.active_title), c.move, c.text)
            Spacer(Modifier.weight(1f))
            TileChevron(c.textSecondary)
        }
        Text(day?.let { minutesText(it.points) } ?: "—", style = OmbType.figureL, color = c.text)
        val counts = week?.takeIf { it.quality.usable }
        Track((counts?.points ?: 0) / ActiveWeek.MINIMUM.toFloat(), c.move.copy(alpha = 0.18f), c.move, 8.dp)
        Text(
            counts?.let { stringResource(R.string.active_week_of, formatInt(it.points), ActiveWeek.MINIMUM) } ?: week?.let { weekText(it) }.orEmpty(),
            style = Omb.text.meta,
            color = c.textSecondary,
        )
    }
}

/** How long the light of the day was bright, since when, and how strong it was hour by hour. */
@Composable
private fun LightTile(day: LightDay, modifier: Modifier) {
    val c = Omb.colors
    val navigator = nav
    val clock = rememberClock()
    val light = day.light?.takeIf { it.quality.usable }
    Tile(c.surfaceContainer, OmbShapes.tile, modifier, onClick = { navigator.push(Route.LightMovement(day.date)) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TileTitle(R.drawable.ic_light_mode, stringResource(R.string.light_got), c.energy, c.text)
            Spacer(Modifier.weight(1f))
            TileChevron(c.textSecondary)
        }
        Text(light?.let { formatMinutes(it.brightMinutes) } ?: "—", style = OmbType.figureL, color = c.text)
        // The same scale on every day: one all in the dark has a line at the bottom, not one stretched over the whole height.
        val points = remember(day) { day.lux.map { (second, lux) -> second to lightOnChart(lux) } }
        Sparkline(points, c.energy, stringResource(R.string.light_day_chart), minRange = LIGHT_TOP, from = 0)
        val first = light?.firstBright
        val meta = when {
            light == null -> stringResource(R.string.active_few)
            first != null -> stringResource(R.string.light_tile_first, clock.at(first))
            else -> stringResource(R.string.light_tile_most, luxText(light.brightest.light))
        }
        Text(meta, style = Omb.text.meta, color = c.textSecondary)
    }
}

@Composable
private fun SleepSummary(day: LocalDate, night: SleepNight?, slept: Int?, score: NightScore?, noNight: MissingReadings.Stretch?) {
    val c = Omb.colors
    val navigator = nav
    val clock = rememberClock()
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero)
            .background(c.sleepContainer)
            .clickable(role = Role.Button) { navigator.push(Route.Sleep(day)) }.padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_bedtime), null, Modifier.size(18.dp), tint = c.onSleepContainer)
            Text(stringResource(R.string.h_sleep), Modifier.weight(1f), style = Omb.text.cardTitle, color = c.onSleepContainer)
            Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = c.onSleepContainer)
        }
        if (night == null) {
            Text(stringResource(R.string.today_no_sleep), style = Omb.text.rowSub, color = c.onSleepContainer)
            noNight?.let { Text(it.nightText(), style = Omb.text.rowSub, color = c.onSleepContainer) }
        } else {
            // The whole night, in all its stretches, as the other cards have it; a nap only has its own.
            val measured = slept ?: night.session.recordedSleepMinutes
            if (measured == null) {
                Text(stringResource(R.string.traxk_sleep_window), style = Omb.text.rowSub, color = c.onSleepContainer)
            }
            val minutes = measured ?: ((night.session.end - night.session.start) / 60).toInt().coerceAtLeast(0)
            Text(formatMinutes(minutes), style = OmbType.figureHero, color = c.onSleepContainer)
            if (night.stages.isNotEmpty()) {
                MiniHypnogram(night.stages, night.session.start, night.session.end, stringResource(R.string.h_stages), slices = 32)
            }
            Text(
                stringResource(R.string.today_time_range, clock.at(night.session.start), clock.at(night.session.end)),
                style = Omb.text.rowSub, color = c.onSleepContainer,
            )
            score?.let {
                val label = when {
                    it.estimated -> R.string.traxk_sleep_score_estimated
                    night.session.imported -> R.string.traxk_sleep_score_imported
                    else -> R.string.traxk_sleep_score_band
                }
                Text(
                    stringResource(label, it.value),
                    style = Omb.text.meta, color = c.onSleepContainer,
                )
            }
        }
    }
}

@Composable
private fun Spo2Tile(d: DayData, modifier: Modifier) {
    val c = Omb.colors
    val navigator = nav
    val clock = rememberClock()
    val value = d.avgSpo2
    Tile(c.surfaceContainer, OmbShapes.tile, modifier, onClick = { navigator.push(Route.MetricDetail(Metric.SPO2)) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TileTitle(R.drawable.ic_water_drop, stringResource(R.string.today_spo2), c.water, c.text)
            Spacer(Modifier.weight(1f))
            TileChevron(c.textSecondary)
        }
        Text(value?.let { stringResource(R.string.today_percent, it) } ?: "—", style = OmbType.figureL, color = c.text)
        // The last ten hours with readings, as dots scaled 85–100 %.
        val hours = d.spo2.groupBy { it.first / 3600 }.toSortedMap().values.map { v -> v.map { it.second }.average() }.takeLast(10)
        if (hours.isNotEmpty()) {
            Row(Modifier.height(34.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
                hours.forEach { v ->
                    val h = (8 + (v - 85).coerceIn(0.0, 15.0) / 15.0 * 26).dp
                    Box(Modifier.width(7.dp).height(h).clip(CircleShape).background(if (v < SPO2_LOW) c.energy else c.water))
                }
            }
        }
        Spacer(Modifier.weight(1f))
        val lowest = d.extremes.lowestSpo2
        val at = lowest?.second
        val meta = when {
            lowest != null && at != null -> stringResource(R.string.today_spo2_meta, lowest.value, clock.ofDay(d.date, at))
            lowest != null -> stringResource(R.string.today_lowest_value, lowest.value)
            value == null -> stringResource(R.string.today_no_readings)
            else -> null
        }
        meta?.let { Text(it, style = Omb.text.meta, color = c.textSecondary) }
    }
}
