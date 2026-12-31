package club.touchtech.openmemeband.ui.control

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.backup.DriveBackup
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.DaysOffFeed
import club.touchtech.openmemeband.features.SettingChange
import club.touchtech.openmemeband.features.weatherNow
import club.touchtech.openmemeband.ui.alerts.Access
import club.touchtech.openmemeband.ui.alerts.onThisPhone
import club.touchtech.openmemeband.ui.alerts.rememberDenied
import club.touchtech.openmemeband.ui.band.AlarmsTile
import club.touchtech.openmemeband.ui.band.BandTabViewModel
import club.touchtech.openmemeband.ui.band.CardMode
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.ConnectionErrorsSheet
import club.touchtech.openmemeband.ui.band.DeviceCard
import club.touchtech.openmemeband.ui.band.EraseBandGroup
import club.touchtech.openmemeband.ui.band.EraseBandSheet
import club.touchtech.openmemeband.ui.band.FacesTile
import club.touchtech.openmemeband.ui.band.alertsSubtitle
import club.touchtech.openmemeband.ui.band.cardMode
import club.touchtech.openmemeband.ui.band.clocksSubtitle
import club.touchtech.openmemeband.ui.band.rememberConnectAction
import club.touchtech.openmemeband.ui.band.rememberFixAction
import club.touchtech.openmemeband.ui.band.rememberNow
import club.touchtech.openmemeband.ui.band.tasksSubtitle
import club.touchtech.openmemeband.ui.band.unreadText
import club.touchtech.openmemeband.ui.band.weatherSubtitle
import club.touchtech.openmemeband.ui.components.AdaptiveCards
import club.touchtech.openmemeband.ui.components.ConnectionBanner
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SearchField
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.TabHeader
import club.touchtech.openmemeband.ui.components.TabScreen
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.HealthConnectHubRow
import club.touchtech.openmemeband.ui.settings.MorningNotificationRow
import club.touchtech.openmemeband.ui.settings.PhoneGpsRow
import club.touchtech.openmemeband.ui.settings.ScheduleSheet
import club.touchtech.openmemeband.ui.settings.ScheduleTimesSheet
import club.touchtech.openmemeband.ui.settings.SensitiveLockRow
import club.touchtech.openmemeband.ui.settings.SettingsNavRow
import club.touchtech.openmemeband.ui.settings.SettingsViewModel
import club.touchtech.openmemeband.ui.settings.SleepWidgetRow
import club.touchtech.openmemeband.ui.settings.ThemeRow
import club.touchtech.openmemeband.ui.settings.bandConnectionSummary
import club.touchtech.openmemeband.ui.settings.keptSummary
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DailyGoalsSheet
import club.touchtech.openmemeband.ui.today.TodayViewModel
import club.touchtech.openmemeband.ui.update.updateLine
import club.touchtech.openmemeband.updater
import kotlinx.coroutines.launch

/** Items before the first group besides the band's card: title, search, its parts, the tiles, the last change. */
private const val ITEMS_BEFORE_GROUPS = 5

/**
 * Every setting of the app and of the band in one place, once each. The search box looks through
 * all of them, including the ones the band refuses, which say why. Each row tells the value, where
 * it lives, when it was last read and how the last change ended.
 */
