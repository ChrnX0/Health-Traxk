package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.then
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.rules.NotificationRules
import club.touchtech.openmemeband.ui.theme.Omb

/** What a keyboard does for a name or a note. */
private val NOTE = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done)

/** For what is shown as dots: nothing of it is learned nor corrected. */
private val SECRET = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done)

/**
 * What one types in, on a page, a sheet or a card: its name small over what it holds, in a box with an outline, which is thicker and of the app's colour while it
 * has the keyboard. A finger anywhere on the box brings it. The field grows with what is typed, or the end of a long name would be out of sight. [hint] stands
 * under it, and [error] in its place while something is wrong.
 */
@Composable
fun OmbField(
    label: String,
    state: TextFieldState,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String? = null,
    hint: String? = null,
    error: String? = null,
    change: InputTransformation? = NoLineBreaks,
    keyboard: KeyboardOptions = NOTE,
    onKeyboardAction: KeyboardActionHandler? = null,
    lines: TextFieldLineLimits = TextFieldLineLimits.Default,
    /** A name or a number is written as in a row of a list. What takes some lines is easier to read in [OmbType.body]. */
    style: TextStyle = Omb.text.rowTitle,
    shownAs: OutputTransformation? = null,
    /** What the phone may fill in by itself. */
    filled: ContentType? = null,
    leading: (@Composable () -> Unit)? = null,
    end: (@Composable () -> Unit)? = null,
) = Noted(modifier, hint, error) {
    val touched = remember { MutableInteractionSource() }
    val written = style.asTyped(enabled)
    BasicTextField(
        state, Modifier.asks(label, error, filled), enabled, inputTransformation = change, textStyle = written, keyboardOptions = keyboard,
        onKeyboardAction = onKeyboardAction, lineLimits = lines, interactionSource = touched, cursorBrush = SolidColor(Omb.colors.primary), outputTransformation = shownAs,
        decorator = { typed ->
            FieldBox(label, touched, Modifier, enabled, error != null, leading, end) {
                if (placeholder != null && state.text.isEmpty()) Text(placeholder, style = written.copy(fontWeight = Omb.text.body.fontWeight), color = Omb.colors.textSecondary)
                typed()
            }
        },
    )
}

/** An [OmbField] whose owner keeps the text by itself, up to [max] characters of it. With [breaks] it may have line breaks of its own. */
@Composable
fun OmbField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String? = null,
    hint: String? = null,
    error: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    max: Int = Int.MAX_VALUE,
    breaks: Boolean = false,
    lines: TextFieldLineLimits = TextFieldLineLimits.Default,
    style: TextStyle = if (breaks) Omb.text.body else Omb.text.rowTitle,
    leading: (@Composable () -> Unit)? = null,
) = OmbField(
    label, rememberHoistedTextFieldState(value, onValue), modifier, enabled, placeholder, hint, error,
    change = remember(max, breaks) { if (breaks) KeepFirst(max) else NoLineBreaks.then(KeepFirst(max)) },
    keyboard = KeyboardOptions(
        // An address, a code and a word written to confirm something are no words of a dictionary.
        capitalization, autoCorrectEnabled = keyboardType == KeyboardType.Text && capitalization in setOf(KeyboardCapitalization.Sentences, KeyboardCapitalization.Words),
        keyboardType, imeAction = if (breaks) ImeAction.Default else ImeAction.Done,
    ),
    lines = lines, style = style, leading = leading,
)

/** An [OmbField] for a number of up to [max] characters, with [decimal] also for the mark of its decimals. */
@Composable
fun NumberField(
    label: String, value: String, onValue: (String) -> Unit, modifier: Modifier = Modifier, max: Int, decimal: Boolean = false, hint: String? = null, error: String? = null,
) = OmbField(
    label, rememberHoistedTextFieldState(value, onValue), modifier, hint = hint, error = error, change = remember(max, decimal) { NumbersOnly(max, decimal) },
    keyboard = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number, imeAction = ImeAction.Done), lines = TextFieldLineLimits.SingleLine,
)

/**
 * An [OmbField] for a password, a PIN or a key: dots, until its eye is tapped. Its owner keeps [state] out of what Android writes to disk. What was not typed now is
 * not [showable]: whoever holds the phone could read a key that was saved in it.
 */
