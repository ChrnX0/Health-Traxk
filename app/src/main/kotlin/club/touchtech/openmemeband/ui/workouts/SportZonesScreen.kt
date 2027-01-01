package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.SportZonesStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.lists.Stepper
import club.touchtech.openmemeband.ui.nav.nav

@Composable
private fun zonesTitle(sport: Int): String =
    if (sport == SportZones.ALL_SPORTS) stringResource(R.string.traxk_zones_all) else sportName(sport)

/** Idea 056: the user's own heart-rate zones, for all sports or one, with every earlier version kept. */
@Composable
internal fun SportZonesScreen(health: HealthViewModel = viewModel(), vm: WorkoutsViewModel = viewModel()) {
    val n = nav
    val context = LocalContext.current
    val changed by SportZonesStore.changes.collectAsStateWithLifecycle()
    val versions = remember(changed) { SportZonesStore.all(context) }
    val workouts by health.workouts.collectAsStateWithLifecycle()
    val recent = remember(workouts) { workouts.orEmpty().map { Sports.of(it).code }.filter { it != 0 }.distinct() }
    val basis by produceState<Pair<Int?, Int?>?>(null) { value = vm.heartBasis() }
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val now = remember(changed) { System.currentTimeMillis() / 1000 }
    val listed = listOf(SportZones.ALL_SPORTS) + versions.map { it.sport }.filter { it != SportZones.ALL_SPORTS }.distinct()

    PushedScreen(stringResource(R.string.traxk_zones_title), onBack = { n.back() }) {
        item { Footnote(stringResource(R.string.traxk_zones_intro)) }
        item { Explain(stringResource(R.string.wfig_zones), stringResource(R.string.wfig_zones_bases), modifier = Modifier.onPage()) }
        item {
            RowGroup {
                listed.forEach { sport ->
                    row {
                        val own = versions.filter { it.sport == sport && it.from <= now }.maxByOrNull { it.savedAt }?.limits
                        val inherited = SportZones.inForce(versions, sport, now) != null
                        NavRow(
                            title = zonesTitle(sport),
                            subtitle = own?.joinToString("\u00A0· ")
                                ?: stringResource(if (inherited) R.string.traxk_zones_same else R.string.traxk_zones_band),
                        ) { editing = sport }
                    }
                }
            }
        }
        item { PillButton(stringResource(R.string.traxk_zones_add), { picking = true }, Modifier.fillMaxWidth(), large = true, icon = R.drawable.ic_add) }
        if (versions.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.traxk_zones_history)) }
            item {
                RowGroup {
                    versions.sortedByDescending { it.savedAt }.forEach { v ->
                        row {
                            val from = if (v.from == 0L) stringResource(R.string.traxk_zones_from_all) else stringResource(R.string.traxk_zones_from, whenText(v.from, inside = true))
                            ListRow(
                                title = "${zonesTitle(v.sport)}: ${v.limits?.joinToString("\u00A0· ") ?: stringResource(R.string.traxk_zones_removed)}",
                                subtitle = listOfNotNull(from, basisText(v)).joinToString("\n"),
                            )
                        }
                    }
                }
            }
        }
    }

    if (picking) {
        SportPickerSheet(
            recent = recent,
            selected = null,
            onPick = {
                picking = false
                editing = it
            },
            onDismiss = { picking = false },
        )
    }
    val sport = editing
    val start = basis
    if (sport != null && start != null) {
        ZonesSheet(
            sport = sport,
            current = SportZones.inForce(versions, sport, now),
            hasOwn = versions.filter { it.sport == sport }.maxByOrNull { it.savedAt }?.limits != null,
            maxHr = start.first,
            restingHr = start.second,
            onSave = {
                SportZonesStore.add(context, it)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

/** What a version's limits were worked out from. */
@Composable
private fun basisText(v: SportZones.Version): String? {
    val max = v.maxHr
    val resting = v.restingHr
    return when {
        v.limits == null -> null
        v.method == SportZones.Method.MAX_HR && max != null -> stringResource(R.string.traxk_zones_basis_max, max)
        v.method == SportZones.Method.RESERVE && max != null && resting != null -> stringResource(R.string.traxk_zones_basis_reserve, max, resting)
        else -> stringResource(R.string.traxk_zones_basis_custom)
    }
}

@Composable
private fun ZonesSheet(
    sport: Int,
    current: SportZones.Version?,
    hasOwn: Boolean,
    maxHr: Int?,
    restingHr: Int?,
    onSave: (SportZones.Version) -> Unit,
    onDismiss: () -> Unit,
) {
    var method by rememberSaveable { mutableStateOf(current?.method ?: SportZones.Method.MAX_HR) }
    var max by rememberSaveable { mutableIntStateOf((current?.maxHr ?: maxHr ?: 185).coerceIn(MAX_RANGE)) }
    var resting by rememberSaveable { mutableIntStateOf((current?.restingHr ?: restingHr ?: 60).coerceIn(RESTING_RANGE)) }
    var custom by rememberSaveable { mutableStateOf(current?.limits ?: SportZones.fromMax(max)) }
    var past by rememberSaveable { mutableStateOf(false) }
    val limits = when (method) {
        SportZones.Method.MAX_HR -> SportZones.fromMax(max)
        SportZones.Method.RESERVE -> SportZones.fromReserve(max, resting)
        SportZones.Method.CUSTOM -> custom
    }
    fun version(value: List<Int>?): SportZones.Version {
        val now = System.currentTimeMillis()
        return SportZones.Version(
            sport = sport,
            from = if (past) 0L else now / 1000,
            savedAt = now,
            method = method,
            limits = value,
            maxHr = max.takeIf { method != SportZones.Method.CUSTOM },
            restingHr = resting.takeIf { method == SportZones.Method.RESERVE },
        )
    }
    OmbSheet(onDismiss) {
        SheetHead(zonesTitle(sport))
        ChoicePills(
            listOf(
                SportZones.Method.MAX_HR to stringResource(R.string.traxk_zones_by_max),
                SportZones.Method.RESERVE to stringResource(R.string.traxk_zones_by_reserve),
                SportZones.Method.CUSTOM to stringResource(R.string.traxk_zones_by_hand),
            ),
            method,
        ) {
            // By hand starts from what was on screen, so it only needs small corrections.
            if (it == SportZones.Method.CUSTOM) custom = limits
            method = it
        }
        RowGroup {
            if (method != SportZones.Method.CUSTOM) {
                row {
                    ListRow(stringResource(R.string.traxk_zones_max_hr), trailing = {
                        Stepper(max, MAX_RANGE, stringResource(R.string.workouts_value_bpm, max)) { max = it }
                    })
                }
            }
            if (method == SportZones.Method.RESERVE) {
                row {
                    ListRow(stringResource(R.string.trends_resting_hr), trailing = {
                        Stepper(resting, RESTING_RANGE, stringResource(R.string.workouts_value_bpm, resting)) { resting = it }
                    })
                }
            }
            limits.forEachIndexed { i, low ->
                row {
                    val high = limits.getOrNull(i + 1)
                    val range = if (high != null) stringResource(R.string.workouts_zone_range, low, high - 1) else stringResource(R.string.workouts_zone_range_above, low)
                    ListRow(
                        title = zoneName(ZoneMethod.CUSTOM, i),
                        subtitle = range,
                        trailing = if (method == SportZones.Method.CUSTOM) {
                            {
                                // Each start stays between its neighbours, so the zones can't cross.
                                val bounds = (limits.getOrNull(i - 1)?.plus(1) ?: 30)..(high?.minus(1) ?: 240)
                                Stepper(low, bounds, stringResource(R.string.workouts_value_bpm, low)) { v ->
                                    custom = custom.toMutableList().also { it[i] = v }
                                }
                            }
                        } else {
                            null
                        },
                    )
                }
            }
            row {
                SwitchListRow(
                    title = stringResource(R.string.traxk_zones_past),
                    subtitle = stringResource(R.string.traxk_zones_past_sub),
                    checked = past,
                ) { past = it }
            }
        }
        SheetFoot(stringResource(R.string.traxk_save), { onSave(version(limits)) }, enabled = SportZones.valid(limits)) {
            // Taken back altogether: "as the band counts" would be untrue of the workouts already counted.
            if (hasOwn) WayOut(stringResource(R.string.traxk_zones_remove), erases = true) { onSave(version(null).copy(from = 0L)) }
            Cancel(onDismiss)
        }
    }
}

private val MAX_RANGE = 120..230
private val RESTING_RANGE = 30..100
