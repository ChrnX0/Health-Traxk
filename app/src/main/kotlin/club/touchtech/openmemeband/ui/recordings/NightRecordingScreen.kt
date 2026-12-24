package club.touchtech.openmemeband.ui.recordings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.nav.nav

/** One night as the band recorded it, by its [key] in RecordingStore. */
@Composable
internal fun NightRecordingScreen(key: String) {
    val navigator = nav
    PushedScreen(stringResource(R.string.rec_title), onBack = { navigator.back() }) {}
}
