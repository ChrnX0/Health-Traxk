package club.touchtech.openmemeband.ui.band

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.NotificationForwarder
import club.touchtech.openmemeband.features.WristRing
import club.touchtech.openmemeband.features.WristTry
import club.touchtech.openmemeband.health.WristRingStore
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.alerts.Perm
import club.touchtech.openmemeband.ui.alerts.PermissionSheets
import club.touchtech.openmemeband.ui.alerts.rememberPermissionFlow
import club.touchtech.openmemeband.ui.alerts.rememberResumeTick
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.control.momentText
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.bandConnected
import club.touchtech.openmemeband.ui.theme.Omb

/** An alarm of the phone's clock that rings on the band too: the setting, what became of the last one, and a ring to see it work. */
@Composable
fun PhoneAlarmScreen(vm: PhoneAlarmViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val proven by vm.proven.collectAsStateWithLifecycle()
    val changed by WristRingStore.changes.collectAsStateWithLifecycle()
    val last = remember(changed) { WristRingStore.last(context) }
    val perms = rememberPermissionFlow()
    val resumed = rememberResumeTick()
    val access = remember(resumed) { vm.clockSpeaks || NotificationForwarder.hasAccess(context) }
    PermissionSheets(perms)

    PushedScreen(stringResource(R.string.phonealarm_title), onBack = { navigator.back() }, actions = { if (!proven) TestingSeal() }) {
        item(key = "setting") {
            RowGroup {
                row {
                    SwitchListRow(stringResource(R.string.phonealarm_on), stringResource(R.string.phonealarm_on_sub), settings.phoneAlarm) { on ->
                        if (on && !access) perms.ask(Perm.NOTIFICATION_ACCESS)
                        vm.turn(on)
                    }
                }
                if (settings.phoneAlarm && !access) {
                    row { HintRow(stringResource(R.string.phonealarm_no_access), stringResource(R.string.alerts_allow)) { perms.ask(Perm.NOTIFICATION_ACCESS) } }
                }
                if (last != null) {
                    row { ListRow(stringResource(R.string.phonealarm_last_at, momentText(last.at * 1_000)), stringResource(last.end.text)) }
                } else if (settings.phoneAlarm) {
                    row { ListRow(stringResource(R.string.phonealarm_last), stringResource(R.string.phonealarm_none_yet)) }
                }
            }
        }
        item(key = "try") { RowGroup { row { TryRow(vm) } } }
        item(key = "notes") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Footnote(stringResource(R.string.phonealarm_note_snooze))
                Footnote(stringResource(if (vm.clockSpeaks) R.string.phonealarm_note_others else R.string.phonealarm_note_noticed))
            }
        }
    }
}

/** Rings the band now, and says what came of it. */
@Composable
private fun TryRow(vm: PhoneAlarmViewModel) {
    val connected = bandConnected()
    val last by vm.tried.collectAsStateWithLifecycle()
    // What a try brought is told once, to whoever made it.
    var opened by rememberSaveable { mutableStateOf(false) }
    if (!opened) {
        LaunchedEffect(Unit) {
            vm.forgetTry()
            opened = true
        }
    }
    val tried: WristTry? = last?.takeIf { opened || it.end == null }
    val rings = tried != null && tried.end == null
    val end = tried?.end
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(
                when {
                    rings -> R.string.phonealarm_try_ringing
                    end != null -> end.tried
                    connected -> R.string.phonealarm_try_sub
                    else -> R.string.phonealarm_try_offline
                },
            ),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = Omb.text.rowSub,
            color = if (end in FAILED) Omb.colors.error else Omb.colors.textSecondary,
        )
        if (rings) {
            PillButton(stringResource(R.string.vib_stop), vm::stopTrying, style = PillStyle.TONAL)
        } else {
            PillButton(stringResource(R.string.vib_test_band), vm::tryNow, style = PillStyle.TONAL, enabled = connected)
        }
    }
}

private val FAILED = setOf(WristRing.NO_REPLY, WristRing.REFUSED, WristRing.OUT_OF_REACH)

/** What became of an alarm. */
@get:StringRes
private val WristRing.text: Int
    get() = when (this) {
        WristRing.TOLD -> R.string.phonealarm_told
        WristRing.UNTOUCHED -> R.string.phonealarm_untouched
        WristRing.OFF -> R.string.phonealarm_off
        WristRing.SNOOZED -> R.string.phonealarm_snoozed
        WristRing.WENT_ON -> R.string.phonealarm_went_on
        WristRing.NO_SNOOZE -> R.string.phonealarm_no_snooze
        WristRing.NO_REPLY -> R.string.phonealarm_no_reply
        WristRing.REFUSED -> R.string.phonealarm_refused
        WristRing.OUT_OF_REACH -> R.string.phonealarm_out_of_reach
        WristRing.OWN_ALARM -> R.string.phonealarm_own_alarm
    }

/** What became of a try, where no phone's alarm has a part. */
@get:StringRes
internal val WristRing.tried: Int
    get() = when (this) {
        WristRing.OFF -> R.string.phonealarm_try_off
        WristRing.SNOOZED -> R.string.phonealarm_try_snoozed
        WristRing.UNTOUCHED -> R.string.phonealarm_try_untouched
        WristRing.OUT_OF_REACH -> R.string.phonealarm_try_gone
        WristRing.OWN_ALARM -> R.string.phonealarm_try_own
        WristRing.TOLD, WristRing.WENT_ON, WristRing.NO_SNOOZE, WristRing.NO_REPLY, WristRing.REFUSED -> text
    }
