package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.MAX_WEATHER_CITIES
import club.touchtech.openmemeband.features.WeatherPlace
import club.touchtech.openmemeband.features.WeatherSnapshot
import club.touchtech.openmemeband.features.citiesOnBand
import club.touchtech.openmemeband.features.hasCity
import club.touchtech.openmemeband.features.weatherFailed
import club.touchtech.openmemeband.features.weatherNow
import club.touchtech.openmemeband.protocol.features.WeatherLocation
import club.touchtech.openmemeband.ui.alerts.SearchField
import club.touchtech.openmemeband.ui.band.rememberNow
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.features.PlaceSearch
import club.touchtech.openmemeband.ui.lists.RowIconButton
import club.touchtech.openmemeband.ui.settings.bandConnected
import club.touchtech.openmemeband.ui.theme.Omb

/** What is known of each city's weather: the last that came, whether the last request was in vain, and the codes the band didn't keep. */
internal class CitiesWeather(val snapshots: Map<WeatherPlace, WeatherSnapshot>, val failedFor: Set<WeatherPlace>, val missing: Set<String>)

/** The cities beside the main one, as the wrist has them. One that is the main city too isn't there. */
private fun FeatureState.othersOnBand(): Map<WeatherPlace, WeatherLocation> = citiesOnBand().drop(1).associate { it.place to it.onBand }

/** What the wrist calls it. */
private fun WeatherPlace.called(onBand: WeatherLocation?): String = onBand?.name ?: name.substringBefore(',')

/** The cities beside the main one, in the order the wrist has them, each with its weather of now. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WeatherCitiesCard(
    s: FeatureState,
    weather: CitiesWeather,
    proven: Boolean,
    scroll: ReorderScroll,
    onOrder: (List<WeatherPlace>) -> Unit,
    onRemove: (WeatherPlace, name: String) -> Unit,
    onAdd: () -> Unit,
) {
    val c = Omb.colors
    // The order while a finger holds a city, until the settings have it.
    var cities by remember(s.weatherCities) { mutableStateOf(s.weatherCities) }
    val onBand = remember(s) { s.othersOnBand() }
    val room = MAX_WEATHER_CITIES - 1 - cities.size
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.Bottom) {
            SectionTitle(stringResource(R.string.weather_cities_title))
            if (!proven) TestingSeal()
        }
        Column(Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer)) {
            if (cities.isNotEmpty()) {
                val several = cities.size > 1
                ReorderColumn(
                    items = cities,
                    key = { it },
                    canDrag = { several },
                    move = { order, from, to -> order.toMutableList().apply { add(to, removeAt(from)) } },
                    onChange = { cities = it },
                    scroll = scroll,
                    shape = RectangleShape,
                    onEnd = onOrder,
                ) { place, r -> CityRow(s, place, onBand[place], weather, r.takeIf { several }, onRemove) }
                Box(Modifier.fillMaxWidth().height(1.dp).background(c.surface))
            }
            ListRow(
                title = stringResource(R.string.weather_cities_add),
                subtitle = when {
                    room == 0 -> stringResource(R.string.weather_cities_full, MAX_WEATHER_CITIES)
                    // It has already kept fewer than it should.
                    weather.missing.isNotEmpty() -> null
                    else -> pluralStringResource(R.plurals.weather_cities_room, room, room)
                },
                enabled = room > 0,
                onClick = onAdd,
                leading = { IconTile(R.drawable.ic_add) },
            )
        }
        if (cities.isNotEmpty() && !bandConnected()) Footnote(stringResource(R.string.weather_cities_later))
        Footnote(stringResource(R.string.weather_cities_note))
    }
}

/** One of the other cities. [onBand] is null while it is the main city too, and [r] while there is nothing to move it past. */
@Composable
private fun CityRow(
    s: FeatureState,
    place: WeatherPlace,
    onBand: WeatherLocation?,
    weather: CitiesWeather,
    r: ReorderRow?,
    onRemove: (WeatherPlace, name: String) -> Unit,
) {
    val name = place.called(onBand)
    val snap = s.weatherNow(weather.snapshots, rememberNow().toInstant(), place)?.takeIf { onBand != null }
    val today = snap?.daily?.firstOrNull()
    val lost = onBand?.code in weather.missing
    ListRow(
        title = name,
        subtitle = when {
            onBand == null -> stringResource(R.string.weather_cities_is_main)
            lost -> stringResource(R.string.weather_cities_not_kept)
            today != null -> stringResource(R.string.bandsettings_weather_range_only, s.shown(today.maxC), s.shown(today.minC))
            snap != null -> stringResource(R.string.bandsettings_weather_no_forecast)
            s.weatherFailed(weather.failedFor, place) -> stringResource(R.string.bandsettings_weather_failed)
            else -> stringResource(R.string.bandsettings_weather_waiting)
        },
        modifier = if (r != null) Modifier.moved(name, r) else Modifier,
        problem = lost,
        leading = { if (r != null) DragHandle(r) else IconTile(R.drawable.ic_public) },
        trailing = {
            if (snap != null) {
                val condition = snap.current.condition
                Icon(painterResource(conditionIcon(condition)), stringResource(conditionName(condition)), Modifier.size(22.dp), tint = Omb.colors.textSecondary)
                Text(stringResource(R.string.bandsettings_weather_temp, s.shown(snap.current.temperatureC)), style = Omb.text.figureS, color = Omb.colors.text)
            }
            RowIconButton(R.drawable.ic_close, stringResource(R.string.weather_cities_remove, name)) { onRemove(place, name) }
        },
    )
}

