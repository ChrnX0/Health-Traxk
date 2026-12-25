package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RouteExport
import club.touchtech.openmemeband.health.RoutePrivacyStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.seconds
import club.touchtech.openmemeband.health.shownDistance
import club.touchtech.openmemeband.health.span
import club.touchtech.openmemeband.protocol.activity.RacePrediction
import club.touchtech.openmemeband.protocol.activity.RoutePrivacy
import club.touchtech.openmemeband.protocol.activity.Shares
import club.touchtech.openmemeband.protocol.activity.TimelineZone
import club.touchtech.openmemeband.protocol.activity.Training
import club.touchtech.openmemeband.protocol.activity.TrainingWeeks
import club.touchtech.openmemeband.protocol.activity.WorkoutComparison
import club.touchtech.openmemeband.protocol.activity.WorkoutField
import club.touchtech.openmemeband.ui.alerts.rememberResumeTick
import club.touchtech.openmemeband.ui.components.FitText
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.TimelineZoneToggleCard
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.fitSideBySide
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Bricolage
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.HeroStats
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.trends.effectLevelLabel
import club.touchtech.openmemeband.ui.trends.loadLevelLabel
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the screen has read: the workout (null when it's gone) and, once loaded, its extras. */
private class Loaded(val workout: HealthStore.Workout?, val extras: WorkoutExtras?)

@Composable
fun WorkoutDetailScreen(start: Long, health: HealthViewModel = viewModel(), vm: WorkoutsViewModel = viewModel()) {
    val n = nav
    val workouts by health.workouts.collectAsStateWithLifecycle()
    // Each sync can bring the rest of this workout, or others to hold it against. The list above only speaks up when a summary changes.
    val changes by health.changes.collectAsStateWithLifecycle()
    val loaded by produceState<Loaded?>(null, start, changes) {
        val w = vm.workout(start)
        value = Loaded(w, value?.extras.takeIf { value?.workout == w })
        if (w != null) value = Loaded(w, vm.extras(w))
    }
    val w = loaded?.workout
    if (w == null) {
        PushedScreen(stringResource(R.string.h_workouts), onBack = { n.back() }) {
            if (loaded != null) item { Footnote(stringResource(R.string.workouts_not_found)) }
        }
        return
    }
    val sport = Sports.of(w)
    val extras = loaded?.extras
    val story by produceState<WorkoutStoryPage?>(null, changes, w, extras) { value = extras?.let { vm.story(w, it) } }
    val sameRoute by produceState(emptyList<HealthStore.Workout>(), changes, w, extras?.route) {
        value = extras?.route?.let { vm.sameRoute(w, it) }.orEmpty()
    }
    val records = vm.rememberRecords(workouts)
    val felt = vm.rememberFelt(w, workouts)
    var rating by rememberSaveable(w.start) { mutableStateOf(false) }
    var comparing by rememberSaveable(w.start) { mutableStateOf(false) }
    var exporting by rememberSaveable(w.start) { mutableStateOf(false) }
    var zoneMode by rememberSaveable(w.start) { mutableStateOf(TimelineZone.Mode.ORIGIN) }
    val here = currentZone()
    val currentOffset = remember(w.start, here) { here.rules.getOffset(Instant.ofEpochSecond(w.start)).totalSeconds }
    val tzContext = remember(w.tz, currentOffset) { TimelineZone.resolve(w.tz, currentOffset) }
    val displayZone: ZoneId = remember(tzContext, zoneMode) { ZoneOffset.ofTotalSeconds(tzContext.effectiveOffsetSeconds(zoneMode)) }
    val comparison = remember(w, workouts) {
        val history = workouts.orEmpty().map { item ->
            WorkoutComparison.Entry(
                start = item.start,
                sport = item.sport,
                durationSeconds = item.seconds(),
                distanceMeters = item.shownDistance(),
                avgPaceSecondsPerKm = item.shownPace(),
                avgHr = item.avgHr,
            )
        }
        WorkoutComparison.compareWithPrevious(
            WorkoutComparison.Entry(w.start, w.sport, w.seconds(), w.shownDistance(), w.shownPace(), w.avgHr),
            history,
        )
    }
    val baseSubtitle = stringResource(R.string.workouts_detail_when, dayName(w.start, displayZone), timeOfDay(w.start, displayZone), timeOfDay(w.end, displayZone))
    PushedScreen(
        title = stringResource(sport.nameRes),
        subtitle = if (tzContext.differsFromCurrent) "$baseSubtitle\u00A0· ${tzContext.activeLabel(zoneMode)}" else baseSubtitle,
        onBack = { n.back() },
    ) {
        item(key = "hero") { Hero(w, sport) }
        story?.let { found -> item(key = "story") { WorkoutConclusion(found, displayZone) } }
        val counts = records != null && w.start !in records.leftOut
        if (records != null && (!counts || records.takenBy(w.start).any)) {
            item(key = "records") { WorkoutRecordsCard(records, w.start, counts, displayZone) { vm.setCounted(w.start, it) } }
        }
        if (felt != null && (felt.rating != null || felt.asking)) {
            item(key = "felt") { FeltEffortCard(felt, w.start, w.seconds(), displayZone, onOpen = { n.push(Route.Workout(it)) }) { rating = true } }
        }
        if (w.confirmed) {
            item(key = "confirmed") {
                Card {
                    Text(stringResource(R.string.traxk_suggest_origin), style = Omb.text.body, color = Omb.colors.textSecondary)
                    PillButton(stringResource(R.string.traxk_suggest_undo), {
                        vm.removeConfirmed(w)
                        n.back()
                    }, style = PillStyle.TONAL)
                }
            }
        }
        if (w.imported) {
            item(key = "imported") { Footnote(stringResource(R.string.traxk_workout_imported)) }
        }
        if (w.fromFile) {
            item(key = "from-file") { Footnote(stringResource(R.string.traxk_tracks_origin)) }
        }
        if (w.fromPhone) {
            item(key = "from-phone") { Footnote(stringResource(R.string.begin_origin)) }
        }
        if (tzContext.differsFromCurrent) {
            item(key = "timezone") {
                TimelineZoneToggleCard(tzContext, zoneMode, workout = true) { zoneMode = it }
            }
        }
        val route = extras?.route.orEmpty()
        if (route.size > 1) item(key = "route") { RouteCard(w, route) }
        val hr = extras?.heartRate.orEmpty()
        // The band may tell the time in each zone of a workout whose readings it didn't keep.
        val gave = extras?.heart
        if (hr.size > 1 || gave != null) item(key = "heart") { HeartCard(w, hr, extras?.zones?.takeIf { it.totalSeconds > 0 }, gave) }
        story?.takeIf { it.heart != null || it.drift != null }?.let { found ->
            item(key = "pace-heart") {
                HeartAtPaceCard(found.heart, found.drift, treadmill = !sport.outdoor, displayZone) {
                    // The months are those of where the phone is now.
                    n.push(Route.TrainingMonths(sport.name, Instant.ofEpochSecond(w.start).atZone(here).toLocalDate()))
                }
            }
        }
        extras?.falls?.takeIf { it.any }?.let { found -> item(key = "falls") { WorkoutFallsCard(found, w.start, story?.drops, displayZone) } }
        extras?.calories?.let { found ->
            item(key = "calories") {
                WorkoutCaloriesCard(
                    found, extras.fields[WorkoutField.ACTIVE_KCAL]?.roundToInt() ?: 0, extras.fields[WorkoutField.TOTAL_KCAL]?.roundToInt(),
                    story?.usualCalories, (w.end - w.start).toInt(),
                )
            }
        }
        story?.ribbon?.let { found -> item(key = "ribbon") { WorkoutRibbon(found, story!!, w.seconds()) } }
        story?.lifts?.takeIf { it.isNotEmpty() }?.let { item(key = "lifts") { WorkoutLifts(it) { name -> n.push(Route.StrengthExercise(name)) } } }
        extras?.times?.takeIf { it.isNotEmpty() }?.let { item(key = "times") { BestTimesCard(it) } }
        val splits = extras?.splits.orEmpty()
        if (splits.isNotEmpty()) item(key = "splits") { SplitsCard(splits, sport) }
        val fields = extras?.fields.orEmpty()
        // One item for the three: a card with nothing to say would still leave a gap in the list.
        item(key = "numbers") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TrainingCard(w)
                WorkoutMeasuresCard(w, fields)
                RaceForecastCard(RacePrediction.of(fields))
            }
        }
        // The same route is the closer match, so the "similar workout" only stands in when there is none.
        if (sameRoute.isNotEmpty()) {
            item(key = "compare") {
                FoldGroup(stringResource(R.string.ux_workout_compare), stringResource(R.string.traxk_same_route_title), R.drawable.ic_nav_trends, comparing, { comparing = !comparing }) { SameRouteCard(w, sameRoute) }
            }
        } else {
            comparison?.let { cmp ->
                item(key = "compare") {
                    FoldGroup(stringResource(R.string.ux_workout_compare), stringResource(R.string.traxk_workout_cmp_title), R.drawable.ic_nav_trends, comparing, { comparing = !comparing }) { ComparisonCard(cmp) }
                }
            }
        }
        if (extras != null) item(key = "export") {
            val guardExport = rememberSensitiveExport()
            val hasRoute = route.size > 1
            FoldGroup(
                stringResource(if (hasRoute) R.string.ux_workout_export else R.string.ux_workout_export_plain),
                stringResource(if (hasRoute) R.string.ux_workout_export_sub else R.string.ux_workout_export_plain_sub), R.drawable.ic_ios_share, exporting, { exporting = !exporting }) {
                // Asked once more after each export, and on the way back from Health Connect, where it may have been deleted.
                val export by health.healthConnect.collectAsStateWithLifecycle()
                val saved by produceState(false, w, export.running, export.lastExportMillis, rememberResumeTick()) {
                    if (!export.running) value = vm.inHealthConnect(w)
                }
                ExportCard(w, route = route, samples = extras.samples, saved = saved) { workoutStart, format, trimMeters, zones ->
                    guardExport { health.shareRoute(workoutStart, format, trimMeters, zones) }
                }
            }
        }
    }
    if (rating) FeltEffortSheet(felt?.rating, onDismiss = { rating = false }) {
        vm.rate(w.span, it)
        rating = false
    }
}

