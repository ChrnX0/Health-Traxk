package club.touchtech.openmemeband.ui.band

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * The last row on the Band tab: erase the band and unpair it.
 * It opens a sheet that spells out what's lost and only goes ahead once the word is typed.
 */
@Composable
internal fun EraseBandGroup(connected: Boolean, onErase: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    RowGroup {
        row {
            ListRow(
                title = stringResource(R.string.band_erase_row),
                subtitle = if (connected) stringResource(R.string.band_erase_row_sub) else awayText(R.string.band_connect_to_erase),
                enabled = connected,
                onClick = { open = true },
                leading = { IconTile(R.drawable.ic_delete_outline, container = Omb.colors.roseContainer, content = Omb.colors.onRoseContainer) },
            )
        }
    }
    if (open && connected) {
        EraseBandSheet(
            onErase = {
                open = false
                onErase()
            },
            onDismiss = { open = false },
        )
    }
}

/** Goes on only once the word is typed. */
@Composable
internal fun EraseBandSheet(onErase: () -> Unit, onDismiss: () -> Unit) {
    val word = stringResource(R.string.band_erase_word)
    var typed by rememberSaveable { mutableStateOf("") }
    val matches = typed.trim().equals(word, ignoreCase = true)
    OmbSheet(onDismiss) {
        SheetHead(stringResource(R.string.band_erase_title), stringResource(R.string.band_erase_body))
        OmbField(stringResource(R.string.band_erase_type, word), typed, { typed = it }, capitalization = KeyboardCapitalization.Characters)
        SheetFoot(stringResource(R.string.band_erase_button), onErase, enabled = matches, erases = true) { Cancel(onDismiss) }
    }
}
