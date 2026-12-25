package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.City
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.ReadWhileOpen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.asksFor
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.rememberHoistedTextFieldState
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.ZoneId
import java.time.ZonedDateTime

/** How many search results the Add city sheet lists at once. */
private const val MAX_RESULTS = 40

@Composable
fun WorldClocksScreen(vm: WorldClocksViewModel = viewModel(), setup: SetupViewModel = viewModel()) {
    val navigator = nav
    val codes by vm.codes.collectAsStateWithLifecycle()
    val cities by vm.cities.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val setupState by setup.state.collectAsStateWithLifecycle()
    val refused by vm.readRefused.collectAsStateWithLifecycle()
    val (phase, retry) = rememberListPhase(link, setupState.isReady, codes != null, refused)
    val connect = rememberConnectAction(setup)
    var adding by rememberSaveable { mutableStateOf(false) }
    val now = rememberNow(15_000L)
    val byCode = remember(cities) { cities.associateBy { it.code } }
    CollectBandMessages(vm.messages)
    ReadWhileOpen(phase == ListPhase.READY) { vm.readAgain() }

    val current = codes
    val full = current != null && current.size >= vm.max

    Box(Modifier.fillMaxSize()) {
        PushedScreen(
            title = stringResource(R.string.wc_title),
            onBack = { navigator.back() },
            actions = { if (current != null) CapacityChip(stringResource(R.string.band_capacity, current.size, vm.max)) },
        ) {
            item(key = "home") { HomeClock(now) }
            if (phase != ListPhase.READY || current == null) {
                item {
                    ListStateCard(stringResource(R.string.wc_title), phase, onConnect = connect) {
                        vm.refresh()
                        retry()
                    }
                }
            } else {
                if (current.isEmpty()) {
                    item { Footnote(stringResource(R.string.wc_none)) }
                } else {
                    item(key = "clocks") {
                        RowGroup {
                            current.forEach { code ->
                                row { ClockRow(code, byCode[code], now) { vm.remove(code) } }
                            }
                        }
                    }
                }
                if (current.size >= vm.max) item { Footnote(stringResource(R.string.band_full, vm.max), Modifier.padding(top = 4.dp)) }
                item { Spacer(Modifier.height(72.dp)) }
            }
        }
        if (phase == ListPhase.READY) {
            ExtendedFab(
                stringResource(R.string.wc_add),
                R.drawable.ic_add,
                onClick = { if (full) vm.full() else if (cities.isNotEmpty()) adding = true },
                modifier = Modifier.align(Alignment.BottomEnd),
                dimmed = full || cities.isEmpty(),
            )
        }
    }

    if (adding) {
        AddCitySheet(
            cities = cities,
            taken = codes.orEmpty(),
            onAdd = {
                vm.add(it)
                adding = false
            },
            onDismiss = { adding = false },
        )
    }
}

/** The phone's own time on a primary card: "Here · Bengaluru", the time and the UTC offset. */
@Composable
private fun HomeClock(now: ZonedDateTime) {
    val c = Omb.colors
    val zone = ZoneId.systemDefault()
    val clock = clockText(now.hour, now.minute, is24Hour(), locale())
    TextWithSide(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(36.dp))
            .background(c.primary)
            .saidAsOne()
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 22.dp),
        beside = Alignment.Bottom,
        side = {
            Box(
                Modifier.heightIn(min = 28.dp).clip(OmbShapes.label).background(c.onPrimary.copy(alpha = 0.18f)).padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(utcOffsetLabel(zone), style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = c.onPrimary)
            }
        },
    ) {
        Column {
            Text(stringResource(R.string.band_here, zoneCity(zone, locale())), style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = c.onPrimary)
            // The hour and its AM or PM ask for the room of both, as one word.
            Row(Modifier.width(IntrinsicSize.Max), verticalAlignment = Alignment.Bottom) {
                Text(clock.time, style = BandType.homeTime, color = c.onPrimary)
                if (clock.amPm != null) Text(" " + clock.amPm, style = Omb.text.figureM, color = c.onPrimary, modifier = Modifier.padding(bottom = 8.dp))
            }
        }
    }
}

