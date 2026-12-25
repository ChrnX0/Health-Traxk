package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.FeatureHub
import club.touchtech.openmemeband.features.MiscSettingsFeed
import club.touchtech.openmemeband.features.PinEdit
import club.touchtech.openmemeband.protocol.features.AodSettings
import club.touchtech.openmemeband.protocol.features.DayTime
import club.touchtech.openmemeband.protocol.features.MiscSettings
import club.touchtech.openmemeband.protocol.features.OffWristLock
import club.touchtech.openmemeband.protocol.features.RaiseToWakeSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.alerts.TimeFields
import club.touchtech.openmemeband.ui.alerts.TimePickerDialog
import club.touchtech.openmemeband.ui.band.ConnectFirstStateRow
import club.touchtech.openmemeband.ui.components.BandCard
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.READ_SETTING_MS
import club.touchtech.openmemeband.ui.components.ReadWhileOpen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.WideSegmented
import club.touchtech.openmemeband.ui.components.switched
import club.touchtech.openmemeband.ui.control.AnswerText
import club.touchtech.openmemeband.ui.control.StatusText
import club.touchtech.openmemeband.ui.control.WristMenu
import club.touchtech.openmemeband.ui.control.bandStatus
import club.touchtech.openmemeband.ui.control.deliveryLine
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.ChoicePills
import club.touchtech.openmemeband.ui.settings.SettingsNavRow
import club.touchtech.openmemeband.ui.settings.settingsSection
import club.touchtech.openmemeband.ui.theme.Omb

