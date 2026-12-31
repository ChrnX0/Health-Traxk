package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Position
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.components.onDays
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.roundToInt

@Composable
internal fun PersonalPatternsCard(day: DayExtras) {
    val data = day.patterns ?: return
    val readiness = day.readiness
    val sleep = data.sleepMinutes
    val usualSleep = data.usualSleep
    val rest = readiness?.restingHr
    val usualRest = readiness?.restingUsual
    val hrv = readiness?.hrvMs
    val usualHrv = readiness?.hrvUsual
    val hasComparison = (sleep != null && usualSleep != null) ||
        (rest != null && usualRest != null) || (hrv != null && usualHrv != null)
    val title = stringResource(R.string.traxk_personal_patterns)
    var expanded by rememberSaveable(day.date.toEpochDay()) { mutableStateOf(false) }
    val note = when {
        sleep != null && usualSleep?.position(sleep.toDouble()) == Position.BELOW ->
            usualSleep.typical.value.roundToInt().let { usual -> stringResource(R.string.traxk_pattern_sleep_short, formatMinutes(usual - sleep), formatMinutes(usual)) }
        rest != null && usualRest?.position(rest.toDouble()) == Position.ABOVE -> stringResource(R.string.traxk_pattern_rest_high)
        hrv != null && usualHrv?.position(hrv) == Position.BELOW -> stringResource(R.string.traxk_pattern_hrv_low)
        hasComparison -> stringResource(R.string.traxk_pattern_review)
        else -> stringResource(R.string.traxk_pattern_learning)
    }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
        // 12 and not 8: this font keeps little room of its own over its letters, and the button under the note came too near it.
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = Omb.text.cardTitle, color = Omb.colors.text)
            Text(note, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
        TextButton(onClick = { expanded = true }, Modifier.inLine()) { Text(stringResource(R.string.traxk_pattern_evidence)) }
    }
    if (expanded) {
        OmbSheet(onDismiss = { expanded = false }) {
            SheetHead(title)
            val unknown = stringResource(R.string.traxk_pattern_no_reference)
            RowGroup {
                row {
                    FigureRow(
                        stringResource(R.string.h_sleep),
                        usualSleep?.let {
                            stringResource(
                                R.string.traxk_pattern_sleep_reference, formatMinutes(it.low.roundToInt()), onDays(formatMinutes(it.high.roundToInt()), it.of),
                                counted(R.plurals.count_nights, it.typical.nights),
                            )
                        } ?: unknown,
                        sleep?.let { formatMinutes(it) },
                    )
                }
                row {
                    FigureRow(
                        stringResource(R.string.trends_resting_hr),
                        usualRest?.let {
                            stringResource(R.string.traxk_pattern_rest_reference, it.low.roundToInt(), it.high.roundToInt(), counted(R.plurals.count_days, it.typical.nights))
                        } ?: unknown,
                        rest?.let { stringResource(R.string.today_bpm_value, it) },
                    )
                }
                row {
                    FigureRow(
                        stringResource(R.string.trends_hrv_title),
                        usualHrv?.let {
                            stringResource(R.string.traxk_pattern_hrv_reference, it.low.roundToInt(), it.high.roundToInt(), counted(R.plurals.count_nights, it.typical.nights))
                        } ?: unknown,
                        hrv?.let { stringResource(R.string.sleep_hrv_value, it.roundToInt()) },
                    )
                }
            }
            BodyNote(stringResource(R.string.traxk_pattern_method))
            if (usualSleep?.of != null) BodyNote(stringResource(R.string.day_usual_kinds))
        }
    }
}