// ---------------------------------------------------------------- Hero

private val heroFigure = TextStyle(fontFamily = Bricolage, fontSize = 64.sp, fontWeight = Omb.text.figureXL.fontWeight, lineHeight = 64.sp, letterSpacing = (-0.025).em)
private val heroStatFigure = TextStyle(fontFamily = Bricolage, fontSize = 18.sp, fontWeight = Omb.text.figureS.fontWeight, lineHeight = 20.sp)

@Composable
private fun Hero(w: HealthStore.Workout, sport: Sports.Sport) {
    val c = Omb.colors
    val fg = c.onMintContainer
    val wash = c.surface.copy(alpha = if (c.isDark) 0.4f else 0.7f)
    val distance = w.shownDistance()
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.mintContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // With no distance the time stands alone, and only its place says what it is.
        val time = "${stringResource(R.string.workouts_time)}: ${clock(w.seconds())}"
        Row(verticalAlignment = Alignment.Top) {
            Row(
                Modifier.weight(1f).then(if (distance != null) Modifier.saidAsOne() else Modifier.clearAndSetSemantics { contentDescription = time }),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // The time of ten hours or more is wider than the narrowest screens leave it.
                FitText(if (distance != null) km(distance) else clock(w.seconds()), heroFigure, fg, Modifier.weight(1f, fill = false).alignByBaseline())
                if (distance != null) {
                    Text(
                        stringResource(R.string.workouts_unit_km),
                        style = Omb.text.cardTitle.copy(fontSize = 17.sp, fontWeight = Omb.text.meta.fontWeight),
                        color = fg,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
            }
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(fg), contentAlignment = Alignment.Center) {
                Icon(painterResource(sportIcon(sport)), null, Modifier.size(28.dp), tint = c.mintContainer)
            }
        }
        val cells = listOfNotNull(
            if (distance != null) stringResource(R.string.workouts_time) to clock(w.seconds()) else null,
            w.kcal?.takeIf { it > 0 }?.let { stringResource(R.string.workouts_calories) to stringResource(R.string.workouts_value_kcal, count(it)) },
            w.shownPace()?.let { stringResource(R.string.workouts_avg_pace) to stringResource(R.string.workouts_value_pace, pace(it)) },
            w.avgHr?.takeIf { it > 0 }?.let { stringResource(R.string.workouts_avg_hr) to stringResource(R.string.workouts_value_bpm, it) },
        ).take(3)
        if (cells.isNotEmpty()) BoxWithConstraints {
            // A long workout has figures wider than a third of a phone: "1.234 kcal", "12:15 /km".
            if (largeText || !fitSideBySide(cells.map { it.second }, heroStatFigure, maxWidth, gap = 8.dp, inset = 24.dp, labels = cells.map { it.first })) {
                HeroStats(fg, *cells.toTypedArray())
            } else {
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    cells.forEach { (label, value) ->
                        Column(
                            Modifier.weight(1f).fillMaxHeight().clip(OmbShapes.inner).background(wash).saidAsOne().padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(label, style = Omb.text.meta, color = fg)
                            Text(value, style = heroStatFigure, color = fg, maxLines = 1)
                        }
                    }
                    if (cells.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Cards

@Composable
internal fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
internal fun CardHead(title: String, note: String?, icon: Int? = null, iconTint: Color = Omb.colors.text) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.padding(end = 6.dp).size(18.dp), tint = iconTint)
        TextWithSide(
            Modifier.weight(1f), below = 0.dp, oneLine = largeText, under = Alignment.Start,
            side = { if (note != null) Text(note, style = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight), color = Omb.colors.textSecondary) },
        ) {
            Text(title, style = Omb.text.rowTitle, color = Omb.colors.text)
        }
    }
}

@Composable
private fun RouteCard(w: HealthStore.Workout, route: List<HealthStore.Point>) {
    val c = Omb.colors
    Card {
        CardHead(stringResource(R.string.h_route), stringResource(
            when {
                w.fromFile -> R.string.traxk_tracks_gps
                w.phoneGps -> R.string.workouts_gps_phone
                else -> R.string.workouts_gps_band
            },
        ))
        Box(Modifier.fillMaxWidth().height(168.dp).clip(OmbShapes.inner).background(c.surface)) {
            RouteDrawing(
                route,
                line = c.primary,
                startDot = c.onMintContainer,
                endDot = c.onSunContainer,
                stroke = 5.dp,
                dot = 8.dp,
                inset = 24.dp,
                description = stringResource(R.string.h_route),
                modifier = Modifier.fillMaxSize(),
                grid = c.surfaceContainer,
            )
        }
    }
}

@Composable
private fun HeartCard(w: HealthStore.Workout, hr: List<Pair<Long, Int>>, zones: HeartZones?, gave: TrainingWeeks.Heart?) {
    val c = Omb.colors
    val label = stringResource(R.string.h_heart_rate)
    val colors = zoneColors()
    Column(
        Modifier.fillMaxWidth().chartCard(OmbShapes.group).clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CardHead(label, if (w.avgHr != null && w.maxHr != null) stringResource(R.string.workouts_hr_avg_max, w.avgHr, w.maxHr) else null, R.drawable.ic_favorite, c.heart)
        if (hr.size > 1) {
            HeartChart(
                hr,
                line = c.heart,
                fill = c.roseContainer,
                height = 72.dp,
                description = label,
                modifier = Modifier.fillMaxWidth(),
                zoneThresholds = zones?.thresholds,
                zoneColors = colors,
                workoutStart = w.start,
            )
        }
        if (zones != null) ZoneRows(zones, colors, w.seconds())
        if (gave != null) Effort(TrainingWeeks.Workout(w.start, w.seconds(), gave))
    }
}

/** What the workout gives its week. */
@Composable
private fun Effort(gave: TrainingWeeks.Workout) = MeasureGrid(
    listOf(
        Measure(
            stringResource(R.string.live_effort), counted(R.plurals.effort_points, gave.effort ?: 0),
            if (gave.whole) stringResource(R.string.weeks_effort_scale) else stringResource(R.string.weeks_effort_partial, gave.readPercent),
        ),
    ),
    maxColumns = 1, labelColor = Omb.colors.textSecondary, valueColor = Omb.colors.text, rowGap = 0.dp,
)

/** Time in each zone, lowest first, with the zone's bpm range and share. */
@Composable
private fun ZoneRows(zones: HeartZones, colors: List<Color>, workoutSeconds: Int) {
    val c = Omb.colors
    val longest = zones.zones.maxOf { it.seconds }.coerceAtLeast(1)
    // Shares are of the workout's duration, or of the zones' sum without one.
    val whole = (if (workoutSeconds > 0) workoutSeconds else zones.totalSeconds).coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            when {
                zones.own != null -> stringResource(R.string.traxk_zones_counted_own, dayName(zones.own.savedAt / 1000, inside = true))
                zones.fromBand -> stringResource(R.string.workouts_zones_by_band)
                else -> stringResource(R.string.workouts_zones_by_max, zones.maxHr ?: 0)
            },
            style = Omb.text.meta,
            color = c.textSecondary,
        )
        val percents = Shares.percents(zones.zones.map { it.seconds }, whole)
        zones.zones.forEachIndexed { i, zone ->
            val bar: @Composable (Modifier) -> Unit = { ZoneBar(zone.seconds / longest.toFloat(), colors[zone.index], it) }
            if (largeText) {
                // With large text, the name and the time leave no room for a bar between them.
                Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ZoneName(zones.method, zone, Modifier.weight(1f))
                        ZoneTime(zone.seconds, percents[i])
                    }
                    bar(Modifier.fillMaxWidth())
                }
            } else {
                Row(Modifier.saidAsOne(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ZoneName(zones.method, zone, Modifier.width(108.dp))
                    bar(Modifier.weight(1f))
                    ZoneTime(zone.seconds, percents[i])
                }
            }
        }
    }
}

