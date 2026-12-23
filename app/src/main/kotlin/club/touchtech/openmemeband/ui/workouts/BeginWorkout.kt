package club.touchtech.openmemeband.ui.workouts

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.PhoneWorkout
import club.touchtech.openmemeband.health.PhoneWorkout.News
import club.touchtech.openmemeband.health.PhoneWorkout.Place
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.settings.SettingsSwitchRow
import club.touchtech.openmemeband.ui.settings.hasPermission
import club.touchtech.openmemeband.ui.settings.openAppDetails
import club.touchtech.openmemeband.ui.settings.openSafely
import club.touchtech.openmemeband.ui.settings.rememberSettingsResumeTick
import club.touchtech.openmemeband.ui.theme.Omb

/** The ones done in the water, where the band is out of the phone's reach. */
private val IN_WATER = setOf(9, 102, 103, 109, 110, 111, 112)

/** What can be begun from here. */
private val OFFERED = LiveWorkout.SPORTS - IN_WATER

/** The sport to offer: of the last workout begun here, else of the last one that can be, else the one that fits any. */
internal fun sportToOffer(workouts: List<HealthStore.Workout>): Int {
    val able = workouts.filter { it.sport in OFFERED }
    return (able.firstOrNull { it.fromPhone } ?: able.firstOrNull())?.sport ?: Sports.FREESTYLE
}

/** Whether a band has been seen to do one: it obeyed, and counted. */
internal fun List<HealthStore.Workout>.bandHasDoneOne() = any { it.fromPhone && it.kcal != null }

/** In Treinos: the way to a workout begun from here. */
@Composable
internal fun BeginRow(proven: Boolean, onClick: () -> Unit) = RowGroup {
    row {
        ListRow(
            stringResource(R.string.begin_title), stringResource(R.string.begin_sub), onClick = onClick,
            leading = { IconTile(R.drawable.ic_play_arrow, Omb.colors.primary, Omb.colors.onPrimary) },
            trailing = { Icon(painterResource(R.drawable.ic_chevron_right), null, tint = Omb.colors.textSecondary) },
            mark = if (proven) null else ({ TestingSeal() }),
        )
    }
}

/** What to begin, how far the phone's GPS is, and the button. Whoever shows it closes it once a workout is going. */
@Composable
internal fun BeginSheet(health: HealthViewModel, first: Int, recent: List<Int>, connected: Boolean, onDismiss: () -> Unit) {
    val state by health.phone.state.collectAsStateWithLifecycle()
    var sport by rememberSaveable { mutableIntStateOf(first) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val waiting = state.starting != null
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.begin_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
        RowGroup {
            row {
                ListRow(
                    sportName(sport), stringResource(R.string.begin_change_sport), enabled = !waiting, onClick = { picking = true },
                    leading = SportCodes.byCode(sport)?.let { { IconTile(sportIcon(it)) } },
                    trailing = { Icon(painterResource(R.drawable.ic_chevron_right), null, tint = Omb.colors.textSecondary) },
                )
            }
            if (Sports.measuredByGps(sport)) row { GpsRow(health, sport, state.place) }
        }
        Footnote(stringResource(R.string.begin_keep_near))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val problem = if (connected) state.failure else R.string.begin_no_band
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                if (problem != null) Text(stringResource(problem), Modifier.padding(horizontal = 4.dp), style = Omb.text.rowSub, color = Omb.colors.error)
            }
            PillButton(
                stringResource(if (waiting) R.string.begin_waiting else R.string.begin_go), { health.phone.begin(sport) },
                Modifier.fillMaxWidth(), large = true, enabled = connected && !waiting,
            )
        }
    }
    if (picking) {
        SportPickerSheet(
            recent = recent,
            selected = sport,
            onPick = {
                sport = it
                picking = false
                health.forgetFailure()
            },
            onDismiss = { picking = false },
            offered = OFFERED,
            note = stringResource(R.string.sport_water),
        )
    }
}

/** Why the last start came to nothing, until it is told. */
@get:StringRes
internal val PhoneWorkout.State.failure: Int? get() = when (told?.news) {
    News.NOT_CONNECTED -> R.string.begin_failed_link
    News.NO_ANSWER -> R.string.begin_failed_silent
    News.UNSUPPORTED -> R.string.begin_failed_unsupported
    News.NO_SUCH_SPORT -> R.string.begin_failed_sport
    News.BUSY -> R.string.begin_failed_busy
    News.REFUSED -> R.string.begin_failed_refused
    News.SAVED, News.CUT, News.TOO_SHORT, null -> null
}

/** The reason was read. What became of an earlier workout stays to be told. */
internal fun HealthViewModel.forgetFailure() {
    if (phone.state.value.failure != null) phone.heardNews()
}

/** Whether the way is recorded, and how well the phone knows where it is. It looks for that while the row is in sight. */
@Composable
private fun GpsRow(health: HealthViewModel, sport: Int, place: Place?) {
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    var answers by remember { mutableIntStateOf(0) }
    var askedAt by rememberSaveable { mutableLongStateOf(0) }
    val asking = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { given ->
        answers++
        // Refused for good before, Android asks nothing and says no at once: only its settings can change that. Touched twice, the
        // second question comes back at once too, but empty.
        if (given[Manifest.permission.ACCESS_FINE_LOCATION] == false && SystemClock.elapsedRealtime() - askedAt < NOBODY_ANSWERS_MS) context.openAppDetails()
    }
    val exact = remember(tick, answers) { context.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) }
    val rough = remember(tick, answers) { context.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) }
    val enabled by health.phoneGpsEnabledFlow.collectAsStateWithLifecycle()
    val phoneOn = phoneLocationOn()
    LifecycleStartEffect(sport, enabled, exact) {
        health.phone.look(sport)
        onStopOrDispose { health.phone.look(null) }
    }
    val second = rememberMillis(1_000)
    // A signal that stopped coming is looked for again.
    val metres = remember(second, place) { place?.accuracyM?.takeIf { SystemClock.elapsedRealtime() - place.at <= SIGNAL_MS } }
    SettingsSwitchRow(
        stringResource(R.string.begin_gps),
        when {
            !enabled -> stringResource(R.string.begin_gps_off)
            !exact -> stringResource(if (rough) R.string.begin_gps_precise else R.string.begin_gps_permission)
            !phoneOn -> stringResource(R.string.begin_gps_phone_off)
            place?.failed == true -> stringResource(R.string.begin_gps_failed)
            metres == null -> stringResource(R.string.begin_gps_looking)
            else -> stringResource(R.string.begin_gps_ready, metres)
        },
        checked = enabled && exact,
        icon = R.drawable.ic_gps_fixed,
        onRowClick = if (enabled && exact && !phoneOn) ({ context.openSafely(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }) else null,
    ) { on ->
        health.setPhoneGps(on)
        if (on && !exact) {
            askedAt = SystemClock.elapsedRealtime()
            asking.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }
}

/** Whether the phone's location is on at all. It can be turned on or off from the shade, with this screen in sight. */
@Composable
private fun phoneLocationOn(): Boolean {
    val context = LocalContext.current
    return produceState(true, context) {
        val locations = context.getSystemService(LocationManager::class.java)
        val changes = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                value = locations.isLocationEnabled
            }
        }
        ContextCompat.registerReceiver(context, changes, IntentFilter(LocationManager.MODE_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        value = locations.isLocationEnabled
        awaitDispose { context.unregisterReceiver(changes) }
    }.value
}

/** Sooner than this nobody reads and answers a question. */
private const val NOBODY_ANSWERS_MS = 500L

/** A phone that knows its place says so every second. */
private const val SIGNAL_MS = 10_000L
