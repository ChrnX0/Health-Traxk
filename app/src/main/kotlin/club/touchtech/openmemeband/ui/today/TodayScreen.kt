package club.touchtech.openmemeband.ui.today

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.LineHeightStyle
import club.touchtech.openmemeband.protocol.activity.BodyEnergy
import club.touchtech.openmemeband.protocol.activity.Weights
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.health.WellbeingStore
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.health.ActivitySyncer
import club.touchtech.openmemeband.ui.components.FigureText
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.ConnectionBanner
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.TabHeader
import club.touchtech.openmemeband.ui.components.TabScreen
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.health.DayData
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.omron.inShort
import club.touchtech.openmemeband.ui.settings.externalText
import club.touchtech.openmemeband.ui.settings.sourceText
import club.touchtech.openmemeband.ui.settings.weightText
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.omronSource
import club.touchtech.openmemeband.protocol.activity.TodayCardOrder
import club.touchtech.openmemeband.ui.components.TextWithAction
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.trends.TileTitle
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import kotlinx.coroutines.CancellationException

/**
 * The Today tab: the conclusion of the hour and the day as a ribbon or a list, or, for whoever prefers it
 * (Controle, App), the cards it opened with before.
 */
@Composable
fun TodayTab(vm: TodayViewModel = viewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    if (settings.todayClassic) ClassicTodayTab() else NewTodayTab()
}

/**
 * Today as cards: the day's goals, then a tile per health metric. Swipe the goals and tiles
 * sideways to step through days (never past today); the week strip follows.
 */
@Composable
private fun ClassicTodayTab(health: HealthViewModel = viewModel(), vm: TodayViewModel = viewModel(), setup: SetupViewModel = viewModel()) {
    val navigator = nav
    val link by vm.link.collectAsStateWithLifecycle()
    val setupState by setup.state.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val battery by vm.battery.collectAsStateWithLifecycle()
    val day by health.day.collectAsStateWithLifecycle()
    val live by health.live.collectAsStateWithLifecycle()
    val sync by health.sync.collectAsStateWithLifecycle()
    val strip by vm.strip.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    LaunchedEffect(day) { vm.setDay(day) }
    WarmNeighbourDays(health, vm, day)
    val today by health.today.collectAsStateWithLifecycle()
    LiveWatch(health, connected && day == today)
    var sheet by rememberSaveable { mutableStateOf<TodaySheet?>(null) }

    TabScreen {
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                TabHeader(
                    title = day.dayOfWeek.getDisplayName(TextStyle.FULL, uiLocale()).firstInText(),
                    subtitle = shortDate(day),
                    subtitleIcon = null,
                    trailing = { BandButton(battery, connected) { navigator.select(Tab.BAND) } },
                )
                TodaySyncCard(
                    link, sync, health::syncNow, setup::retryNow, onDetails = { sheet = TodaySheet.SYNC },
                    onSetup = if (setupState.isReady) null else ({ navigator.push(Route.Setup) }),
                )
                TextButton(onClick = { sheet = TodaySheet.TOOLS }, Modifier.onPage().inLine()) { Text(stringResource(R.string.phase9_tools_title)) }
                WeekStrip(strip, day, settings.dailyGoals, live) { health.showDay(it) }
                TextButton(onClick = { sheet = TodaySheet.CARDS }, Modifier.onPage().inLine()) { Text(stringResource(R.string.traxk_today_customize)) }
            }
        }
        item(key = "days") {
            // A fresh pager should the tab stay open past midnight, so its last page is always today.
            key(today) {
                val pager = rememberPagerState(initialPage = Period.DAY.pageOf(day, today)) { Period.DAY.pages }
                SyncDayPager(pager, day, today) { health.showDay(it) }
                HorizontalPager(pager, Modifier.fillMaxWidth().fullBleed(16.dp), key = { it }, verticalAlignment = Alignment.Top) { page ->
                    DayCards(health, vm, Period.DAY.startAt(page, today), today) { sheet = TodaySheet.GOALS }
                }
            }
        }
    }
    TodaySheets(sheet, health, vm, setup) { sheet = it }
}

/** What opens over Today, in either of its forms. */
internal enum class TodaySheet { GOALS, CARDS, TOOLS, SYNC, RESTING, ROUTINE, REPORT, RECOVERY }

