package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandPins
import club.touchtech.openmemeband.features.PinEdit
import club.touchtech.openmemeband.features.SettingOutcome
import club.touchtech.openmemeband.features.SettingRecords
import club.touchtech.openmemeband.features.pinFromHere
import club.touchtech.openmemeband.protocol.features.BandPin
import club.touchtech.openmemeband.protocol.features.OffWristLock
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.BandCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.NumbersOnly
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.SecretField
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.saidWhenChanged
import club.touchtech.openmemeband.ui.control.AnswerText
import club.touchtech.openmemeband.ui.control.StatusText
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.control.pinLine
import club.touchtech.openmemeband.ui.control.pinStatus
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.features.tellsEndOf
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.theme.Omb

private val SettingRecords.pinOnItsWay: Boolean get() = lastChange(BandPins.KEY)?.outcome == SettingOutcome.WAITING

/**
 * The lock of a band that has no switch for it: it locks as it leaves the wrist when it has a PIN, and never without one. [lock] is what the band said of
 * it since it connected; until it does, [state] says why not. A window [onAsk]ed for is [BandPinWindow], outside the list that holds this card: it would go
 * away with it once the keyboard pushes the card out of view.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BandPinCard(
    lock: OffWristLock?, connected: Boolean, records: SettingRecords, vm: FeaturesViewModel, onAsk: (PinEdit) -> Unit, state: @Composable () -> Unit,
) {
    val proven = BandPins.PROOF in records.proven
    BandCard(stringResource(R.string.set_lock), mark = { if (!proven) TestingSeal() }) {
        if (lock == null) return@BandCard state()
        val now = if (!lock.enabled) R.string.pin_none else if (lock.locked) R.string.pin_locked else R.string.pin_has
        Text(stringResource(now), style = Omb.text.body, color = Omb.colors.text)
        AnswerText(pinStatus(records, connected), BandPins.KEY, vm)
        if (lock.enabled && !proven && records.pinFromHere) BodyNote(stringResource(R.string.pin_test))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (edit in if (lock.enabled) listOf(PinEdit.CHANGE, PinEdit.REMOVE) else listOf(PinEdit.CREATE)) {
                PillButton(stringResource(edit.button), { onAsk(edit) }, style = PillStyle.TONAL, enabled = !records.pinOnItsWay)
            }
        }
        Explain(
            stringResource(R.string.pin_how_where), stringResource(R.string.pin_how_forgot), stringResource(R.string.pin_how_wrong),
            label = stringResource(R.string.ux_how_it_works),
        )
    }
}

private val PinEdit.button: Int
    get() = when (this) {
        PinEdit.CREATE -> R.string.pin_create
        PinEdit.CHANGE -> R.string.pin_change
        PinEdit.REMOVE -> R.string.pin_remove
    }

/** Asks for the PIN to give the band, or whether to take away the one it has. */
@Composable
internal fun BandPinWindow(edit: PinEdit, lock: OffWristLock?, connected: Boolean, records: SettingRecords, vm: FeaturesViewModel, onClose: () -> Unit) {
    if (edit != PinEdit.REMOVE) return PinSheet(edit, lock, connected, records, vm, onClose)
    // Taken away on the wrist meanwhile.
    LaunchedEffect(lock?.enabled) { if (lock?.enabled == false) onClose() }
    ConfirmDialog(
        stringResource(if (lock?.locked == true) R.string.pin_remove_ask_locked else R.string.pin_remove_ask),
        stringResource(R.string.pin_remove_yes),
        onConfirm = {
            onClose()
            vm.removePin()
        },
        onDismiss = onClose,
    )
}

@Composable
private fun PinSheet(edit: PinEdit, lock: OffWristLock?, connected: Boolean, records: SettingRecords, vm: FeaturesViewModel, onClose: () -> Unit) {
    // What was typed is there after the phone is turned, and is never written to disk.
    val pin = retain { TextFieldState() }
    val again = retain { TextFieldState() }
    val close = {
        pin.clearText()
        again.clearText()
        onClose()
    }
    // The last change there was when this window sent one. What came after it is its own, and tells how that ended.
    var before by rememberSaveable { mutableStateOf<Long?>(null) }
    val own = records.lastChange(BandPins.KEY)?.takeIf { change -> before?.let { change.id > it } == true }
    LaunchedEffect(own?.outcome) { if (own?.outcome == SettingOutcome.CONFIRMED) close() }
    val waiting = records.pinOnItsWay
    val same = pin.text.contentEquals(again.text)
    OmbSheet(onDismiss = close) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(edit.button), style = Omb.text.sheetTitle, color = Omb.colors.text)
            BodyNote(stringResource(R.string.pin_sheet_help))
            SecretField(stringResource(R.string.pin_field), pin, enabled = !waiting, change = DIGITS, keyboard = keypad(ImeAction.Next))
            SecretField(
                stringResource(R.string.pin_field_again), again, enabled = !waiting, change = DIGITS, keyboard = keypad(ImeAction.Done),
                // Said once as much as the first was typed, or it would be there from the first digit on.
                error = if (again.text.length >= pin.text.length && !same) stringResource(R.string.pin_differ) else null,
            )
            // One place for what there is to know now, for a screen reader says a text that changes and not one that comes.
            Column(Modifier.fillMaxWidth().saidAsOne().saidWhenChanged(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (own != null) StatusText(pinLine(own), Modifier.tellsEndOf(BandPins.KEY, vm))
                if (!connected) {
                    BodyNote(stringResource(R.string.band_not_connected), error = true)
                } else if (lock == null) {
                    BodyNote(stringResource(R.string.alerts_state_reading))
                } else if (own == null) {
                    BodyNote(stringResource(R.string.pin_sheet_kept))
                }
            }
            PillButton(
                stringResource(edit.button),
                {
                    before = records.lastChange(BandPins.KEY)?.id ?: 0
                    vm.setPin(pin.text)
                },
                Modifier.fillMaxWidth(),
                enabled = lock != null && !waiting && same && BandPin.isValid(pin.text),
                large = true,
            )
        }
    }
}

private val DIGITS = NumbersOnly(BandPin.LENGTH)

private fun keypad(action: ImeAction) = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.NumberPassword, imeAction = action)