@Composable
fun SecretField(
    label: String,
    state: TextFieldState,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    hint: String? = null,
    error: String? = null,
    showable: Boolean = true,
    change: InputTransformation? = null,
    keyboard: KeyboardOptions = SECRET,
    onKeyboardAction: KeyboardActionHandler? = null,
    filled: ContentType? = null,
) = Noted(modifier, hint, error) {
    val touched = remember { MutableInteractionSource() }
    // Dots again once the phone turns.
    var open by remember { mutableStateOf(false) }
    BasicSecureTextField(
        state, Modifier.asks(label, error, filled), enabled, inputTransformation = change, textStyle = Omb.text.rowTitle.asTyped(enabled), keyboardOptions = keyboard,
        onKeyboardAction = onKeyboardAction, interactionSource = touched, cursorBrush = SolidColor(Omb.colors.primary),
        textObfuscationMode = if (open && showable) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        decorator = { typed -> FieldBox(label, touched, Modifier, enabled, error != null, end = if (showable) ({ Eye(label, open) { open = !open } }) else null) { typed() } },
    )
}

/** Shows [what] a field hides, or hides it. Its drawing says how it is now. */
@Composable
fun Eye(what: String, open: Boolean, onClick: () -> Unit) =
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(
            painterResource(if (open) R.drawable.ic_visibility else R.drawable.ic_visibility_off), stringResource(if (open) R.string.field_hide else R.string.field_show, what),
            Modifier.size(20.dp), tint = Omb.colors.textSecondary,
        )
    }

/** Looks something up among many: a pill, with what it asks for in the place of what is typed. */
@Composable
fun SearchField(value: String, onValue: (String) -> Unit, label: String = stringResource(R.string.alerts_picker_search), onSearch: (() -> Unit)? = null) {
    val c = Omb.colors
    val state = rememberHoistedTextFieldState(value, onValue)
    val style = Omb.text.body.copy(fontSize = 16.sp, lineHeight = 22.sp, color = c.text)
    val touched = remember { MutableInteractionSource() }
    val clear = stringResource(R.string.band_clear)
    BasicTextField(
        state, Modifier.fillMaxWidth().asksFor(label), textStyle = style, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = onSearch?.let { search -> KeyboardActionHandler { search() } }, lineLimits = TextFieldLineLimits.SingleLine, interactionSource = touched,
        cursorBrush = SolidColor(c.primary),
        decorator = { typed ->
            Row(
                Modifier.heightIn(min = 56.dp).fieldGround(CircleShape, touched, enabled = true, wrong = false).padding(start = 16.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(painterResource(R.drawable.ic_search), null, Modifier.size(22.dp), tint = c.textSecondary)
                Box(Modifier.weight(1f)) {
                    if (state.text.isEmpty()) Text(label, Modifier.forTheEye(), style = style, color = c.textSecondary)
                    typed()
                }
                if (state.text.isNotEmpty()) {
                    Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { onValue("") }.semantics { contentDescription = clear }, contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_close), null, Modifier.size(22.dp), tint = c.textSecondary)
                    }
                }
            }
        },
    )
}

/** Words as chips that can be taken out, then a field in the same box: a comma or Done turns what's typed into chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WordsField(
    label: String,
    words: List<String>,
    onAdd: (List<String>) -> Unit,
    onRemove: (String) -> Unit,
    placeholder: String = stringResource(R.string.alerts_rules_add_word),
) {
    val c = Omb.colors
    val text = rememberTextFieldState()
    val add by rememberUpdatedState(onAdd)
    fun commit(raw: String) {
        val found = NotificationRules.words(raw)
        // "promo" and "PROMO" match the same notifications.
        val new = found.filter { w -> words.none { it.equals(w, ignoreCase = true) } }.distinctBy { it.lowercase() }
        if (new.isNotEmpty()) add(new)
    }

    /** Turns what's typed into chips and empties the field. */
    fun commitTyped() {
        val typed = text.text.toString()
        text.clearText()
        if (typed.isNotBlank()) commit(typed)
    }
    // A comma or a pasted line break ends a word.
    LaunchedEffect(text) {
        snapshotFlow { text.text.toString() }.collect { if (it.contains(',') || it.contains('\n')) commitTyped() }
    }
    // Leaving the screen with a word still typed keeps it, as if Done was pressed.
    DisposableEffect(text) { onDispose { text.text.toString().let { if (it.isNotBlank()) commit(it) } } }

    val touched = remember { MutableInteractionSource() }
    val focus = remember { FocusRequester() }
    // The words stand in the box before the field, and a finger beside them brings the keyboard too.
    FieldBox(label, touched, Modifier.fillMaxWidth().pointerInput(Unit) { detectTapGestures { focus.requestFocus() } }, named = true) {
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            words.forEach { word ->
                val remove = stringResource(R.string.alerts_rules_remove_word, word)
                Row(
                    Modifier
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.primaryContainer)
                        .clickable(role = Role.Button, onClickLabel = remove) { onRemove(word) }
                        .padding(start = 12.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // The mark to take it out keeps its place beside a word of several lines.
                    Text(word, Modifier.weight(1f, fill = false), style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight), color = c.onPrimaryContainer)
                    Icon(
                        painterResource(R.drawable.ic_close),
                        remove,
                        Modifier.size(20.dp).padding(3.dp),
                        tint = c.onPrimaryContainer,
                    )
                }
            }
            BasicTextField(
                state = text,
                textStyle = Omb.text.chip.copy(fontWeight = Omb.text.rowSub.fontWeight, color = c.text).typed(),
                cursorBrush = SolidColor(c.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = { commitTyped() },
                interactionSource = touched,
                modifier = Modifier
                    .widthIn(min = 160.dp)
                    .padding(vertical = 6.dp)
                    // The page has two of them, and both ask for words.
                    .asksFor("$label, $placeholder")
                    .focusRequester(focus)
                    .onFocusChanged { if (!it.isFocused) commitTyped() },
                decorator = { inner ->
                    Box {
                        if (text.text.isEmpty()) {
                            Text(placeholder, Modifier.forTheEye(), style = Omb.text.chip.copy(fontWeight = Omb.text.rowSub.fontWeight), color = c.textSecondary)
                        }
                        inner()
                    }
                },
            )
        }
    }
}

