package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.AodSettings
import club.touchtech.openmemeband.protocol.features.DayTime
import club.touchtech.openmemeband.ui.alerts.TimeFields
import club.touchtech.openmemeband.ui.alerts.TimePickerDialog
import club.touchtech.openmemeband.ui.components.WideSegmented
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * Always-on display: Off / Smart / Scheduled, and the window when scheduled. Each change is
 * written at once through [onChange], on top of what the band has then.
 */
@Composable
internal fun AodCard(aod: AodSettings, onChange: ((AodSettings) -> AodSettings) -> Unit) {
    val c = Omb.colors
    var picking by rememberSaveable { mutableStateOf<Boolean?>(null) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.primaryContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column {
            Text(stringResource(R.string.bandsettings_aod_title), style = Omb.text.cardTitle.copy(fontSize = 18.sp), color = c.onPrimaryContainer)
            Text(stringResource(R.string.bandsettings_aod_sub), style = Omb.text.rowSub, color = c.onPrimaryContainer)
        }
        val options = listOf(
            AodSettings.OFF to R.string.bandsettings_aod_off,
            AodSettings.SMART to R.string.bandsettings_aod_smart,
            AodSettings.SCHEDULED to R.string.bandsettings_aod_scheduled,
        )
        WideSegmented(options.map { (mode, label) -> mode to stringResource(label) }, aod.mode, track = c.surface) { mode -> onChange { it.copy(mode = mode) } }
        when (aod.mode) {
            AodSettings.SCHEDULED -> TimeFields(aod.start.hour * 60 + aod.start.minute, aod.end.hour * 60 + aod.end.minute) { picking = it }
            AodSettings.SMART -> Text(stringResource(R.string.bandsettings_aod_smart_note), style = Omb.text.rowSub, color = c.onPrimaryContainer)
            AodSettings.OFF -> Unit
            else -> Text(stringResource(R.string.bandsettings_aod_unknown, aod.mode), style = Omb.text.rowSub, color = c.onPrimaryContainer)
        }
    }

    val start = picking ?: return
    val t = if (start) aod.start else aod.end
    TimePickerDialog(
        minute = t.hour * 60 + t.minute,
        onPick = { m ->
            picking = null
            val picked = DayTime(m / 60, m % 60)
            if (picked != t) onChange { if (start) it.withStart(picked) else it.withEnd(picked) }
        },
        onDismiss = { picking = null },
    )
}
