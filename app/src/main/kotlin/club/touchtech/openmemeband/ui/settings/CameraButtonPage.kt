package club.touchtech.openmemeband.ui.settings

import android.content.Context
import android.content.Intent
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.CameraButton
import club.touchtech.openmemeband.data.SavedBand
import club.touchtech.openmemeband.features.CameraRemoteStatus
import club.touchtech.openmemeband.protocol.features.BandMenu
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.band.ConnectFirstStateRow
import club.touchtech.openmemeband.ui.band.awayText
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PermissionSpec
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.retainScope
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.saidWhenChanged
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The band's Camera app is a Bluetooth remote: its button presses the phone's volume key, and the camera app that is open takes the photo.
 * What can be missing is that Android has taken the button. This page says whether it has, asks for it or says how to do it by hand, and
 * shows the touches that arrive.
 */
@Composable
internal fun CameraButtonPage(setup: SetupViewModel = viewModel(), features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val records by features.settingRecords.collectAsStateWithLifecycle()
    val proven = CameraButton.PROOF in records.proven
    val setupState by setup.state.collectAsStateWithLifecycle()
    // The band shows its button only while the app is connected.
    val connected = bandConnected()
    val band = setupState.band.takeIf { connected }
    val button = rememberButton(band)
    val touches = rememberTouches(button) { features.proved(CameraButton.PROOF) }
    val scope = retainScope()
    val app = context.applicationContext
    val request = retain { ButtonRequest(app, scope) }
    // Once the button is there, that it didn't come before is past.
    LaunchedEffect(button) { if (button != null) request.failed = false }

    var registering by rememberSaveable { mutableStateOf(false) }
    val register = rememberCompanionRequest(band?.address) { if (band != null && context.isCompanion(band.address)) request.start(band) }
    if (registering && band != null) {
        PermissionSheet(
            registerSpec(),
            onAllow = {
                registering = false
                register()
            },
            onDismiss = { registering = false },
        )
    }

    val hasSetting by features.cameraRemote.visible.collectAsStateWithLifecycle()
    val onTheBand = placeOnTheBand(features)
    PushedScreen(stringResource(R.string.camera_button_title), onBack = { navigator.back() }, actions = { if (!proven) TestingSeal() }) {
        if (hasSetting) item(key = "setting") { RowGroup { row { SettingOfTheBand(features, connected) } } }
        item(key = "state") {
            if (band == null) {
                ConnectFirstStateRow(stringResource(R.string.camera_button_needs_band), setup)
            } else {
                ButtonState(button != null, request) { if (context.isCompanion(band.address)) request.start(band) else registering = true }
            }
        }
        if (button != null) {
            item(key = "test") { TouchTest(touches) }
            item(key = "open") { RowGroup { row { OpenCameraRow() } } }
        } else if (band != null && !request.asking && (request.failed || !CameraButton.canAsk)) {
            item(key = "by_hand") {
                ByHand {
                    // Android's page of the band has a switch only for what Android knows that the band offers.
                    CameraButton.lookFor(app, band)
                    context.openSafely(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                }
            }
        }
        if (onTheBand != null) {
            item(key = "where") {
                RowGroup { row { NavRow(stringResource(R.string.camera_button_where), onTheBand, R.drawable.ic_watch) { navigator.push(Route.BandLayout) } } }
            }
        }
        item(key = "how") {
            Explain(
                *listOfNotNull(
                    stringResource(R.string.camera_button_note_key),
                    stringResource(R.string.camera_button_note_zoom),
                    stringResource(R.string.camera_button_note_band),
                    stringResource(R.string.camera_button_note_private),
                    stringResource(R.string.camera_button_note_link),
                    stringResource(R.string.camera_button_note_unseen, stringResource(R.string.control_testing)).takeIf { !proven },
                ).toTypedArray(),
                modifier = Modifier.onPage(),
                label = stringResource(R.string.ux_how_it_works),
            )
        }
    }
}

/** The request for the button. It goes on when the phone is turned, and ends with the page. */
private class ButtonRequest(private val context: Context, private val scope: CoroutineScope) {
    var asking by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)

    fun start(band: SavedBand) {
        if (asking || !CameraButton.canAsk) return
        asking = true
        scope.launch {
            failed = !CameraButton.ask(context, band)
            asking = false
        }
    }
}