/** Raise to wake, always-on display, band language, how it’s worn, and the off-wrist lock with its PIN; and the way to what only the band changes. */
@Composable
fun DisplayLockScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val values by viewModel.bandSettings.collectAsStateWithLifecycle()
    val unsupported by viewModel.unsupportedSettings.collectAsStateWithLifecycle()
    val noAnswer by viewModel.noAnswerSettings.collectAsStateWithLifecycle()
    val misc by viewModel.misc.collectAsStateWithLifecycle()
    val features by viewModel.settings.collectAsStateWithLifecycle()
    val support by viewModel.bandSupport.collectAsStateWithLifecycle()
    val ownMenu = support[BandSupport.OWN_MENU] == true
    val locksByPin = support[BandSupport.PIN] == true
    val screenshots by viewModel.screenshots.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val lock = values[SettingKind.OFF_WRIST_LOCK]?.takeIf { connected }?.let(OffWristLock::read)
    val navigator = nav
    val locale = LocalConfiguration.current.locales[0]
    var picking by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var pinWindow by rememberSaveable { mutableStateOf<PinEdit?>(null) }
    val records by viewModel.settingRecords.collectAsStateWithLifecycle()
    ReadWhileOpen(connected, READ_SETTING_MS) { viewModel.readAgain(SettingKind.RAISE_TO_WAKE, SettingKind.ALWAYS_ON_DISPLAY, SettingKind.OFF_WRIST_LOCK) }

    /**
     * The state row for a setting that isn't on screen yet. Settings the band doesn't offer (it
     * refused them, or never answered them in any session) aren't shown at all.
     */
    @Composable
    fun StateRow(kind: SettingKind) {
        when {
            !connected -> ConnectFirstStateRow(stringResource(R.string.alerts_state_connect_sub))
            // Answered in an earlier session, quiet in this one: the band is probably busy.
            kind in noAnswer -> BandStateRow(
                BandState.DIDNT_ANSWER,
                stringResource(R.string.alerts_state_no_answer),
                stringResource(R.string.alerts_state_no_answer_sub),
                stringResource(R.string.set_try_again),
            ) { viewModel.retrySetting(kind) }
            else -> BandStateRow(BandState.LOADING, stringResource(R.string.alerts_state_reading), stringResource(R.string.alerts_state_reading_sub), null) {}
        }
    }

    PushedScreen(stringResource(R.string.bandsettings_display_title), onBack = { navigator.back() }) {
        if (SettingKind.RAISE_TO_WAKE !in unsupported) item {
            val raw = values[SettingKind.RAISE_TO_WAKE]
            if (connected && raw != null) {
                RaiseCard(
                    wake = RaiseToWakeSettings.read(raw),
                    onMode = { mode -> viewModel.changeSetting(SettingKind.RAISE_TO_WAKE) { RaiseToWakeSettings.read(it).copy(mode = mode).applyTo(it) } },
                    onPick = { picking = it },
                )
            } else {
                BandCard(stringResource(R.string.set_raise_title)) { StateRow(SettingKind.RAISE_TO_WAKE) }
            }
        }
        // The Band 10 refuses this read: its always-on display is set on the band (spec-display-layout.md §1).
        if (SettingKind.ALWAYS_ON_DISPLAY !in unsupported) item {
            val raw = values[SettingKind.ALWAYS_ON_DISPLAY]
            if (connected && raw != null) {
                AodCard(AodSettings.read(raw)) { change -> viewModel.changeSetting(SettingKind.ALWAYS_ON_DISPLAY) { change(AodSettings.read(it)).applyTo(it) } }
            } else {
                BandCard(stringResource(R.string.bandsettings_aod_title)) { StateRow(SettingKind.ALWAYS_ON_DISPLAY) }
            }
        }
        item {
            RowGroup {
                row {
                    ListRow(
                        title = stringResource(R.string.set_language),
                        subtitle = stringResource(R.string.bandsettings_language_sub, locale.getDisplayName(locale)) + "\n" + deliveryLine(FeatureHub.LANGUAGE, records.deliveries[FeatureHub.LANGUAGE]).text,
                        enabled = connected,
                        onClick = viewModel::matchPhoneLanguage,
                        leading = { RowIcon(R.drawable.ic_translate) },
                    )
                }
            }
        }
        // Shown once the band has said how it's worn.
        (misc.wearingMode ?: records.values[MiscSettingsFeed.WEARING]?.value?.toIntOrNull())?.let { mode ->
            item {
                BandCard(stringResource(R.string.bandsettings_worn_as)) {
                    ChoicePills(
                        MiscSettings.WEARING_MODES.map { it to stringResource(wearingLabel(it)) },
                        mode,
                        enabled = connected,
                    ) { viewModel.writeWearingMode(it) }
                    AnswerText(bandStatus(records, connected, MiscSettingsFeed.WEARING, records.lastChange(MiscSettingsFeed.WEARING)), MiscSettingsFeed.WEARING, viewModel)
                    if (mode !in MiscSettings.WEARING_MODES) Text(stringResource(R.string.feat_wearing_other), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
                }
            }
        }
        if (SettingKind.OFF_WRIST_LOCK !in unsupported) item {
            if (locksByPin) {
                BandPinCard(lock, connected, records, viewModel, onAsk = { pinWindow = it }) { StateRow(SettingKind.OFF_WRIST_LOCK) }
            } else if (lock != null) {
                LockCard(lock) { on -> viewModel.changeSetting(SettingKind.OFF_WRIST_LOCK) { OffWristLock.read(it).withEnabled(on) } }
            } else {
                BandCard(stringResource(R.string.set_lock)) { StateRow(SettingKind.OFF_WRIST_LOCK) }
            }
        }
        if (support[BandSupport.SCREENSHOTS] != false) settingsSection(R.string.band_shots_section) {
            row {
                val on = features.bandScreenshots
                ListRow(
                    title = stringResource(R.string.band_shots_title),
                    subtitle = stringResource(R.string.band_shots_sub),
                    modifier = Modifier.switched(on),
                    onClick = { viewModel.update { it.copy(bandScreenshots = !on) } },
                    leading = { RowIcon(R.drawable.ic_image) },
                    trailing = { OmbSwitch(null, on, { next -> viewModel.update { it.copy(bandScreenshots = next) } }) },
                )
            }
            if (features.bandScreenshots) row {
                ListRow(
                    title = stringResource(R.string.band_shots_fetch),
                    subtitle = when {
                        !connected -> stringResource(R.string.alerts_state_connect)
                        screenshots.saved > 0 -> stringResource(R.string.band_shots_saved, screenshots.saved)
                        screenshots.failed > 0 -> stringResource(R.string.band_shots_failed)
                        screenshots.asked -> stringResource(R.string.band_shots_none)
                        else -> null
                    },
                    enabled = connected,
                    onClick = viewModel::fetchScreenshots,
                )
            }
        }
        if (ownMenu) item(key = "only_on_band") {
            RowGroup {
                row {
                    SettingsNavRow(stringResource(R.string.only_band_title), stringResource(R.string.only_band_sub), R.drawable.ic_settings, Omb.colors.surface, Omb.colors.primary) {
                        navigator.push(Route.OnlyOnBand(WristMenu.DISPLAY))
                    }
                }
            }
        }
    }

    val asked = pinWindow
    if (asked != null && locksByPin) BandPinWindow(asked, lock, connected, records, viewModel) { pinWindow = null }

    val start = picking
    val raw = values[SettingKind.RAISE_TO_WAKE]
    if (start != null && raw != null) {
        val wake = RaiseToWakeSettings.read(raw)
        val t = if (start) wake.start else wake.end
        TimePickerDialog(
            minute = t.hour * 60 + t.minute,
            onPick = { m ->
                picking = null
                val picked = DayTime(m / 60, m % 60)
                if (picked != t) {
                    viewModel.changeSetting(SettingKind.RAISE_TO_WAKE) { now ->
                        RaiseToWakeSettings.read(now).let { if (start) it.copy(start = picked) else it.copy(end = picked) }.applyTo(now)
                    }
                }
            },
            onDismiss = { picking = null },
        )
    }
}

