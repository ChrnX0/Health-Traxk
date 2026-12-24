package club.touchtech.openmemeband.ui.recordings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.nav.nav

/** The switch that has the band record the night for the study of apnea, and the nights it recorded. */
@Composable
internal fun NightRecordingsScreen() {
    val navigator = nav
    PushedScreen(stringResource(R.string.rec_title), onBack = { navigator.back() }) {}
}