@Composable
private fun ZoneName(method: ZoneMethod, zone: HeartZone, modifier: Modifier) {
    val low = zone.low
    val high = zone.high
    val range = when {
        low != null && high != null -> stringResource(R.string.workouts_zone_range, low, high)
        low != null -> stringResource(R.string.workouts_zone_range_above, low)
        else -> null
    }
    Column(modifier) {
        // The points of the effort, and the weeks of training, go by its number.
        val name = zoneName(method, zone.index).let { if (method == ZoneMethod.CUSTOM) it else stringResource(R.string.today_sub, "${zone.index + 1}", it) }
        Text(name, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = Omb.colors.text)
        if (range != null) WholeText(range, style = Omb.text.meta, color = Omb.colors.textSecondary)
    }
}

@Composable
private fun ZoneBar(share: Float, color: Color, modifier: Modifier) {
    Box(modifier.height(12.dp).clip(CircleShape).background(Omb.colors.surface)) {
        if (share > 0) Box(Modifier.fillMaxWidth(share).fillMaxHeight().clip(CircleShape).background(color))
    }
}

@Composable
private fun ZoneTime(seconds: Int, percent: Int) {
    Column(Modifier.widthIn(min = 44.dp), horizontalAlignment = Alignment.End) {
        Text(clock(seconds), style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = Omb.colors.text, textAlign = TextAlign.End)
        Text(stringResource(R.string.workouts_zone_percent, percent), style = Omb.text.meta, color = Omb.colors.textSecondary, textAlign = TextAlign.End)
    }
}