/** The day as cards: tiles, patterns, recovery, what other apps keep, and the goals. */
@Composable
private fun DayCards(health: HealthViewModel, vm: TodayViewModel, date: LocalDate, today: LocalDate, onGoals: () -> Unit) {
    val isToday = date == today
    val live by health.live.collectAsStateWithLifecycle()
    val counted by health.counted.collectAsStateWithLifecycle()
    val strip by vm.strip.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val navigator = nav
    val context = LocalContext.current
    val wellbeing by WellbeingStore.changes.collectAsStateWithLifecycle()
    val pauses = remember(wellbeing) { WellbeingStore.pauses(context) }
    val d = dayDataOf(health, date)
    val dayExtras = dayExtrasOf(vm, date)
    val dayLive = live.takeIf { isToday }
    // Until the day's extras load, the strip already knows its goal inputs.
    val stored = dayExtras?.inputs ?: strip?.firstOrNull { it.date == date }?.inputs ?: GoalInputs.EMPTY
    val inputs = if (isToday) stored.withLive(dayLive) else stored
    val progress = inputs.progress(settings.dailyGoals)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        d?.let { Occurrences.RHYTHM.of(it.alerts) }?.takeIf { it.isNotEmpty() }?.let { rhythm ->
            RhythmRow(rhythm) { navigator.push(Route.MetricDetail(Metric.HEART_RATE, date)) }
        }
        when {
            d == null -> Unit
            !d.hasData && dayLive == null && dayExtras?.night == null -> EmptyDay(d)
            else -> {
                val light = lightDayOf(date)?.takeIf { it.light != null }
                val rows = remember(d, settings, light != null) {
                    tileRows(settings.todayCardOrder, settings.hiddenTodayCards, BodyEnergy.of(d.energy) != null, light != null)
                }
                HealthTiles(rows, TileData(d, dayExtras, dayLive, counted, isToday, vm.target(GoalKind.STANDING), light))
            }
        }
        if (isToday && dayExtras != null) PersonalPatternsCard(dayExtras)
        dayExtras?.readiness?.takeIf { it.hasHrv }?.let { ReadinessCard(it) }
        if (isToday) OtherAppsAndTip(health, settings.weights, today)
        // Without this the card says "waiting for the band" while the day is still being read.
        if (dayExtras != null || strip != null || dayLive != null) {
            SectionTitle(stringResource(R.string.traxk_daily_goals))
            if (Wellbeing.isPaused(pauses, date.toEpochDay())) {
                Text(stringResource(R.string.traxk_pause_today), Modifier.onPage(), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            }
            GoalCard(progress, goalHeadline(progress, isToday, inputs.hasData || dayLive != null), onEdit = onGoals)
        }
    }
}

