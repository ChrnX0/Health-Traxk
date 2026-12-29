package club.touchtech.openmemeband.ui.hometest

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HomeWalk
import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery
import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import club.touchtech.openmemeband.protocol.hometest.SixMinuteWalk
import club.touchtech.openmemeband.protocol.hometest.WalkBody
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.Columns
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NudgeCard
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.components.Ways
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.titledRows
import club.touchtech.openmemeband.ui.cpap.secondsText
import club.touchtech.openmemeband.ui.hometest.WalkPage.Result
import club.touchtech.openmemeband.ui.hometest.WalkPage.Stands
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.RangeBar
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.rangeText
import club.touchtech.openmemeband.ui.trends.SealedTitle
import club.touchtech.openmemeband.ui.trends.TileTitle
import club.touchtech.openmemeband.ui.weight.ChartSpan
import club.touchtech.openmemeband.ui.workouts.Amount
import club.touchtech.openmemeband.ui.workouts.Card
import club.touchtech.openmemeband.ui.workouts.CardHead
import club.touchtech.openmemeband.ui.workouts.FeltEffortSheet
import club.touchtech.openmemeband.ui.workouts.GivenEffort
import club.touchtech.openmemeband.ui.workouts.Measure
import club.touchtech.openmemeband.ui.workouts.MeasureGrid
import club.touchtech.openmemeband.ui.workouts.Note
import club.touchtech.openmemeband.ui.workouts.count
import club.touchtech.openmemeband.ui.workouts.dayName
import club.touchtech.openmemeband.ui.workouts.oneDecimal
import club.touchtech.openmemeband.ui.workouts.timeOfDay
import club.touchtech.openmemeband.ui.workouts.twoDecimals
import club.touchtech.openmemeband.ui.workouts.whenText
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/** The walk of six minutes: how far the last one went and how that is for somebody like the person, what the band told of it, and every walk there is. */
@Composable
internal fun WalkTestScreen(vm: HomeTestsViewModel = viewModel()) {
    val n = nav
    val zone = currentZone()
    val pages = remember(vm, zone) { vm.walk(zone) }
    val page by pages.collectAsStateWithLifecycle(null)
    val walking by vm.walking.collectAsStateWithLifecycle()
    val now = rememberMillis(60_000) / 1000
    // The seconds at which the walk in sight was begun, and the one that is being rated.
    var shown by rememberSaveable { mutableStateOf<Long?>(null) }
    var rated by rememberSaveable { mutableStateOf<Long?>(null) }
    val underWay = walking.underWay
    LifecycleStartEffect(underWay) {
        if (!underWay) vm.walkSeen()
        onStopOrDispose {}
    }
    PushedScreen(stringResource(R.string.walk6_title), onBack = { n.back() }) {
        val p = page ?: return@PushedScreen
        val latest = p.sessions.firstOrNull()?.best
        item(key = "latest") {
            if (latest == null) {
                EmptyCard(stringResource(R.string.home_tests_none), stringResource(R.string.walk6_none_about))
            } else {
                Card {
                    CardHead(stringResource(R.string.home_tests_latest), dayName(latest.at, zone), R.drawable.ic_directions_walk, Omb.colors.move)
                    WalkSummary(p.result(latest), compared = p.profile != null)
                }
            }
        }
        p.unrated(now)?.let { walk -> item(key = "effort") { EffortQuestion(walk, zone) { rated = walk.at } } }
        item(key = "next") {
            PillButton(stringResource(if (underWay) R.string.walk6_back else R.string.home_tests_do), { n.push(Route.WalkRun) }, Modifier.fillMaxWidth(), large = true)
        }
        p.again(now)?.let { from ->
            item(key = "again") { Footnote(if (now < from) stringResource(R.string.walk6_again_from, timeOfDay(wholeMinute(from), zone)) else stringResource(R.string.walk6_again_now)) }
        }
        if (latest != null && p.profile == null) {
            item(key = "no-profile") {
                RowGroup { row { HintRow(stringResource(R.string.walk6_profile), stringResource(R.string.effort_open_profile)) { n.push(Route.SettingsSub(SettingsPage.PROFILE)) } } }
            }
        }
        if (p.charted.size > 1) item(key = "chart") { DistanceChart(p) }
        if (latest != null) {
            item(key = "went") { SectionTitle(stringResource(R.string.walk6_went)) }
            if (latest.body.hasPulse) item(key = "pulse") { PulseCard(latest.body) }
            item(key = "minutes") { MinutesCard(latest) }
            latest.effort?.let { given -> item(key = "given") { EffortCard(given) { rated = latest.at } } }
        }
        item(key = "how") {
            Explain(
                *listOf(
                    R.string.walk6_how_what, R.string.walk6_how_compare, R.string.walk6_how_second, R.string.walk6_how_chance, R.string.walk6_how_measured,
                    R.string.walk6_how_pulse, R.string.walk6_how_limits,
                ).map { stringResource(it) }.toTypedArray(),
                modifier = Modifier.onPage(),
            )
        }
        titledRows("walks", R.string.walk6_all, p.all) { _, walk ->
            ListRow(whenText(walk.at, zone), distanceText(p.result(walk)), onClick = { shown = walk.at }, trailing = { Chevron() })
        }
    }
    val p = page ?: return
    p.all.firstOrNull { it.at == shown }?.let { walk ->
        WalkSheet(p.result(walk), compared = p.profile != null, zone, asked = walk.canBeAsked(now), onDismiss = { shown = null }, onRate = { rated = walk.at }) {
            shown = null
            vm.deleteWalk(walk.at)
        }
    }
    p.all.firstOrNull { it.at == rated }?.let { walk ->
        FeltEffortSheet(
            walk.effort, onDismiss = { rated = null }, about = named(walk, zone, inside = true),
            question = stringResource(R.string.walk6_felt_ask), note = stringResource(R.string.walk6_felt_whole),
        ) { given ->
            rated = null
            vm.rateWalk(walk.at, given)
        }
    }
}

