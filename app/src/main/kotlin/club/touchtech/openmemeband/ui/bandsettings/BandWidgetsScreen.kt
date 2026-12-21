package club.touchtech.openmemeband.ui.bandsettings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import club.touchtech.openmemeband.features.WidgetsOnBand
import club.touchtech.openmemeband.features.WidgetsStatus
import club.touchtech.openmemeband.protocol.features.Widget
import club.touchtech.openmemeband.protocol.features.WidgetScreen
import club.touchtech.openmemeband.ui.alerts.StateCard
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb

/** A widget the user tapped: the one at [index] of [screen]. */
private class Choosing(val screen: WidgetScreen, val index: Int)

/** The band's widget screens: move or remove a screen, swap a widget for another of its size. */
@Composable
fun BandWidgetsScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val setup: SetupViewModel = viewModel()
    val feed = viewModel.widgets
    val widgets by feed.widgets.collectAsStateWithLifecycle()
    val status by feed.status.collectAsStateWithLifecycle()
    val link by LocalContext.current.bandManager.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val navigator = nav
    var choosing by remember { mutableStateOf<Choosing?>(null) }
    LaunchedEffect(connected) { if (connected) feed.refresh() }

    PushedScreen(stringResource(R.string.widgets_title), onBack = { navigator.back() }, subtitle = stringResource(R.string.stored_on_band)) {
        val w = widgets
        if (w == null) {
            item {
                StateCard {
                    when {
                        !connected -> BandStateRow(
                            BandState.CONNECT_FIRST,
                            stringResource(R.string.alerts_state_connect),
                            stringResource(R.string.alerts_state_connect_sub),
                            stringResource(R.string.conn_connect),
                        ) { setup.connect() }
                        status == WidgetsStatus.NOT_OFFERED -> BandStateRow(
                            BandState.NOT_OFFERED,
                            stringResource(R.string.alerts_state_not_offered),
                            stringResource(R.string.widgets_not_offered_sub),
                            null,
                        ) {}
                        status == WidgetsStatus.NO_ANSWER -> BandStateRow(
                            BandState.DIDNT_ANSWER,
                            stringResource(R.string.alerts_state_no_answer),
                            stringResource(R.string.widgets_no_answer_sub),
                            stringResource(R.string.set_try_again),
                        ) { feed.refresh() }
                        else -> BandStateRow(BandState.LOADING, stringResource(R.string.alerts_state_reading), stringResource(R.string.alerts_state_reading_sub), null) {}
                    }
                }
            }
        } else {
            val idle = status != WidgetsStatus.SAVING && status != WidgetsStatus.READING
            item { Footnote(stringResource(R.string.widgets_intro)) }
            if (status == WidgetsStatus.SAVING || status == WidgetsStatus.NOT_SAVED) {
                item {
                    Text(
                        stringResource(if (status == WidgetsStatus.SAVING) R.string.vib_saving else R.string.vib_not_saved),
                        style = Omb.text.rowSub,
                        color = Omb.colors.textSecondary,
                    )
                }
            }
            val screens = w.now.screens
            screens.forEachIndexed { i, screen ->
                item {
                    ScreenCard(
                        number = i + 1,
                        screen = screen,
                        widgets = w,
                        enabled = idle,
                        onUp = if (i > 0 && w.now.allows(screens.size)) ({ feed.arrange(screens.moved(i, i - 1)) }) else null,
                        onDown = if (i < screens.lastIndex && w.now.allows(screens.size)) ({ feed.arrange(screens.moved(i, i + 1)) }) else null,
                        onRemove = if (w.now.allows(screens.size - 1)) ({ feed.arrange(screens - screen) }) else null,
                        onChoose = { choosing = Choosing(screen, it) },
                    )
                }
            }
            if (w.changed) {
                item {
                    PillButton(stringResource(R.string.widgets_restore), { feed.restore() }, style = PillStyle.OUTLINED, enabled = idle)
                }
            }
        }
    }

    val c = choosing
    val w = widgets
    if (c != null && w != null) {
        val current = c.screen.widgets[c.index]
        OmbSheet({ choosing = null }) {
            Text(stringResource(R.string.widgets_choose), style = Omb.text.sheetTitle, color = Omb.colors.text)
            RowGroup {
                w.catalogue.filter { it.key.size == current.key.size }.forEach { widget ->
                    row {
                        ListRow(
                            title = widgetName(widget, w),
                            subtitle = if (widget.key == current.key) stringResource(R.string.vib_in_use) else null,
                            onClick = {
                                if (widget.key != current.key) feed.replace(c.screen, c.index, widget)
                                choosing = null
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun <T> List<T>.moved(from: Int, to: Int): List<T> = toMutableList().apply { add(to, removeAt(from)) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScreenCard(
    number: Int,
    screen: WidgetScreen,
    widgets: WidgetsOnBand,
    enabled: Boolean,
    onUp: (() -> Unit)?,
    onDown: (() -> Unit)?,
    onRemove: (() -> Unit)?,
    onChoose: (Int) -> Unit,
) {
    RowGroup {
        row { SectionTitle(stringResource(R.string.widgets_screen, number), Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) }
        screen.widgets.forEachIndexed { i, widget ->
            row {
                val others = widgets.catalogue.any { it.key.size == widget.key.size && it.key != widget.key }
                ListRow(title = widgetName(widget, widgets), enabled = enabled, onClick = if (others) ({ onChoose(i) }) else null)
            }
        }
        if (onUp != null || onDown != null || onRemove != null) {
            row {
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (onUp != null) PillButton(stringResource(R.string.widgets_up), onUp, style = PillStyle.TONAL, enabled = enabled)
                    if (onDown != null) PillButton(stringResource(R.string.widgets_down), onDown, style = PillStyle.TONAL, enabled = enabled)
                    if (onRemove != null) PillButton(stringResource(R.string.widgets_remove), onRemove, style = PillStyle.TEXT, enabled = enabled)
                }
            }
        }
    }
}

@Composable
private fun widgetName(widget: Widget, widgets: WidgetsOnBand): String =
    widgets.nameOf(widget) ?: stringResource(R.string.widgets_unnamed, widget.key.function, widget.key.subtype)
