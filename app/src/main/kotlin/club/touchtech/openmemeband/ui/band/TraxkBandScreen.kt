package club.touchtech.openmemeband.ui.band

import android.app.Application
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.TraxkBandApp
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.lists.RowIconButton
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.SettingsSwitchRow
import club.touchtech.openmemeband.ui.workouts.whenText

class TraxkBandViewModel(application: Application) : BandScreenViewModel(application) {
    fun open() = if (hub.traxk.openOnBand()) say(R.string.traxk_band_opening) else sayAway()
}

@StringRes
private fun moodName(level: Int): Int = when (level) {
    1 -> R.string.traxk_mood_1
    2 -> R.string.traxk_mood_2
    3 -> R.string.traxk_mood_3
    4 -> R.string.traxk_mood_4
    else -> R.string.traxk_mood_5
}

/** The Traxk band app: install it, open it on the band, choose whether it counts repetitions, and see the moods noted there. */
@Composable
internal fun TraxkBandScreen(vm: TraxkBandViewModel = viewModel(), files: FacesAppsViewModel = viewModel(), features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val apps by files.apps.collectAsStateWithLifecycle()
    val carried by files.bundled.collectAsStateWithLifecycle()
    val bundled = carried[OurApp.TRAXK]
    val job by files.job.collectAsStateWithLifecycle()
    val jobFrom by files.jobFrom.collectAsStateWithLifecycle()
    val fileName by files.fileName.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val settings by features.settings.collectAsStateWithLifecycle()
    val records by features.settingRecords.collectAsStateWithLifecycle()
    val proven = TraxkBandApp.COUNTED in records.proven
    val changed by WellbeingStore.changes.collectAsStateWithLifecycle()
    val moods = remember(changed) { WellbeingStore.moods(context).sortedByDescending { it.at }.take(MOODS_SHOWN) }
    val connected = link is LinkState.Connected
    val working = job is FileJob.Working
    val app = apps?.firstOrNull { it.packageName == TraxkBandApp.APP }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    CollectBandMessages(vm.messages)
    CollectBandMessages(files.messages)
    // The band's app list is read on demand; read it here so Install / Update show.
    LaunchedEffect(connected) { if (connected && apps == null) files.refresh() }

    PushedScreen(title = stringResource(R.string.traxk_band_title), onBack = { navigator.back() }) {
        if (job != FileJob.Idle && jobFrom == Route.TraxkBand) item(key = "job") { JobCard(job, fileName, files::clearResult) }
        if (apps != null && app == null) {
            item(key = "install") {
                InstallCard(
                    bundled,
                    busy = working,
                    title = stringResource(R.string.traxk_band_install_title),
                    body = stringResource(R.string.traxk_band_install_body),
                    missing = stringResource(R.string.traxk_band_install_missing),
                ) { files.installBundled(bundled, Route.TraxkBand) }
            }
        }
        if (app != null) {
            item(key = "open") {
                PillButton(stringResource(R.string.traxk_band_show), vm::open, Modifier.fillMaxWidth(), large = true, enabled = connected && !working, icon = R.drawable.ic_watch)
            }
        }
        item(key = "how") { Footnote(stringResource(R.string.traxk_band_how)) }
        item(key = "strength") {
            RowGroup {
                row {
                    NavRow(stringResource(R.string.traxk_strength_title), stringResource(R.string.traxk_band_strength), icon = R.drawable.ic_fitness_center) {
                        navigator.push(Route.StrengthLog)
                    }
                }
                row {
                    val old = app?.versionCode?.let { it < TraxkBandApp.COUNTS_FROM } == true
                    SettingsSwitchRow(
                        stringResource(R.string.traxk_count_title),
                        stringResource(if (old) R.string.traxk_count_old else R.string.traxk_count_sub),
                        checked = settings.countReps,
                        icon = R.drawable.ic_repeat,
                        mark = if (proven) null else ({ TestingSeal() }),
                    ) { on -> features.update { it.copy(countReps = on) } }
                }
                row { Box(Modifier.padding(16.dp, 14.dp)) { HowItCounts(proven) } }
            }
        }
        item(key = "strength-how") { Footnote(stringResource(R.string.traxk_band_strength_how)) }
        item(key = "mood-title") { SectionTitle(stringResource(R.string.traxk_mood_title)) }
        item(key = "moods") {
            if (moods.isEmpty()) {
                EmptyCard(stringResource(R.string.traxk_mood_none), stringResource(R.string.traxk_mood_none_sub))
            } else {
                RowGroup {
                    moods.forEach { m ->
                        row {
                            ListRow(
                                title = stringResource(moodName(m.level)),
                                subtitle = whenText(m.at),
                                trailing = { RowIconButton(R.drawable.ic_delete_outline, stringResource(R.string.traxk_mood_delete)) { WellbeingStore.deleteMood(context, m.id) } },
                            )
                        }
                    }
                }
            }
        }
        if (app != null) {
            item(key = "app-title") { SectionTitle(stringResource(R.string.qrc_on_band)) }
            item(key = "app") {
                BandAppGroup(
                    app, bundled,
                    enabled = !working,
                    onUpdate = { files.installBundled(bundled, Route.TraxkBand) },
                    onRemove = { confirmRemove = true },
                    icon = R.drawable.ic_watch,
                    updateSub = stringResource(R.string.traxk_band_update_sub),
                    removeSub = stringResource(R.string.traxk_band_remove_sub),
                )
            }
        }
    }
    if (confirmRemove && app != null) {
        ConfirmDialog(
            question = stringResource(R.string.traxk_band_remove_q),
            confirm = stringResource(R.string.fa_remove),
            onConfirm = {
                confirmRemove = false
                files.uninstallApp(app, Route.TraxkBand)
            },
            onDismiss = { confirmRemove = false },
        )
    }
}

/** What the count does, how often it is right, and what it costs. [proven] once a set counted on a real band has come. */
@Composable
private fun HowItCounts(proven: Boolean) {
    val notes = listOf(R.string.traxk_count_how_live, R.string.traxk_count_how_confirm, R.string.traxk_count_how_right, R.string.traxk_count_how_wrong, R.string.traxk_count_how_screen, R.string.traxk_count_how_private)
    val unseen = if (proven) emptyList() else listOf(stringResource(R.string.traxk_count_how_unseen, stringResource(R.string.control_testing)))
    Explain(*(notes.map { stringResource(it) } + unseen).toTypedArray(), label = stringResource(R.string.ux_how_it_works))
}

private const val MOODS_SHOWN = 30
