package club.touchtech.openmemeband.ui.bandsettings

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.NotificationForwarder
import club.touchtech.openmemeband.features.PhoneLocation
import club.touchtech.openmemeband.features.WeatherPlace
import club.touchtech.openmemeband.features.WeatherSnapshot
import club.touchtech.openmemeband.features.weatherFailed
import club.touchtech.openmemeband.features.weatherNow
import club.touchtech.openmemeband.protocol.features.Weather
import club.touchtech.openmemeband.ui.alerts.CardSwitch
import club.touchtech.openmemeband.ui.alerts.Chevron
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.alerts.Perm
import club.touchtech.openmemeband.ui.alerts.PermissionSheets
import club.touchtech.openmemeband.ui.alerts.openAppInfo
import club.touchtech.openmemeband.ui.alerts.rememberPermissionFlow
import club.touchtech.openmemeband.ui.alerts.rememberResumeTick
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.rememberNow
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PermissionSpec
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.ReadWhileOpen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.switched
import club.touchtech.openmemeband.ui.control.momentText
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.roundToInt

/** How often the open page looks whether its weather is still that of now. */
private const val WEATHER_CHECK_MS = 60_000L
private const val CITIES = "cities"

/** Weather sent to the band (place, units) and the band's music controls. */
@Composable
fun WeatherMusicScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val music: NowPlayingViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val snapshots by viewModel.weather.collectAsStateWithLifecycle()
    val failedFor by viewModel.weatherFailedFor.collectAsStateWithLifecycle()
    val now by music.now.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navigator = nav
    val perms = rememberPermissionFlow()
    val resume = rememberResumeTick()
    val hasAccess = remember(resume) { NotificationForwarder.hasAccess(context) }
    var placeSheet by rememberSaveable { mutableStateOf(false) }
    val missing by viewModel.weatherMissing.collectAsStateWithLifecycle()
    val records by viewModel.settingRecords.collectAsStateWithLifecycle()
    var addSheet by rememberSaveable { mutableStateOf(false) }
    PermissionSheets(perms)

    // "Use my location" / "Current location": coarse location, asked through our sheet first.
    val places: WeatherPlaceViewModel = viewModel()
    val locate by places.state.collectAsStateWithLifecycle()
    var locationSheet by rememberSaveable { mutableStateOf(false) }
    var pendingFollow by rememberSaveable { mutableStateOf(false) }
    // Following also wants "Allow all the time", so it keeps up while the app is closed.
    var backgroundSheet by rememberSaveable { mutableStateOf(false) }
    val backgroundPrompt = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        places.locate(true)
        placeSheet = true
    }
    val locationPrompt = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && pendingFollow && !PhoneLocation.allowedInBackground(context)) {
            backgroundSheet = true
        } else {
            // Allowed: find the place. Refused: the place sheet says so and offers App info.
            places.locate(pendingFollow)
            placeSheet = true
        }
    }
    val onLocate = { follow: Boolean ->
        pendingFollow = follow
        when {
            !PhoneLocation.allowed(context) -> {
                placeSheet = false
                locationSheet = true
            }
            follow && !PhoneLocation.allowedInBackground(context) -> {
                placeSheet = false
                backgroundSheet = true
            }
            else -> places.locate(follow)
        }
    }
    CollectBandMessages(places.messages)
    LaunchedEffect(Unit) { places.refreshFollowed() }
    // A city just chosen has no weather yet, and with the band away nothing else would ask for it.
    key(s.weatherPlace, s.weatherCities) {
        ReadWhileOpen(s.weatherOn && s.weatherPlace != null, everyMillis = WEATHER_CHECK_MS) { places.keepFresh() }
    }
    LaunchedEffect(locate) {
        if (locate == Locate.DONE) {
            placeSheet = false
            places.reset()
            viewModel.clearSearch()
        }
    }

    val watch = hasAccess && s.musicOn
    DisposableEffect(watch) {
        if (watch) music.start()
        onDispose { music.stop() }
    }

    val list = rememberLazyListState()
    val reorder = rememberReorderScroll(list, CITIES)
    PushedScreen(stringResource(R.string.bandsettings_weather_title), onBack = { navigator.back() }, state = list) {
        item { WeatherHero(s, snapshots, s.weatherFailed(failedFor)) }
        item {
            RowGroup {
                row {
                    SwitchListRow(
                        stringResource(R.string.bandsettings_weather_on),
                        stringResource(R.string.bandsettings_weather_on_sub),
                        checked = s.weatherOn,
                        icon = R.drawable.ic_sunny,
                        iconContainer = Omb.colors.sunContainer,
                        iconContent = Omb.colors.onSunContainer,
                    ) { on -> viewModel.update { it.copy(weatherOn = on) } }
                }
                row {
                    val place = s.weatherPlace
                    val snap = snapshots[place]
                    val name = place?.let { if (s.weatherFollow) stringResource(R.string.bandsettings_place_following, it.name) else it.name }
                    ListRow(
                        title = stringResource(if (s.weatherCities.isEmpty()) R.string.bandsettings_weather_place else R.string.weather_cities_main),
                        subtitle = when {
                            locate == Locate.LOCATING -> stringResource(R.string.bandsettings_place_locating)
                            name == null && s.weatherFollow -> stringResource(R.string.bandsettings_place_following_wait)
                            name == null -> stringResource(R.string.feat_weather_no_place)
                            // With no internet since, the last one may be of another day.
                            snap != null -> stringResource(R.string.bandsettings_weather_place_sub, name, momentText(snap.fetchedAt.toEpochMilli()))
                            else -> name
                        },
                        onClick = { placeSheet = true },
                        leading = { IconTile(R.drawable.ic_public, Omb.colors.primaryContainer, Omb.colors.onPrimaryContainer) },
                        trailing = { Chevron() },
                    )
                }
                row {
                    SwitchListRow(
                        stringResource(R.string.bandsettings_weather_f),
                        stringResource(
                            when {
                                // The unit goes to the band with the weather, never on its own.
                                !s.weatherOn || s.weatherPlace == null -> R.string.bandsettings_weather_f_later
                                s.fahrenheit -> R.string.bandsettings_weather_f_on
                                else -> R.string.bandsettings_weather_f_off
                            },
                        ),
                        checked = s.fahrenheit,
                        icon = R.drawable.ic_thermostat,
                        iconContainer = Omb.colors.mintContainer,
                        iconContent = Omb.colors.onMintContainer,
                    ) { on -> viewModel.update { it.copy(fahrenheit = on) } }
                }
            }
        }
        if (s.weatherOn && s.weatherPlace != null) {
            item(key = CITIES) {
                Box(reorder.itemModifier) {
                    WeatherCitiesCard(
                        s,
                        CitiesWeather(snapshots, failedFor, missing),
                        proven = BandListKeys.CITIES in records.proven,
                        scroll = reorder,
                        onOrder = places::putInOrder,
                        onRemove = places::remove,
                        onAdd = { addSheet = true },
                    )
                }
            }
        }
        item {
            // Beside the button, the note would be a few words wide.
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.onPage(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(painterResource(R.drawable.ic_shield), null, Modifier.padding(top = 1.dp).size(16.dp), tint = Omb.colors.textSecondary)
                    Text(
                        stringResource(R.string.bandsettings_weather_privacy_short),
                        style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight, lineHeight = 17.sp),
                        color = Omb.colors.textSecondary,
                    )
                }
                PillButton(
                    stringResource(R.string.bandsettings_weather_send),
                    onClick = viewModel::sendWeatherNow,
                    modifier = Modifier.heightIn(min = 40.dp),
                    style = PillStyle.OUTLINED,
                    enabled = s.weatherOn && s.weatherPlace != null,
                    icon = R.drawable.ic_send,
                    content = Omb.colors.primary,
                )
            }
        }
        item {
            MusicCard(
                on = s.musicOn,
                hasAccess = hasAccess,
                now = now,
                onSwitch = { on -> viewModel.update { it.copy(musicOn = on) } },
                onAccess = { perms.ask(Perm.NOTIFICATION_ACCESS) },
                onPrevious = music::previous,
                onPlayPause = music::playPause,
                onNext = music::next,
            )
        }
    }

    if (placeSheet) {
        PlaceSheet(viewModel, s, locate, onLocate = onLocate, onPick = places::setMain, onAppInfo = { context.openAppInfo() }) {
            placeSheet = false
            places.reset()
            viewModel.clearSearch()
        }
    }
    if (addSheet) {
        AddCitySheet(viewModel, s, onAdd = places::add) {
            addSheet = false
            viewModel.clearSearch()
        }
    }
    if (locationSheet) {
        PermissionSheet(
            spec = locationPermissionSpec(),
            onAllow = {
                locationSheet = false
                locationPrompt.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
            },
            onDismiss = {
                // Back to the picker, where a city can still be searched.
                locationSheet = false
                placeSheet = true
            },
        )
    }
    if (backgroundSheet) {
        PermissionSheet(
            spec = backgroundPermissionSpec(),
            onAllow = {
                backgroundSheet = false
                backgroundPrompt.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            },
            onDismiss = {
                // Follows while the app is open only.
                backgroundSheet = false
                places.locate(true)
                placeSheet = true
            },
        )
    }
}