/** From the countdown until there is nothing more to do: a length that is in doubt has to be settled, and a walk that wasn't measured is told of. */
internal val HomeWalk.State?.underWay: Boolean
    get() = this != null && stage != Stage.LOOKING && !(stage == Stage.OVER && end is HomeWalk.End.Kept && doubtful == null)

/** How far a walk went, how that is among people alike, which are [compared] when the person has a profile, what it was before, and how it was measured. */
@Composable
private fun WalkSummary(result: Result, compared: Boolean) {
    val walk = result.walk
    Column(Modifier.fillMaxWidth().saidAsOne(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Amount(count(walk.metres), stringResource(R.string.walk6_metres_unit))
        if (!result.counts) Note(stringResource(R.string.walk6_shorter)) else if (result.walks > 1) Note(stringResource(R.string.walk6_longest, result.walks))
        if (compared) Among(result)
        result.change?.let { Note(metresChange(it)) }
    }
    if (result.change != null && result.change.by != 0.0 && !result.change.sure) Note(stringResource(R.string.walk6_by_chance))
    val course = walk.course
    SealedTitle(walk.walked.quality) {
        Note(if (course == null) stringResource(R.string.walk6_by_gps) else counted(R.plurals.walk6_by_course, course.lengths, lengthText(course.lengthM)))
    }
    if (course == null && walk.walked.quality.grade == Grade.WEAK) Note(stringResource(R.string.walk6_weak))
    if (walk.walked.hilly == true) Note(stringResource(R.string.walk6_hilly))
}

/** Where the walk stands among healthy people of the same sex, age and body. */
@Composable
private fun Among(result: Result) {
    val expected = result.expected
    val percent = result.percent
    if (expected == null || percent == null) {
        val (ages, indexes) = SixMinuteWalk.AGES to SixMinuteWalk.INDEXES
        Note(stringResource(R.string.walk6_unlike, rangeText(count(ages.first), count(ages.last)), rangeText(count(indexes.start.toInt()), count(indexes.endInclusive.toInt()))))
        return
    }
    WholeText(stringResource(R.string.walk6_percent, percent), style = Omb.text.body, color = Omb.colors.text)
    RangeBar(result.walk.walked.metres, expected.least, expected.most, Omb.colors.move, inside = result.stands == Stands.WITHIN)
    val text = when (result.stands) {
        Stands.BELOW -> R.string.walk6_below
        Stands.ABOVE -> R.string.walk6_above
        else -> R.string.walk6_within
    }
    Note(stringResource(text, rangeText(count(expected.least.roundToInt()), count(expected.most.roundToInt()))))
}

/** Asks how hard the [walk] was. */
@Composable
private fun EffortQuestion(walk: WalkDone, zone: ZoneId, onRate: () -> Unit) = NudgeCard(
    R.drawable.ic_mood, stringResource(R.string.walk6_felt_ask), named(walk, zone), stringResource(R.string.felt_give), onRate, closeLabel = null, onClose = {},
)

@Composable
private fun EffortCard(given: Int, onChange: () -> Unit) = Card {
    GivenEffort(given)
    PillButton(stringResource(R.string.felt_change), onChange, style = PillStyle.TONAL)
}

/** The longest walk of each of the last tests, in the band of what people alike walk. */
@Composable
private fun DistanceChart(p: WalkPage) = DetailCard {
    val c = Omb.colors
    val charted = p.charted
    TileTitle(R.drawable.ic_directions_walk, stringResource(R.string.home_tests_results), c.move, c.text)
    val results = charted.map { p.result(it.best) }
    val metres = results.map { it.walk.walked.metres }
    val usual = results.map { r -> r.expected?.let { it.least..it.most } }
    val known = usual.filterNotNull()
    ResultsChart(
        stringResource(R.string.walk6_chart), charted.map { it.at }, p.zone, listOf(ResultLine(stringResource(R.string.walk6_distance), c.move, metres)),
        ChartSpan(metres + known.flatMap { listOf(it.start, it.endInclusive) }, LEAST_SPAN_M),
        if (known.isEmpty()) null else UsualBand(stringResource(R.string.walk6_usual), c.move, usual),
    ) { distanceText(results[it]) }
    if (p.otherwise) {
        val course = charted.last().best.course
        Note(if (course == null) stringResource(R.string.walk6_only_gps) else stringResource(R.string.walk6_only_course, lengthText(course.lengthM)))
    }
}

/** The pulse before, during and after, and how its rise is for a walk at one's quickest. */
@Composable
private fun PulseCard(body: WalkBody.Told) = Card {
    val c = Omb.colors
    TileTitle(R.drawable.ic_favorite, stringResource(R.string.h_heart_rate), c.heart, c.text)

    @Composable
    fun beats(bpm: Int) = stringResource(R.string.workouts_value_bpm, bpm)
    MeasureGrid(
        listOfNotNull(
            body.before?.let { Measure(stringResource(R.string.walk6_pulse_before), beats(it)) },
            body.end?.let { Measure(stringResource(R.string.walk6_pulse_end), beats(it)) },
            body.highest?.let { Measure(stringResource(R.string.walk6_pulse_highest), beats(it)) },
            body.drop?.let { Measure(stringResource(R.string.walk6_pulse_drop), dropText(it)) },
        ),
        maxColumns = 2, labelColor = c.textSecondary, valueColor = c.text, rowGap = 14.dp,
    )
    body.rise?.let { Note(riseText(it)) }
}

/** The metres of each minute, and what is known of the way they were walked. */
@Composable
private fun MinutesCard(walk: WalkDone) = DetailCard {
    val c = Omb.colors
    val name = stringResource(R.string.walk6_minutes)
    TileTitle(R.drawable.ic_timer, name, c.move, c.text)
    val minutes = walk.walked.minutes
    val most = minutes.max().coerceAtLeast(1.0)
    ChartScrub(
        slots = minutes.size,
        name = name,
        tip = { i -> stringResource(R.string.today_sub, stringResource(R.string.walk6_minute, i + 1), stringResource(R.string.walk6_metres, minutes[i].roundToInt())) },
        modifier = Modifier.fillMaxWidth(),
        mirrorInRtl = true,
    ) { picked ->
        Columns(minutes.size, 72.dp, 8.dp) { i -> listOf((minutes[i] / most).toFloat() to c.move.dimmedUnless(i == picked, picked != null)) }
    }
    LabelsAlong(listOf(1, minutes.size).map { stringResource(R.string.walk6_minute, it) }, Omb.text.axis, c.textSecondary)
    MeasureGrid(
        listOfNotNull(
            Measure(stringResource(R.string.wmeasure_speed), stringResource(R.string.traxk_splits_kmh, oneDecimal(walk.kmh))),
            walk.walked.stops?.let { rests ->
                val long = walk.walked.stoppedS?.takeIf { rests > 0 }?.let { stringResource(R.string.walk6_rests_long, secondsText(it)) }
                Measure(stringResource(R.string.walk6_rests), if (rests == 0) stringResource(R.string.walk6_rests_none) else count(rests), long)
            },
            walk.body.steps?.let { Measure(stringResource(R.string.h_steps), count(it)) },
            walk.cadence?.let { Measure(stringResource(R.string.h_cadence), stringResource(R.string.workouts_value_spm, it)) },
            walk.stepM?.let { Measure(stringResource(R.string.workouts_stride), stringResource(R.string.workouts_value_m, twoDecimals(it))) },
        ),
        maxColumns = 2, labelColor = c.textSecondary, valueColor = c.text, rowGap = 14.dp,
    )
}

/** All there is of one walk. */
@Composable
private fun WalkSheet(result: Result, compared: Boolean, zone: ZoneId, asked: Boolean, onDismiss: () -> Unit, onRate: () -> Unit, onDelete: () -> Unit) {
    val walk = result.walk
    var deleting by rememberSaveable { mutableStateOf(false) }
    OmbSheet(onDismiss) {
        SheetHead(whenText(walk.at, zone))
        Card { WalkSummary(result, compared) }
        if (walk.body.hasPulse) PulseCard(walk.body)
        MinutesCard(walk)
        val given = walk.effort
        if (given != null) EffortCard(given, onRate) else if (asked) EffortQuestion(walk, zone, onRate)
        Ways { WayOut(stringResource(R.string.walk6_delete), erases = true) { deleting = true } }
    }
    if (deleting) {
        ConfirmDialog(
            question = stringResource(R.string.walk6_delete_q),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                deleting = false
                onDelete()
            },
            onDismiss = { deleting = false },
        )
    }
}