@Composable
private fun SplitsCard(splits: List<Split>, sport: Sports.Sport) {
    @Composable
    fun speed(split: Split) = if (sport.pace) pace(split.paceS) else stringResource(R.string.traxk_splits_kmh, oneDecimal(3600.0 / split.paceS.coerceAtLeast(1)))
    val c = Omb.colors
    val full = splits.filter { it.full }
    val fastest = full.minByOrNull { it.paceS }
    var more by rememberSaveable { mutableStateOf(false) }

    // "1", "5:59" and "+18 m" would be read as a number, a time of day and a sum.
    @Composable
    fun spoken(split: Split, name: String): String = stringResource(
        if (split.full) R.string.workouts_split_full else R.string.workouts_split_rest, name,
        listOfNotNull(
            when {
                !sport.pace -> speed(split)
                split.paceS % 60 == 0 -> stringResource(R.string.workouts_split_pace_minutes, split.paceS / 60)
                else -> stringResource(R.string.workouts_split_pace, split.paceS / 60, split.paceS % 60)
            },
            split.avgHr?.let { stringResource(R.string.workouts_value_bpm, it) },
            split.cadence?.takeIf { more }?.let { if (sport.gpxType == "cycling") cadence(sport, it) else stringResource(R.string.workouts_split_cadence, it) },
            split.ascentM?.takeIf { more && it > 0 }?.let { stringResource(R.string.workouts_split_climb, it) },
        ).joinToString(", "),
    )
    val slowestPace = full.maxOf { it.paceS }
    val fastestPace = fastest?.paceS ?: slowestPace
    fun fraction(p: Int): Float = if (slowestPace == fastestPace) 1f else (0.6f + 0.4f * (slowestPace - p) / (slowestPace - fastestPace).toFloat()).coerceIn(0.3f, 1f)
    Card {
        val note = fastest?.let { stringResource(R.string.workouts_fastest_km, splits.indexOf(it) + 1, speed(it)) }
        CardHead(stringResource(R.string.workouts_splits), note)
        val names = splits.mapIndexed { i, split -> if (split.full) "${i + 1}" else oneDecimal(split.km) }
        val nameStyle = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight)
        val nameWidth = labelWidth(names, nameStyle).coerceAtLeast(28.dp)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            splits.forEachIndexed { i, split ->
                val said = spoken(split, names[i])
                Column(Modifier.clearAndSetSemantics { contentDescription = said }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(names[i], style = nameStyle, color = c.textSecondary, modifier = Modifier.width(nameWidth))
                        val color = when {
                            split === fastest -> c.move
                            split.full -> c.move.copy(alpha = 0.35f)
                            else -> c.move.copy(alpha = 0.2f)
                        }
                        Box(Modifier.weight(1f).height(16.dp)) {
                            Box(Modifier.fillMaxWidth(fraction(split.paceS)).fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(color))
                        }
                        Text(
                            speed(split),
                            style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight),
                            color = c.text,
                            textAlign = TextAlign.End,
                            modifier = Modifier.widthIn(min = 40.dp),
                        )
                        if (!largeText && splits.any { it.avgHr != null }) {
                            Text(split.avgHr?.let { stringResource(R.string.workouts_value_bpm, it) }.orEmpty(), Modifier.widthIn(min = 56.dp), style = Omb.text.meta, color = c.textSecondary, textAlign = TextAlign.End)
                        }
                    }
                    // With large text there is no room for the heart rate beside the bar: it comes below, without asking.
                    val readings = listOfNotNull(
                        split.avgHr?.takeIf { largeText }?.let { stringResource(R.string.workouts_value_bpm, it) },
                        split.cadence?.takeIf { more }?.let { cadence(sport, it) },
                        split.ascentM?.takeIf { more && it > 0 }?.let { stringResource(R.string.traxk_splits_climb, it) },
                    )
                    if (readings.isNotEmpty()) {
                        Text(readings.joinToString("\u00A0· "), Modifier.padding(start = nameWidth + 12.dp), style = Omb.text.meta, color = c.textSecondary)
                    }
                }
            }
        }
        if (splits.any { it.cadence != null || (it.ascentM ?: 0) > 0 }) {
            PillButton(stringResource(if (more) R.string.ux_day_close else R.string.ux_workout_splits_more), { more = !more }, Modifier.inLine(), style = PillStyle.TEXT)
            if (more) Text(stringResource(R.string.traxk_splits_note), style = Omb.text.meta, color = c.textSecondary)
        }
    }
}

