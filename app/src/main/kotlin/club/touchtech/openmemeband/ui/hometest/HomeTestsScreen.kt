package club.touchtech.openmemeband.ui.hometest

import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.workouts.CardHead
import club.touchtech.openmemeband.ui.workouts.Note
import club.touchtech.openmemeband.ui.workouts.dayName

/** Every test done at home, each with what it last said, and the way to it. */
@Composable
internal fun HomeTestsScreen(vm: HomeTestsViewModel = viewModel()) {
    val n = nav
    val zone = currentZone()
    val balances = remember(vm, zone) { vm.balance(zone) }
    val walks = remember(vm, zone) { vm.walk(zone) }
    val chairs = remember(vm, zone) { vm.chair(zone) }
    val stands = remember(vm, zone) { vm.stand(zone) }
    val balance by balances.collectAsStateWithLifecycle(null)
    val stand by stands.collectAsStateWithLifecycle(null)
    val chair by chairs.collectAsStateWithLifecycle(null)
    val walk by walks.collectAsStateWithLifecycle(null)
    val walking by vm.walking.collectAsStateWithLifecycle()
    PushedScreen(stringResource(R.string.home_tests), onBack = { n.back() }) {
        val b = balance ?: return@PushedScreen
        val w = walk ?: return@PushedScreen
        item(key = "balance") {
            val latest = b.sessions.firstOrNull()
            TestCard(stringResource(R.string.balance_title), latest?.let { dayName(it.at, zone) }, R.drawable.ic_one_leg, { n.push(Route.BalanceTest) }) {
                if (latest == null) {
                    Note(stringResource(R.string.home_tests_none))
                    Note(stringResource(R.string.balance_none_about))
                } else {
                    Note(bestText(latest))
                    val held = b.held(latest, Eyes.OPEN) ?: b.held(latest, Eyes.CLOSED)
                    held?.let { standing(it, b.profile?.sex) }?.let { Note(it) }
                    held?.change?.let { Note(secondsChange(it)) }
                }
            }
        }
        item(key = "chair") {
            val p = chair ?: return@item
            val latest = p.newest.firstOrNull()
            TestCard(stringResource(R.string.chair_title), latest?.let { dayName(it.at, zone) }, R.drawable.ic_chair, { n.push(Route.ChairTest) }) {
                if (latest == null) {
                    Note(stringResource(R.string.home_tests_none))
                    Note(stringResource(R.string.chair_none_about))
                } else {
                    Note(secondsOf(latest.seconds))
                    chairStanding(p, latest)?.let { Note(it) }
                    p.change(latest)?.let { Note(chairChange(it)) }
                }
            }
        }
        item(key = "stand") {
            val p = stand ?: return@item
            val latest = p.tries.firstOrNull()
            TestCard(stringResource(R.string.stand_title), latest?.let { dayName(it.at, zone) }, R.drawable.ic_bed, { n.push(Route.StandTest) }) {
                if (latest == null) {
                    Note(stringResource(R.string.home_tests_none))
                    Note(stringResource(R.string.stand_none_about))
                } else {
                    Note(standText(p, latest))
                }
            }
        }
        item(key = "walk") {
            val latest = w.sessions.firstOrNull()?.best
            TestCard(stringResource(R.string.walk6_title), latest?.let { dayName(it.at, zone) }, R.drawable.ic_directions_walk, { n.push(Route.WalkTest) }) {
                if (walking.underWay) Note(stringResource(R.string.walk6_back))
                if (latest == null) {
                    Note(stringResource(R.string.home_tests_none))
                    Note(stringResource(R.string.walk6_none_about))
                } else {
                    val result = w.result(latest)
                    Note(distanceText(result))
                    result.change?.let { Note(metresChange(it)) }
                }
            }
        }
    }
}

/** A test by its [name], with what there is to say of it [under] that. All of it opens its page. */
@Composable
private fun TestCard(name: String, day: String?, icon: Int, onOpen: () -> Unit, under: @Composable () -> Unit) =
    DetailCard(Modifier.clip(OmbShapes.group).clickable(role = Role.Button, onClick = onOpen)) {
        CardHead(name, day, icon, Omb.colors.move, opens = true)
        under()
    }
