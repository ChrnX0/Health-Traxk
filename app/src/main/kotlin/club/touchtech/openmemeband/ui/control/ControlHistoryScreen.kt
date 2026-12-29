package club.touchtech.openmemeband.ui.control

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.features.SettingChange
import club.touchtech.openmemeband.features.SettingOutcome
import club.touchtech.openmemeband.protocol.features.SettingValues
import club.touchtech.openmemeband.ui.band.BandTabViewModel
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.band.awayText
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** False for an entry that was tapped back to where it started: it has nothing to tell. */
internal val SettingChange.moved: Boolean
    get() {
        val was = before ?: return true
        val kind = settingKind(key) ?: return was != after
        val old = hexBytes(was) ?: return true
        val new = hexBytes(after) ?: return true
        return !SettingValues.same(kind, old, new)
    }

/** What was changed, when, how it ended, and a way back. */
@Composable
internal fun ControlHistoryScreen(features: FeaturesViewModel = viewModel(), band: BandTabViewModel = viewModel()) {
    val navigator = nav
    val records by features.settingRecords.collectAsStateWithLifecycle()
    val link by band.link.collectAsStateWithLifecycle()
    // Read so that Undo appears and goes as the values change.
    val live by features.bandSettings.collectAsStateWithLifecycle()
    val misc by band.misc.collectAsStateWithLifecycle()
    val s by features.settings.collectAsStateWithLifecycle()
    val support by features.bandSupport.collectAsStateWithLifecycle()
    val changes = records.changes.filter { it.moved }
    val undoable = remember(records, live, misc, s) { changes.filter(features::canUndo).map { it.id }.toSet() }
    var clearing by rememberSaveable { mutableStateOf(false) }

    PushedScreen(stringResource(R.string.control_history), onBack = { navigator.back() }) {
        item { Footnote(stringResource(R.string.control_history_sub)) }
        if (changes.isEmpty()) {
            item { EmptyCard(stringResource(R.string.control_history_none), stringResource(R.string.control_history_none_sub)) }
        } else {
            item {
                RowGroup {
                    changes.forEach { change ->
                        // What this band is known not to have, or not to take back, won't be put back once it is in reach either.
                        val waits = link !is LinkState.Connected && support[change.key] != false && BandSupport.putsBack(change.key, support)
                        row { ChangeRow(change, canUndo = change.id in undoable, waits = waits) { features.undo(change) } }
                    }
                }
            }
            item { LineButton(stringResource(R.string.control_history_clear), { clearing = true }, Modifier.onPage(), erases = true) }
        }
    }
    if (clearing) {
        ConfirmDialog(
            stringResource(R.string.control_history_clear_ask),
            stringResource(R.string.control_history_clear),
            onConfirm = {
                clearing = false
                features.clearChanges()
            },
            onDismiss = { clearing = false },
        )
    }
}

@Composable
private fun ChangeRow(change: SettingChange, canUndo: Boolean, waits: Boolean, onUndo: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(changeTitle(change)), style = Omb.text.rowTitle, color = Omb.colors.text)
        changeLines(change.key, change.before, change.after).forEach {
            Text(it, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
        StatusText(changeLine(change))
        when {
            canUndo -> PillButton(stringResource(R.string.band_undo), onUndo, style = PillStyle.TONAL)
            // The band's own settings can only be put back while it listens.
            waits && change.key !in PhoneSettings.byKey && change.before != null && change.outcome != SettingOutcome.REFUSED ->
                Text(awayText(R.string.control_undo_connect), style = Omb.text.meta, color = Omb.colors.textSecondary)
        }
    }
}
