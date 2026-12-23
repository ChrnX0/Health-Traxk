package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.protocol.features.BandWidget
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.WidgetList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Everything the band can show among its widgets. Which of them it does show, and in what order, is a setting like the
 * others: `SettingKind.WIDGETS`. See docs/protocol/spec-widgets.md.
 */
class WidgetsFeed(private val connection: BandLink, private val scope: CoroutineScope) {
    private val _offered = MutableStateFlow<List<BandWidget>?>(null)

    /** In the band's order, by app. Null until it has said, on this connection or an earlier one. */
    val offered: StateFlow<List<BandWidget>?> = _offered.asStateFlow()

    private val _noAnswer = MutableStateFlow(false)

    /** It was asked and said nothing, or said no. */
    val noAnswer: StateFlow<Boolean> = _noAnswer.asStateFlow()

    private var waiting: Job? = null

    /** It came on this connection. Only another language or another program of the band would change it. */
    private var known = false

    /** Asks for the list, for the screen that shows it. It is long, so it isn't read at every login. */
    fun read() {
        if (known || waiting?.isActive == true) return
        if (!connection.send(WidgetList.requestCatalogue(), "read widget catalogue")) return
        _noAnswer.value = false
        waiting = scope.launch {
            delay(READ_TIMEOUT_MS)
            _noAnswer.value = true
        }
    }

    fun onBand(event: Incoming) {
        when {
            event is Incoming.WidgetCatalogue -> {
                waiting?.cancel()
                known = true
                _noAnswer.value = false
                _offered.value = event.widgets
            }
            event is Incoming.Ack && event.type == TYPE_SYSTEM && event.subtype == SUB_CATALOGUE -> {
                waiting?.cancel()
                _noAnswer.value = true
            }
        }
    }

    fun onDisconnected() {
        waiting?.cancel()
        known = false
        _noAnswer.value = false
    }

    fun report(): List<String> = listOf("Widgets the band can show: ${_offered.value?.size ?: "not read"}${if (_noAnswer.value) "; no answer" else ""}")

    private companion object {
        const val READ_TIMEOUT_MS = 5_000L
        const val TYPE_SYSTEM = 2
        const val SUB_CATALOGUE = 85
    }
}