@Composable
private fun ClockRow(code: String, city: City?, now: ZonedDateTime, onRemove: () -> Unit) {
    val c = Omb.colors
    val home = ZoneId.systemDefault()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val time = @Composable {
            if (city != null) {
                val t = now.withZoneSameInstant(city.zone)
                val clock = clockText(t.hour, t.minute, is24Hour(), locale())
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(clock.time, style = Omb.text.figureL.copy(fontSize = 30.sp), color = c.text)
                    if (clock.amPm != null) Text(" " + clock.amPm, style = Omb.text.meta, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
        }
        TextWithSide(Modifier.weight(1f).saidAsOne(), gap = 8.dp, side = time) {
            Column {
                Text(city?.name ?: code, style = Omb.text.rowTitle, color = c.text)
                if (city != null) {
                    val diff = zoneDifference(city.zone, home)
                    val sub = utcOffsetLabel(city.zone) + "\u00A0· " + when {
                        diff == null -> stringResource(R.string.band_same_time)
                        diff.second -> stringResource(R.string.band_ahead, diff.first)
                        else -> stringResource(R.string.band_behind, diff.first)
                    }
                    Text(sub, style = Omb.text.rowSub, color = c.textSecondary)
                }
            }
        }
        val remove = stringResource(R.string.wc_remove)
        Box(
            Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onRemove).semantics { contentDescription = remove },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_close), null, Modifier.size(22.dp), tint = c.text)
        }
    }
}

// ------------------------------------------------------------------ Add a city

/** Cities called [query] in the phone's language, in English or by their time zone; those starting with it first. */
internal fun findCities(cities: List<City>, query: String): List<City> {
    val q = searchKey(query.trim())
    if (q.isEmpty()) return cities.sortedBy { searchKey(it.name) }
    return cities.filter { q in searchKey(it.name) || q in searchKey(it.english) || q in searchKey(it.zone.id.replace('_', ' ')) }
        .sortedWith(compareBy({ !searchKey(it.name).startsWith(q) }, { searchKey(it.name) }))
}

@Composable
private fun AddCitySheet(cities: List<City>, taken: List<String>, onAdd: (City) -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(query, cities) { findCities(cities, query) }
    val shown = matches.filter { it.code !in taken }.take(MAX_RESULTS)
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.band_add_city_title), style = BandType.sheetTitle, color = c.text)
        SearchField(query) { query = it }
        if (shown.isEmpty()) {
            // The one city that matches may be left out because it's already on the band.
            val have = matches.firstOrNull()
            Footnote(if (have != null) stringResource(R.string.band_city_have, have.name) else stringResource(R.string.band_no_city))
        } else {
            RowGroup {
                shown.forEach { city -> row { CityRow(city) { onAdd(city) } } }
            }
        }
    }
}

@Composable
private fun SearchField(value: String, onValue: (String) -> Unit) {
    val c = Omb.colors
    val label = stringResource(R.string.band_search_city)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(CircleShape).background(c.surfaceContainer).padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(R.drawable.ic_search), null, Modifier.size(24.dp), tint = c.text)
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(label, Modifier.forTheEye(), style = Omb.text.body.copy(fontSize = 17.sp), color = c.textSecondary)
            BasicTextField(
                state = rememberHoistedTextFieldState(value, onValue),
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = Omb.text.body.copy(fontSize = 17.sp, fontWeight = Omb.text.rowTitle.fontWeight, color = c.text),
                cursorBrush = SolidColor(c.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().asksFor(label),
            )
        }
        if (value.isNotEmpty()) {
            val clear = stringResource(R.string.band_clear)
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { onValue("") }.semantics { contentDescription = clear },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_close), null, Modifier.size(22.dp), tint = c.text)
            }
        }
    }
}

@Composable
private fun CityRow(city: City, onAdd: () -> Unit) {
    val c = Omb.colors
    val add = stringResource(R.string.band_add_named, city.name)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = add, onClick = onAdd)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(city.name, style = Omb.text.rowTitle, color = c.text)
            Text(utcOffsetLabel(city.zone) + "\u00A0· " + city.zone.id, style = Omb.text.rowSub.copy(hyphens = Hyphens.None), color = c.textSecondary)
        }
        Box(Modifier.size(36.dp).clip(CircleShape).background(c.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_add), null, Modifier.size(20.dp), tint = c.onPrimaryContainer)
        }
    }
}