/**
 * The box around what is typed, which belongs to the field: outside of it, its name and its margins would take no finger. The field tells its name by itself, but
 * what else stands in the box needs it [named] too.
 */
@Composable
internal fun FieldBox(
    label: String, touched: MutableInteractionSource, modifier: Modifier = Modifier, enabled: Boolean = true, wrong: Boolean = false,
    leading: (@Composable () -> Unit)? = null, end: (@Composable () -> Unit)? = null, named: Boolean = false, typed: @Composable () -> Unit,
) {
    val c = Omb.colors
    val focused by touched.collectIsFocusedAsState()
    Row(
        modifier.heightIn(min = 60.dp).fieldGround(OmbShapes.group, touched, enabled, wrong).padding(start = 16.dp, end = if (end == null) 16.dp else 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, if (named) Modifier else Modifier.forTheEye(), style = FieldName, color = (if (wrong) c.error else if (focused) c.primary else c.textSecondary).copy(alpha = if (enabled) 1f else 0.5f))
            // Enlarged, what comes before would leave the text a few letters to a line.
            if (largeText) leading?.invoke()
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (leading != null && !largeText) Box(Modifier.alignByBaseline()) { leading() }
                Box(Modifier.weight(1f).alignByBaseline()) { typed() }
            }
        }
        end?.invoke()
    }
}

/** How the name of a field is written, for whoever has to know how wide it is. */
internal val FieldName: TextStyle
    @Composable get() = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight)

@Composable
private fun Modifier.fieldGround(shape: Shape, touched: MutableInteractionSource, enabled: Boolean, wrong: Boolean): Modifier {
    val c = Omb.colors
    val focused by touched.collectIsFocusedAsState()
    val line = if (wrong) c.error else if (focused) c.primary else c.textSecondary.copy(alpha = if (enabled) 0.4f else 0.2f)
    return background(c.surfaceContainer, shape).border(if (wrong || focused) 2.dp else 1.dp, line, shape)
}

@Composable
private fun TextStyle.asTyped(enabled: Boolean): TextStyle = copy(fontSize = 16.sp, color = Omb.colors.text.copy(alpha = if (enabled) 1f else 0.5f)).typed()

/** [error] is told with the field itself, so the line under it isn't told again. */
private fun Modifier.asks(label: String, error: String?, filled: ContentType?): Modifier = fillMaxWidth().asksFor(label).semantics {
    if (error != null) error(error)
    if (filled != null) contentType = filled
}

/** What is said of a field stands under it, on the line of its own words. */
@Composable
private fun Noted(modifier: Modifier, hint: String?, error: String?, field: @Composable () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        field()
        if (error != null) WholeText(error, Omb.text.meta, Omb.colors.error, Modifier.padding(horizontal = 16.dp).forTheEye())
        else if (hint != null) WholeText(hint, Omb.text.meta, Omb.colors.textSecondary, Modifier.padding(horizontal = 16.dp))
    }
}
