package club.touchtech.openmemeband.ui.alerts

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.VibrationPreset
import club.touchtech.openmemeband.features.VibrationStatus
import club.touchtech.openmemeband.protocol.features.StoredVibration
import club.touchtech.openmemeband.protocol.features.VibrationSettings
import club.touchtech.openmemeband.ui.band.ConnectFirstStateRow
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** The vibration the band uses for each kind of event, as the band lists them. */
@Composable
fun VibrationScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val vibrations = viewModel.vibrations
    val settings by vibrations.settings.collectAsStateWithLifecycle()
    val status by vibrations.status.collectAsStateWithLifecycle()
    val link by LocalContext.current.bandManager.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val navigator = nav
    var choosing by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(connected) { if (connected) vibrations.refresh() }

    PushedScreen(stringResource(R.string.vib_title), onBack = { navigator.back() }, subtitle = stringResource(R.string.stored_on_band)) {
        item { Footnote(stringResource(R.string.vib_intro)) }
        val s = settings
        if (s == null) {
            item {
                StateCard {
                    when {
                        !connected -> ConnectFirstStateRow(stringResource(R.string.alerts_state_connect_sub))
                        status == VibrationStatus.NO_ANSWER -> BandStateRow(
                            BandState.DIDNT_ANSWER,
                            stringResource(R.string.alerts_state_no_answer),
                            stringResource(R.string.alerts_state_no_answer_sub),
                            stringResource(R.string.set_try_again),
                        ) { vibrations.refresh() }
                        status == VibrationStatus.REFUSED -> BandStateRow(
                            BandState.DIDNT_ANSWER,
                            stringResource(R.string.band_state_refused),
                            stringResource(R.string.band_state_refused_sub),
                            stringResource(R.string.set_try_again),
                        ) { vibrations.refresh() }
                        else -> BandStateRow(BandState.LOADING, stringResource(R.string.alerts_state_reading), stringResource(R.string.alerts_state_reading_sub), null) {}
                    }
                }
            }
        } else {
            val note = when (status) {
                VibrationStatus.SAVING -> R.string.vib_saving
                VibrationStatus.FULL -> R.string.vib_full
                VibrationStatus.NOT_SAVED -> R.string.vib_not_saved
                VibrationStatus.REFUSED -> R.string.band_change_refused
                else -> null
            }
            if (note != null) item { Text(stringResource(note), style = Omb.text.rowSub, color = Omb.colors.textSecondary) }
            item {
                RowGroup {
                    s.assignments.forEach { a ->
                        row {
                            ListRow(
                                title = eventName(a.eventType),
                                subtitle = patternName(a.patternId, s),
                                enabled = status != VibrationStatus.SAVING,
                                onClick = { choosing = a.eventType },
                                trailing = { Chevron() },
                            )
                        }
                    }
                }
            }
        }
    }

    val event = choosing
    val s = settings
    if (event != null && s != null) {
        fun done() {
            choosing = null
        }
        OmbSheet(::done) {
            Text(eventName(event), style = Omb.text.sheetTitle, color = Omb.colors.text)
            RowGroup {
                val current = s.assignments.firstOrNull { it.eventType == event }?.patternId ?: 0
                row {
                    PatternRow(stringResource(R.string.vib_default), current == 0) {
                        vibrations.chooseStored(event, 0)
                        done()
                    }
                }
                VibrationPreset.entries.forEach { preset ->
                    val stored = s.patterns.firstOrNull { it.name == preset.bandName }
                    row {
                        PatternRow(stringResource(presetName(preset)), stored != null && stored.id == current, onTest = { vibrations.test(preset) }) {
                            vibrations.choose(event, preset)
                            done()
                        }
                    }
                }
                // Patterns made elsewhere: the band doesn't send how they feel, so there's no test button.
                s.patterns.filter { presetOf(it) == null }.forEach { p ->
                    row {
                        PatternRow(patternName(p.id, s), p.id == current, note = stringResource(R.string.vib_made_elsewhere)) {
                            vibrations.chooseStored(event, p.id)
                            done()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PatternRow(name: String, selected: Boolean, onTest: (() -> Unit)? = null, note: String? = null, onChoose: () -> Unit) {
    ListRow(
        title = name,
        subtitle = listOfNotNull(if (selected) stringResource(R.string.vib_in_use) else null, note).joinToString(" · ").ifEmpty { null },
        onClick = onChoose,
        trailing = if (onTest == null) {
            null
        } else {
            { PillButton(stringResource(R.string.vib_test), onTest, style = PillStyle.TONAL) }
        },
    )
}

private fun presetOf(pattern: StoredVibration): VibrationPreset? = VibrationPreset.entries.firstOrNull { it.bandName == pattern.name }

@Composable
private fun patternName(id: Int, settings: VibrationSettings): String {
    if (id == 0) return stringResource(R.string.vib_default)
    val pattern = settings.patterns.firstOrNull { it.id == id } ?: return stringResource(R.string.vib_pattern_number, id)
    presetOf(pattern)?.let { return stringResource(presetName(it)) }
    return if (saysNothing(pattern, settings)) stringResource(R.string.vib_pattern_number, id) else pattern.name
}

/** The band's own "vibrate4", or a name several patterns share: the number tells them apart, the name doesn't. */
internal fun saysNothing(pattern: StoredVibration, settings: VibrationSettings): Boolean =
    pattern.name.isBlank() || RAW_NAME.matches(pattern.name.trim()) || settings.patterns.count { it.name == pattern.name } > 1

private val RAW_NAME = Regex("vibrate\\s*\\d*", RegexOption.IGNORE_CASE)

private fun presetName(preset: VibrationPreset): Int = when (preset) {
    VibrationPreset.SHORT -> R.string.vib_preset_short
    VibrationPreset.DOUBLE -> R.string.vib_preset_double
    VibrationPreset.TRIPLE -> R.string.vib_preset_triple
    VibrationPreset.LONG -> R.string.vib_preset_long
    VibrationPreset.HEARTBEAT -> R.string.vib_preset_heartbeat
}

/** Event types as in docs/protocol/spec-vibration.md §3. */
@Composable
private fun eventName(type: Int): String = when (type) {
    1 -> stringResource(R.string.vib_event_call)
    2 -> stringResource(R.string.vib_event_task)
    3 -> stringResource(R.string.vib_event_alarm)
    4 -> stringResource(R.string.vib_event_app)
    5 -> stringResource(R.string.vib_event_stand)
    6 -> stringResource(R.string.vib_event_sms)
    7 -> stringResource(R.string.vib_event_goal)
    8 -> stringResource(R.string.vib_event_calendar)
    else -> stringResource(R.string.vib_event_other, type)
}
