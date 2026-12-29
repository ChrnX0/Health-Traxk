package club.touchtech.openmemeband.ui.workouts

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.ActivitySyncer
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.PhoneGps
import club.touchtech.openmemeband.health.PhoneWorkout.News
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.seconds
import club.touchtech.openmemeband.health.shownDistance
import club.touchtech.openmemeband.health.span
import club.touchtech.openmemeband.protocol.activity.FeltEffort
import club.touchtech.openmemeband.protocol.activity.LiveSession
import club.touchtech.openmemeband.protocol.activity.WorkoutLog
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.ChoiceRow
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.EvenColumns
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.NudgeCard
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.TabHeader
import club.touchtech.openmemeband.ui.components.TabScreen
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.countForm
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.control.momentText
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.Shortcuts
import club.touchtech.openmemeband.ui.today.TileChevron
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.monthName
import club.touchtech.openmemeband.ui.today.rememberClock
import club.touchtech.openmemeband.ui.trends.hm

/** More than this at once would push the workouts themselves off the screen. */
private const val MAX_SUGGESTIONS = 3

@Composable
fun WorkoutsTab(health: HealthViewModel = viewModel(), vm: WorkoutsViewModel = viewModel()) {
    val n = nav
    val context = LocalContext.current
    val workouts by health.workouts.collectAsStateWithLifecycle()
    val gps by health.workout.collectAsStateWithLifecycle()
    val sync by health.sync.collectAsStateWithLifecycle()
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    LaunchedEffect(connected) { if (connected) health.syncIfStale() }

    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var beginning by rememberSaveable { mutableStateOf(false) }
    // From when to when the workout ran that is being given a number.
    var rating by rememberSaveable { mutableStateOf<Pair<Long, Long>?>(null) }
    // Of the older months only their totals stand; these are the ones whose workouts were asked for.
    var unfolded by rememberSaveable { mutableStateOf(listOf<String>()) }

    val all = workouts
    // Each type once, with its sport for the icon and group; groups in the table's order.
    val sports = remember(all) { all.orEmpty().map { Sports.of(it) }.distinctBy { it.name } }
    val types = remember(sports) { sports.map { it.name } }
    val active = filter?.takeIf { it in types }
    val shown = remember(all, active) { all?.filter { active == null || Sports.of(it).name == active } }
    val zone = currentZone()
    val log = remember(shown, zone) { shown.orEmpty().log(zone) }
    val unusual by vm.unusual.collectAsStateWithLifecycle()
    val months = remember(log) { WorkoutLog.months(log) }
    val byStart = remember(shown) { shown.orEmpty().associateBy { it.start } }
    val records = vm.rememberRecords(all)
    val holders = remember(records) { records?.holders().orEmpty() }
    val question = vm.rememberQuestion(shown)
    val lostAt = lostSince(gps, link)
    val live = gps.running || lostAt != null
    LaunchedEffect(live) { if (live) beginning = false }
    val awaited by health.awaited.state.collectAsStateWithLifecycle()
    val phone by health.phone.state.collectAsStateWithLifecycle()
    // Ended by the button of the card, its page opens; ended elsewhere, it only joins the list.
    var ended by rememberSaveable { mutableStateOf(false) }
    val resources = LocalResources.current
    LaunchedEffect(phone.told, beginning) {
        val told = phone.told ?: return@LaunchedEffect
        val failure = phone.failure
        when {
            told.news == News.CUT || failure != null && beginning -> return@LaunchedEffect
            failure != null -> health.tell(resources.getString(failure))
            told.news == News.TOO_SHORT -> health.tell(resources.getString(R.string.begin_too_short))
            ended -> told.start?.let { n.push(Route.Workout(it)) }
        }
        ended = false
        health.phone.heardNews()
    }

    TabScreen(gap = 0.dp) {
        item(key = "header") {
            TabHeader(title = stringResource(R.string.tab_workouts), subtitle = syncedText(sync)) {
                if (types.size > 1) SportFilter(active?.let { name -> stringResource(sports.first { it.name == name }.nameRes) } ?: stringResource(R.string.workouts_filter_all)) { picking = true }
            }
        }
        phone.told?.takeIf { it.news == News.CUT }?.start?.let { start ->
            card("cut") {
                CutCard(all?.find { it.start == start }, onOpen = {
                    health.phone.heardNews()
                    n.push(Route.Workout(start))
                }, onClose = health.phone::heardNews)
            }
        }
        // Where the running one was, but not above the next.
        fun coming() = awaited?.let { card("awaited") { AwaitedCard(it, connected, health::syncNow, health.awaited::close) } }
        if (!live) coming()
        if (gps.active && !live) card("lent") { LentCard(gps) }
        card("live") {
            if (live) {
                LiveCard(gps, lostAt, { n.push(Route.StrengthSession(System.currentTimeMillis() / 1000)) }, health.phone::pause, health.phone::resume) {
                    ended = true
                    health.phone.finish()
                }
            } else {
                BeginRow(proven = all == null || all.bandHasDoneOne()) { beginning = true }
            }
        }
        if (live) coming()
        suggestions.take(MAX_SUGGESTIONS).forEach { s ->
            card("suggest-${s.start}") { SuggestionCard(s, sports.map { it.code }, onAdd = { vm.confirm(s, it) }, onDismiss = { vm.dismiss(s) }) }
        }
        question?.takeIf { !live }?.let { asked ->
            byStart[asked.workout.start]?.let { w ->
                card("felt") {
                    FeltEffortQuestion(w, onRate = { rating = w.start to w.end }) {
                        vm.rate(w.span, null)
                        if (asked.last) health.tell(resources.getString(R.string.felt_no_more))
                    }
                }
            }
        }
        if (log.isNotEmpty()) card("week") { WeekCard(log, unusual) { n.push(Route.TrainingWeeks(active)) } }
        card("tools") {
            Shortcuts(
                listOf(
                    Triple(R.drawable.ic_calendar_today, R.string.ux_workouts_plan) { n.push(Route.TrainingCalendar) },
                    Triple(R.drawable.ic_fitness_center, R.string.ux_workouts_strength) { n.push(Route.StrengthLog) },
                    Triple(R.drawable.ic_monitor_heart, R.string.ux_workouts_zones) { n.push(Route.SportZones) },
                    Triple(R.drawable.ic_trophy, R.string.records_title) { n.push(Route.Records) },
                ),
            )
        }
        card("vo2") {
            val latest by vm.latestVo2.collectAsStateWithLifecycle()
            RowGroup {
                row { Vo2Row(latest) { n.push(Route.Vo2Max) } }
                row { NavRow(stringResource(R.string.home_tests), icon = R.drawable.ic_one_leg) { n.push(Route.HomeTests) } }
            }
        }
        if (all != null && all.isEmpty()) card("empty") { EmptyCard(stringResource(R.string.h_no_workouts_title), stringResource(R.string.h_no_workouts_body)) }
        // The newest months are listed; the older ones, which would make the page go on for years, are a press away.
        months.forEachIndexed { index, month ->
            val key = month.month.toString()
            val folds = index >= MONTHS_OPEN
            val open = !folds || key in unfolded
            card(key) { MonthHead(month) { n.push(Route.TrainingMonths(active, month.month.atDay(1))) } }
            if (open) rowItems(month.ids.mapNotNull(byStart::get), key = { it.start }, gap = CARD_GAP) { w -> WorkoutRow(w, w.start in holders) { n.push(Route.Workout(w.start)) } }
            if (folds) card("$key-fold") {
                val label = if (open) stringResource(R.string.workouts_hide_month) else stringResource(R.string.workouts_show_month, counted(R.plurals.count_workouts, month.ids.size))
                LineButton(label, { unfolded = if (open) unfolded - key else unfolded + key })
            }
        }
    }

    if (beginning) {
        BeginSheet(health, sportToOffer(all.orEmpty()), sports.map { it.code }, connected) {
            beginning = false
            health.forgetFailure()
        }
    }
    rating?.let { (start, end) ->
        val workout = Span(start, end)
        FeltEffortSheet(null, onDismiss = { rating = null }, about = all?.find { FeltEffort.same(it.span, workout) }?.let { named(it) }) { given ->
            rating = null
            vm.rate(workout, given)
            if (given != null) health.tell(resources.getString(R.string.felt_kept, resources.getString(R.string.felt_of_ten, given)))
        }
    }
    if (picking) {
        OmbSheet(onDismiss = { picking = false }) {
            SheetHead(stringResource(R.string.workouts_filter_title))
            RowGroup {
                row {
                    ChoiceRow(stringResource(R.string.workouts_filter_all), active == null) {
                        filter = null
                        picking = false
                    }
                }
            }
            val groups = sports.groupBy { it.category }.toSortedMap()
            groups.forEach { (category, members) ->
                // A heading only helps once there is more than one group.
                if (groups.size > 1) SectionTitle(stringResource(categoryName(category)))
                RowGroup {
                    members.forEach { sport ->
                        row {
                            ChoiceRow(stringResource(sport.nameRes), active == sport.name, leading = { IconTile(sportIcon(sport)) }) {
                                filter = sport.name
                                picking = false
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Header

@Composable
private fun syncedText(sync: ActivitySyncer.Status): String {
    val now = rememberMillis(30_000L)
    if (sync.running) return stringResource(R.string.workouts_syncing)
    if (sync.interrupted) return stringResource(R.string.traxk_sync_interrupted)
    val last = sync.lastSyncMillis ?: return stringResource(R.string.h_never_synced)
    val minutes = ((now - last) / 60_000).coerceAtLeast(0)
    return when {
        minutes < 1 -> stringResource(R.string.workouts_synced_now)
        minutes < 60 -> stringResource(R.string.workouts_synced_min, minutes.toInt())
        minutes < 24 * 60 -> stringResource(R.string.workouts_synced_hours, (minutes / 60).toInt())
        else -> stringResource(R.string.workouts_synced_on, dayName(last / 1000, inside = true))
    }
}

@Composable
private fun SportFilter(label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(OmbShapes.button)
            .background(Omb.colors.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 12.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(painterResource(R.drawable.ic_tune), null, Modifier.size(16.dp), tint = Omb.colors.text)
        Text(label, style = Omb.text.chip, color = Omb.colors.text)
    }
}

// ---------------------------------------------------------------- Live

/** Since when the running workout is out of reach, as its notification says it; null while it isn't. */
@Composable
private fun lostSince(gps: PhoneGps.State, link: LinkState): Long? {
    if (gps.lostAt == null) return null
    // The wait has an end, and nobody else looks at the clock.
    rememberMillis(30_000)
    return gps.lostSince(SystemClock.elapsedRealtime(), link)
}

/** The time of day of a moment on [SystemClock.elapsedRealtime]. */
@Composable
private fun timeOfDay(at: Long): String {
    val clock = rememberClock()
    return remember(at, clock) { clock.at((System.currentTimeMillis() - (SystemClock.elapsedRealtime() - at)) / 1000) }
}

/** No workout yet: a page on the wrist that one can begin from has the phone looking for where it is. */
@Composable
private fun LentCard(gps: PhoneGps.State) = RowGroup {
    row {
        ListRow(
            stringResource(R.string.workouts_live_on_band, liveSport(gps)),
            stringResource(if (gps.fixes == 0) R.string.workouts_live_waiting else R.string.workouts_live_ready),
            leading = { IconTile(R.drawable.ic_gps_fixed) },
        )
    }
}

@Composable
private fun liveSport(gps: PhoneGps.State): String = stringResource(gps.sport?.let { SportCodes.byCode(it)?.nameRes } ?: R.string.workouts_live_workout)

/**
 * The running workout. With [lostAt] it is out of reach: what is there is what was known then, and the card says so. Only one
 * begun from here can be commanded from here.
 */
@Composable
private fun LiveCard(gps: PhoneGps.State, lostAt: Long?, onSets: () -> Unit, onPause: () -> Unit, onResume: () -> Unit, onFinish: () -> Unit) {
    val c = Omb.colors
    val sport = liveSport(gps)
    val second = rememberMillis(1_000)
    val now = remember(second) { SystemClock.elapsedRealtime() }
    val pulse = gps.pulse(now)
    // How long it has run; it stands still while paused.
    val elapsed = gps.startedAt?.let { (((gps.stoppedAt(lostAt) ?: now) - it) / 1000).toInt().coerceAtLeast(0) }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.primary).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlowRow(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Box(
                    Modifier
                        .heightIn(min = 24.dp)
                        .clip(OmbShapes.label)
                        .background(if (c.isDark) c.onPrimary else c.sunContainer)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(if (lostAt == null) R.string.workouts_live else R.string.workouts_live_lost),
                        style = Omb.text.tag,
                        color = if (c.isDark) c.primary else c.onSunContainer,
                    )
                }
                Text(
                    if (gps.byPhone) sport else stringResource(R.string.workouts_live_on_band, sport),
                    style = Omb.text.cardTitle,
                    color = c.onPrimary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(painterResource(R.drawable.ic_phone_android), null, Modifier.size(16.dp), tint = c.onPrimary)
                if (gps.active) Icon(painterResource(R.drawable.ic_gps_fixed), null, Modifier.size(16.dp), tint = c.onPrimary)
            }
        }
        Figures(
            listOf(
                pulse?.toString() to stringResource(R.string.workouts_live_bpm),
                if (gps.active || (gps.distanceM ?: 0) > 0) {
                    gps.distanceM?.let { km(it, 2) } to stringResource(R.string.workouts_unit_km)
                } else {
                    gps.kcal?.let { count(it) } to stringResource(R.string.workouts_unit_kcal)
                },
                elapsed?.let { clock(it) } to stringResource(R.string.workouts_unit_time),
            ),
            Omb.text.figureL, c.onPrimary, gap = 8.dp,
        )
        gps.session?.let { LiveDetails(it, gps, pulse, moving = gps.stoppedAt(lostAt) == null) }
        val note = when {
            lostAt != null -> stringResource(if (gps.byPhone) R.string.begin_live_lost else R.string.live_workout_lost_since, timeOfDay(lostAt))
            gps.pausedAt != null -> stringResource(R.string.truth_live_paused)
            gps.active && gps.fixes == 0 -> stringResource(R.string.workouts_live_waiting)
            gps.byPhone -> null
            gps.active -> pluralStringResource(R.plurals.workouts_live_sent, countForm(gps.fixes), count(gps.fixes))
            else -> stringResource(R.string.begin_live_wrist)
        }
        if (note != null) Text(note, style = Omb.text.rowSub, color = c.onPrimary)
        val sets = onSets.takeIf { gps.sport?.let(SportCodes::byCode)?.category == Sports.Category.STRENGTH }
        if (gps.byPhone) {
            LiveButtons(paused = gps.pausedAt != null, sets, onPause, onResume, onFinish)
        } else if (sets != null) {
            LiveButton(stringResource(R.string.going_sets), R.drawable.ic_add, first = true, sets)
        }
    }
}

/**
 * It takes a pause to end it: a touch by mistake, on a phone in the hand of someone who runs, must not. Where there are sets to write down ([onSets]) that
 * comes first: it is done many times in a workout, and a pause maybe once.
 */
@Composable
private fun LiveButtons(paused: Boolean, onSets: (() -> Unit)?, onPause: () -> Unit, onResume: () -> Unit, onFinish: () -> Unit) {
    val alone = onSets == null
    EvenColumns(if (largeText) 1 else 2, gap = 8.dp, stretch = !alone) {
        if (onSets != null) LiveButton(stringResource(R.string.going_sets), R.drawable.ic_add, first = true, onSets)
        if (paused) {
            LiveButton(stringResource(R.string.live_workout_resume), R.drawable.ic_play_arrow, first = alone, onResume)
            LiveButton(stringResource(R.string.live_workout_finish), null, first = false, onFinish)
        } else {
            LiveButton(stringResource(R.string.live_workout_pause), R.drawable.ic_pause, first = alone, onPause)
        }
    }
}

/** A button of the live card, which has a colour of its own. The [first] is the one that is pressed most. */
@Composable
private fun LiveButton(text: String, icon: Int?, first: Boolean, onClick: () -> Unit) {
    val c = Omb.colors
    if (first) {
        PillButton(text, onClick, large = true, icon = icon, container = c.onPrimary, content = c.primary)
    } else {
        PillButton(text, onClick, style = PillStyle.OUTLINED, large = true, icon = icon, content = c.onPrimary)
    }
}

/** One begun from here ended without anyone saying so: the [workout] is in the history, up to its last sign of life. */
@Composable
private fun CutCard(workout: HealthStore.Workout?, onOpen: () -> Unit, onClose: () -> Unit) = NudgeCard(
    R.drawable.ic_history, stringResource(R.string.begin_cut_title),
    workout?.let { stringResource(R.string.begin_cut_sub, momentText(it.end * 1000)) },
    stringResource(R.string.begin_cut_open), onOpen, stringResource(R.string.truth_close), onClose,
)

/**
 * What the app adds to the band's numbers: pace, cadence, average and highest pulse, effort, zones and the last kilometres.
 * What is only true at this moment goes away with the [pulse] and once it isn't [moving].
 */
@Composable
private fun LiveDetails(s: LiveSession.Snapshot, gps: PhoneGps.State, pulse: Int?, moving: Boolean) {
    val c = Omb.colors
    val sport = gps.sport?.let(SportCodes::byCode)
    val cells = listOfNotNull(
        s.paceSeconds?.takeIf { moving && sport?.pace != false }?.let { stringResource(R.string.live_pace) to pace(it) },
        s.cadence?.takeIf { moving && it > 0 }?.let { stringResource(R.string.live_cadence) to count(it) },
        s.averageHeartRate?.let { stringResource(R.string.live_average) to it.toString() },
        s.maxHeartRate?.let { stringResource(R.string.live_highest) to it.toString() },
        s.effort?.let { stringResource(R.string.live_effort) to count(it) },
        // With a distance on screen the calories lost their place above.
        gps.kcal?.takeIf { gps.active || (gps.distanceM ?: 0) > 0 }?.let { stringResource(R.string.workouts_unit_kcal) to count(it) },
    )
    if (cells.isNotEmpty()) StatGrid(cells, 3, c.onPrimary, c.onPrimary, rowGap = 10.dp)
    val zone = s.zone?.takeIf { pulse != null && s.zoneSeconds.isNotEmpty() }
    val spent = s.zoneSeconds.withIndex().filter { it.value >= 60 }.map { (i, seconds) -> stringResource(R.string.effort_zone_time, i + 1, hm(seconds / 60)) }
    if (zone != null || spent.isNotEmpty()) {
        Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (zone != null) {
                Text(stringResource(if (zone == 0) R.string.live_zone_below else R.string.live_zone, zone), style = Omb.text.chip, color = c.onPrimary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(s.zoneSeconds.size) { i ->
                        Box(Modifier.weight(1f).height(10.dp).clip(CircleShape).background(c.onPrimary.copy(alpha = if (i + 1 == zone) 1f else 0.3f)))
                    }
                }
            }
            if (spent.isNotEmpty()) Text(spent.joinToString("\u00A0· "), style = Omb.text.rowSub, color = c.onPrimary)
        }
    }
    val splits = s.splits.takeLast(SHOWN_SPLITS)
    if (splits.isNotEmpty() && sport?.pace != false) {
        val missed = stringResource(R.string.live_split_missed)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.live_splits), style = Omb.text.chip, color = c.onPrimary)
            splits.reversed().forEach { Text(stringResource(R.string.live_split, it.km, it.seconds?.let(::clock) ?: missed), style = Omb.text.rowSub, color = c.onPrimary) }
        }
    }
}

private const val SHOWN_SPLITS = 3

// ---------------------------------------------------------------- List

/** How many months of the list start with their workouts in sight. */
private const val MONTHS_OPEN = 2

/** The name of a month and what its workouts add up to, which opens the page that holds it against the others. */
@Composable
private fun MonthHead(month: WorkoutLog.Month, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onOpen).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                monthName(month.month.atDay(1)),
                style = Omb.text.cardTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() },
            )
            Text(totalsLine(month.totals, withTime = true), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
        TileChevron(Omb.colors.textSecondary)
    }
}

/** One workout: its distance (or its time, in sports without one) reads down the right edge; a tap opens it. One that [holds] a record has a trophy. */
@Composable
private fun WorkoutRow(w: HealthStore.Workout, holds: Boolean, onClick: () -> Unit) {
    val sport = Sports.of(w)
    val distance = w.shownDistance()
    FigureRow(
        title = stringResource(sport.nameRes),
        subtitle = listOfNotNull(
            dayName(w.start),
            if (distance != null) clock(w.seconds()) else w.kcal?.takeIf { it > 0 }?.let { stringResource(R.string.workouts_value_kcal, count(it)) },
            w.avgHr?.takeIf { it > 0 }?.let { stringResource(R.string.workouts_value_bpm, it) },
        ).joinToString("\u00A0· "),
        figure = distance?.let { stringResource(R.string.workouts_value_km, km(it)) } ?: hm(w.seconds() / 60),
        onClick = onClick,
        mark = if (holds) {
            { Icon(painterResource(R.drawable.ic_trophy), stringResource(R.string.records_mark), Modifier.size(16.dp), tint = Omb.colors.energy) }
        } else {
            null
        },
        leading = { IconTile(sportIcon(sport)) },
    )
}
