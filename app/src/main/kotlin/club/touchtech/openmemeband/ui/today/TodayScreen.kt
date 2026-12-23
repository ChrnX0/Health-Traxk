package club.touchtech.openmemeband.ui.today

import androidx.compose.ui.platform.LocalResources
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.health.WellbeingStore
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.platform.LocalConfiguration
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
import club.touchtech.openmemeband.health.ActivitySyncer
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.ConnectionBanner
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.TabHeader
import club.touchtech.openmemeband.ui.components.TabScreen
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.protocol.activity.TodayCardOrder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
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
    val locale = LocalConfiguration.current.locales[0]
    val dateLabel = remember(day, locale) { day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)) }

    TabScreen {
        item(key = "header") {
            Column {
                TabHeader(
                    title = dayTitle(day),
                    subtitle = dateLabel,
                    subtitleIcon = null,
                    trailing = { BandButton(battery, connected) { navigator.select(Tab.BAND) } },
                )
                Spacer14()
                TodaySyncCard(
                    link, sync, health::syncNow, setup::retryNow, onDetails = { sheet = TodaySheet.SYNC },
                    onSetup = if (setupState.isReady) null else ({ navigator.push(Route.Setup) }),
                )
                TextButton(onClick = { sheet = TodaySheet.TOOLS }) { Text(stringResource(R.string.phase9_tools_title)) }
                Spacer14()
                WeekStrip(strip, day, settings.dailyGoals, live) { health.showDay(it) }
                TextButton(onClick = { sheet = TodaySheet.CARDS }) { Text(stringResource(R.string.traxk_today_customize)) }
            }
        }
        item(key = "days") {
            // A fresh pager should the tab stay open past midnight, so its last page is always today.
            key(today) {
                val pager = rememberPagerState(initialPage = Period.DAY.pageOf(day, today)) { Period.DAY.pages }
                SyncDayPager(pager, day, today) { health.showDay(it) }
                HorizontalPager(pager, Modifier.fillMaxWidth().fullBleed(16.dp), key = { it }, verticalAlignment = Alignment.Top) { page ->
                    TodayDayCards(health, vm, Period.DAY.startAt(page, today), today, Modifier.padding(horizontal = 16.dp)) { sheet = it }
                }
            }
        }
    }
    TodaySheets(sheet, health, vm, setup) { sheet = it }
}

/** What opens over Today, in either of its forms. */
internal enum class TodaySheet { GOALS, CARDS, TOOLS, SYNC, RESTING, ROUTINE, REPORT, WEIGHT, PRESSURE, RECOVERY }

/** The day as cards: tiles, patterns, recovery, what other apps keep, and the goals. */
@Composable
internal fun TodayDayCards(
    health: HealthViewModel,
    vm: TodayViewModel,
    date: LocalDate,
    today: LocalDate,
    modifier: Modifier = Modifier,
    /** False on the new Today, which already shows recovery and the goals further up. */
    alone: Boolean = true,
    open: (TodaySheet) -> Unit,
) {
    val isToday = date == today
    val live by health.live.collectAsStateWithLifecycle()
    val strip by vm.strip.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val healthConnect by health.healthConnect.collectAsStateWithLifecycle()
    val healthConnectEnabled by health.healthConnectEnabledFlow.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var external by remember { mutableStateOf(HealthConnectExport.ExternalVitals()) }
    LaunchedEffect(isToday, lifecycle, healthConnectEnabled, healthConnect.lastExportMillis) {
        if (!isToday || !lifecycle.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        external = try {
            health.latestExternalVitals()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            HealthConnectExport.ExternalVitals()
        }
    }
    val context = LocalContext.current
    val wellbeing by WellbeingStore.changes.collectAsStateWithLifecycle()
    val dueTips = remember(wellbeing, today) { Wellbeing.due(WellbeingStore.tips(context), today.toEpochDay()) }
    val pauses = remember(wellbeing) { WellbeingStore.pauses(context) }
    val d = dayDataOf(health, date)
    val dayExtras = dayExtrasOf(vm, date)
    val dayLive = live.takeIf { isToday }
    // Until the day's extras load, the strip already knows its goal inputs.
    val stored = dayExtras?.inputs ?: strip?.firstOrNull { it.date == date }?.inputs ?: GoalInputs.EMPTY
    val inputs = if (isToday) stored.withLive(dayLive) else stored
    val progress = inputs.progress(settings.dailyGoals)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            d == null -> Unit
            !d.hasData && dayLive == null && dayExtras?.night == null -> EmptyDay()
            else -> HealthTiles(d, dayExtras, dayLive, isToday, vm, settings.hiddenTodayCards, settings.todayCardOrder, titles = alone)
        }
        if (isToday && dayExtras != null) PersonalPatternsCard(dayExtras)
        dayExtras?.readiness?.takeIf { alone && it.hasHrv }?.let { ReadinessCard(it) }
        if (isToday && healthConnectEnabled) {
            external.weight?.let { weight ->
                ExternalVitalCard(
                    stringResource(R.string.traxk_weight),
                    stringResource(R.string.traxk_weight_kg, weight.kilograms),
                    weight.time, weight.sourcePackage,
                ) { open(TodaySheet.WEIGHT) }
            }
            external.pressure?.let { pressure ->
                ExternalVitalCard(
                    stringResource(R.string.traxk_pressure),
                    stringResource(R.string.traxk_pressure_mm_hg, pressure.systolic.roundToInt(), pressure.diastolic.roundToInt()),
                    pressure.time, pressure.sourcePackage,
                ) { open(TodaySheet.PRESSURE) }
            }
        }
        if (isToday) dueTips.firstOrNull()?.let { TipReviewCard(it) }
        // Without this the card says "waiting for the band" while the day is still being read.
        if (alone && (dayExtras != null || strip != null || dayLive != null)) {
            SectionTitle(stringResource(R.string.traxk_daily_goals))
            if (Wellbeing.isPaused(pauses, date.toEpochDay())) {
                Text(stringResource(R.string.traxk_pause_today), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            }
            GoalCard(progress, goalHeadline(progress, isToday, inputs.hasData || dayLive != null), onEdit = { open(TodaySheet.GOALS) })
        }
    }
}