/** The button of [band] among the phone's input devices, looked for again when one of them comes or goes and when the page comes back into sight. */
@Composable
private fun rememberButton(band: SavedBand?): Int? {
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    var changes by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val input = context.getSystemService(InputManager::class.java)
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) = look()
            override fun onInputDeviceRemoved(deviceId: Int) = look()
            override fun onInputDeviceChanged(deviceId: Int) = look()
            private fun look() {
                changes++
            }
        }
        input?.registerInputDeviceListener(listener, Handler(Looper.getMainLooper()))
        // It may have come while the page was being drawn.
        changes++
        onDispose { input?.unregisterInputDeviceListener(listener) }
    }
    return remember(band, tick, changes) { band?.let { CameraButton.inputDevice(context, it) } }
}

/** How many touches of [button] arrived since the page was opened. While it is open the phone doesn't get them: it would change its volume. */
@Composable
private fun rememberTouches(button: Int?, onTouch: () -> Unit): Int {
    var touches by rememberSaveable { mutableIntStateOf(0) }
    val view = LocalView.current
    val touched by rememberUpdatedState(onTouch)
    DisposableEffect(view, button) {
        val listener = View.OnUnhandledKeyEventListener { _, event ->
            val ours = event.deviceId == button && (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_VOLUME_UP)
            // Held down, a key says again and again that it goes down.
            if (ours && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                touches++
                touched()
            }
            ours
        }
        view.addOnUnhandledKeyEventListener(listener)
        onDispose { view.removeOnUnhandledKeyEventListener(listener) }
    }
    return touches
}

/** Whether Android has the button, and what can be done when it doesn't. One stop for a screen reader, which says it again when the wait is over. */
@Composable
private fun ButtonState(taken: Boolean, request: ButtonRequest, onLink: () -> Unit) {
    val (title, why) = when {
        taken -> R.string.camera_button_ready to R.string.camera_button_ready_sub
        request.asking -> R.string.camera_button_asking to R.string.camera_button_asking_sub
        !CameraButton.canAsk -> R.string.camera_button_off to R.string.camera_button_by_hand_sub
        request.failed -> R.string.camera_button_failed to R.string.camera_button_by_hand_sub
        else -> R.string.camera_button_off to R.string.camera_button_off_sub
    }
    val off = !taken && !request.asking
    StatusBanner(
        if (off) Tone.WARN else Tone.INFO,
        if (taken) Indicator.DONE else if (off) Indicator.LINK_OFF else Indicator.SPINNER,
        stringResource(title),
        stringResource(why),
        if (off && CameraButton.canAsk) stringResource(if (request.failed) R.string.settings_setup_conn_retry else R.string.camera_button_link) else null,
        onLink,
        Modifier.saidAsOne().saidWhenChanged(),
    )
}

@Composable
private fun TouchTest(touches: Int) = SettingsCard(stringResource(R.string.camera_button_test)) {
    Text(
        if (touches == 0) stringResource(R.string.camera_button_none) else counted(R.plurals.camera_button_touches, touches),
        Modifier.saidWhenChanged(), style = Omb.text.rowTitle, color = if (touches == 0) Omb.colors.text else Omb.colors.primary,
    )
    BodyNote(stringResource(R.string.camera_button_test_how))
}