private fun wearingLabel(mode: Int): Int = when (mode) {
    0 -> R.string.feat_wearing_wrist
    1 -> R.string.feat_wearing_clip
    else -> R.string.feat_wearing_necklace
}

@Composable
private fun RaiseCard(wake: RaiseToWakeSettings, onMode: (Int) -> Unit, onPick: (Boolean) -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.primaryContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column {
            Text(stringResource(R.string.set_raise_title), style = Omb.text.cardTitle.copy(fontSize = 18.sp), color = c.onPrimaryContainer)
            Text(stringResource(R.string.bandsettings_raise_sub), style = Omb.text.rowSub, color = c.onPrimaryContainer)
        }
        val options = listOf(0 to R.string.set_raise_always, 1 to R.string.set_raise_scheduled, 2 to R.string.set_raise_off)
        WideSegmented(options.map { (mode, label) -> mode to stringResource(label) }, wake.mode, track = c.surface) { onMode(it) }
        if (wake.mode == 1) {
            TimeFields(wake.start.hour * 60 + wake.start.minute, wake.end.hour * 60 + wake.end.minute, onPick)
        }
    }
}

@Composable
private fun LockCard(lock: OffWristLock, onChange: (Boolean) -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().switched(lock.enabled).clickable { onChange(!lock.enabled) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RowIcon(R.drawable.ic_lock)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.set_lock), style = Omb.text.rowTitle, color = c.text)
                Text(stringResource(R.string.bandsettings_lock_sub), style = Omb.text.rowSub, color = c.textSecondary)
            }
            OmbSwitch(null, lock.enabled, onChange)
        }
        if (lock.required) {
            Row(
                Modifier.fillMaxWidth().clip(OmbShapes.inner).background(c.sunContainer).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(painterResource(R.drawable.ic_credit_card), null, Modifier.size(18.dp), tint = c.onSunContainer)
                Text(
                    stringResource(R.string.bandsettings_lock_required),
                    style = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight),
                    color = c.onSunContainer,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** The 40 dp rounded icon square on the surface colour that leads these rows. */
@Composable
internal fun RowIcon(icon: Int) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(Omb.colors.surface), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = Omb.colors.primary)
    }
}
