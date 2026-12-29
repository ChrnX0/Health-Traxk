package club.touchtech.openmemeband.ui.hometest

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.nav.nav

@Composable
internal fun HomeTestsScreen() {
    val n = nav
    PushedScreen(stringResource(R.string.home_tests), onBack = { n.back() }) {}
}

@Composable
internal fun WalkRunScreen() {
    val n = nav
    PushedScreen(stringResource(R.string.walk6_title), onBack = { n.back() }) {}
}