/** Asked after approximate location when following: Android's "Allow all the time". */
@Composable
private fun backgroundPermissionSpec() = PermissionSpec(
    icon = R.drawable.ic_gps_fixed,
    eyebrow = stringResource(R.string.bandsettings_perm_loc_eyebrow),
    title = stringResource(R.string.bandsettings_perm_bg_title),
    body = stringResource(R.string.bandsettings_perm_bg_body),
    reasons = listOf(stringResource(R.string.bandsettings_perm_bg_why1), stringResource(R.string.bandsettings_perm_bg_why2)),
    privacy = stringResource(R.string.bandsettings_perm_loc_privacy),
    allowLabel = stringResource(R.string.bandsettings_perm_bg_allow),
    laterLabel = stringResource(R.string.perm_not_now),
)

/** The location sheet, worded for weather; same layout as the workout GPS one. */
@Composable
private fun locationPermissionSpec() = PermissionSpec(
    icon = R.drawable.ic_shield_check,
    eyebrow = stringResource(R.string.bandsettings_perm_loc_eyebrow),
    title = stringResource(R.string.bandsettings_perm_loc_title),
    body = stringResource(R.string.bandsettings_perm_loc_body),
    reasons = listOf(stringResource(R.string.bandsettings_perm_loc_why1), stringResource(R.string.bandsettings_perm_loc_why2)),
    privacy = stringResource(R.string.bandsettings_perm_loc_privacy),
    allowLabel = stringResource(R.string.alerts_allow),
    laterLabel = stringResource(R.string.perm_not_now),
)

