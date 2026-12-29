package club.touchtech.openmemeband.ui.hometest

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.nav.nav

@Composable
internal fun HomeTestsScreen() = Unit

@Composable
internal fun BalanceTryScreen() {
    val n = nav
    PushedScreen(stringResource(R.string.balance_try), onBack = { n.back() }) {}
}

@Composable
internal fun WalkTestScreen() = Unit

@Composable
internal fun WalkRunScreen() = Unit
