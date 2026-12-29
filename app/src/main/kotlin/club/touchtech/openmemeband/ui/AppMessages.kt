package club.touchtech.openmemeband.ui

import android.content.Context
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.SensitiveLock
import club.touchtech.openmemeband.data.isNoRoom
import club.touchtech.openmemeband.ui.band.BandMessage
import club.touchtech.openmemeband.ui.components.OmbSnackbar
import club.touchtech.openmemeband.ui.today.openStorage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * The app's short messages (the designs' snackbar). They are of no page: the band takes its time to answer and a file to be written, and by
 * then the person may have left the page that asked, or turned the phone.
 */
class AppMessages : ViewModel() {
    /** For who draws them: the app's frame, or the sheet that is in front of it. */
    internal val host = SnackbarHostState()

    private val _pages = mutableStateListOf<Flow<BandMessage>>()

    /** What the pages opened so far have to say, now and after they are left. */
    internal val pages: List<Flow<BandMessage>> get() = _pages

    internal fun follow(page: Flow<BandMessage>) {
        if (page !in _pages) _pages += page
    }

    /** The last one that was on screen. With the app in the background the one in turn waits, and nobody has read it. */
    internal var drawn: SnackbarData? = null

    /** Shows [text] once the ones before it had their time. [action] is the button beside it, and [onAction] what it does. */
    fun show(
        text: String,
        action: String? = null,
        duration: SnackbarDuration = if (text.length > READ_IN_4_S) SnackbarDuration.Long else SnackbarDuration.Short,
        onAction: () -> Unit = {},
    ) {
        viewModelScope.launch {
            if (host.showSnackbar(text, action, duration = duration) == SnackbarResult.ActionPerformed) onAction()
        }
    }

    /** Shows what a page has to say, at once: waiting its turn, an "Undo" would come seconds after what it undoes. One already up stays its time. */
    internal fun show(message: BandMessage, resources: Resources) {
        val args = message.args.toTypedArray()
        val said = if (message.quantity != null) resources.getQuantityString(message.text, message.quantity, *args) else resources.getString(message.text, *args)
        // Read on another page, "the band refused the change" wouldn't tell which one.
        val text = message.about?.let { resources.getString(R.string.control_value, resources.getString(it), said.replaceFirstChar(Char::lowercase)) } ?: said
        host.currentSnackbarData?.takeIf { it === drawn && it.visuals.actionLabel == null }?.dismiss()
        val action = message.action?.let(resources::getString)
        if (message.long) show(text, action, SnackbarDuration.Long) { message.onAction?.invoke() } else show(text, action) { message.onAction?.invoke() }
    }

    private companion object {
        /** About how many letters are read in the time of a short message. */
        const val READ_IN_4_S = 60
    }
}

/** [text], with the way to make some room on the phone. */
internal fun Context.noRoom(text: Int, args: List<Any> = emptyList(), quantity: Int? = null) =
    BandMessage(text, args, action = R.string.unsaved_free, quantity = quantity, long = true, onAction = applicationContext::openStorage)

/** What to say of [error]: for lack of room [noRoom], and for anything else [usual]. */
internal fun Context.failed(error: Throwable, @StringRes usual: Int, @StringRes noRoom: Int = R.string.no_room_to_export): BandMessage =
    if (error.isNoRoom()) noRoom(noRoom) else BandMessage(usual)

/**
 * Draws the [messages], one at a time. While nobody can see the app nothing is drawn, and the one in turn waits: Compose goes on all the same, and
 * its time would run out.
 */
@Composable
internal fun MessagesHost(messages: AppMessages, modifier: Modifier = Modifier) {
    if (!appIsSeen()) return
    SnackbarHost(messages.host, modifier) { message ->
        LaunchedEffect(message) { messages.drawn = message }
        OmbSnackbar(message)
    }
}

/** Whether someone can be looking at the app: not in the background, nor behind its lock. */
@Composable
internal fun appIsSeen(): Boolean {
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val locked by SensitiveLock.locked.collectAsStateWithLifecycle()
    return state.isAtLeast(Lifecycle.State.STARTED) && !locked
}
