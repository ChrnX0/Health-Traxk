package club.touchtech.openmemeband.ui.omron

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BluetoothSearch
import club.touchtech.openmemeband.omron.OmronNotice
import club.touchtech.openmemeband.omron.OmronReader
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.omron.OmronWatch
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.alerts.rememberNoticeAccess
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.settings.SettingsSwitchRow
import club.touchtech.openmemeband.ui.settings.rememberSettingsResumeTick
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.timeFormat
import club.touchtech.openmemeband.ui.workouts.whenText
import java.time.Instant

/** What can be done there: turning it on or off, making the phone able to listen, and letting the app show notifications. */
internal class AloneSteps(val turn: (Boolean) -> Unit, val listen: () -> Unit, val notices: () -> Unit)

/** Has the device of [reader] read by itself, and asks Android for what that takes as it is turned on. */
@Composable
internal fun OmronAlone(vm: OmronViewModel, reader: OmronReader, state: OmronReader.State) {
    val context = LocalContext.current
    val model = reader.model
    val watch by vm.watch(model).state.collectAsStateWithLifecycle()
    val proven by vm.provenAlone.collectAsStateWithLifecycle()
    val notices = rememberNoticeAccess(OmronNotice::allowed)
    // Whoever comes back may just have allowed it in the settings of Android, which tells nobody.
    val tick = rememberSettingsResumeTick()
    LaunchedEffect(model, tick) { vm.look(model) }
    val turnOn = rememberOmronWay {
        reader.readAlone(true)
        // One question at a time: after a no to Bluetooth the phone hears nothing that it could tell of.
        if (!notices.given && BluetoothSearch.isAllowed(context)) notices.ask(false)
    }
    val listen = rememberOmronWay { vm.look(model) }
    OmronAlone(state, watch, proven = model in proven, told = notices.given, AloneSteps({ on -> if (on) turnOn() else reader.readAlone(false) }, listen) { notices.ask(true) })
}

/**
 * Whether the device is read by itself, how that stands, and one thing at a time that the person can do for it. [told]: the app may show notifications,
 * by which alone somebody with the app closed gets to know that it stopped.
 */
@Composable
internal fun OmronAlone(state: OmronReader.State, watch: OmronWatch.State, proven: Boolean, told: Boolean, steps: AloneSteps) = Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
    RowGroup {
        row {
            SettingsSwitchRow(
                stringResource(R.string.omron_alone), how(state, watch), state.alone, icon = R.drawable.ic_bluetooth, mark = if (proven) null else ({ TestingSeal() }),
                onChange = steps.turn,
            )
        }
        if (!state.alone) return@RowGroup
        when {
            watch.trouble == OmronTrouble.BLUETOOTH_OFF -> row { HintRow(stringResource(R.string.omron_alone_turn_on), stringResource(R.string.bn_turn_on), steps.listen) }
            watch.trouble == OmronTrouble.NOT_ALLOWED -> row { HintRow(stringResource(R.string.omron_alone_allow), stringResource(R.string.alerts_allow), steps.listen) }
            !told -> row { HintRow(stringResource(R.string.omron_alone_notices), stringResource(R.string.alerts_allow), steps.notices) }
        }
        state.missedAt?.let { at ->
            row {
                ListRow(
                    stringResource(R.string.omron_alone_missed), stringResource(R.string.omron_alone_missed_sub, whenText(at)),
                    leading = { IconTile(R.drawable.ic_error, Omb.colors.sunContainer, Omb.colors.onSunContainer) },
                )
            }
        }
    }
    Footnote(stringResource(R.string.omron_alone_near))
}

/** What stands in its way comes first, and before all what only the person can clear away. */
@Composable
private fun how(state: OmronReader.State, watch: OmronWatch.State): String {
    val again = watch.again
    return when {
        !state.alone -> stringResource(R.string.omron_alone_off)
        state.trouble?.unpaired == true -> stringResource(R.string.omron_alone_pair)
        state.trouble == OmronTrouble.ASKS -> stringResource(R.string.omron_alone_asks)
        state.step != null -> stringResource(R.string.omron_alone_reads)
        watch.trouble == OmronTrouble.BLUETOOTH_OFF -> stringResource(R.string.omron_alone_no_bluetooth)
        watch.trouble == OmronTrouble.NOT_ALLOWED -> stringResource(R.string.omron_alone_not_allowed)
        watch.trouble != null -> stringResource(R.string.omron_alone_tries)
        again != null -> stringResource(R.string.omron_alone_again, timeFormat().format(Instant.ofEpochMilli(again).atZone(currentZone())))
        else -> stringResource(R.string.omron_alone_waits)
    }
}