internal fun FeatureState.shown(celsius: Int): Int = if (fahrenheit) (celsius * 9 / 5.0 + 32).roundToInt() else celsius

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeatherHero(s: FeatureState, snapshots: Map<WeatherPlace, WeatherSnapshot>, failed: Boolean) {
    val c = Omb.colors
    val snap = s.weatherNow(snapshots, rememberNow().toInstant())
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.primary).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = if (snap == null) Alignment.CenterVertically else Alignment.Top) {
            Column(Modifier.weight(1f).saidAsOne()) {
                val place = s.weatherPlace
                if (place != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (s.weatherFollow) Icon(painterResource(R.drawable.ic_gps_fixed), stringResource(R.string.bandsettings_place_follow), Modifier.size(14.dp), tint = c.onPrimary)
                    Text(
                        if (snap == null) place.name else stringResource(R.string.bandsettings_weather_place_now, place.name),
                        style = Omb.text.chip,
                        color = c.onPrimary,
                    )
                }
                if (snap == null) {
                    // Without a forecast there is no figure: why stands in its place.
                    WholeText(
                        stringResource(
                            when {
                                !s.weatherOn -> R.string.band_weather_off
                                place == null -> R.string.bandsettings_weather_pick_place
                                else -> R.string.bandsettings_weather_waiting
                            },
                        ),
                        Omb.text.hero, c.onPrimary,
                    )
                } else {
                    Text(
                        stringResource(R.string.bandsettings_weather_temp, s.shown(snap.current.temperatureC)),
                        style = Omb.text.figureHero.copy(fontSize = 64.sp, lineHeight = 64.sp, letterSpacing = (-0.025).em),
                        color = c.onPrimary,
                    )
                    val today = snap.daily.firstOrNull()
                    val humidity = snap.current.humidityPercent
                    Text(
                        when {
                            today != null && humidity != null -> stringResource(R.string.bandsettings_weather_range, s.shown(today.maxC), s.shown(today.minC), humidity)
                            today != null -> stringResource(R.string.bandsettings_weather_range_only, s.shown(today.maxC), s.shown(today.minC))
                            humidity != null -> stringResource(R.string.bandsettings_weather_humidity, humidity)
                            else -> stringResource(R.string.bandsettings_weather_no_forecast)
                        },
                        style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight),
                        color = c.onPrimary,
                    )
                }
            }
            val condition = snap?.current?.condition
            Icon(painterResource(conditionIcon(condition)), condition?.let { stringResource(conditionName(it)) }, Modifier.size(56.dp), tint = c.sunContainer)
        }
        val aqi = snap?.current?.aqi
        if (snap != null || failed) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (aqi != null) {
                    HeroChip(stringResource(R.string.bandsettings_weather_aqi, aqi, stringResource(aqiName(aqi))), c.sunContainer, c.onSunContainer, bold = true)
                }
                if (failed) HeroChip(stringResource(R.string.bandsettings_weather_failed), c.roseContainer, c.onRoseContainer, bold = true)
            }
        }
    }
}

