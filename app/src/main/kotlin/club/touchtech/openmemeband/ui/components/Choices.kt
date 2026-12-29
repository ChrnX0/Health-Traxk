package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.theme.Omb

/** What a tap on an option does to it, and to those beside it. */
enum class Pick {
    /** One of them is always on: a tap on that one does nothing. */
    ONE,

    /** One of them or none: a tap on the one that is on takes it back. */
    ONE_OR_NONE,

    /** Each by itself. It says so with a check, or with a plus while it is off: of the same size, so that no option moves when another one is tapped. */
    ANY,
}

/** Round ends for an option of one line. Those of a circle would cut the letters of a second one. */
private val OptionShape = RoundedCornerShape(18.dp)

/** Options side by side, on as many lines as they need. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Options(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** One option, in the look that all of them have: filled when it is on, with an outline when it isn't. */
@Composable
fun OptionPill(label: String, on: Boolean, pick: Pick = Pick.ONE, enabled: Boolean = true, onPick: () -> Unit) {
    val c = Omb.colors
    val ink = (if (on) c.onPrimary else c.text).let { if (enabled) it else it.copy(alpha = 0.5f) }
    Row(
        Modifier
            .heightIn(min = 36.dp)
            .clip(OptionShape)
            // On the page itself the ground of one that is off can't be seen.
            .then(if (on) Modifier.background(c.primary) else Modifier.background(c.surface).border(1.dp, c.textSecondary.copy(alpha = 0.4f), OptionShape))
            .then(
                if (pick == Pick.ONE) Modifier.selectable(on, enabled, Role.RadioButton) { if (!on) onPick() }
                else Modifier.toggleable(on, enabled, Role.Checkbox) { onPick() },
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        if (pick == Pick.ANY) Icon(painterResource(if (on) R.drawable.ic_check else R.drawable.ic_add), null, Modifier.size(16.dp), tint = ink)
        Text(label, style = Omb.text.chip, color = ink)
    }
}

/** One of a few [options]. */
@Composable
fun <T> ChoicePills(options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, onSelect: (T) -> Unit) =
    Options { options.forEach { (value, label) -> OptionPill(label, value == selected, enabled = enabled) { onSelect(value) } } }

/** What there is to choose from right under its [label], as one thing: closer to it than to what stands around. */
@Composable
fun Labelled(label: String, modifier: Modifier = Modifier, choices: @Composable () -> Unit) = Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    WholeText(label, style = Omb.text.chip, color = Omb.colors.text)
    choices()
}

/** One of the lists of a card, right under its [name]. On a page SectionTitle names a list, which begins a little further in: in a card nothing does. */
@Composable
internal fun NamedList(name: String, list: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    ListName(name)
    list()
}

/** A screen reader jumps from one to the next, as from title to title. */
@Composable
internal fun ListName(name: String, modifier: Modifier = Modifier) = WholeText(name, style = Omb.text.chip, color = Omb.colors.text, modifier = modifier.semantics { heading() })

/**
 * One of a list to pick one from, as a row of a [RowGroup]. The check has its room on each of them, so that no name takes other lines when it is picked. What
 * can be done to one without picking it stands [beside] the check.
 */
@Composable
fun ChoiceRow(
    title: String, on: Boolean, subtitle: String? = null, enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null, beside: (@Composable () -> Unit)? = null, onPick: () -> Unit,
) = ListRow(
    title,
    subtitle,
    Modifier.selectable(on, enabled, Role.RadioButton, onClick = onPick),
    enabled,
    leading = leading,
    trailing = {
        beside?.invoke()
        Box(Modifier.size(20.dp)) { if (on) Icon(painterResource(R.drawable.ic_check), null, tint = Omb.colors.primary) }
    },
)

/** One of a list to pick any number from, as a row of a [RowGroup]. What acts at once, by itself, has a switch instead. */
@Composable
fun TickRow(
    title: String, on: Boolean, subtitle: String? = null, enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null, mark: (@Composable () -> Unit)? = null, onChange: (Boolean) -> Unit,
) = ListRow(
    title, subtitle, Modifier.toggleable(on, enabled, Role.Checkbox, onValueChange = onChange), enabled,
    leading = leading, mark = mark, trailing = { Checkbox(on, null, enabled = enabled) },
)
