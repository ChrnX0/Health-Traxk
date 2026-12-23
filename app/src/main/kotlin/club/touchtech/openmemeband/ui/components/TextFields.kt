package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow

/**
 * Tells our own keystrokes, coming back late through a hoisted value, from a change made elsewhere.
 * While someone types fast, the value still on its way back may be older than what the field shows.
 */
internal class HoistedText(initial: String) {
    /** The text both sides have, as far as this side knows. */
    private var shown = initial

    /** What was reported and hasn't come back yet, oldest first. */
    private val sent = ArrayDeque<String>()

    /** The field now has [text]. True when that has to be reported. */
    fun typed(text: String): Boolean {
        if (text == shown) return false
        shown = text
        sent.addLast(text)
        if (sent.size > MAX_SENT) sent.removeFirst()
        return true
    }

    /** The hoisted value is now [value]. True when the field has to be changed to it. */
    fun arrived(value: String): Boolean {
        val echo = sent.indexOf(value)
        if (echo >= 0) {
            // Values in between may never come: a flow only delivers the newest.
            repeat(echo + 1) { sent.removeFirst() }
            return false
        }
        if (value == shown) return false
        sent.clear()
        shown = value
        return true
    }

    private companion object {
        const val MAX_SENT = 256
    }
}

/**
 * A [TextFieldState] for a field whose text is hoisted as a plain [value]: typing reports through
 * [onValueChange], and a [value] changed from outside (cleared, reloaded, reformatted) replaces
 * what the field shows. Not saved across recreation; the caller's [value] is the saved copy.
 */
@Composable
fun rememberHoistedTextFieldState(value: String, onValueChange: (String) -> Unit): TextFieldState {
    val state = remember { TextFieldState(value) }
    val hoisted = remember { HoistedText(value) }
    val change by rememberUpdatedState(onValueChange)
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { text -> if (hoisted.typed(text)) change(text) }
    }
    LaunchedEffect(value) {
        if (hoisted.arrived(value)) state.setTextAndPlaceCursorAtEnd(value)
    }
    return state
}

/** Cuts what goes past [max] characters as it is typed or pasted, so a field never shows text that won't be kept. */
@Stable
data class KeepFirst(private val max: Int) : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        if (length > max) replace(max, length, "")
    }
}