@Composable
private fun HeroChip(text: String, container: Color, content: Color, bold: Boolean = false) {
    Box(Modifier.heightIn(min = 30.dp).clip(OmbShapes.label).background(container).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(text, style = Omb.text.rowSub.copy(fontWeight = if (bold) Omb.text.rowTitle.fontWeight else Omb.text.meta.fontWeight), color = content)
    }
}

/** The band's condition codes (from WMO) grouped into a few glyphs. */
internal fun conditionIcon(condition: Int?): Int = when (condition) {
    null -> R.drawable.ic_cloud
    0 -> R.drawable.ic_sunny
    4, 5, 6 -> R.drawable.ic_bolt
    in 13..17 -> R.drawable.ic_ac_unit
    3, in 7..12, 19 -> R.drawable.ic_water_drop
    else -> R.drawable.ic_cloud
}

/** What [conditionIcon] draws, for who can't see it. */
@StringRes
internal fun conditionName(condition: Int): Int = when (conditionIcon(condition)) {
    R.drawable.ic_sunny -> R.string.weather_sky_clear
    R.drawable.ic_bolt -> R.string.weather_sky_thunder
    R.drawable.ic_ac_unit -> R.string.weather_sky_snow
    R.drawable.ic_water_drop -> R.string.weather_sky_rain
    else -> if (condition == FOG) R.string.weather_sky_fog else R.string.weather_sky_clouds
}

private const val FOG = 18

@Composable
private fun MusicCard(
    on: Boolean,
    hasAccess: Boolean,
    now: NowPlayingUi?,
    onSwitch: (Boolean) -> Unit,
    onAccess: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.roseContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().switched(on).clickable { onSwitch(!on) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.bandsettings_music_title), style = Omb.text.cardTitle.copy(fontSize = 17.sp), color = c.onRoseContainer)
                Text(stringResource(R.string.bandsettings_music_sub), style = Omb.text.rowSub, color = c.onRoseContainer)
            }
            CardSwitch(null, on, onSwitch, on = c.onRoseContainer, off = c.roseContainer)
        }
        if (on) {
            Box(Modifier.fillMaxWidth().clip(OmbShapes.inner).background(c.surface)) {
                when {
                    !hasAccess -> HintRow(stringResource(R.string.bandsettings_music_needs_access), stringResource(R.string.alerts_allow), onAccess)
                    now == null -> Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ArtDisc()
                        Text(stringResource(R.string.bandsettings_music_nothing), style = Omb.text.rowSub, color = c.textSecondary)
                    }
                    else -> NowPlaying(now, onPrevious, onPlayPause, onNext)
                }
            }
        }
    }
}

@Composable
private fun ArtDisc() {
    val c = Omb.colors
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(c.onRoseContainer), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_music_note), null, Modifier.size(24.dp), tint = c.roseContainer)
    }
}

/** The song and its artist on the whole line, with the buttons under them: beside the three, a title had a third of it. */
@Composable
private fun NowPlaying(now: NowPlayingUi, onPrevious: () -> Unit, onPlayPause: () -> Unit, onNext: () -> Unit) {
    val c = Omb.colors
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ArtDisc()
            Column(Modifier.weight(1f)) {
                Text(now.title.ifBlank { stringResource(R.string.bandsettings_music_unknown_title) }, style = Omb.text.rowTitle, color = c.text)
                Text(
                    stringResource(
                        R.string.bandsettings_music_now,
                        now.artist,
                        stringResource(if (now.playing) R.string.bandsettings_music_playing else R.string.bandsettings_music_paused),
                        now.volumePercent,
                    ).removePrefix("\u00A0· "),
                    style = Omb.text.rowSub,
                    color = c.textSecondary,
                )
            }
        }
        Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            MediaButton(R.drawable.ic_skip_previous, stringResource(R.string.bandsettings_music_previous), onPrevious)
            MediaButton(
                if (now.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                stringResource(if (now.playing) R.string.bandsettings_music_pause else R.string.bandsettings_music_play),
                onPlayPause,
                ground = c.onRoseContainer,
                tint = c.roseContainer,
            )
            MediaButton(R.drawable.ic_skip_next, stringResource(R.string.bandsettings_music_next), onNext)
        }
    }
}