/** The sheet that is open, if any. [onSheet] closes it with null or swaps it for another. */
@Composable
internal fun TodaySheets(sheet: TodaySheet?, health: HealthViewModel, vm: TodayViewModel, setup: SetupViewModel, onSheet: (TodaySheet?) -> Unit) {
    val navigator = nav
    val close = { onSheet(null) }
    when (sheet) {
        null -> Unit
        TodaySheet.WEIGHT -> ExternalHistorySheet(health, ExternalKind.WEIGHT, close)
        TodaySheet.PRESSURE -> ExternalHistorySheet(health, ExternalKind.PRESSURE, close)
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
            RowGroup(container = Omb.colors.surface, divider = Omb.colors.surfaceContainer) {
                row { NavRow(stringResource(R.string.traxk_breath_title), icon = R.drawable.ic_self_improvement) { go(Route.Breathing) } }
                row { NavRow(stringResource(R.string.phase9_routine_title), icon = R.drawable.ic_bedtime) { onSheet(TodaySheet.ROUTINE) } }
                row { NavRow(stringResource(R.string.phase9_rest_title), icon = R.drawable.ic_monitor_heart) { onSheet(TodaySheet.RESTING) } }
            }
            RowGroup(container = Omb.colors.surface, divider = Omb.colors.surfaceContainer) {
                row { NavRow(stringResource(R.string.traxk_symptom_title), icon = R.drawable.ic_event_note) { go(Route.Symptoms) } }
                row { NavRow(stringResource(R.string.wrist_title), icon = R.drawable.ic_watch) { go(Route.WristQuestions) } }
                row { NavRow(stringResource(R.string.phase9_report_title), icon = R.drawable.ic_ios_share) { onSheet(TodaySheet.REPORT) } }
            }
            RowGroup(container = Omb.colors.surface, divider = Omb.colors.surfaceContainer) {
                row { NavRow(stringResource(R.string.mode_title), icon = R.drawable.ic_tune) { go(Route.LifeModes) } }
                row { NavRow(stringResource(R.string.traxk_pause_title), icon = R.drawable.ic_pause) { go(Route.GoalPauses) } }
                row { NavRow(stringResource(R.string.traxk_tip_title), icon = R.drawable.ic_star) { go(Route.Tips()) } }
            }
        }
        TodaySheet.RECOVERY -> {
            val day by health.day.collectAsStateWithLifecycle()
            OmbSheet(onDismiss = close) {
                val readiness = dayExtrasOf(vm, day)?.readiness?.takeIf { it.hasHrv }
                Text(stringResource(R.string.readiness_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
                if (readiness != null) {
                    ReadinessCard(readiness)
                } else {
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
                else -> stringResource(R.string.traxk_sync_queue_band_idle, queue?.unparsedFiles ?: 0)
            }
            Text(stringResource(R.string.traxk_sync_queue_band, bandQueueText), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            Text(
                stringResource(R.string.traxk_sync_queue_local, queue?.rawFiles ?: 0),
                style = Omb.text.rowSub,
                color = Omb.colors.textSecondary,
            )
            Text(
                stringResource(R.string.traxk_sync_queue_hc, queue?.pendingHealthConnect ?: 0),
                style = Omb.text.rowSub,
                color = Omb.colors.textSecondary,
            )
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
            }) {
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
    var draft by remember { mutableStateOf(hidden) }
    var draftOrder by remember { mutableStateOf(TodayCardOrder.normalize(order)) }
    val labels = mapOf(
        "sleep" to R.string.h_sleep,
        "energy" to R.string.truth_energy,
        "heart" to R.string.h_heart_rate,
        "oxygen" to R.string.today_blood_oxygen,
        "stress" to R.string.h_stress,
        "activity" to R.string.traxk_activity_overview,
    )
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.traxk_today_customize), style = Omb.text.sheetTitle, color = Omb.colors.text)
        Text(stringResource(R.string.traxk_today_customize_note), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        draftOrder.forEachIndexed { index, id ->
            val labelText = stringResource(labels.getValue(id))
            val moveUp = stringResource(R.string.traxk_today_move_up, labelText)
            val moveDown = stringResource(R.string.traxk_today_move_down, labelText)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(labelText, modifier = Modifier.weight(1f), style = Omb.text.body, color = Omb.colors.text)
                TextButton(enabled = index > 0, onClick = { draftOrder = TodayCardOrder.move(draftOrder, id, -1) },
                    modifier = Modifier.semantics { contentDescription = moveUp }) { Text("↑") }
                TextButton(enabled = index < draftOrder.lastIndex, onClick = { draftOrder = TodayCardOrder.move(draftOrder, id, 1) },
                    modifier = Modifier.semantics { contentDescription = moveDown }) { Text("↓") }
                Switch(checked = id !in draft, onCheckedChange = { visible ->
                    draft = if (visible) draft - id else draft + id
                }, modifier = Modifier.semantics { contentDescription = labelText })
            }
        }
        TextButton(onClick = { onSave(draft, draftOrder) }) { Text(stringResource(R.string.alarms_save)) }
    }
}

@Composable
private fun appName(source: String): String {
    val context = LocalContext.current
    return remember(context, source) {
        runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(source, 0)).toString()
        }.getOrDefault(source)
    }
}

