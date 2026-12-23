package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Widget
import club.touchtech.openmemeband.protocol.features.WidgetKey
import club.touchtech.openmemeband.protocol.features.WidgetScreen
import club.touchtech.openmemeband.protocol.features.WidgetScreens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class WidgetsStatus { IDLE, READING, SAVING, NO_ANSWER, NOT_OFFERED, NOT_SAVED, REFUSED }

/** The band's widget screens; [catalogue] is every widget it can show (empty when it didn't say). */
data class WidgetsOnBand(val now: WidgetScreens, val catalogue: List<Widget>, val changed: Boolean) {
    /** The name the band gives [widget], here or in the catalogue. */
    fun nameOf(widget: Widget): String? = widget.name
        ?: catalogue.firstOrNull { it.key.copy(size = 0) == widget.key.copy(size = 0) && it.name != null }?.name
}

/**
 * Reads the band's widget screens when their screen opens, and writes only what the user changes:
 * the order, a removed screen, or one widget swapped for another of the same size. Each change is
 * checked by reading the list again. The list as first read on this connection is kept, so the
 * user can go back to it. See docs/protocol/spec-widgets.md.
 */
class WidgetsFeed(
    private val connection: BandLink,
    private val scope: CoroutineScope,
    /** Told how each change ended. */
    private val onEnd: (SettingOutcome) -> Unit = {},
) {
    private val _widgets = MutableStateFlow<WidgetsOnBand?>(null)
    val widgets: StateFlow<WidgetsOnBand?> = _widgets.asStateFlow()

    private val _status = MutableStateFlow(WidgetsStatus.IDLE)
    val status: StateFlow<WidgetsStatus> = _status.asStateFlow()

    private val answers = MutableSharedFlow<Incoming>(extraBufferCapacity = 4)
    private var original: List<WidgetScreen>? = null
    private var catalogue: List<Widget> = emptyList()
    private var job: Job? = null

    /** The band turned down the change being saved. */
    @Volatile private var refused = false

    fun refresh() {
        if (job?.isActive == true || !connection.isReady) return
        job = scope.launch {
            _status.value = WidgetsStatus.READING
            val list = readList()
            val screens = list?.screens
            if (screens != null) {
                if (catalogue.isEmpty()) {
                    // One at a time: the band drops the second of two System requests sent together.
                    delay(SPACING_MS)
                    catalogue = ask<Incoming.WidgetCatalogue>(WidgetScreens.requestCatalogue(), "read widget catalogue")?.widgets.orEmpty()
                    show(screens)
                }
                _status.value = WidgetsStatus.IDLE
                return@launch
            }
            // Ask once for the newer kind too; an answer ends up in the connection log.
            delay(SPACING_MS)
            connection.send(WidgetScreens.requestV3(), "read widgets (newer command)")
            _status.value = if (list == null) WidgetsStatus.NO_ANSWER else WidgetsStatus.NOT_OFFERED
        }
    }

    /** Puts the screens in the order of [order]; screens left out are removed. */
    fun arrange(order: List<WidgetScreen>): Boolean = change(order.map { it.content }) { it.writeAll(order) }

    /** Shows [by] in place of the widget at [index] of [screen]. */
    fun replace(screen: WidgetScreen, index: Int, by: Widget): Boolean {
        val shown = _widgets.value?.now?.screens ?: return false
        val expected = shown.map { s ->
            if (s.sequence != screen.sequence) s.content else s.layout to s.widgets.mapIndexed { i, w -> if (i == index) by.key else w.key }
        }
        return change(expected) { it.writeReplaced(screen, index, by) }
    }

    /** Back to the screens as they were when first read on this connection. */
    fun restore(): Boolean = original?.let(::arrange) ?: false

    private fun change(expected: List<Pair<Int, List<WidgetKey>>>, command: (WidgetScreens) -> ByteArray): Boolean {
        val shown = _widgets.value?.now ?: return false
        if (!connection.isReady) return false
        if (job?.isActive == true) return true // one change at a time; the screen shows it's busy
        job = scope.launch {
            _status.value = WidgetsStatus.SAVING
            // Never write over a change made on the band since the list was shown.
            val now = readList()?.screens
            val bytes = now?.takeIf { it.places() == shown.places() }?.let { runCatching { command(it) }.getOrNull() }
            if (bytes == null) {
                _status.value = WidgetsStatus.NOT_SAVED
                return@launch
            }
            delay(SPACING_MS)
            refused = false
            connection.send(bytes, "write widgets")
            delay(SPACING_MS)
            val kept = readList()?.screens?.contents() == expected
            if (!kept) LogBook.w("Widget change not kept by the band")
            _status.value = when {
                kept -> WidgetsStatus.IDLE
                refused -> WidgetsStatus.REFUSED
                else -> WidgetsStatus.NOT_SAVED
            }
            onEnd(if (kept) SettingOutcome.CONFIRMED else if (refused) SettingOutcome.REFUSED else SettingOutcome.KEPT_OTHER)
        }
        return true
    }

    private suspend fun readList(): Incoming.WidgetList? =
        ask<Incoming.WidgetList>(WidgetScreens.request(), "read widgets")?.also { it.screens?.let(::show) }

    private fun show(screens: WidgetScreens) {
        val first = original ?: screens.screens.also { original = it }
        _widgets.value = WidgetsOnBand(screens, catalogue, changed = first.map { it.content } != screens.contents())
    }

    private fun WidgetScreens.contents() = screens.map { it.content }

    private fun WidgetScreens.places() = screens.map { it.sequence to it.content }

    private suspend inline fun <reified T : Incoming> ask(command: ByteArray, label: String): T? = withTimeoutOrNull(READ_TIMEOUT_MS) {
        answers.onSubscription { connection.send(command, label) }.first { it is T } as T
    }

    fun onBand(event: Incoming) {
        if (event is Incoming.Ack) {
            if (event.type == TYPE_SYSTEM && event.subtype == SUB_SET && (event.status ?: 0) != 0) refused = true
            return
        }
        answers.tryEmit(event)
    }

    fun onDisconnected() {
        job?.cancel()
        original = null
        catalogue = emptyList()
        _widgets.value = null
        _status.value = WidgetsStatus.IDLE
    }

    fun report(): List<String> {
        val w = _widgets.value ?: return listOf("Widgets: not read; status ${_status.value.name.lowercase()}")
        return listOf("Widgets: ${w.now.contents()}; allowed ${w.now.allowed}; catalogue ${w.catalogue.size}; status ${_status.value.name.lowercase()}")
    }

    private companion object {
        const val READ_TIMEOUT_MS = 5_000L
        const val SPACING_MS = 600L
        const val TYPE_SYSTEM = 2
        const val SUB_SET = 52
    }
}