/** What the own devices and other apps measured lately, and the tip to look back at. Only for today. */
@Composable
internal fun OtherAppsAndTip(health: HealthViewModel, weights: Weights, today: LocalDate) {
    val healthConnectEnabled by health.healthConnectEnabledFlow.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var pressure by remember { mutableStateOf<ExternalRow?>(null) }
    val others by health.others.collectAsStateWithLifecycle()
    val stored by health.changes.collectAsStateWithLifecycle()
    val navigator = nav
    LaunchedEffect(lifecycle, healthConnectEnabled) {
        if (healthConnectEnabled && lifecycle.isAtLeast(Lifecycle.State.RESUMED)) health.readOthers(minGapSeconds = 5 * 60L)
    }
    LaunchedEffect(lifecycle, healthConnectEnabled, others.version, stored) {
        if (!lifecycle.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        pressure = try {
            health.latestPressure()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }
    // A scale measured it lately; the weight shown is the one that counts, which may have been typed since. Without Health Connect only the own scale tells.
    val since = today.minusDays(HealthConnectExport.RECENT_DAYS).atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    val measured = weights.measured?.takeIf { it.at >= since && (healthConnectEnabled || omronSource(it.app) != null) }
    weights.now?.takeIf { measured != null }?.let { weight ->
        ExternalVitalCard(
            R.drawable.ic_monitor_weight, Omb.colors.primary, stringResource(R.string.traxk_weight),
            stringResource(R.string.settings_kg, weightText(weight.kg)),
            weight.app?.let { sourceText(it, weight.at) } ?: stringResource(R.string.traxk_weight_typed),
        ) { navigator.push(if (weight.app != null) Route.OtherAppMetric("weight") else Route.SettingsSub(SettingsPage.PROFILE)) }
    }
    pressure?.let {
        ExternalVitalCard(
            R.drawable.ic_monitor_heart, Omb.colors.heart, stringResource(R.string.traxk_pressure),
            externalText("pressure", it.value, it.value2),
            (listOf(sourceText(it.app, it.start, it.clock(ZoneId.systemDefault()))) + it.inShort.map { said -> stringResource(said) }).joinToString("\u00A0· "),
        ) { navigator.push(Route.OtherAppMetric("pressure")) }
    }
    val context = LocalContext.current
    val wellbeing by WellbeingStore.changes.collectAsStateWithLifecycle()
    remember(wellbeing, today) { Wellbeing.due(WellbeingStore.tips(context), today.toEpochDay()) }.firstOrNull()?.let { TipReviewCard(it) }
}

/** The sheet that is open, if any. [onSheet] closes it with null or swaps it for another. */
@Composable
internal fun TodaySheets(sheet: TodaySheet?, health: HealthViewModel, vm: TodayViewModel, setup: SetupViewModel, onSheet: (TodaySheet?) -> Unit) {
    val navigator = nav
    val close = { onSheet(null) }
    when (sheet) {
        null -> Unit
        TodaySheet.GOALS -> DailyGoalsSheet(vm, onDismiss = close)
        TodaySheet.RESTING -> {
            val link by vm.link.collectAsStateWithLifecycle()
            val day by health.day.collectAsStateWithLifecycle()
            val today by health.today.collectAsStateWithLifecycle()
            RestingSessionSheet(health, link is LinkState.Connected && day == today, onDismiss = close)
        }
        TodaySheet.ROUTINE -> BedtimeRoutineSheet(health, onDismiss = close)
        TodaySheet.REPORT -> HealthReportSheet(health, onDismiss = close)
        TodaySheet.TOOLS -> OmbSheet(onDismiss = close) {
            Text(stringResource(R.string.phase9_tools_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
            Text(stringResource(R.string.phase9_tools_intro), style = Omb.text.body, color = Omb.colors.textSecondary)
            fun go(route: Route) {
                onSheet(null)
                navigator.push(route)
            }
            RowGroup {
                row { NavRow(stringResource(R.string.traxk_breath_title), icon = R.drawable.ic_self_improvement) { go(Route.Breathing) } }
                row { NavRow(stringResource(R.string.phase9_routine_title), icon = R.drawable.ic_bedtime) { onSheet(TodaySheet.ROUTINE) } }
                row { NavRow(stringResource(R.string.phase9_rest_title), icon = R.drawable.ic_monitor_heart) { onSheet(TodaySheet.RESTING) } }
            }
            RowGroup {
                row { NavRow(stringResource(R.string.traxk_symptom_title), icon = R.drawable.ic_event_note) { go(Route.Symptoms) } }
                row { NavRow(stringResource(R.string.wrist_title), icon = R.drawable.ic_watch) { go(Route.WristQuestions) } }
                row { NavRow(stringResource(R.string.phase9_report_title), icon = R.drawable.ic_ios_share) { onSheet(TodaySheet.REPORT) } }
            }
            RowGroup {
                row { NavRow(stringResource(R.string.mode_title), icon = R.drawable.ic_tune) { go(Route.LifeModes) } }
                row { NavRow(stringResource(R.string.traxk_pause_title), icon = R.drawable.ic_pause) { go(Route.GoalPauses) } }
                row { NavRow(stringResource(R.string.traxk_tip_title), icon = R.drawable.ic_star) { go(Route.Tips()) } }
            }
        }
        TodaySheet.RECOVERY -> {
            val day by health.day.collectAsStateWithLifecycle()
            OmbSheet(onDismiss = close) {
                val extras = dayExtrasOf(vm, day)
                val readiness = extras?.readiness?.takeIf { it.hasHrv }
                Text(stringResource(R.string.readiness_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
                if (readiness != null) {
                    ReadinessCard(readiness)
                } else if (extras != null) {
                    Text(stringResource(R.string.ux_recovery_none), style = Omb.text.body, color = Omb.colors.textSecondary)
                }
            }
        }
        TodaySheet.CARDS -> {
            val settings by vm.settings.collectAsStateWithLifecycle()
            TodayCardsSheet(settings.hiddenTodayCards, settings.todayCardOrder, onSave = { hidden, order ->
                vm.setTodayCards(hidden, order)
                close()
            }, onDismiss = close)
        }
        TodaySheet.SYNC -> SyncSheet(health, vm, setup, onSheet)
    }
}

@Composable
private fun SyncSheet(health: HealthViewModel, vm: TodayViewModel, setup: SetupViewModel, onSheet: (TodaySheet?) -> Unit) {
    val navigator = nav
    val link by vm.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val setupState by setup.state.collectAsStateWithLifecycle()
    val sync by health.sync.collectAsStateWithLifecycle()
    val batteryAdaptive by health.batteryAdaptiveSync.collectAsStateWithLifecycle()
    val healthConnect by health.healthConnect.collectAsStateWithLifecycle()
    val pendingHealth by health.pendingHealthFiles.collectAsStateWithLifecycle()
    val healthConnectEnabled by health.healthConnectEnabledFlow.collectAsStateWithLifecycle()
    val queue by produceState<HealthViewModel.SyncQueueSummary?>(null, sync.running, sync.lastSyncMillis, healthConnect.lastExportMillis) {
        value = health.syncQueueSummary()
    }
    OmbSheet(onDismiss = { onSheet(null) }) {
        Text(stringResource(R.string.traxk_sync_panel), style = Omb.text.sheetTitle, color = Omb.colors.text)
        if (connected) {
            TodaySyncCard(link, sync, health::syncNow, setup::retryNow)
        } else {
            ConnectionBanner(onLeave = { onSheet(null) }, vm = setup)
            sync.lastSyncMillis?.let {
                Text(syncLine(sync, false), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            }
        }
        if (sync.savedFiles > 0) {
            Text(
                pluralStringResource(R.plurals.traxk_band_saved_files, sync.savedFiles, sync.savedFiles),
                style = Omb.text.rowSub, color = Omb.colors.textSecondary,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.traxk_sync_queue_title), style = Omb.text.cardTitle, color = Omb.colors.text)
            val bandQueueText = when {
                sync.running && sync.total > 0 -> stringResource(R.string.traxk_sync_files_progress, sync.done, sync.total)
                sync.running -> stringResource(R.string.trends_syncing)
                sync.interrupted -> stringResource(R.string.traxk_sync_interrupted)
                else -> stringResource(R.string.traxk_sync_queue_band_idle, counted(R.plurals.count_files, queue?.unparsedFiles ?: 0))
            }
            Text(bandQueueText, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            Text(
                stringResource(R.string.traxk_sync_queue_local, queue?.rawFiles ?: 0),
                style = Omb.text.rowSub,
                color = Omb.colors.textSecondary,
            )
            if (healthConnectEnabled) {
                Text(
                    stringResource(R.string.traxk_sync_queue_hc, queue?.pendingHealthConnect ?: 0),
                    style = Omb.text.rowSub,
                    color = Omb.colors.textSecondary,
                )
            }
            if (sync.batterySavingActive || sync.deferredCount > 0) {
                Text(
                    stringResource(R.string.traxk_sync_battery_deferred, sync.deferredCount),
                    style = Omb.text.rowSub,
                    color = Omb.colors.primary,
                )
            }
            if (batteryAdaptive) {
                Text(
                    stringResource(R.string.traxk_sync_battery_mode_on),
                    style = Omb.text.meta,
                    color = Omb.colors.textSecondary,
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.traxk_diag_title), style = Omb.text.cardTitle, color = Omb.colors.text)
            Text(if (setupState.isReady) reconnectDiagnosticText(link) else stringResource(R.string.traxk_diag_no_band), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.h_hc_title), style = Omb.text.cardTitle, color = Omb.colors.text)
            Text(healthConnectLine(healthConnectEnabled, healthConnect), style = Omb.text.body, color = Omb.colors.textSecondary)
            pendingHealth?.takeIf { it > 0 && healthConnectEnabled }?.let {
                Text(pluralStringResource(R.plurals.traxk_hc_pending_files, it, it),
                    style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            }
            TextButton(onClick = {
                onSheet(null)
                navigator.push(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
            }, Modifier.inLine()) {
                Text(stringResource(R.string.traxk_hc_settings))
            }
        }
    }
}

@Composable
private fun reconnectDiagnosticText(link: LinkState): String = stringResource(
    when (link) {
        is LinkState.Connected -> R.string.traxk_diag_connected
        LinkState.Connecting -> R.string.traxk_diag_connecting
        is LinkState.LoggingIn -> R.string.traxk_diag_logging_in
        LinkState.Idle -> R.string.traxk_diag_idle
        is LinkState.Waiting -> when (link.lastError) {
            LinkError.NO_PERMISSION -> R.string.traxk_diag_no_permission
            LinkError.BLUETOOTH_OFF -> R.string.traxk_diag_bt_off
            LinkError.WRONG_KEY -> R.string.traxk_diag_wrong_key
            LinkError.NOT_BOUND -> R.string.traxk_diag_not_bound
            LinkError.CANT_REACH, LinkError.TIMEOUT -> R.string.traxk_diag_cant_reach
            LinkError.PROTOCOL, LinkError.REJECTED, LinkError.UNSUPPORTED -> R.string.traxk_diag_protocol
            LinkError.DISCONNECTED -> R.string.traxk_diag_disconnected
            null -> R.string.traxk_diag_idle
        }
        is LinkState.Failed -> when (link.error) {
            LinkError.NO_PERMISSION -> R.string.traxk_diag_no_permission
            LinkError.BLUETOOTH_OFF -> R.string.traxk_diag_bt_off
            LinkError.WRONG_KEY -> R.string.traxk_diag_wrong_key
            LinkError.NOT_BOUND -> R.string.traxk_diag_not_bound
            LinkError.CANT_REACH, LinkError.TIMEOUT -> R.string.traxk_diag_cant_reach
            LinkError.PROTOCOL, LinkError.REJECTED, LinkError.UNSUPPORTED -> R.string.traxk_diag_protocol
            LinkError.DISCONNECTED -> R.string.traxk_diag_disconnected
        }
    },
)

@Composable
private fun TodayCardsSheet(hidden: Set<String>, order: List<String>, onSave: (Set<String>, List<String>) -> Unit, onDismiss: () -> Unit) {
    var draft by rememberSaveable { mutableStateOf(hidden) }
    var draftOrder by rememberSaveable { mutableStateOf(TodayCardOrder.normalize(order)) }
    val labels = mapOf(
        "sleep" to R.string.h_sleep,
        "energy" to R.string.truth_energy,
        "heart" to R.string.h_heart_rate,
        "oxygen" to R.string.today_blood_oxygen,
        "stress" to R.string.h_stress,
        "activity" to R.string.traxk_activity_overview,
        "active" to R.string.active_title,
        "light" to R.string.light_got,
    )
    // These two aren't there every day.
    val notes = mapOf("energy" to R.string.today_card_energy_note, "light" to R.string.light_card_note)
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.traxk_today_customize), style = Omb.text.sheetTitle, color = Omb.colors.text)
        Text(stringResource(R.string.traxk_today_customize_note), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        draftOrder.forEachIndexed { index, id ->
            val labelText = stringResource(labels.getValue(id))
            val moveUp = stringResource(R.string.traxk_today_move_up, labelText)
            val moveDown = stringResource(R.string.traxk_today_move_down, labelText)
            // The arrows bring their own room beside the name.
            TextWithSide(Modifier.fillMaxWidth(), gap = 0.dp, oneLine = largeText, side = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = index > 0, onClick = { draftOrder = TodayCardOrder.move(draftOrder, id, -1) },
                        modifier = Modifier.semantics { contentDescription = moveUp }) { Text("↑", Modifier.forTheEye()) }
                    TextButton(enabled = index < draftOrder.lastIndex, onClick = { draftOrder = TodayCardOrder.move(draftOrder, id, 1) },
                        modifier = Modifier.semantics { contentDescription = moveDown }) { Text("↓", Modifier.forTheEye()) }
                    OmbSwitch(labelText, id !in draft, { visible -> draft = if (visible) draft - id else draft + id })
                }
            }) {
                Column {
                    Text(labelText, Modifier.forTheEye(), style = Omb.text.body, color = Omb.colors.text)
                    notes[id]?.let { Text(stringResource(it), style = Omb.text.rowSub, color = Omb.colors.textSecondary) }
                }
            }
        }
        PillButton(stringResource(R.string.alarms_save), { onSave(draft, draftOrder) }, Modifier.fillMaxWidth(), large = true)
    }
}

@Composable
private fun ExternalVitalCard(@DrawableRes icon: Int, tint: Color, title: String, measurement: String, source: String, onClick: () -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TileTitle(icon, title, tint, c.text, opens = true)
        Text(measurement, style = Omb.text.figureM, color = c.text)
        Text(source, style = Omb.text.rowSub, color = c.textSecondary)
    }
}

@Composable
internal fun TodaySyncCard(
    link: LinkState,
    sync: ActivitySyncer.Status,
    onSync: () -> Unit,
    onRetry: () -> Unit,
    onDetails: (() -> Unit)? = null,
    /** Set while no band and key are saved: there is nothing to connect to yet. */
    onSetup: (() -> Unit)? = null,
) {
    val c = Omb.colors
    val connected = link is LinkState.Connected
    val retrying = link is LinkState.Waiting && link.retryAtMillis != null
    val headline = when {
        onSetup != null -> R.string.bn_not_set_up
        connected -> R.string.traxk_band_connected
        link is LinkState.Connecting || link is LinkState.LoggingIn -> R.string.bn_connecting
        retrying -> R.string.bn_reconnecting
        else -> R.string.traxk_band_offline
    }
    val transient = link is LinkState.Connecting || link is LinkState.LoggingIn
    val iconColor = if (connected) c.onMintContainer else c.textSecondary
    val action: @Composable () -> Unit = {
        when {
            onSetup != null -> TextButton(onSetup, Modifier.inLine()) { Text(stringResource(R.string.bn_set_up)) }
            connected && !sync.running -> TextButton(onSync, Modifier.inLine()) { Text(stringResource(R.string.traxk_sync_now)) }
            retrying -> TextButton(onRetry, Modifier.inLine()) { Text(stringResource(R.string.conn_retry_now)) }
            !sync.running && onDetails != null -> TextButton(onDetails, Modifier.inLine()) { Text(stringResource(R.string.traxk_sync_details)) }
        }
    }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer),
    ) {
        val details = if (onDetails != null) Modifier.clickable(role = Role.Button, onClick = onSetup ?: onDetails) else Modifier
        Row(
            Modifier.fillMaxWidth().then(details).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(if (connected) c.mintContainer else c.surface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_sync), null, Modifier.size(20.dp), tint = iconColor)
            }
            TextWithAction(Modifier.weight(1f), action) {
                // Two lines stand beside the middle of the disc, and more begin with it.
                Column(Modifier.heightIn(min = 40.dp), verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                    Text(stringResource(headline), style = Omb.text.rowTitle, color = c.text)
                    Text(
                        when {
                            onSetup != null -> stringResource(R.string.bn_not_set_up_sub)
                            sync.running && sync.total > 0 -> stringResource(R.string.traxk_sync_files_progress, sync.done, sync.total)
                            sync.interrupted && !sync.running -> stringResource(R.string.traxk_sync_interrupted)
                            !connected && sync.lastSyncMillis == null -> stringResource(R.string.traxk_sync_open_details)
                            else -> syncLine(sync, connected)
                        },
                        style = Omb.text.rowSub,
                        color = c.textSecondary,
                    )
                }
            }
        }
        if (sync.running && sync.total > 0) {
            LinearProgressIndicator(
                progress = { (sync.done.toFloat() / sync.total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = c.primary,
                trackColor = c.surfaceContainer,
            )
        } else if (sync.running || transient) {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = c.primary, trackColor = c.surfaceContainer)
        }
    }
}