/** What other apps keep in Health Connect and this one only shows. */
private enum class ExternalKind { WEIGHT, PRESSURE }

/** The readings behind an external card, newest first. */
@Composable
private fun ExternalHistorySheet(health: HealthViewModel, kind: ExternalKind, onDismiss: () -> Unit) {
    val resources = LocalResources.current
    val readings by produceState<List<Triple<String, Instant, String>>?>(null, kind) {
        value = null
        value = try {
            val vitals = health.externalVitalsHistory()
            when (kind) {
                ExternalKind.WEIGHT -> vitals.first.map { Triple(resources.getString(R.string.traxk_weight_kg, it.kilograms), it.time, it.sourcePackage) }
                ExternalKind.PRESSURE -> vitals.second.map {
                    Triple(resources.getString(R.string.traxk_pressure_mm_hg, it.systolic.roundToInt(), it.diastolic.roundToInt()), it.time, it.sourcePackage)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
    }
    val c = Omb.colors
    OmbSheet(onDismiss = onDismiss) {
        Text(stringResource(if (kind == ExternalKind.WEIGHT) R.string.truth_weight_title else R.string.traxk_pressure), style = Omb.text.sheetTitle, color = c.text)
        Text(stringResource(R.string.truth_external_note), style = Omb.text.body, color = c.textSecondary)
        val shown = readings ?: return@OmbSheet
        if (shown.isEmpty()) Text(stringResource(R.string.truth_external_none), style = Omb.text.body, color = c.text)
        shown.forEach { (value, time, source) ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(value, style = Omb.text.rowTitle, color = c.text)
                val at = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date.from(time))
                Text(stringResource(R.string.today_sub, at, appName(source)), style = Omb.text.rowSub, color = c.textSecondary)
            }
        }
    }
}

@Composable
private fun ExternalVitalCard(title: String, measurement: String, time: Instant, source: String, onClick: () -> Unit) {
    val name = appName(source)
    val date = java.text.DateFormat.getDateInstance().format(java.util.Date.from(time))
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = Omb.text.rowTitle, color = c.text)
        Text(measurement, style = Omb.text.figureM, color = c.text)
        Text(stringResource(R.string.today_sub, name, date), style = Omb.text.rowSub, color = c.textSecondary)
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
    // Beside the text, or under it when the text is large.
    val action: @Composable () -> Unit = {
        when {
            onSetup != null -> TextButton(onClick = onSetup) { Text(stringResource(R.string.bn_set_up)) }
            connected && !sync.running -> TextButton(onClick = onSync) { Text(stringResource(R.string.traxk_sync_now)) }
            retrying -> TextButton(onClick = onRetry) { Text(stringResource(R.string.conn_retry_now)) }
            !sync.running && onDetails != null -> TextButton(onClick = onDetails) { Text(stringResource(R.string.traxk_sync_details)) }
        }
    }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer),
    ) {
        val details = if (onDetails != null) Modifier.clickable(role = Role.Button, onClick = onSetup ?: onDetails) else Modifier
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).then(details).padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(if (connected) c.mintContainer else c.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_sync), null, Modifier.size(18.dp), tint = iconColor)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
            if (!largeText) action()
        }
        if (largeText) Box(Modifier.padding(start = 44.dp, end = 4.dp)) { action() }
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
        status.lastResult?.startsWith("Failed:") == true -> stringResource(R.string.traxk_hc_failed)
        last == null -> stringResource(R.string.traxk_hc_waiting)
        else -> stringResource(R.string.traxk_hc_last, java.text.DateFormat.getDateTimeInstance().format(java.util.Date(last)))
    }
}

