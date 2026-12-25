package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.health.RecordsStore
import club.touchtech.openmemeband.health.WristRecord
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.control.StatusText
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.control.deliveryLine
import club.touchtech.openmemeband.ui.control.momentText
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.SettingsSwitchRow
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * Whether the band is told the records of the workouts, and which ones it is told. It can't be made to forget one, so the page says that and shows
 * the list before anything goes.
 */
@Composable
internal fun WristRecordsPage(features: FeaturesViewModel = viewModel(), vm: WorkoutsViewModel = viewModel(), health: HealthViewModel = viewModel()) {
    val n = nav
    val state by features.settings.collectAsStateWithLifecycle()
    val sendings by features.settingRecords.collectAsStateWithLifecycle()
    val workouts by health.workouts.collectAsStateWithLifecycle()
    val leftOut by RecordsStore.changes.collectAsStateWithLifecycle()
    // One that waits goes once its day is over, with the page open or not.
    val now = rememberMillis(60_000)
    val records = produceState<List<WristRecord>?>(null, workouts, leftOut, now) { workouts?.let { value = vm.onWrist(it, now) } }.value
    PushedScreen(stringResource(R.string.wrist_records_title), onBack = { n.back() }, actions = { TestingSeal() }) {
        item(key = "switch") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RowGroup {
                    row {
                        SettingsSwitchRow(stringResource(R.string.wrist_records_on), stringResource(R.string.wrist_records_sub), state.sendRecordsToBand, R.drawable.ic_trophy) { on ->
                            features.update { it.copy(sendRecordsToBand = on) }
                        }
                    }
                }
                if (state.sendRecordsToBand) {
                    StatusText(deliveryLine(PhoneSettings.SEND_RECORDS, sendings.deliveries[PhoneSettings.SEND_RECORDS]), Modifier.onPage())
                }
                Footnote(stringResource(R.string.wrist_records_warning))
            }
        }
        if (records == null) return@PushedScreen
        if (records.isEmpty()) item(key = "empty") { NothingToSend() }
        records.groupBy { it.sport }.forEach { (sport, of) ->
            item(key = sport.name) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle(stringResource(sport.nameRes))
                    RowGroup {
                        of.forEach { r ->
                            row {
                                val waits = r.goesAt?.let { stringResource(R.string.wrist_records_waits, momentText(it * 1000)) }
                                RecordRow(stringResource(name(r.kind)), icon(r.kind), r.mark.start, listOfNotNull(waits), told(r.kind, r.mark.value)) { n.push(Route.Workout(it)) }
                            }
                        }
                    }
                }
            }
        }
        item(key = "all") {
            RowGroup {
                row { NavRow(stringResource(R.string.records_title), stringResource(R.string.wrist_records_all_sub), R.drawable.ic_trophy) { n.turnTo(Route.Records) } }
            }
        }
        item(key = "how") {
            Explain(
                stringResource(R.string.wrist_records_how_knows),
                stringResource(R.string.wrist_records_how_when),
                stringResource(R.string.wrist_records_how_day, stringResource(R.string.records_leave_out)),
                stringResource(R.string.wrist_records_how_silent),
                stringResource(R.string.wrist_records_how_off),
                modifier = Modifier.onPage(), label = stringResource(R.string.ux_how_it_works),
            )
        }
    }
}

@Composable
private fun NothingToSend() = Card {
    CardHead(stringResource(R.string.wrist_records_empty_title), null, R.drawable.ic_trophy, Omb.colors.energy)
    Text(stringResource(R.string.wrist_records_empty), style = Omb.text.body, color = Omb.colors.textSecondary)
}