@Composable
private fun healthConnectLine(enabled: Boolean, status: HealthConnectExport.Status): String {
    val last = status.lastExportMillis
    return when {
        !enabled -> stringResource(R.string.traxk_hc_disabled)
        status.running -> stringResource(R.string.traxk_hc_syncing)
        status.issue == HealthConnectExport.Issue.NO_WRITE_PERMISSION -> stringResource(R.string.traxk_hc_permissions)
        status.issue == HealthConnectExport.Issue.PROVIDER_UNAVAILABLE -> stringResource(R.string.h_hc_missing)
        status.failed -> stringResource(R.string.traxk_hc_failed)
        last == null -> stringResource(R.string.traxk_hc_waiting)
        else -> stringResource(R.string.traxk_hc_last, dateTimeText(LocalContext.current, last, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH))
    }
}

/** Lets the pager run to the screen edges past the list's [gutter], so pages slide in from the edge. */
private fun Modifier.fullBleed(gutter: Dp) = layout { measurable, constraints ->
    val extra = gutter.roundToPx() * 2
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(placeable.width - extra, placeable.height) { placeable.place(-gutter.roundToPx(), 0) }
}

/** Asks the band for live steps and heart rate while [on] and the app is in front. */
@Composable
fun LiveWatch(health: HealthViewModel, on: Boolean) {
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = on && state.isAtLeast(Lifecycle.State.STARTED)
    DisposableEffect(active) {
        if (active) health.watchLive(true)
        onDispose { if (active) health.watchLive(false) }
    }
}