/** The phone's own camera app, for the button to have something to press. */
@Composable
private fun OpenCameraRow() {
    val context = LocalContext.current
    ListRow(
        title = stringResource(R.string.camera_button_open),
        subtitle = stringResource(R.string.camera_button_open_sub),
        onClick = { context.openSafely(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) },
        leading = { IconTile(R.drawable.ic_image, Omb.colors.mintContainer, Omb.colors.onMintContainer) },
        trailing = { Icon(painterResource(R.drawable.ic_open_in_new), null, Modifier.size(20.dp), tint = Omb.colors.textSecondary) },
    )
}

/** For an Android that doesn't let the app ask, or a button that didn't come. */
@Composable
private fun ByHand(onOpen: () -> Unit) = SettingsCard(stringResource(R.string.camera_button_by_hand)) {
    listOf(R.string.camera_button_step_gear, R.string.camera_button_step_on, R.string.camera_button_step_missing).forEachIndexed { i, step ->
        Row(Modifier.saidAsOne(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${i + 1}", style = Omb.text.rowTitle, color = Omb.colors.primary)
            Text(stringResource(step), Modifier.weight(1f), style = Omb.text.body, color = Omb.colors.text)
        }
    }
    BodyNote(stringResource(R.string.camera_button_keep_paired))
    PillButton(stringResource(R.string.camera_button_settings), onOpen, style = PillStyle.TONAL)
}

/** Where the band has its Camera, once it has told its list of apps. */
@Composable
private fun placeOnTheBand(features: FeaturesViewModel): String? {
    val menu = rememberBandSetting(SettingKind.APP_MENU, features).second?.let { raw -> remember(raw) { BandMenu.read(raw) } } ?: return null
    val camera = menu.items.firstOrNull { it.code == CameraButton.BAND_APP } ?: return null
    return when (menu.placeOf(camera)) {
        BandMenu.Place.MAIN -> stringResource(R.string.camera_button_where_main, camera.name)
        BandMenu.Place.RARELY_USED -> stringResource(R.string.camera_button_where_rare, camera.name, stringResource(R.string.bandsettings_layout_rare))
        BandMenu.Place.HIDDEN -> stringResource(R.string.camera_button_where_hidden, camera.name)
    }
}

/** The switch that another band may have for its camera button. A Band 10 has none and needs none. */
@Composable
private fun SettingOfTheBand(features: FeaturesViewModel, connected: Boolean) {
    val status by features.cameraRemote.status.collectAsStateWithLifecycle()
    val known = status as? CameraRemoteStatus.Known
    SwitchListRow(
        stringResource(R.string.camera_remote),
        when {
            !connected -> awayText(R.string.camera_remote_offline)
            status == CameraRemoteStatus.Silent -> stringResource(R.string.control_not_answered)
            known == null -> stringResource(R.string.camera_remote_reading)
            known.saving -> stringResource(R.string.camera_remote_saving)
            else -> stringResource(R.string.camera_remote_sub)
        },
        checked = known?.enabled == true,
        enabled = connected && known != null && !known.saving,
        icon = R.drawable.ic_image,
        iconContainer = Omb.colors.mintContainer,
        iconContent = Omb.colors.onMintContainer,
    ) { on -> features.cameraRemote.set(on) }
}

/** Android lets the app ask for the button only once the band is registered as the app's, which also has it wake the app near the band. */
@Composable
private fun registerSpec() = PermissionSpec(
    icon = R.drawable.ic_shield_check,
    eyebrow = stringResource(R.string.camera_button_perm_eyebrow),
    title = stringResource(R.string.camera_button_perm_title),
    body = stringResource(R.string.camera_button_perm_body),
    reasons = listOf(
        stringResource(R.string.camera_button_perm_also, stringResource(R.string.companion_title)),
        companionSubtitle(),
        stringResource(R.string.camera_button_perm_undo, stringResource(R.string.settings_connection_hub_title)),
    ),
    privacy = stringResource(R.string.settings_perm_companion_privacy),
    allowLabel = stringResource(R.string.band_grant_permission),
    laterLabel = stringResource(R.string.perm_not_now),
)