/** Idea 058: this workout and another one along the same route, side by side. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SameRouteCard(w: HealthStore.Workout, others: List<HealthStore.Workout>) {
    val c = Omb.colors
    var pickedStart by rememberSaveable(w.start) { mutableLongStateOf(others.first().start) }
    val picked = others.firstOrNull { it.start == pickedStart } ?: others.first()
    Card {
        CardHead(stringResource(R.string.traxk_same_route_title), null)
        Text(stringResource(R.string.traxk_same_route_pick), style = Omb.text.rowSub, color = c.textSecondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            others.take(6).forEach { other ->
                FilterChip(selected = other.start == picked.start, onClick = { pickedStart = other.start }, label = { Text(dayName(other.start)) })
            }
        }

        @Composable
        fun distance(x: HealthStore.Workout) = x.shownDistance()?.let { "${km(it, 2)}\u00A0${stringResource(R.string.workouts_unit_km)}" }

        @Composable
        fun bpm(value: Int?) = value?.takeIf { it > 0 }?.let { stringResource(R.string.workouts_value_bpm, it) }
        val rows = listOf(
            Triple(stringResource(R.string.workouts_time), clock(w.seconds()), clock(picked.seconds())),
            Triple(stringResource(R.string.traxk_workout_cmp_distance), distance(w), distance(picked)),
            Triple(stringResource(R.string.workouts_avg_pace), w.shownPace()?.let { pace(it) }, picked.shownPace()?.let { pace(it) }),
            Triple(stringResource(R.string.workouts_avg_hr), bpm(w.avgHr), bpm(picked.avgHr)),
            Triple(stringResource(R.string.traxk_same_route_max_hr), bpm(w.maxHr), bpm(picked.maxHr)),
            Triple(stringResource(R.string.h_load), w.load?.takeIf { it > 0 }?.let { count(it) }, picked.load?.takeIf { it > 0 }?.let { count(it) }),
        ).filter { it.second != null && it.third != null }

        @Composable
        fun line(label: String, mine: String, theirs: String, style: TextStyle, color: Color) {
            // With large text a third of the card is narrower than one long word: the name goes on its own line.
            val above = largeText
            Column(Modifier.fillMaxWidth().saidAsOne()) {
                if (above && label.isNotEmpty()) Text(label, style = Omb.text.meta, color = c.textSecondary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!above) Text(label, Modifier.weight(1f), style = Omb.text.meta, color = c.textSecondary)
                    Text(mine, Modifier.weight(1f), style = style, color = color, textAlign = if (above) TextAlign.Start else TextAlign.End)
                    Text(theirs, Modifier.weight(1f), style = style, color = color, textAlign = if (above) TextAlign.Start else TextAlign.End)
                }
            }
        }
        line("", dayName(w.start), dayName(picked.start), Omb.text.meta, c.textSecondary)
        rows.forEach { (label, mine, theirs) -> line(label, mine.orEmpty(), theirs.orEmpty(), Omb.text.rowSub, c.text) }
        Text(stringResource(R.string.traxk_same_route_note), style = Omb.text.meta, color = c.textSecondary)
    }
}

/** What the band worked out about the effort: training effect, load, recovery, Vitality and VO₂ max. */
@Composable
private fun TrainingCard(w: HealthStore.Workout) {
    @Composable
    fun withLevel(value: String, label: Int?) = if (label != null) stringResource(R.string.workouts_value_level, value, stringResource(label)) else value
    val cells = listOfNotNull(
        w.effect?.takeIf { it > 0 }?.let {
            stringResource(R.string.workouts_aerobic) to withLevel(oneDecimal(it), effectLevelLabel(Training.effectLevel(it, w.aerobicLevel)))
        },
        w.anaerobicEffect?.let {
            stringResource(R.string.workouts_anaerobic) to withLevel(oneDecimal(it), effectLevelLabel(Training.effectLevel(it, w.anaerobicLevel)))
        },
        w.load?.takeIf { it > 0 }?.let { stringResource(R.string.h_load) to withLevel(count(it), loadLevelLabel(w.loadLevel)) },
        w.recoveryHours?.let { stringResource(R.string.workouts_recovery) to stringResource(R.string.workouts_value_hours, it) },
        w.vitalityGain?.let { stringResource(R.string.workouts_vitality) to counted(R.plurals.workouts_value_points, it) },
        w.vo2max?.let { stringResource(R.string.trends_vo2) to stringResource(R.string.workouts_value_vo2, it) },
    )
    if (cells.isEmpty()) return
    Card {
        CardHead(stringResource(R.string.trends_training), null, R.drawable.ic_fitness_center, Omb.colors.primary)
        StatGrid(cells, maxColumns = 2, labelColor = Omb.colors.textSecondary, valueColor = Omb.colors.text, rowGap = 14.dp)
    }
}