/** "Synced 4 min ago" while connected; "Last synced 13:58" while not. */
@Composable
private fun syncLine(sync: ActivitySyncer.Status, connected: Boolean): String {
    val now = rememberMillis(30_000L)
    val clock = rememberClock()
    val last = sync.lastSyncMillis
    return when {
        sync.running -> stringResource(R.string.today_syncing)
        last == null -> stringResource(R.string.h_never_synced)
        !connected -> {
            val date = Instant.ofEpochMilli(last).atZone(currentZone()).toLocalDate()
            val time = clock.at(last / 1000)
            if (date == currentDate()) stringResource(R.string.today_last_synced, time) else stringResource(R.string.today_last_synced_on, dayName(date, inside = true), time)
        }
        else -> {
            val minutes = ((now - last) / 60_000).toInt().coerceAtLeast(0)
            when {
                minutes < 1 -> stringResource(R.string.today_synced_now)
                minutes < 60 -> pluralStringResource(R.plurals.today_synced_min_ago, minutes, minutes)
                else -> {
                    val date = Instant.ofEpochMilli(last).atZone(currentZone()).toLocalDate()
                    val time = clock.at(last / 1000)
                    if (date == currentDate()) stringResource(R.string.today_synced_at, time) else stringResource(R.string.today_last_synced_on, dayName(date, inside = true), time)
                }
            }
        }
    }
}

