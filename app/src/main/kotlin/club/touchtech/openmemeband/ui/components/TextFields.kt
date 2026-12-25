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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.Hyphens
import club.touchtech.openmemeband.protocol.features.clip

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

/**
 * For a name or a note in a field that shows it whole, over as many lines as it takes: whoever reads it after finds no line breaks in it. Those of a
 * pasted text become spaces, and the Enter key of a real keyboard does nothing, as in a field of one line.
 */
@Stable
internal object NoLineBreaks : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val typed = List(changes.changeCount, changes::getRange)
        if (typed.singleOrNull()?.let { asCharSequence().substring(it.min, it.max) } == "\n") return revertAllChanges()
        for (range in typed.asReversed()) for (i in range.max - 1 downTo range.min) when (charAt(i)) {
            '\n' -> replace(i, i + 1, " ")
            '\r' -> replace(i, i + 1, "")
        }
    }
}

/** For what has no spaces, such as an email or a code: a keyboard leaves one after the word it completes, and a paste may bring a whole line. */
@Stable
internal object NoSpaces : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        for (i in length - 1 downTo 0) if (charAt(i).isWhitespace()) replace(i, i + 1, "")
    }
}

/** For a number of up to [max] characters: its digits, and with [decimal] the mark of its decimals. */
@Stable
internal data class NumbersOnly(private val max: Int, private val decimal: Boolean = false) : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        for (i in length - 1 downTo 0) charAt(i).let { if (!it.isDigit() && !(decimal && (it == ',' || it == '.'))) replace(i, i + 1, "") }
        if (length > max) replace(max, length, "")
    }
}

/** This style for a field to type in: a hyphen of ours at the end of a line would look typed. */
internal fun TextStyle.typed(): TextStyle = copy(hyphens = Hyphens.None)

/** Cuts what goes past [max] characters as it is typed or pasted, so a field never shows text that won't be kept, nor half an emoji. */
@Stable
data class KeepFirst(private val max: Int) : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        if (length > max) replace(asCharSequence().toString().clip(max).length, length, "")
    }
}