@Composable
fun ControlTab(
    vm: BandTabViewModel = viewModel(),
    setup: SetupViewModel = viewModel(),
    features: FeaturesViewModel = viewModel(),
    health: HealthViewModel = viewModel(),
    settingsVm: SettingsViewModel = viewModel(),
) {
    val navigator = nav
    val state by setup.state.collectAsStateWithLifecycle()
    val s by features.settings.collectAsStateWithLifecycle()
    val lastSeen by vm.lastSeen.collectAsStateWithLifecycle()
    val misc by vm.misc.collectAsStateWithLifecycle()
    val bandState by vm.bandState.collectAsStateWithLifecycle()
    val finding by vm.findingBand.collectAsStateWithLifecycle()
    val ringing by vm.phoneRinging.collectAsStateWithLifecycle()
    val alarms by vm.alarms.collectAsStateWithLifecycle()
    val daysOff by vm.daysOff.collectAsStateWithLifecycle()
    val daysOffState by vm.daysOffState.collectAsStateWithLifecycle()
    val faces by vm.faces.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val facePreviews by vm.facePreviews.collectAsStateWithLifecycle()
    val live by features.bandSettings.collectAsStateWithLifecycle()
    val records by features.settingRecords.collectAsStateWithLifecycle()
    val support by features.bandSupport.collectAsStateWithLifecycle()
    val capabilities by features.capabilities.collectAsStateWithLifecycle()
    val cpap by health.cpap.collectAsStateWithLifecycle()
    val airSense by health.airSense.collectAsStateWithLifecycle()
    val omron = health.omron.mapValues { it.value.collectAsStateWithLifecycle().value }
    val updatesOn = LocalContext.current.updater.enabled
    val now = rememberNow()
    CollectBandMessages(vm.messages)

    val mode = cardMode(state)
    val connected = mode == CardMode.Connected
    LaunchedEffect(connected) {
        if (!connected) return@LaunchedEffect
        vm.refreshBandState()
        vm.readAgain()
    }
    val connect = rememberConnectAction(setup)
    val fix = rememberFixAction(setup, connect)

    var query by rememberSaveable { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf(listOf(ControlGroup.ALERTS.name)) }
    var showErrors by rememberSaveable { mutableStateOf(false) }
    var goals by rememberSaveable { mutableStateOf(false) }
    var times by rememberSaveable { mutableStateOf<ScheduleSheet?>(null) }
    // Not asked again by an app that Android ended meanwhile: it would come up by itself, once the band is there.
    var erasing by retain { mutableStateOf(false) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val searching = query.isNotBlank()
    BackHandler(enabled = query.isNotEmpty()) { query = "" }

    val facts = ControlFacts(
        s, live, misc, records, support, connected, capabilities?.vibrationPatterns == true, daysOffState != DaysOffFeed.State.NOT_OFFERED, rememberDenied(), cpap,
        airSense, omron,
    )
    val onOpen: (Opens) -> Unit = { opens ->
        when (opens) {
            is Opens.Screen -> navigator.push(opens.route)
            Opens.SendLanguage -> features.matchPhoneLanguage()
            Opens.Goals -> goals = true
            Opens.Standing -> times = ScheduleSheet.STANDING
            Opens.SleepMode -> times = ScheduleSheet.SLEEP_MODE
            Opens.EraseBand -> erasing = true
            Opens.Nothing -> Unit
        }
    }
    val settingRow: @Composable (ControlItem, Boolean) -> Unit = { item, found ->
        CatalogRow(item, facts, mode, found, vm, features, health, state, onOpen)
    }

    val resources = LocalResources.current
    val searchable = ControlCatalog.searchable(facts, updatesOn)
    val results = remember(query, searchable, resources) {
        ControlSearch.find(query, searchable) { SearchText(resources.getString(it.title), resources.getString(it.words) + " " + resources.getString(it.group.title)) }
    }
    val banner = mode == CardMode.NotSetUp || mode is CardMode.Busy

    TabScreen(state = list) {
        if (ringing) {
            item(key = "ringing") {
                StatusBanner(
                    tone = Tone.WARN,
                    indicator = Indicator.RINGING,
                    title = stringResource(R.string.band_ringing_title),
                    subtitle = stringResource(R.string.band_ringing_sub),
                    action = stringResource(R.string.find_phone_found),
                    onAction = vm::stopRinging,
                )
            }
        }
        item(key = "header") { TabHeader(stringResource(R.string.tab_control)) }
        item(key = "search") { SearchField(query, { query = it }, stringResource(R.string.control_search)) }
        if (searching) {
            item(key = "results") {
                if (results.isEmpty()) {
                    Footnote(stringResource(R.string.control_search_none, query.trim()))
                } else {
                    RowGroup { results.forEach { item -> row { settingRow(item, true) } } }
                }
            }
            return@TabScreen
        }
        // With no band there is nothing for its card to show: the banner below asks for one.
        if (mode != CardMode.NotSetUp) item(key = "band") {
            DeviceCard(
                mode = mode,
                state = state,
                lastSeen = lastSeen,
                wearing = misc.wearingMode,
                bandState = bandState,
                now = now,
                finding = finding,
                onFind = { vm.findBand(!finding) },
                onRefresh = {
                    setup.refreshBattery()
                    vm.refreshBandState()
                },
                onDisconnect = setup::disconnect,
                onConnect = connect,
                onFix = fix,
                onWhy = { showErrors = true },
            )
        }
        if (banner) {
            item(key = "banner") { ConnectionBanner(onOpenDetails = { showErrors = true }, vm = setup) }
        }
        item(key = "parts") {
            BandParts { group ->
                if (group.name !in open) open = open + group.name
                val before = ITEMS_BEFORE_GROUPS + (if (mode != CardMode.NotSetUp) 1 else 0) + (if (ringing) 1 else 0) + (if (banner) 1 else 0)
                scope.launch { list.animateScrollToItem(before + group.ordinal) }
            }
        }
        item(key = "tiles") {
            AdaptiveCards(
                first = { AlarmsTile(alarms, vm::alarmsReadAt, daysOff, mode, it.fillMaxHeight()) { navigator.push(Route.Alarms) } },
                second = { FacesTile(faces, facePreviews, apps?.size, mode, it.fillMaxHeight()) { navigator.push(Route.FacesApps) } },
                // Narrower than this, "Mostradores e apps" would be cut into two lines beside the other.
                least = 370.dp,
            )
        }
        item(key = "changes") {
            RowGroup {
                row {
                    SettingsNavRow(stringResource(R.string.control_history), lastChangeText(records.changes.firstOrNull { it.moved }), R.drawable.ic_history, Omb.colors.surface, Omb.colors.textSecondary) {
                        navigator.push(Route.ControlHistory)
                    }
                }
            }
        }
        ControlGroup.entries.forEach { group ->
            item(key = group.name) {
                val expanded = group.name in open
                GroupSection(group, expanded, onToggle = { open = if (expanded) open - group.name else open + group.name }) {
                    RowGroup {
                        if (group == ControlGroup.YOU && s.goalsDiffer) row { GoalConflict(s, features) }
                        ControlCatalog.items
                            .filter { it.group == group && it.listed && it.visible(facts) && (it.id != ControlCatalog.UPDATES || updatesOn) }
                            .forEach { item -> row { settingRow(item, false) } }
                        if (group == ControlGroup.CONNECTION && mode != CardMode.NotSetUp) {
                            val info = (state.link as? LinkState.Connected)?.info
                            row { FirmwareRow(info?.firmware ?: lastSeen.firmware, info?.model ?: lastSeen.model, fromMemory = info == null) }
                        }
                    }
                    if (group == ControlGroup.CONNECTION && mode != CardMode.NotSetUp) EraseBandGroup(connected, vm::eraseAndUnpair)
                }
            }
        }
        item(key = "footer") { Footnote(stringResource(R.string.settings_footer, settingsVm.appVersion)) }
    }

    if (showErrors) {
        val attempts by vm.attempts.collectAsStateWithLifecycle()
        ConnectionErrorsSheet(link = state.link, attempts = attempts, onFix = fix, onDismiss = { showErrors = false })
    }
    if (goals) DailyGoalsSheet(viewModel<TodayViewModel>()) { goals = false }
    times?.let { ScheduleTimesSheet(it, features) { times = null } }
    if (erasing && connected) {
        EraseBandSheet(
            onErase = {
                erasing = false
                vm.eraseAndUnpair()
            },
            onDismiss = { erasing = false },
        )
    }
}

@Composable
private fun lastChangeText(change: SettingChange?): String =
    if (change == null) {
        stringResource(R.string.control_history_none)
    } else {
        // The band's byte settings may have moved several values at once; those are for the history itself.
        val now = if (settingKind(change.key) == null) plainValue(change.key, change.after) + "\u00A0· " else ""
        stringResource(R.string.control_value, stringResource(changeTitle(change)), now + changeLine(change).text)
    }

/** A group's header, which opens and closes it, and its [content] while open. */
@Composable
private fun GroupSection(group: ControlGroup, expanded: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    val c = Omb.colors
    val (container, onContainer) = group.colors()
    val said = stringResource(if (expanded) R.string.control_open else R.string.control_closed)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp)
                .clip(OmbShapes.group)
                .background(if (expanded) c.surface else c.surfaceContainer)
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics {
                    heading()
                    stateDescription = said
                }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Open, the header takes the page's colour, so its tile takes the card's.
            IconTile(group.icon, if (expanded) c.surfaceContainer else container, onContainer)
            Column(Modifier.weight(1f)) {
                Text(stringResource(group.title), style = Omb.text.cardTitle, color = c.text)
                Text(stringResource(group.hint), style = Omb.text.rowSub, color = c.textSecondary)
            }
            Icon(painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more), null, Modifier.size(24.dp), tint = c.textSecondary)
        }
        if (expanded) content()
    }
}