/** The watch button with the battery badge; opens the Band tab. */
@Composable
internal fun BandButton(battery: Int?, connected: Boolean, onClick: () -> Unit) {
    val c = Omb.colors
    val description = if (battery != null) stringResource(R.string.today_band_button_battery, battery) else stringResource(R.string.today_band_button)
    // Large digits would cover the watch: it goes up a little, and they go down.
    val apart = if (largeText) 4.dp else 0.dp
    Box(Modifier.size(48.dp)) {
        Box(
            Modifier
                .size(48.dp)
                .clip(OmbShapes.small)
                .background(c.primaryContainer)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_nav_band), null, Modifier.offset(y = -apart).size(24.dp), tint = c.onPrimaryContainer)
        }
        if (battery != null) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 6.dp + apart, y = 6.dp + apart * 2)
                    .heightIn(min = 20.dp)
                    .clip(CircleShape)
                    .background(if (connected) c.primary else c.textSecondary)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                // No taller than its digits, for the same reason.
                val digits = Omb.text.meta.copy(lineHeight = 1.em, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))
                Text(battery.toString(), Modifier.forTheEye(), style = digits, color = if (connected) c.onPrimary else c.surface)
            }
        }
    }
}

/** The last seven days; the selected one is a primary pill. Dots: one per goal, filled when met. */
@Composable
private fun WeekStrip(
    strip: List<StripDay>?,
    selected: LocalDate,
    goals: List<club.touchtech.openmemeband.features.DailyGoal>,
    live: club.touchtech.openmemeband.protocol.activity.RealtimeStats?,
    onSelect: (LocalDate) -> Unit,
) {
    val c = Omb.colors
    val today = currentDate()
    val days = strip ?: (6L downTo 0L).map { StripDay(today.minusDays(it), GoalInputs.EMPTY) }
    val locale = uiLocale()
    val whole = remember(locale) { DateTimeFormatter.ofPattern(datePattern(locale, "EEEEdMMMM"), locale) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        days.forEach { sd ->
            val on = sd.date == selected
            val inputs = if (sd.date == today) sd.inputs.withLive(live) else sd.inputs
            val met = inputs.progress(goals).map { it.met }
            // A letter, a number and dots of two colours.
            val spoken = listOfNotNull(
                whole.format(sd.date),
                if (met.isEmpty()) null else stringResource(R.string.today_headline_past, met.count { it }, met.size),
            ).joinToString(", ")
            Column(
                Modifier
                    // Narrower where the seven don't fit: the last one, today, would get what the others leave.
                    .weight(1f, fill = false)
                    .width(46.dp)
                    .clip(CircleShape)
                    .background(if (on) c.primary else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(sd.date) }
                    .clearAndSetSemantics {
                        this.selected = on
                        contentDescription = spoken
                    }
                    .padding(top = 6.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(weekdayLetter(sd.date), style = Omb.text.meta, color = if (on) c.onPrimary else c.textSecondary)
                Text(
                    sd.date.dayOfMonth.toString(),
                    style = OmbType.chip.copy(fontSize = 17.sp, lineHeight = 20.sp),
                    color = if (on) c.onPrimary else c.text,
                    textAlign = TextAlign.Center,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    met.forEach { done ->
                        val dot = when {
                            on && done -> if (c.isDark) c.onPrimary else c.sunContainer
                            on -> c.onPrimary.copy(alpha = 0.3f)
                            done -> c.primary
                            else -> c.primary.copy(alpha = if (c.isDark) 0.25f else 0.2f)
                        }
                        Box(Modifier.size(6.dp).clip(CircleShape).background(dot))
                    }
                }
            }
        }
    }
}

/** The primary goal card: headline sentence, edit button, up to three rings. */
@Composable
private fun GoalCard(progress: List<GoalProgress>, headline: String, onEdit: () -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Text(headline, style = Omb.text.hero, color = c.text, modifier = Modifier.weight(1f))
            val editLabel = stringResource(R.string.today_edit_goals)
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(c.primaryContainer)
                    .clickable(role = Role.Button, onClick = onEdit)
                    .semantics { contentDescription = editLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(18.dp), tint = c.onPrimaryContainer)
            }
        }
        if (progress.isNotEmpty()) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val room = (maxWidth - 8.dp * (progress.size - 1)) / progress.size - 20.dp
                val words = progress.flatMap { goalOf(it.goal).split(' ') }
                if (labelWidth(progress.mapNotNull { it.figure() }, goalFigure) <= room && labelWidth(words, Omb.text.meta) <= room) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        progress.forEach { p -> GoalRingTile(p, Modifier.weight(1f).fillMaxHeight()) }
                    }
                } else {
                    // One under the other, where a number or a word would be cut in its share of the line.
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        progress.forEach { p -> GoalRingTile(p, Modifier.fillMaxWidth(), wide = true) }
                    }
                }
            }
        }
    }
}