/** Idea 058: Compares this workout against the most recent similar earlier workout of the same sport. */
@Composable
private fun ComparisonCard(cmp: WorkoutComparison) {
    fun signedClock(seconds: Int): String = when {
        seconds > 0 -> "+${clock(seconds)}"
        seconds < 0 -> "−${clock(abs(seconds))}"
        else -> "0:00"
    }
    fun signedMeters(meters: Int): String = when {
        meters > 0 -> "+${meters}\u00A0m"
        meters < 0 -> "−${abs(meters)}\u00A0m"
        else -> "0\u00A0m"
    }
    fun signedPace(secondsPerKm: Int): String = when {
        secondsPerKm > 0 -> "+${pace(secondsPerKm)}"
        secondsPerKm < 0 -> "−${pace(abs(secondsPerKm))}"
        else -> "0:00"
    }
    fun signedBpm(bpm: Int): String = when {
        bpm > 0 -> "+$bpm\u00A0bpm"
        bpm < 0 -> "−${abs(bpm)}\u00A0bpm"
        else -> "0\u00A0bpm"
    }
    val cells = listOfNotNull(
        stringResource(R.string.workouts_time) to signedClock(cmp.durationDeltaSeconds),
        cmp.distanceDeltaMeters?.let { stringResource(R.string.traxk_workout_cmp_distance) to signedMeters(it) },
        cmp.paceDeltaSecondsPerKm?.let { stringResource(R.string.workouts_avg_pace) to signedPace(it) },
        cmp.avgHrDeltaBpm?.let { stringResource(R.string.workouts_avg_hr) to signedBpm(it) },
    )
    Card {
        CardHead(stringResource(R.string.traxk_workout_cmp_title), dayName(cmp.previousStart))
        StatGrid(cells, maxColumns = 2, labelColor = Omb.colors.textSecondary, valueColor = Omb.colors.text, rowGap = 12.dp)
        Text(stringResource(R.string.traxk_workout_cmp_note), style = Omb.text.meta, color = Omb.colors.textSecondary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExportCard(
    w: HealthStore.Workout,
    route: List<HealthStore.Point>,
    samples: List<HealthStore.Sample>,
    saved: Boolean,
    onShare: (Long, RouteExport.Format, Double, List<RoutePrivacy.Zone>) -> Unit,
) {
    val c = Omb.colors
    val context = LocalContext.current
    val shape = OmbShapes.group
    val hasRoute = route.size > 1
    val privacyVersion by RoutePrivacyStore.changes.collectAsStateWithLifecycle()
    val config = remember(privacyVersion) { RoutePrivacyStore.load(context) }
    var trimMeters by rememberSaveable(w.start, config.defaultTrimMeters) { mutableDoubleStateOf(config.defaultTrimMeters) }
    var applyZones by rememberSaveable(w.start) { mutableStateOf(true) }
    var previewing by rememberSaveable(w.start) { mutableStateOf<RouteExport.Format?>(null) }
    val activeZones = if (hasRoute && applyZones) {
        config.zones.map { RoutePrivacy.Zone(it.lat, it.lon, it.radiusMeters) }
    } else {
        emptyList()
    }
    val radiusOptions = listOf(
        0.0 to stringResource(R.string.traxk_route_privacy_off),
        250.0 to stringResource(R.string.traxk_route_privacy_250),
        500.0 to stringResource(R.string.traxk_route_privacy_500),
        1000.0 to stringResource(R.string.traxk_route_privacy_1000),
    )
    Column(
        Modifier.fillMaxWidth().clip(shape).border(BorderStroke(1.dp, c.textSecondary.copy(alpha = 0.3f)), shape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (saved) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(R.drawable.ic_check_circle), null, Modifier.size(18.dp), tint = c.onMintContainer)
                Text(stringResource(R.string.workouts_saved_hc), style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight), color = c.text)
            }
        }
        if (hasRoute) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.traxk_route_privacy_title), style = Omb.text.rowSub, color = c.text)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    radiusOptions.forEach { (meters, label) ->
                        FilterChip(
                            selected = trimMeters == meters,
                            onClick = {
                                trimMeters = meters
                                RoutePrivacyStore.setDefaultTrimMeters(context, meters)
                            },
                            label = { Text(label) },
                        )
                    }
                }
                if (config.zones.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val name = stringResource(R.string.traxk_route_zones_apply, config.zones.size)
                        Text(
                            name,
                            Modifier.weight(1f).forTheEye(),
                            style = Omb.text.rowSub,
                            color = c.text,
                        )
                        Switch(checked = applyZones, onCheckedChange = { applyZones = it }, modifier = Modifier.semantics { contentDescription = name })
                    }
                    config.zones.forEach { zone ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.traxk_route_zone_item, zone.label, zone.radiusMeters.toInt()),
                                Modifier.weight(1f),
                                style = Omb.text.meta,
                                color = c.textSecondary,
                            )
                            TextButton(onClick = { RoutePrivacyStore.removeZone(context, zone.id) }, Modifier.inLine()) {
                                Text(stringResource(R.string.traxk_route_zone_remove))
                            }
                        }
                    }
                }
                val startLabel = stringResource(R.string.traxk_route_zone_start_label)
                val endLabel = stringResource(R.string.traxk_route_zone_end_label)
                val newRadius = trimMeters.takeIf { it > 0.0 } ?: 300.0
                FlowRow(Modifier.inLine(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        val first = route.first()
                        RoutePrivacyStore.addZone(context, startLabel, first.lat, first.lon, newRadius)
                    }) {
                        Text(stringResource(R.string.traxk_route_zone_add_start))
                    }
                    TextButton(onClick = {
                        val last = route.last()
                        RoutePrivacyStore.addZone(context, endLabel, last.lat, last.lon, newRadius)
                    }) {
                        Text(stringResource(R.string.traxk_route_zone_add_end))
                    }
                }
                Text(stringResource(R.string.traxk_route_privacy_note), style = Omb.text.meta, color = c.textSecondary)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ShareButtons(
                w.start,
                hasRoute,
                c.primary,
                { _, format -> previewing = format },
                horizontalPadding = 14.dp,
            )
        }
    }
    previewing?.let { format ->
        ExportPreviewSheet(
            w,
            RouteExport.applyPrivacy(route, trimMeters, activeZones),
            samples,
            format,
            onShare = { onShare(w.start, format, trimMeters, activeZones) },
            onDismiss = { previewing = null },
        )
    }
}