/** What Controle says of them: their names, or what is missing for there to be any. */
@Composable
internal fun otherCities(s: FeatureState): String = when {
    !s.weatherOn -> stringResource(R.string.band_weather_off)
    s.weatherPlace == null -> stringResource(R.string.bandsettings_weather_pick_place)
    s.weatherCities.isEmpty() -> stringResource(R.string.weather_cities_none)
    else -> s.othersOnBand().let { onBand -> s.weatherCities.joinToString { it.called(onBand[it]) } }
}

/** Finds a city to put beside the main one. */
@Composable
internal fun AddCitySheet(viewModel: FeaturesViewModel, s: FeatureState, onAdd: (WeatherPlace) -> Unit, onDismiss: () -> Unit) {
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.weather_cities_add), style = Omb.text.sheetTitle, color = Omb.colors.text)
        CitySearch(viewModel, listed = s::hasCity) { place ->
            onAdd(place)
            onDismiss()
        }
    }
}

/** A city by its name. Only what is typed goes to Open-Meteo's geocoder. One that is [listed] is ticked, and can't be picked again. */
@Composable
internal fun CitySearch(viewModel: FeaturesViewModel, listed: (WeatherPlace) -> Boolean = { false }, onPick: (WeatherPlace) -> Unit) {
    val search by viewModel.search.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val c = Omb.colors
    val find = {
        // What is found comes up where the keyboard is.
        focus.clearFocus()
        viewModel.searchPlaces(query)
    }
    val button: @Composable (Modifier) -> Unit = { m ->
        PillButton(stringResource(R.string.feat_weather_search_button), onClick = find, m, large = true, enabled = query.isNotBlank())
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) { SearchField(query, { query = it }, placeholder = stringResource(R.string.bandsettings_place_search), onSearch = find) }
        if (!largeText) button(Modifier)
    }
    if (largeText) button(Modifier.fillMaxWidth())
    val spoken = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    when (val r = search) {
        PlaceSearch.Idle -> Unit
        PlaceSearch.Searching -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = c.primary) }
        PlaceSearch.Error -> Text(stringResource(R.string.feat_weather_search_failed), spoken, style = Omb.text.rowSub, color = c.error)
        is PlaceSearch.Results -> if (r.places.isEmpty()) {
            Text(stringResource(R.string.feat_weather_no_results), spoken, style = Omb.text.rowSub, color = c.textSecondary)
        } else {
            RowGroup {
                r.places.forEach { place ->
                    row {
                        val there = listed(place)
                        ListRow(
                            title = place.name,
                            subtitle = if (there) stringResource(R.string.weather_cities_listed) else null,
                            enabled = !there,
                            onClick = { onPick(place) },
                            trailing = if (there) ({ Icon(painterResource(R.drawable.ic_check_circle), null, Modifier.size(22.dp), tint = c.textSecondary) }) else null,
                        )
                    }
                }
            }
        }
    }
}