private val goalFigure = OmbType.figureL.copy(fontSize = 26.sp, letterSpacing = (-0.025).em)

/** A goal's ring over its number and what was asked for, or with [wide] beside them. */
@Composable
private fun GoalRingTile(p: GoalProgress, modifier: Modifier, wide: Boolean = false) {
    val c = Omb.colors
    val met = p.met
    val bg = if (met) c.primaryContainer else c.surface
    val fg = if (met) c.onPrimaryContainer else c.text
    val track = c.primary.copy(alpha = 0.18f)
    val arc = c.primary
    val ring = @Composable {
        Box(contentAlignment = Alignment.Center) {
            GoalRing(p.fraction, track, arc)
            Icon(painterResource(if (met) R.drawable.ic_check else p.goal.kind.icon), null, Modifier.size(22.dp), tint = fg)
        }
    }
    val texts = @Composable {
        FigureText(p.figure(), goalFigure, fg, maxLines = 1)
        Text(goalOf(p.goal), style = Omb.text.meta, color = fg, textAlign = if (wide) TextAlign.Start else TextAlign.Center)
    }
    val said = "${stringResource(p.goal.kind.label)}: ${p.text()}"
    val tile = modifier.clip(OmbShapes.tile).background(bg).clearAndSetSemantics { contentDescription = said }.padding(10.dp)
    if (wide) {
        Row(tile, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ring()
            Column { texts() }
        }
    } else {
        Column(tile, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ring()
            texts()
        }
    }
}

/** A day without readings, and where the band was, when it says so. */
@Composable
internal fun EmptyDay(d: DayData) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.h_no_data_title), style = Omb.text.cardTitle, color = c.text)
        if (d.explained) {
            d.missing.forEach { Text(it.lineText(d.daySeconds), style = Omb.text.body, color = c.textSecondary) }
        } else {
            Text(stringResource(R.string.h_no_data_body), style = Omb.text.body, color = c.textSecondary)
        }
    }
}