/** A catalogue row, or the setting's own row when it asks Android for something or shows more than a switch. */
@Composable
private fun CatalogRow(
    item: ControlItem,
    f: ControlFacts,
    mode: CardMode,
    found: Boolean,
    vm: BandTabViewModel,
    features: FeaturesViewModel,
    health: HealthViewModel,
    setup: SetupUiState,
    onOpen: (Opens) -> Unit,
) {
    when (item.id) {
        ControlCatalog.THEME -> ThemeRow(f.s.themeMode) { mode -> features.update { it.copy(themeMode = mode) } }
        ControlCatalog.HEALTH_CONNECT -> HealthConnectHubRow(health)
        ControlCatalog.GPS -> PhoneGpsRow(health)
        ControlCatalog.SENSITIVE_LOCK -> SensitiveLockRow()
        ControlCatalog.SLEEP_WIDGET -> SleepWidgetRow()
        ControlCatalog.MORNING -> MorningNotificationRow()
        else -> ControlRow(item, f, features, tabValue(item.id, f, mode, vm, features, health, setup), found, onOpen)
    }
}

/** The values that don't come from a single setting. Null leaves the row to the catalogue. */
@Composable
private fun tabValue(id: String, f: ControlFacts, mode: CardMode, vm: BandTabViewModel, features: FeaturesViewModel, health: HealthViewModel, setup: SetupUiState): String? {
    val s = f.s
    val notRead = unreadText(mode)
    return when (id) {
        ControlCatalog.AUTOMATIONS -> {
            val view by features.automations.view.collectAsStateWithLifecycle()
            view?.let { v ->
                val on = v.rules.count { it.enabled }
                if (on == 0) stringResource(R.string.rules_row_none) else pluralStringResource(R.plurals.rules_row_on, on, on)
            }
        }
        ControlCatalog.ALERTS -> alertsSubtitle(s.notificationsOn, s.allowedApps.onThisPhone().size, s.quietHours.enabled, s.quietHours.startMinute, s.quietHours.endMinute)
        ControlCatalog.WEATHER -> {
            val last by vm.weather.collectAsStateWithLifecycle()
            val music = when {
                !s.musicOn -> R.string.band_music_off
                Access.NOTIFICATIONS in f.denied -> R.string.band_music_not_allowed
                else -> R.string.band_music_on
            }
            weatherSubtitle(s.weatherOn, s.weatherPlace?.name, s.weatherNow(last, rememberNow().toInstant())?.current?.temperatureC, s.fahrenheit, music)
        }
        ControlCatalog.TASKS -> {
            val tasks by vm.tasks.collectAsStateWithLifecycle()
            tasks?.let { tasksSubtitle(it) } ?: notRead
        }
        ControlCatalog.CLOCKS -> {
            val clocks by vm.clocks.collectAsStateWithLifecycle()
            val cities by vm.cities.collectAsStateWithLifecycle()
            clocks?.let { clocksSubtitle(it, cities, rememberNow()) } ?: notRead
        }
        ControlCatalog.CONNECTION -> bandConnectionSummary(setup)
        ControlCatalog.DATA -> {
            val changes by health.changes.collectAsStateWithLifecycle()
            val counts by produceState<Map<String, Int>?>(null, changes) { value = health.counts("raw_files", "sleep", "workouts") }
            val context = LocalContext.current
            val copies by remember(context) { DriveBackup.get(context) }.status.collectAsStateWithLifecycle()
            if (copies.stopped != null) stringResource(R.string.traxk_drive_stopped_row)
            else counts?.let { keptSummary(it) } ?: stringResource(R.string.settings_data_hub_sub_fallback)
        }
        ControlCatalog.UPDATES -> updateLine()
        ControlCatalog.DEVELOPER -> {
            val n = setup.inbox.size
            if (n == 0) stringResource(R.string.settings_developer_hub_sub) else pluralStringResource(R.plurals.settings_developer_hub_sub_count, n, n)
        }
        else -> null
    }
}

/** The band's version, or the last one it told. */
@Composable
private fun FirmwareRow(version: String?, model: String?, fromMemory: Boolean) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            version?.let { stringResource(R.string.band_firmware, it) } ?: stringResource(R.string.traxk_firmware_unknown),
            style = Omb.text.rowTitle,
            color = Omb.colors.text,
        )
        if (!model.isNullOrBlank()) Text(stringResource(R.string.traxk_firmware_model, model), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        if (fromMemory && version != null) Text(stringResource(R.string.traxk_firmware_cached), style = Omb.text.meta, color = Omb.colors.textSecondary)
        Text(stringResource(R.string.traxk_firmware_status), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    }
}
