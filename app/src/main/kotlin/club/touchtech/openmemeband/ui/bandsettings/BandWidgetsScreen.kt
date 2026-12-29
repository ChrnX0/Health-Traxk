package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.protocol.features.BandWidget
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.WidgetList
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NamedList
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.switched
import club.touchtech.openmemeband.ui.control.widgetName
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BandSettingCard
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.delay

/**
 * The widgets beside the band's watch face: which of those it has are on it, and in what order. Dragging rows and the
 * switches change a draft; Save sends the whole list once, Undo drops the draft.
 */
@Composable
fun BandWidgetsScreen() {
    val features: FeaturesViewModel = viewModel()
    val navigator = nav
    val link by LocalContext.current.bandManager.link.collectAsStateWithLifecycle()
    val values by features.bandSettings.collectAsStateWithLifecycle()
    val offered by features.widgets.offered.collectAsStateWithLifecycle()
    val noAnswer by features.widgets.noAnswer.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val listState = rememberLazyListState()

    // Read again on opening, so a save never writes back what was changed on the wrist since login. The two reads go
    // with the same gap between them as those at login.
    LaunchedEffect(connected) {
        if (!connected) return@LaunchedEffect
        features.retrySetting(SettingKind.WIDGETS)
        delay(READ_SPACING_MS)
        features.widgets.read()
    }

    val raw = lastSent(values[SettingKind.WIDGETS].takeIf { connected })
    val key = raw?.contentHashCode()
    val list = remember(key) { raw?.let(WidgetList::read) }
    val start = remember(key) { list?.widgets?.map { it.id } }
    var draft by rememberSaveable(key) { mutableStateOf(start) }
    val dirty = draft != start
    // The band's catalogue comes first: it has the whole name and the app. One the band shows and doesn't list there is kept too.
    val known = remember(offered, list) { (offered.orEmpty() + list?.widgets.orEmpty()).distinctBy { it.id }.associateBy { it.id } }

    // How it went is said by [FeaturesViewModel] once the band answers.
    fun save() {
        val shown = draft?.map { known[it] ?: BandWidget(it, null) } ?: return
        if (raw != null && list != null) features.writeSettings(listOf(SettingKind.WIDGETS to list.applyTo(raw, shown)))
    }

    PushedScreen(
        stringResource(R.string.widgets_title),
        onBack = { navigator.back() },
        actions = {
            if (dirty) {
                PillButton(stringResource(R.string.bandsettings_layout_undo), { draft = start }, style = PillStyle.TEXT)
                PillButton(stringResource(R.string.bandsettings_layout_save), { save() }, enabled = connected)
            }
        },
        state = listState,
    ) {
        item { Footnote(stringResource(if (dirty) R.string.bandsettings_layout_unsaved else R.string.widgets_intro)) }
        item(key = WIDGETS) {
            val reorder = rememberReorderScroll(listState, WIDGETS)
            Box(reorder.itemModifier) {
                BandSettingCard(null, SettingKind.WIDGETS, features) {
                    val shown = draft
                    if (list != null && shown != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            // Reads the draft at call time: a drag can move several rows before the next frame.
                            Shown(list, shown, known, reorder, onOff = { id -> draft = draft?.minus(id) }) { draft = it }
                            Others(list, shown, known, onOn = { id -> draft = draft?.plus(id) })
                            when {
                                offered != null -> Unit
                                noAnswer -> BandStateRow(
                                    BandState.DIDNT_ANSWER,
                                    stringResource(R.string.settings_state_no_answer),
                                    stringResource(R.string.widgets_no_others),
                                    stringResource(R.string.set_try_again),
                                ) { features.widgets.read() }
                                else -> BandStateRow(BandState.LOADING, stringResource(R.string.set_reading), null, null) {}
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val READ_SPACING_MS = 400L
private const val WIDGETS = "widgets"

/** The app a widget is from, unless the widget is called the same. */
private fun BandWidget.from(): String? = app.takeIf { it != name }

@Composable
private fun Shown(
    list: WidgetList, shown: List<Int>, known: Map<Int, BandWidget>, reorder: ReorderScroll, onOff: (Int) -> Unit, onOrder: (List<Int>) -> Unit,
) = NamedList(stringResource(R.string.bandsettings_layout_shown, shown.size, list.max)) {
    if (shown.isEmpty()) BodyNote(stringResource(R.string.bandsettings_layout_none))
    else ReorderColumn(
        items = shown,
        key = { it },
        canDrag = { true },
        move = { order, from, to -> order.toMutableList().apply { add(to, removeAt(from)) } },
        onChange = onOrder,
        scroll = reorder,
        container = Omb.colors.surface,
        divider = Omb.colors.surfaceContainer,
        shape = OmbShapes.inner,
    ) { id, r ->
        val widget = known[id] ?: BandWidget(id, null)
        val name = widgetName(widget)
        val canGo = shown.size > list.min
        ListRow(
            title = name,
            subtitle = widget.from(),
            modifier = Modifier.switched(true, canGo) { onOff(id) }.moved(name, r),
            leading = { DragHandle(r) },
            trailing = { OmbSwitch(null, true, { onOff(id) }, enabled = canGo) },
        )
    }
}

@Composable
private fun Others(list: WidgetList, shown: List<Int>, known: Map<Int, BandWidget>, onOn: (Int) -> Unit) {
    val rest = known.values.filter { it.id !in shown }
    val full = shown.size >= list.max
    NamedList(stringResource(R.string.bandsettings_layout_not_shown)) {
        if (full) BodyNote(stringResource(R.string.widgets_full, list.max))
        if (rest.isNotEmpty()) RowGroup(container = Omb.colors.surface, divider = Omb.colors.surfaceContainer, shape = OmbShapes.inner) {
            rest.forEach { widget ->
                row { SwitchListRow(widgetName(widget), widget.from(), checked = false, enabled = !full) { onOn(widget.id) } }
            }
        }
    }
}