/** Lets the pager run to the screen edges past the list's [gutter], so pages slide in from the edge. */
private fun Modifier.fullBleed(gutter: Dp) = layout { measurable, constraints ->
    val extra = gutter.roundToPx() * 2
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(placeable.width - extra, placeable.height) { placeable.place(-gutter.roundToPx(), 0) }
}

@Composable
private fun Spacer14() = Box(Modifier.height(14.dp))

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
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    val clock = rememberClock()
    val last = sync.lastSyncMillis
    return when {
        sync.running -> stringResource(R.string.today_syncing)
        last == null -> stringResource(R.string.h_never_synced)
        !connected -> {
            val date = Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault()).toLocalDate()
            val time = clock.at(last / 1000)
            if (date == LocalDate.now()) stringResource(R.string.today_last_synced, time) else stringResource(R.string.today_last_synced_on, dayName(date), time)
        }
        else -> {
            val minutes = ((now - last) / 60_000).toInt().coerceAtLeast(0)
            when {
                minutes < 1 -> stringResource(R.string.today_synced_now)
                minutes < 60 -> pluralStringResource(R.plurals.today_synced_min_ago, minutes, minutes)
                else -> stringResource(R.string.today_synced_at, clock.at(last / 1000))
            }
        }
    }
}

/** The watch button with the battery badge; opens the Band tab. */
@Composable
internal fun BandButton(battery: Int?, connected: Boolean, onClick: () -> Unit) {
    val c = Omb.colors
    val description = if (battery != null) stringResource(R.string.today_band_button_battery, battery) else stringResource(R.string.today_band_button)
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
            Icon(painterResource(R.drawable.ic_nav_band), null, Modifier.size(24.dp), tint = c.onPrimaryContainer)
        }
        if (battery != null) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 6.dp, y = 6.dp)
                    .height(20.dp)
                    .clip(CircleShape)
                    .background(if (connected) c.primary else c.textSecondary)
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(battery.toString(), style = Omb.text.meta, color = if (connected) c.onPrimary else c.surface)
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
    val today = LocalDate.now()
    val days = strip ?: (6L downTo 0L).map { StripDay(today.minusDays(it), GoalInputs.EMPTY) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        days.forEach { sd ->
            val on = sd.date == selected
            val inputs = if (sd.date == today) sd.inputs.withLive(live) else sd.inputs
            val met = inputs.progress(goals).map { it.met }
            Column(
                Modifier
                    .width(46.dp)
                    .clip(CircleShape)
                    .background(if (on) c.primary else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(sd.date) }
                    .semantics { this.selected = on }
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
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.surfaceContainer).padding(16.dp),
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
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                progress.forEach { p -> GoalRingTile(p, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
}

@Composable
private fun GoalRingTile(p: GoalProgress, modifier: Modifier) {
    val c = Omb.colors
    val met = p.met
    val bg = if (met) c.primaryContainer else c.surface
    val fg = if (met) c.onPrimaryContainer else c.text
    val track = c.primary.copy(alpha = 0.18f)
    val arc = c.primary
    Column(
        modifier.clip(OmbShapes.tile).background(bg).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            GoalRing(p.fraction, track, arc)
            Icon(painterResource(if (met) R.drawable.ic_check else p.goal.kind.icon), null, Modifier.size(22.dp), tint = fg)
        }
        Text(p.figure(), style = OmbType.figureL.copy(fontSize = 26.sp, letterSpacing = (-0.025).em), color = fg, maxLines = 1)
        Text(goalOf(p.goal), style = Omb.text.meta, color = fg, maxLines = 2, textAlign = TextAlign.Center)
    }
}

@Composable
private fun EmptyDay() {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().padding(top = 0.dp).clip(OmbShapes.group).background(c.surfaceContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.h_no_data_title), style = Omb.text.cardTitle, color = c.text)
        Text(stringResource(R.string.h_no_data_body), style = Omb.text.body, color = c.textSecondary)
    }
}