@Composable
private fun MediaButton(icon: Int, description: String, onClick: () -> Unit, ground: Color = Color.Transparent, tint: Color = Omb.colors.text) {
    Box(Modifier.size(48.dp).clip(CircleShape).background(ground).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), description, Modifier.size(24.dp), tint = tint)
    }
}

/**
 * The main city of the band's weather: where the phone is (following it, or saved once), one of the others or a searched one.
 * The phone's own Geocoder names a location.
 */
@Composable
private fun PlaceSheet(
    viewModel: FeaturesViewModel,
    s: FeatureState,
    locate: Locate,
    onLocate: (follow: Boolean) -> Unit,
    onPick: (WeatherPlace) -> Unit,
    onAppInfo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Omb.colors
    val busy = locate == Locate.LOCATING
    val pick = { place: WeatherPlace ->
        onPick(place)
        onDismiss()
    }
    OmbSheet(onDismiss) {
        // As the row that opens it.
        Text(stringResource(if (s.weatherCities.isEmpty()) R.string.bandsettings_place_sheet_title else R.string.weather_cities_main), style = Omb.text.sheetTitle, color = c.text)
        RowGroup {
            row {
                ListRow(
                    title = stringResource(R.string.bandsettings_place_follow),
                    subtitle = stringResource(
                        if (s.weatherFollow && !PhoneLocation.allowedInBackground(LocalContext.current)) R.string.bandsettings_place_follow_open_only
                        else R.string.bandsettings_place_follow_sub,
                    ),
                    enabled = !busy,
                    onClick = { onLocate(true) },
                    leading = { IconTile(R.drawable.ic_gps_fixed) },
                    trailing = if (s.weatherFollow) ({ InUse() }) else null,
                )
            }
            row {
                ListRow(
                    title = stringResource(R.string.bandsettings_place_here),
                    subtitle = stringResource(R.string.bandsettings_place_here_sub),
                    enabled = !busy,
                    onClick = { onLocate(false) },
                    leading = { IconTile(R.drawable.ic_navigation) },
                )
            }
            val fixed = s.weatherPlace
            if (!s.weatherFollow && fixed != null) {
                row {
                    ListRow(
                        title = fixed.name,
                        subtitle = stringResource(R.string.bandsettings_place_fixed_sub),
                        leading = { IconTile(R.drawable.ic_public) },
                        trailing = { InUse() },
                    )
                }
            }
            s.weatherCities.forEach { city ->
                row {
                    ListRow(
                        title = city.name,
                        subtitle = stringResource(R.string.weather_cities_yours),
                        enabled = !busy,
                        onClick = { pick(city) },
                        leading = { IconTile(R.drawable.ic_public) },
                    )
                }
            }
        }
        when (locate) {
            Locate.LOCATING -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), color = c.primary, strokeWidth = 2.dp)
                Text(stringResource(R.string.bandsettings_place_locating), style = Omb.text.rowSub, color = c.textSecondary)
            }
            Locate.NO_FIX -> Text(stringResource(R.string.bandsettings_place_no_fix), style = Omb.text.rowSub, color = c.error)
            Locate.NO_PERMISSION -> Box(Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer)) {
                HintRow(stringResource(R.string.bandsettings_place_blocked), stringResource(R.string.alerts_perm_app_info), onAppInfo)
            }
            Locate.IDLE, Locate.DONE -> Unit
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.ic_shield), null, Modifier.padding(top = 1.dp).size(14.dp), tint = c.textSecondary)
            Text(stringResource(R.string.bandsettings_place_location_note), style = Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight), color = c.textSecondary)
        }
        SectionTitle(stringResource(R.string.bandsettings_place_or_search))
        CitySearch(viewModel, onPick = pick)
    }
}

/** The tick on the place in use. */
@Composable
private fun InUse() {
    Icon(painterResource(R.drawable.ic_check_circle), stringResource(R.string.bandsettings_place_active), Modifier.size(22.dp), tint = Omb.colors.primary)
}

/** The air quality bands of the US index, as [Weather.aqiLabel] cuts them, in the app's language. */
@StringRes
internal fun aqiName(aqi: Int): Int = when {
    aqi <= 50 -> R.string.aqi_good
    aqi <= 100 -> R.string.aqi_moderate
    aqi <= 150 -> R.string.aqi_sensitive
    aqi <= 200 -> R.string.aqi_unhealthy
    aqi <= 300 -> R.string.aqi_very
    else -> R.string.aqi_hazardous
}