// ---------------------------------------------------------------- Words

/** Somebody whose walks are all alike still sees them in a chart of so many metres, or a few steps would look like a cliff. */
private const val LEAST_SPAN_M = 100.0

/** An hour that is told without its seconds isn't over before it. */
private fun wholeMinute(at: Long): Long = (at + 59) / 60 * 60

/** "Ontem, 12:00 · 612 m" */
@Composable
private fun named(walk: WalkDone, zone: ZoneId, inside: Boolean = false): String =
    stringResource(R.string.today_sub, whenText(walk.at, zone, inside), stringResource(R.string.walk6_metres, walk.metres))

/** "612 m · 105% da média" */
@Composable
internal fun distanceText(result: Result): String {
    val metres = stringResource(R.string.walk6_metres, result.walk.metres)
    return result.percent?.let { stringResource(R.string.today_sub, metres, stringResource(R.string.walk6_percent_short, it)) } ?: metres
}

/** The length of a course: "30", and "12,5" where it isn't whole. */
internal fun lengthText(metres: Double): String = if (metres % 1 == 0.0) count(metres.toInt()) else oneDecimal(metres)

private val WalkBody.Told.hasPulse: Boolean get() = before != null || end != null || highest != null || drop != null

@Composable
private fun dropText(drop: HeartRateRecovery.Drop): String = stringResource(if (drop.exact) R.string.workouts_value_bpm else R.string.wfall_about, drop.bpm)

/** By how much the pulse rose from before the walk to its end, and how that is among healthy people. */
@Composable
private fun riseText(rise: Int): String {
    val usual = SixMinuteWalk.USUAL_RISE
    return when {
        rise <= 0 -> stringResource(R.string.walk6_rise_none, usual.first)
        rise < usual.first -> stringResource(R.string.walk6_rise_small, rise, usual.first)
        else -> stringResource(R.string.walk6_rise, rise, rangeText(count(usual.first), count(usual.last)))
    }
}

@Composable
internal fun metresChange(change: Change): String {
    val day = dayName(change.since, inside = true)
    val metres = stringResource(R.string.walk6_metres, abs(change.by).roundToInt())
    return when {
        change.by == 0.0 -> stringResource(R.string.home_tests_same, day)
        change.by > 0 -> stringResource(R.string.home_tests_more, metres, day)
        else -> stringResource(R.string.home_tests_less, metres, day)
    }
}
