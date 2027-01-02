package club.touchtech.openmemeband.ui.components

import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.MultiContentMeasurePolicy
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.BasicText
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonSkippableComposable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.ofSize
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withTimeoutOrNull

// ------------------------------------------------------------------ Shapes

/** Rounded corners, one radius each, as the designs' asymmetric tiles use (e.g. 32/32/64/32). */
fun corners(topStart: Dp, topEnd: Dp, bottomEnd: Dp, bottomStart: Dp): Shape =
    RoundedCornerShape(topStart = topStart, topEnd = topEnd, bottomEnd = bottomEnd, bottomStart = bottomStart)

private val GROUP_CORNER = 16.dp

/** The corners that all share. A card's shape also says how far in its words begin, so that those of two cards under each other are on one line. */
object OmbShapes {
    /** The one big card of a page, in colour: 20 dp inside. */
    val hero = RoundedCornerShape(20.dp)

    /** Cards with a chart or a number: 16 dp inside. */
    val tile = RoundedCornerShape(16.dp)

    /** Groups of rows, and what stands among them, as a notice or a card of a sheet: 16 dp inside, where the rows begin too. */
    val group = RoundedCornerShape(GROUP_CORNER)

    /** What has a ground of its own inside a card, with a margin of its own. It lies within the card's corner, so it is less round. */
    val inner = RoundedCornerShape(12.dp)

    /** Snackbars and square icon buttons. */
    val small = RoundedCornerShape(16.dp)

    /** Labels: round ends, as a pill's. Those of a circle would cut the first and the last letters of a label with two lines. */
    val label = RoundedCornerShape(16.dp)

    /** Buttons and choices: a pill while the label has one line, at any text size. Half circles would cut the letters of a taller one, as in [label]. */
    val button = RoundedCornerShape(28.dp)

    /** Bottom sheets, round only on top. */
    val sheet = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
}

// ------------------------------------------------------------------ Screens

/**
 * A tab root (Today, Trends, Health, Workouts, Band): a lazy column under the status bar, with the
 * designs' 16 dp side gutter. The tab's own header is the first item.
 */
@Composable
fun TabScreen(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    // None where the rows of a group are items of the list: there each [card] brings its own.
    gap: Dp = CARD_GAP,
    // Transparent where the page paints a ground of its own behind it.
    ground: Color = Omb.colors.surface,
    content: LazyListScope.() -> Unit,
) {
    val toTop = LocalToTop.current
    val begun = remember { toTop.taps }
    LaunchedEffect(toTop.taps) { if (toTop.taps != begun) state.animateScrollToItem(0) }
    CardList(
        modifier.fillMaxSize().background(ground).windowInsetsPadding(WindowInsets.statusBars),
        PaddingValues(start = 16.dp, end = 16.dp, top = TAB_TOP, bottom = 20.dp),
        gap,
        state,
        content,
    )
}

/** What stands over the header of every tab. */
internal val TAB_TOP = 10.dp

/** A lazy column that keeps its place as its cards come and go. Every page has this one: opened again, it reads its cards again. */
@Composable
internal fun CardList(modifier: Modifier, padding: PaddingValues, gap: Dp = 0.dp, state: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) {
    KeepPlace(state, content)
    LazyColumn(modifier, state, padding, verticalArrangement = Arrangement.spacedBy(gap)) { Cards(this).content() }
}

/** The space between two cards, one under the other or side by side. */
internal val CARD_GAP = 12.dp

/** A card of a list that has no space between its items, with the one above it. The first of the list has the edge of the page there. */
fun LazyListScope.card(key: Any, content: @Composable () -> Unit) {
    val above = if (comesFirst) 0.dp else CARD_GAP
    item(key) { Box(Modifier.padding(top = above)) { content() } }
}

/** The cards of a [list], which know when none has come yet. */
private class Cards(private val list: LazyListScope) : LazyListScope by list {
    var none = true
        private set

    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
        none = false
        list.item(key, contentType, content)
    }

    override fun items(count: Int, key: ((index: Int) -> Any)?, contentType: (index: Int) -> Any?, itemContent: @Composable LazyItemScope.(index: Int) -> Unit) {
        if (count > 0) none = false
        list.items(count, key, contentType, itemContent)
    }
}

/** Whether what is put in the list now has nothing over it. */
private val LazyListScope.comesFirst: Boolean get() = (this as? Cards)?.none == true

/** The user picked a font size at which side-by-side text no longer fits: any above Android's first step over the usual one. */
internal val largeText: Boolean
    @Composable get() = LocalDensity.current.fontScale > 1.15f

/** The phone lies down, or the app has about half of the screen. What stays in place there leaves little room for the rest. */
internal val lowWindow: Boolean
    @Composable get() = LocalWindowInfo.current.containerDpSize.height < 480.dp

/** Two cards at regular widths, as tall as each other, or one per row when the available text area is narrower than [least]. */
@Composable
fun AdaptiveCards(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit, least: Dp = 340.dp) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        EvenColumns(if (maxWidth < least || largeText) 1 else 2, gap = CARD_GAP, always = true) {
            first(Modifier)
            second(Modifier)
        }
    }
}

/** What stands where there is nothing to show: what is missing and, in [notes] under it, what brings it or why it isn't there. */
@Composable
@NonSkippableComposable
fun EmptyCard(title: String, vararg notes: String?) {
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, style = Omb.text.cardTitle, color = Omb.colors.text)
        notes.forEach { if (it != null) Text(it, style = Omb.text.body, color = Omb.colors.textSecondary) }
    }
}

/** Two fields side by side, or one under the other where one of [texts], in [style], would be cut or split. [inset] is what a field holds beside its text. */
@Composable
internal fun AdaptiveFields(
    texts: List<String>, style: TextStyle, gap: Dp, inset: Dp,
    // The names over the values: with large text one can be wider than its value, and has to fit too. None where they are short.
    labels: List<String>,
    first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (fitSideBySide(texts, style, maxWidth, gap, inset, labels = labels, labelStyle = Omb.text.tag)) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                first(Modifier.weight(1f))
                second(Modifier.weight(1f))
            }
        } else {
            // As far apart as all else on a sheet, or in a card.
            Column(verticalArrangement = Arrangement.spacedBy(if (onSheet) 16.dp else 12.dp)) {
                first(Modifier.fillMaxWidth())
                second(Modifier.fillMaxWidth())
            }
        }
    }
}

/** [start] and [end] at the two ends of a line; [end] goes under it when large text leaves no room for both. */
@Composable
fun BothEnds(modifier: Modifier = Modifier, start: @Composable () -> Unit, end: @Composable () -> Unit) {
    FlowRow(modifier.mayWrap().fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.padding(end = 12.dp)) { start() }
        end()
    }
}

/** A [name] and the [mark] beside it, which goes in the next line where there is no room for both. */
@Composable
internal fun NameWithMark(mark: (@Composable () -> Unit)?, name: @Composable () -> Unit) {
    FlowRow(Modifier.mayWrap(), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        name()
        mark?.invoke()
    }
}

/**
 * [side] at the right of [texts], or [below] them when a word of theirs, or with [oneLine] a line, would be split to make room for it. A side that
 * [leads], a figure for example, stands at their left, or above them. Without [beside] the last line of the texts stands on the line of the side, as words
 * beside a figure do.
 */
@Composable
fun TextWithSide(
    modifier: Modifier = Modifier,
    gap: Dp = 12.dp,
    below: Dp = 4.dp,
    oneLine: Boolean = false,
    beside: Alignment.Vertical? = Alignment.CenterVertically,
    under: Alignment.Horizontal = Alignment.End,
    leads: Boolean = false,
    side: @Composable () -> Unit,
    texts: @Composable () -> Unit,
) =
    // In the order in which a screen reader says them.
    Layout(if (leads) listOf(side, texts) else listOf(texts, side), modifier, SidePolicy(gap, below, oneLine, beside, under, leads))

/**
 * An [action] beside [texts], or under them where one of their words would be split, and with large text where they would take more lines beside it.
 */
@Composable
internal fun TextWithAction(modifier: Modifier = Modifier, action: @Composable () -> Unit, texts: @Composable () -> Unit) =
    TextWithSide(modifier, below = 8.dp, oneLine = largeText, under = Alignment.Start, side = action, texts = texts)

/** The parts of a tile [spacing] apart, and the last one at its foot where the tile beside it is taller. A spacer that pushes it down brings a gap of its own. */
@Immutable
internal data class LastAtFoot(override val spacing: Dp) : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        var top = 0
        sizes.forEachIndexed { i, size ->
            outPositions[i] = if (i > 0 && i == sizes.lastIndex) maxOf(top, totalSize - size) else top
            top += size + spacing.roundToPx()
        }
    }
}

private data class SidePolicy(
    val gap: Dp, val below: Dp, val oneLine: Boolean, val beside: Alignment.Vertical?, val under: Alignment.Horizontal, val leads: Boolean,
) : MultiContentMeasurePolicy {
    private fun <T> List<List<T>>.parts() = if (leads) this[1].single() to this[0].singleOrNull() else this[0].single() to this[1].singleOrNull()

    private fun IntrinsicMeasurable.needs() = if (oneLine) maxIntrinsicWidth(Constraints.Infinity) else minIntrinsicWidth(Constraints.Infinity)

    override fun MeasureScope.measure(measurables: List<List<Measurable>>, constraints: Constraints): MeasureResult {
        val (first, second) = measurables.parts()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        // A side with nothing in it leaves the whole line to the texts.
        val end = second?.measure(loose)?.takeIf { it.width > 0 }
        val aside = if (end == null) 0 else end.width + gap.roundToPx()
        val left = loose.offset(horizontal = -aside)
        val split = end != null && first.needs() > left.maxWidth
        val text = first.measure(if (split) loose else left)
        val taken = if (split) maxOf(text.width, end.width) else text.width + aside
        val width = if (constraints.hasBoundedWidth && !leads) constraints.maxWidth else maxOf(taken, constraints.minWidth)
        val tall = end?.height ?: 0
        // On one line, the one whose line is higher begins further down.
        val down = if (beside == null && end != null) end[LastBaseline] - text[LastBaseline] else 0
        val room = maxOf(text.height, tall)
        val textTop = beside?.align(text.height, room) ?: maxOf(down, 0)
        val endTop = beside?.align(tall, room) ?: maxOf(-down, 0)
        val height = if (split) text.height + below.roundToPx() + tall else maxOf(textTop + text.height, endTop + tall)
        return layout(width, height) {
            // A screen reader joins them in the order in which they are placed.
            if (leads) end?.placeRelative(0, if (split) 0 else endTop)
            text.placeRelative(if (leads && !split) aside else 0, if (!split) textTop else if (leads) height - text.height else 0)
            when {
                leads -> Unit
                split -> end.placeRelative(under.align(end.width, width, LayoutDirection.Ltr), height - tall)
                else -> end?.placeRelative(width - end.width, endTop)
            }
        }
    }

    // One under the other they need the least.
    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<List<IntrinsicMeasurable>>, height: Int) =
        measurables.maxOf { it.singleOrNull()?.minIntrinsicWidth(height) ?: 0 }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<List<IntrinsicMeasurable>>, width: Int) = heightIn(width, measurables)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<List<IntrinsicMeasurable>>, width: Int) = heightIn(width, measurables)

    private fun IntrinsicMeasureScope.heightIn(width: Int, measurables: List<List<IntrinsicMeasurable>>): Int {
        val (text, end) = measurables.parts()
        val wide = end?.maxIntrinsicWidth(Constraints.Infinity)?.coerceAtMost(width) ?: 0
        if (end == null || wide == 0) return text.maxIntrinsicHeight(width)
        val left = if (width == Constraints.Infinity) width else (width - wide - gap.roundToPx()).coerceAtLeast(0)
        val tall = end.maxIntrinsicHeight(wide)
        return if (text.needs() > left) text.maxIntrinsicHeight(width) + below.roundToPx() + tall else maxOf(text.maxIntrinsicHeight(left), tall)
    }
}

/**
 * The header of a tab: its title and the [trailing] controls on a line as high as one of them, whether there are any or not, so that the titles of all
 * tabs stand at one height, and the [subtitle] under both.
 */
@Composable
fun TabHeader(title: String, subtitle: String? = null, subtitleIcon: Int? = R.drawable.ic_sync, trailing: @Composable RowScope.() -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        TextWithSide(Modifier.heightIn(min = 48.dp), gap = 8.dp, side = { Row(verticalAlignment = Alignment.CenterVertically, content = trailing) }) {
            WholeText(title, style = Omb.text.screenTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() })
        }
        if (subtitle != null) {
            if (subtitleIcon != null) TextWithIcon(subtitleIcon, Omb.colors.textSecondary, subtitle, Omb.text.rowSub, Omb.colors.textSecondary, size = 14.dp)
            else Text(subtitle, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
    }
}

/** One of the controls that trail a [TabHeader]: what a tap on it opens, in a word or a few, after its [icon]. */
@Composable
internal fun HeaderButton(text: String, @DrawableRes icon: Int, onClick: () -> Unit) = Row(
    Modifier
        .heightIn(min = 48.dp)
        .clip(OmbShapes.button)
        .background(Omb.colors.surfaceContainer)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(start = 12.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
) {
    Icon(painterResource(icon), null, Modifier.size(16.dp), tint = Omb.colors.text)
    Text(text, style = Omb.text.chip, color = Omb.colors.text)
}

/** A top bar, 64 dp or as high as large text asks, with a back arrow, or an X that [closes], then an [icon], the title (and optional subtitle) and trailing actions. */
@Composable
fun OmbTopBar(
    title: String,
    onBack: (() -> Unit)?,
    subtitle: String? = null,
    closes: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val back: @Composable () -> Unit = {
        if (onBack != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(if (closes) R.drawable.ic_close else R.drawable.ic_arrow_back),
                        stringResource(if (closes) R.string.alerts_picker_close else R.string.nav_back), tint = Omb.colors.text,
                    )
                }
                icon?.invoke()
            }
        } else {
            Spacer(Modifier.width(8.dp))
        }
    }
    val texts: @Composable () -> Unit = {
        Column(Modifier.padding(start = 4.dp)) {
            WholeText(title, style = Omb.text.barTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() })
            if (subtitle != null) WholeText(subtitle, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
    }
    val buttons: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), content = actions)
    }
    Layout(listOf(back, texts, buttons), Modifier.fillMaxWidth().padding(horizontal = 8.dp)) { (first, second, third), constraints ->
        val gap = 4.dp.roundToPx()
        val end = constraints.maxWidth - 12.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val arrow = first.single().measure(loose)
        val side = third.single().measure(loose)
        val room = end - arrow.width - gap
        val beside = if (side.width == 0) room else room - side.width - gap
        // A word of the title is never split to make room for a button: then the buttons go under it.
        val under = side.width > 0 && second.single().minIntrinsicWidth(Constraints.Infinity) > beside
        val text = second.single().measure(loose.copy(maxWidth = (if (under) room else beside).coerceAtLeast(0)))
        // Large text fills the bar: then the title would touch the clock of the phone over it and the first card below.
        val line = maxOf(64.dp.roundToPx(), arrow.height, text.height + 2 * 8.dp.roundToPx(), if (under) 0 else side.height)
        layout(constraints.maxWidth, if (under) line + side.height else line) {
            arrow.placeRelative(0, Alignment.CenterVertically.align(arrow.height, line))
            text.placeRelative(arrow.width + gap, Alignment.CenterVertically.align(text.height, line))
            side.placeRelative(end - side.width, if (under) line else Alignment.CenterVertically.align(side.height, line))
        }
    }
}

/** A pushed screen (no bottom bar): top bar with back, then a lazy column with the 16 dp gutter. */
@Composable
fun PushedScreen(
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    state: LazyListState = rememberLazyListState(),
    // None where the rows of a group are items of the list: there each [card] brings its own.
    gap: Dp = CARD_GAP,
    content: LazyListScope.() -> Unit,
) {
    PageColumn(title, Modifier.background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        OmbTopBar(title, onBack, subtitle, actions = actions)
        PageCards(Modifier.page(), state, gap, content)
    }
}

/** What stays in place over a page may take one part in this many of the room. */
private const val TOP_SHARE = 3

/**
 * A column with a page in it, the part with [PageColumnScope.page], which takes all the room that the rest leaves. The rest is the top: the title and
 * the buttons that stay in place over the page.
 *
 * With large letters in a window with little height, as half of the screen or the phone lying down, the top would leave the page no more than a strip.
 * So one that takes more than a third of the room goes up with the page, as if it were the first of its cards, and is back at the start of the page.
 *
 * A screen reader says the [title] as the page opens, as it does with that of a window: all the pages of the app are in one. A tab has none, because
 * its name was heard on the way to it.
 */
@Composable
internal fun PageColumn(title: String?, modifier: Modifier = Modifier, content: @Composable PageColumnScope.() -> Unit) {
    // Known once the top is measured, for the next frame. In both frames the top is whole with the page right under it, so nothing jumps.
    var goes by rememberSaveable { mutableStateOf(false) }
    val up = rememberScrollState()
    val scope = remember(up) { PageColumnScope(up) }
    val moves = goes
    // Whole again when the room is short the next time.
    LaunchedEffect(moves) { if (!moves) up.scrollTo(0) }
    val named = if (title == null) modifier else modifier.semantics { paneTitle = title }
    Layout({ scope.content() }, named.fillMaxSize().then(if (moves) Modifier.nestedScroll(scope.topFirst).verticalScroll(up) else Modifier)) { parts, constraints ->
        // With a scroll around it, only the least height tells how much is seen.
        val room = constraints.minHeight
        val (pages, tops) = parts.partition { it.layoutId == Page }
        val above = tops.map { it.measure(Constraints(maxWidth = constraints.maxWidth)) }
        val top = above.sumOf { it.height }
        val page = pages.map { it.measure(Constraints.fixed(constraints.maxWidth, if (moves) room else (room - top).coerceAtLeast(0))) }
        // While a page reads what it shows it has no more than its title, which tells nothing of the room there will be. Until it is there the top
        // stays as far up as it was, once Android had ended the app.
        val awaited = pages.isEmpty()
        if (!awaited) goes = top * TOP_SHARE > room
        val all = above + page
        val height = if (awaited) room + up.value else all.sumOf { it.height }.coerceAtLeast(room)
        layout(constraints.maxWidth, if (moves) height else room) {
            var y = 0
            all.forEach { part ->
                part.placeRelative(0, y)
                y += part.height
            }
        }
    }
}

internal class PageColumnScope(private val up: ScrollState) {
    private var shown: Any? = null

    /** A finger that goes up moves the top away before the cards. On the way down the cards come first: the scroll around both takes what they leave. */
    val topFirst = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource) =
            if (available.y < 0) Offset(0f, -up.dispatchRawDelta(-available.y)) else Offset.Zero
    }

    /** The part that moves under the top. */
    fun Modifier.page() = layoutId(Page)

    /** The top is back each time that the page goes on to show something else, such as another day. */
    @Composable
    fun Shows(what: Any) {
        val still = LocalReduceMotion.current
        LaunchedEffect(what) {
            val before = shown
            shown = what
            if (before != null && before != what) if (still) up.scrollTo(0) else up.animateScrollTo(0)
        }
    }
}

private object Page

/** The cards under the bar of a pushed screen, or of one of its pages: a lazy column with the 16 dp gutter, clear of the phone's own bar at the end. */
@Composable
internal fun PageCards(modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(), gap: Dp = CARD_GAP, content: LazyListScope.() -> Unit) {
    CardList(modifier.fillMaxSize(), PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp), gap, state) {
        content()
        item { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
    }
}

/** How long a page seen again looks for the place where it was. */
private const val PLACE_MS = 10_000L

/**
 * Keeps the place of a list as its cards come and go.
 *
 * By itself a list holds on to the card that it was showing, by its key: one that comes in above it, as the data is read or something happens, would
 * be out of sight. So a list that is at its top stays there. Further down, what is being read stays where it is.
 *
 * A page seen again, after another one or with the phone turned, reads its data again. With its cards still to come, the list is too short for the
 * place where it was, and forgets it. So it goes back to the same card once that one is there, unless a finger moves the list before. In those first
 * seconds it may be too short again for a moment, as a card says "Lendo…" while the band is asked.
 */
@Composable
private fun KeepPlace(state: LazyListState, content: LazyListScope.() -> Unit) {
    val cards by rememberUpdatedState(content)
    val keys by remember { derivedStateOf { CardKeys().apply(cards).all } }
    // Where the list was when the page was last seen, until it is there again.
    var goal by rememberSaveable(
        stateSaver = listSaver<Place?, Any?>(
            save = { goal ->
                val index = state.firstVisibleItemIndex
                (goal ?: Place(keys.getOrNull(index), index, state.firstVisibleItemScrollOffset)).let { listOf(it.key, it.index, it.offset) }
            },
            restore = { (key, index, offset) -> Place(key, index as Int, offset as Int).takeIf { index > 0 || offset > 0 } },
        ),
    ) { mutableStateOf(null) }
    // Runs once the cards have changed and before the list lays them out.
    DisposableEffect(keys) {
        val asked = goal?.askFor(state, keys) ?: false
        if (!asked && state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) state.requestScrollToItem(0)
        onDispose {}
    }
    LaunchedEffect(state) {
        val place = goal ?: return@LaunchedEffect
        val back = WayBack()
        withTimeoutOrNull(PLACE_MS) {
            // The card may be there with the list still too short, as each card grows with what it reads.
            snapshotFlow { state.isScrollInProgress to state.layoutInfo.visibleItemsInfo.map { Triple(it.index, it.offset, it.size) } }
                .takeWhile { (moving, _) -> back.goesOn(moving, there = place.isTopOf(state.layoutInfo), atEnd = !state.canScrollForward) }
                .collect { if (!back.there) place.askFor(state, keys) }
        }
        goal = null
    }
}

/** What a page seen again does to be where it was: over once a finger or anything else moves it away, but not when it was only too short to stay. */
private class WayBack {
    var there = false
        private set

    fun goesOn(moving: Boolean, there: Boolean, atEnd: Boolean): Boolean {
        val moved = moving || this.there && !there && !atEnd
        this.there = there
        return !moved
    }
}

/**
 * How far down a window is, for one whose content is a single piece. Android ends the app and the window opens again where it was, but what it
 * shows is read again and is short until then. So it goes back down once there is enough of it, as [KeepPlace] does for a list.
 */
@Composable
internal fun rememberKeptScroll(): ScrollState {
    val scroll = rememberScrollState()
    // Where it was when it was last seen, until it is there again.
    var goal by rememberSaveable(stateSaver = Saver<Int?, Int>({ it ?: scroll.value }, { place -> place.takeIf { it > 0 } })) { mutableStateOf(null) }
    LaunchedEffect(scroll) {
        val place = goal ?: return@LaunchedEffect
        val back = WayBack()
        withTimeoutOrNull(PLACE_MS) {
            snapshotFlow { Triple(scroll.isScrollInProgress, scroll.maxValue, scroll.value) }
                // Before it is laid out it stands where it was, and has no end.
                .takeWhile { (moving, end, now) -> back.goesOn(moving, there = now == place && end != Int.MAX_VALUE, atEnd = now == end) }
                .collect { if (!back.there) scroll.dispatchRawDelta((place - scroll.value).toFloat()) }
        }
        goal = null
    }
    return scroll
}

/**
 * A place in a list: the card at its top, by its key or, without one, by its number, and how much of that card has gone by.
 *
 * Only what the list has laid out says where it is: its own position is the one asked for before it knows whether it can go there.
 */
private data class Place(val key: Any?, val index: Int, val offset: Int) {
    private fun cardIn(list: LazyListLayoutInfo) = list.visibleItemsInfo.firstOrNull { if (key != null) key == it.key else index == it.index }

    fun isTopOf(list: LazyListLayoutInfo): Boolean = cardIn(list)?.offset == -offset

    /**
     * Asks [list], with cards of these [keys], to come here. False when the card isn't there.
     *
     * A card that is still shorter than what had gone by of it would be out of sight, where it doesn't grow. So a pixel of it is left in sight.
     */
    fun askFor(list: LazyListState, keys: List<Any?>): Boolean {
        val now = if (key != null) keys.indexOf(key) else index
        if (now !in keys.indices) return false
        val seen = list.layoutInfo
        val card = cardIn(seen)
        val short = if (card != null) card.size + seen.mainAxisItemSpacing <= offset else (seen.visibleItemsInfo.firstOrNull()?.index ?: 0) > now
        if (short && now < keys.lastIndex) list.requestScrollToItem(now + 1, -1) else list.requestScrollToItem(now, offset)
        return true
    }
}

/** Reads the keys of the cards of a list, null for a card without one. */
private class CardKeys : LazyListScope {
    val all = mutableListOf<Any?>()

    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
        all += key
    }

    override fun items(count: Int, key: ((index: Int) -> Any)?, contentType: (index: Int) -> Any?, itemContent: @Composable LazyItemScope.(index: Int) -> Unit) {
        repeat(count) { all += key?.invoke(it) }
    }
}

// ------------------------------------------------------------------ Grouped lists

/** The title of what follows on the page, with what counts all of that, or changes it, [beside] it at the end of its line. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, beside: (@Composable () -> Unit)? = null) {
    val line = modifier.onPage().padding(top = 8.dp)
    val title = @Composable { place: Modifier -> WholeText(text, style = Omb.text.cardTitle, color = Omb.colors.text, modifier = place.semantics { heading() }) }
    if (beside == null) title(line) else BothEnds(line, start = { title(Modifier) }, end = beside)
}

/** What stands on the page itself, and not on a card, begins and ends with the titles of the sections: a little inside the edge of the cards. On a sheet, right at it. */
@Composable
fun Modifier.onPage(): Modifier = if (onSheet) this else padding(horizontal = 4.dp)

class RowGroupScope internal constructor() {
    internal val rows = mutableListOf<@Composable () -> Unit>()

    /** Adds one row; rows are separated by a hairline in the surface colour. */
    fun row(content: @Composable () -> Unit) {
        rows += content
    }
}

/** A rounded group of rows on [container] colour (the designs' "Section Group"). */
@Composable
fun RowGroup(
    modifier: Modifier = Modifier,
    container: Color = Omb.colors.surfaceContainer,
    divider: Color = Omb.colors.surface,
    shape: Shape = OmbShapes.group,
    build: RowGroupScope.() -> Unit,
) {
    val scope = RowGroupScope().apply(build)
    Column(modifier.fillMaxWidth().clip(shape).background(container)) {
        scope.rows.forEachIndexed { i, row ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(divider))
            row()
        }
    }
}

/**
 * A [RowGroup] of which each row is an item of the list, made as it comes into sight: made whole, a group of many rows holds the
 * list up while it scrolls. For a list with no space between its items; [gap] is the one above the group.
 */
fun <T> LazyListScope.rowItems(rows: List<T>, key: (T) -> Any, gap: Dp = 0.dp, row: @Composable (T) -> Unit) {
    val above = if (comesFirst) 0.dp else gap
    itemsIndexed(rows, key = { _, it -> key(it) }, contentType = { _, _ -> "row" }) { i, it ->
        val top = if (i == 0) GROUP_CORNER else 0.dp
        val bottom = if (i == rows.lastIndex) GROUP_CORNER else 0.dp
        Column(Modifier.padding(top = if (i == 0) above else 0.dp).fillMaxWidth().clip(corners(top, top, bottom, bottom)).background(Omb.colors.surfaceContainer)) {
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Omb.colors.surface))
            row(it)
        }
    }
}

/** What a [ListRow] keeps free over and under its words. */
private val ROW_OVER = 12.dp

/**
 * One list row: optional leading (icon tile or avatar), title and subtitle, trailing slot.
 * Min height 68, padding 16/12 as in the designs.
 */
@Composable
fun ListRow(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    // 0 inside a card that already has its own margin, so the row lines up with the card's title.
    margin: Dp = 16.dp,
    // Beside the title, or under it when there is no room.
    mark: (@Composable () -> Unit)? = null,
    // The mark stands at the end of the title's line, as a figure does.
    markAtEnd: Boolean = false,
    // The subtitle says what went wrong.
    problem: Boolean = false,
    // A button, or a chip with words. With large text it goes under the texts, or it would leave them a narrow column.
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier.saidAsOne())
            .padding(horizontal = margin, vertical = ROW_OVER),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val alpha = if (enabled) 1f else OFF
        // A switch and a button look off by themselves.
        if (leading != null) Box(Modifier.alpha(alpha)) { leading() }
        val texts = @Composable {
            Column {
                val name = @Composable { WholeText(title, style = Omb.text.rowTitle, color = Omb.colors.text.copy(alpha = alpha)) }
                when {
                    mark == null -> name()
                    markAtEnd -> BothEnds(start = name, end = mark)
                    else -> NameWithMark(mark, name)
                }
                if (!subtitle.isNullOrEmpty()) WholeLines(subtitle, style = Omb.text.rowSub, color = (if (problem) Omb.colors.error else Omb.colors.textSecondary).copy(alpha = alpha))
            }
        }
        if (action != null) {
            TextWithAction(Modifier.weight(1f), action, texts)
        } else {
            TextWithSide(
                Modifier.weight(1f),
                side = { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { trailing?.invoke(this) } },
                texts = texts,
            )
        }
    }
}

/**
 * A [ListRow] with [figure] at its end; with large text at the end of the title's line or under it, or the words would be left with no room. A [mark]
 * stands beside the title, and right before the figure where that is on the title's line too. Where there is no figure, [none] says so in words.
 */
@Composable
fun FigureRow(
    title: String,
    subtitle: String?,
    figure: String?,
    color: Color = Omb.colors.text,
    none: String? = null,
    onClick: (() -> Unit)? = null,
    mark: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    val value = @Composable {
        if (figure == null && none != null) {
            Text(none, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        } else {
            FigureText(figure, Omb.text.figureS, if (figure != null) color else Omb.colors.textSecondary)
        }
    }
    if (largeText) {
        ListRow(title, subtitle, onClick = onClick, leading = leading, markAtEnd = true, mark = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                mark?.invoke()
                value()
            }
        })
    } else {
        ListRow(title, subtitle, onClick = onClick, leading = leading, mark = mark, trailing = { value() })
    }
}

/** For a row that is ticked as a whole: a screen reader says it is a checkbox, and whether it is on. */
fun Modifier.ticked(on: Boolean): Modifier = semantics {
    role = Role.Checkbox
    toggleableState = ToggleableState(on)
}

/** For a row that a tap turns on and off: a screen reader says it is a switch, and whether it is on. The switch in it goes without a name then, or it would be a second stop for the same. */
fun Modifier.switched(on: Boolean): Modifier = semantics {
    role = Role.Switch
    toggleableState = ToggleableState(on)
}

/** As above, for a row where a finger has to find the switch itself, as in one that is dragged: a screen reader turns it from the row all the same. */
fun Modifier.switched(on: Boolean, enabled: Boolean, turn: (Boolean) -> Unit): Modifier = switched(on).semantics {
    if (enabled) onClick { turn(!on); true } else disabled()
}

/** For a row that opens something and has a switch besides: a screen reader says what each of the two is for. */
@Composable
internal fun Modifier.opens(): Modifier {
    val open = stringResource(R.string.chart_open_value)
    return semantics { onClick(open, action = null) }
}

/** What a screen reader has of a switch: its [name], or nothing in a row that is [switched]. The finger still finds it. */
internal fun Modifier.switchCalled(name: String?): Modifier = if (name == null) clearAndSetSemantics {} else semantics { contentDescription = name }

/** How strong the words, the picture and the arrow of a row are while it is off. */
private const val OFF = 0.5f

/** What a row that opens something has at its end, as faint as the rest of it while it isn't [on]. A card says it at the end of its title's line, by TileChevron. */
@Composable
fun Chevron(modifier: Modifier = Modifier, tint: Color = Omb.colors.textSecondary, on: Boolean = true) =
    Icon(painterResource(R.drawable.ic_chevron_right), null, modifier.size(20.dp), tint = if (on) tint else tint.copy(alpha = OFF))

/** A row that opens another screen: chevron on the right. Without [onClick] there is nothing to open, and it only says something. */
@Composable
fun NavRow(
    title: String,
    subtitle: String? = null,
    @DrawableRes icon: Int? = null,
    iconContainer: Color = Omb.colors.primaryContainer,
    iconContent: Color = Omb.colors.onPrimaryContainer,
    enabled: Boolean = true,
    onClick: (() -> Unit)?,
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        onClick = onClick,
        leading = icon?.let { { IconTile(it, container = iconContainer, content = iconContent) } },
        trailing = { if (onClick != null) Chevron(on = enabled) },
    )
}

/** A row with a switch; tapping anywhere toggles it. */
@Composable
fun SwitchListRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
    iconContainer: Color = Omb.colors.primaryContainer,
    iconContent: Color = Omb.colors.onPrimaryContainer,
    // As in [ListRow]: 0 inside a card that has a margin of its own. There the row also stands as near to the rest as any text.
    margin: Dp = 16.dp,
    // As in [ListRow].
    mark: (@Composable () -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        onClick = { onChange(!checked) },
        modifier = (if (margin == 0.dp) Modifier.intoGaps(0.dp, ROW_OVER) else Modifier).switched(checked),
        leading = icon?.let { { IconTile(it, container = iconContainer, content = iconContent) } },
        trailing = { OmbSwitch(null, checked, onChange, enabled) },
        margin = margin,
        mark = mark,
    )
}

/** The 40 dp rounded icon square that leads list rows (primary container). */
@Composable
fun IconTile(@DrawableRes icon: Int, container: Color = Omb.colors.primaryContainer, content: Color = Omb.colors.onPrimaryContainer, size: Dp = 40.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(12.dp)).background(container), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(size * 0.55f), tint = content)
    }
}

/** The designs' 52×32 switch: filled primary when on, outlined when off. A screen reader stops on it alone, so it says its [name]; null in a row that is [switched]. */
@Composable
fun OmbSwitch(name: String?, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val c = Omb.colors
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        modifier = Modifier.switchCalled(name),
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = c.onPrimary,
            checkedTrackColor = c.primary,
            checkedBorderColor = c.primary,
            uncheckedThumbColor = c.textSecondary,
            uncheckedTrackColor = Color.Transparent,
            uncheckedBorderColor = c.textSecondary,
        ),
    )
}

// ------------------------------------------------------------------ Buttons and chips

enum class PillStyle { FILLED, TONAL, OUTLINED, TEXT }

/**
 * The designs' pill buttons (36 dp small, 52 dp large). [container]/[content] override the
 * colours, e.g. on-sun-container on a sun banner.
 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: PillStyle = PillStyle.FILLED,
    large: Boolean = false,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
    container: Color? = null,
    content: Color? = null,
    // Counts only for words that take more than one line.
    textAlign: TextAlign = TextAlign.Center,
) {
    val c = Omb.colors
    val bg = when (style) {
        PillStyle.FILLED -> container ?: c.primary
        PillStyle.TONAL -> container ?: c.tonal
        PillStyle.OUTLINED, PillStyle.TEXT -> Color.Transparent
    }
    val fg = content ?: when (style) {
        PillStyle.FILLED -> c.onPrimary
        PillStyle.TONAL -> c.text
        PillStyle.OUTLINED -> c.text
        PillStyle.TEXT -> c.primary
    }
    Row(
        modifier
            .heightIn(min = if (large) 52.dp else 36.dp)
            .clip(OmbShapes.button)
            // Off, it takes the text colour's tint: the button's own colours faded into each other in the dark theme.
            .background(if (enabled || bg == Color.Transparent) bg else c.text.copy(alpha = 0.12f))
            .then(if (style == PillStyle.OUTLINED) Modifier.border(BorderStroke(1.5.dp, if (enabled) fg else fg.copy(alpha = 0.3f)), OmbShapes.button) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            // An icon already gives the label air: narrower sides keep two large buttons on one line each.
            .padding(horizontal = if (!large) (if (style == PillStyle.TEXT) BUTTON_SIDE else 14.dp) else if (icon != null) 16.dp else 24.dp, vertical = BUTTON_OVER),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        val tint = when {
            enabled -> fg
            bg == Color.Transparent -> fg.copy(alpha = 0.6f)
            else -> c.text.copy(alpha = 0.6f)
        }
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(18.dp), tint = tint)
        // Two buttons side by side can leave less room than the label needs: it wraps, it is never cut.
        WholeText(text, style = if (large) Omb.text.button else Omb.text.chip, color = tint, textAlign = textAlign)
    }
}

/** One line that gets smaller, never cut, when its place is narrower than the text. Enlarged text may go back as far as its usual size. */
@Composable
fun FitText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val least = with(LocalDensity.current) { minOf(11f, style.fontSize.value.dp.toSp().value).sp }
    BasicText(text, modifier, style.copy(color = color), maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = least, maxFontSize = style.fontSize, stepSize = 0.5.sp))
}

/** A small rounded chip with an optional leading icon (distance "6.1 km", "Deep 1h 31m"). */
@Composable
fun InfoChip(text: String, @DrawableRes icon: Int? = null, container: Color = Omb.colors.surface, content: Color = Omb.colors.text, modifier: Modifier = Modifier) {
    Row(
        modifier.heightIn(min = 32.dp).clip(OmbShapes.label).background(container).padding(start = if (icon != null) 10.dp else 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(16.dp), tint = content)
        Text(text, style = Omb.text.note, color = content)
    }
}

/**
 * A two-or-three-way segmented choice in a pill track (Week / Month, Light / Dark / System). With
 * enlarged text an option that no longer fits goes to the next line whole, instead of breaking a word.
 * On a card its [track] has the colour of the page.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier, track: Color = Omb.colors.surfaceContainer) {
    // Round enough for one line to be a pill, without cutting the corners of an option on a second line.
    FlowRow(modifier.clip(RoundedCornerShape(if (largeText) 28.dp else 50.dp)).background(track).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (on) Omb.colors.primary else Color.Transparent)
                    .selectable(selected = on, role = Role.Tab) { onSelect(value) }
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = Omb.text.chip, color = if (on) Omb.colors.onPrimary else Omb.colors.textSecondary, maxLines = 1, softWrap = false)
            }
        }
    }
}

/** A segmented choice as wide as its card, each option with the same share: two to a line with large text, or one where a name has no room beside another. */
@Composable
internal fun <T> WideSegmented(options: List<Pair<T, String>>, selected: T, track: Color = Omb.colors.surfaceContainer, onSelect: (T) -> Unit) {
    val c = Omb.colors
    // Round enough for one line to be a pill, without cutting the corners of an option on another line.
    val shape = RoundedCornerShape(if (largeText) 28.dp else 22.dp)
    EvenColumns(if (largeText) 2 else options.size, gap = 2.dp, Modifier.clip(shape).background(track).padding(4.dp), stretch = true) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier
                    .heightIn(min = 36.dp)
                    .clip(OmbShapes.label)
                    .background(if (on) c.primary else Color.Transparent)
                    .selectable(selected = on, role = Role.Tab) { if (!on) onSelect(value) }
                    // Keeps a label as wide as its option clear of the round corners, also at the ends of its first and last lines.
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = Omb.text.chip, color = if (on) c.onPrimary else c.text, textAlign = TextAlign.Center)
            }
        }
    }
}

// ------------------------------------------------------------------ Status pieces

/** What the indicator disc of a banner or state row shows: that something goes on, how long until the next try, that the band has no such thing, or a [picture] of what it is about. */
enum class Indicator(@param:DrawableRes internal val picture: Int? = null) {
    SPINNER,
    COUNTDOWN,
    DASHED,
    BAND(R.drawable.ic_watch),
    LINK_OFF(R.drawable.ic_link_off),
    BLUETOOTH(R.drawable.ic_bluetooth),
    KEY(R.drawable.ic_lock),
    CLOCK(R.drawable.ic_schedule),
    RINGING(R.drawable.ic_notifications_active),
    ATTENTION(R.drawable.ic_exclamation),
    DONE(R.drawable.ic_check),
}

/** The 44 dp (banner) / 40 dp (state row) disc with its mark. */
@Composable
fun IndicatorDisc(kind: Indicator, mark: Color, disc: Color, size: Dp = 44.dp, count: String? = null) {
    Box(Modifier.size(size).clip(CircleShape).background(disc), contentAlignment = Alignment.Center) {
        when (kind) {
            Indicator.SPINNER -> CircularProgressIndicator(Modifier.size(size / 2), color = mark, strokeWidth = 3.dp, trackColor = Color.Transparent)
            Indicator.COUNTDOWN -> {
                Canvas(Modifier.size(size - 8.dp)) {
                    drawCircle(mark, style = Stroke(width = 2.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))))
                }
                // The title says the same number, with what it is of.
                if (count != null) Text(
                    count, Modifier.forTheEye(),
                    // The ring keeps its size, so three digits have to fit at any text size; the title says the same number.
                    style = Omb.text.figureS.ofSize(13.dp),
                    color = mark,
                )
            }
            Indicator.DASHED -> {
                Canvas(Modifier.size(size)) {
                    drawCircle(mark, radius = this.size.minDimension / 2 - 1.dp.toPx(), style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))))
                }
                Box(Modifier.width(14.dp).height(2.dp).clip(CircleShape).background(mark))
            }
            else -> kind.picture?.let { Icon(painterResource(it), null, Modifier.size(size * 0.55f), tint = mark) }
        }
    }
}

/** The colour family a banner or state uses. */
enum class Tone { INFO, WARN, ERROR }

@Composable
private fun Tone.colors(): Pair<Color, Color> = when (this) {
    Tone.INFO -> Omb.colors.primaryContainer to Omb.colors.onPrimaryContainer
    Tone.WARN -> Omb.colors.sunContainer to Omb.colors.onSunContainer
    Tone.ERROR -> Omb.colors.roseContainer to Omb.colors.onRoseContainer
}

/**
 * A status banner (connection states): disc, title and sub, one action. INFO banners have an
 * outlined action unless [actionFilled]; WARN and ERROR banners a filled one in the on-colour.
 * [under] puts the action under the texts, when they need the whole width. With large text it is always there, or it would jump as a wait counts down.
 */
@Composable
fun StatusBanner(
    tone: Tone,
    indicator: Indicator,
    title: String,
    subtitle: String?,
    action: String?,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    actionFilled: Boolean = tone != Tone.INFO,
    count: String? = null,
    under: Boolean = largeText,
    onClick: (() -> Unit)? = null,
) {
    val (bg, fg) = tone.colors()
    val mark = if (tone == Tone.INFO) Omb.colors.primary else fg
    val button: @Composable () -> Unit = {
        if (action != null) {
            when {
                tone == Tone.INFO && actionFilled -> PillButton(action, onAction)
                tone == Tone.INFO -> PillButton(action, onAction, style = PillStyle.OUTLINED, content = fg)
                else -> PillButton(action, onAction, container = fg, content = bg)
            }
        }
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(OmbShapes.group)
            .background(bg)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IndicatorDisc(indicator, mark = if (indicator == Indicator.COUNTDOWN) Omb.colors.primary else mark, disc = Omb.colors.surface, count = count)
        TextWithAction(Modifier.weight(1f), action = { if (!under) button() }) {
            Column {
                WholeText(title, style = Omb.text.tileLabel, color = fg)
                if (subtitle != null) WholeText(subtitle, style = Omb.text.rowSub, color = fg)
                if (under && action != null) Box(Modifier.padding(top = 8.dp)) { button() }
            }
        }
    }
}

/** The state of a card whose content lives on the band. */
enum class BandState { CONNECT_FIRST, LOADING, NOT_OFFERED, DIDNT_ANSWER }

/** The inner state row of a band-backed card: "Connect to change this", "Reading from the band…", … */
@Composable
fun BandStateRow(state: BandState, title: String, subtitle: String?, action: String?, onAction: () -> Unit) {
    val c = Omb.colors
    val button: @Composable () -> Unit = {
        if (action != null) {
            when (state) {
                BandState.CONNECT_FIRST -> PillButton(action, onAction)
                BandState.DIDNT_ANSWER -> PillButton(action, onAction, container = c.onRoseContainer, content = c.roseContainer)
                else -> PillButton(action, onAction, style = PillStyle.TEXT)
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().clip(OmbShapes.inner).background(c.surface).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (state) {
            BandState.CONNECT_FIRST -> IndicatorDisc(Indicator.BAND, c.onSunContainer, c.sunContainer, 40.dp)
            BandState.LOADING -> IndicatorDisc(Indicator.SPINNER, c.primary, c.primaryContainer, 40.dp)
            BandState.NOT_OFFERED -> IndicatorDisc(Indicator.DASHED, c.textSecondary, Color.Transparent, 40.dp)
            BandState.DIDNT_ANSWER -> IndicatorDisc(Indicator.ATTENTION, c.onRoseContainer, c.roseContainer, 40.dp)
        }
        TextWithAction(Modifier.weight(1f), button) {
            Column {
                WholeText(title, style = Omb.text.chip, color = c.text)
                if (subtitle != null) WholeText(subtitle, style = Omb.text.rowSub, color = c.textSecondary)
            }
        }
    }
}

/**
 * A card for a band-backed setting: title with its [mark], "Stored on band" note, then content or a state row. It has no [title] where that would be the
 * one of its page again, and no note either where the state row says where the thing is kept.
 */
@Composable
fun BandCard(
    title: String?, modifier: Modifier = Modifier, where: String? = stringResource(R.string.stored_on_band), mark: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val note = @Composable { if (where != null) Text(where, style = Omb.text.meta, color = Omb.colors.textSecondary) }
    Column(
        modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (title == null) note() else TextWithSide(Modifier.fillMaxWidth(), oneLine = largeText, under = Alignment.Start, side = note) {
            NameWithMark(mark) { WholeText(title, style = Omb.text.cardTitle, color = Omb.colors.text) }
        }
        content()
    }
}

/** What only some days ask for: one row that opens [content] right under it. */
@Composable
fun FoldGroup(
    title: String, subtitle: String?, @DrawableRes icon: Int, open: Boolean, onToggle: () -> Unit,
    container: Color = Omb.colors.primaryContainer, onContainer: Color = Omb.colors.onPrimaryContainer, content: @Composable ColumnScope.() -> Unit,
) {
    val state = stringResource(if (open) R.string.ux_fold_open else R.string.ux_fold_closed)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ListRow(
            title, subtitle, Modifier.clip(OmbShapes.group).background(Omb.colors.surfaceContainer).semantics { stateDescription = state },
            onClick = onToggle, leading = { IconTile(icon, container, onContainer) },
            trailing = { Icon(painterResource(if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more), null, tint = Omb.colors.textSecondary) },
        )
        if (open) content()
    }
}

/** How a number was reached and where it can fail: one line, [label], that opens the explanation, so the result comes first. Outside a card it takes [onPage]. */
@Composable
@NonSkippableComposable
fun Explain(vararg notes: String, modifier: Modifier = Modifier, label: String = stringResource(R.string.ux_explain)) {
    var open by rememberSaveable { mutableStateOf(false) }
    val state = stringResource(if (open) R.string.ux_fold_open else R.string.ux_fold_closed)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Of the size of a text button, and where one would stand.
        Row(
            Modifier.inLine().heightIn(min = 36.dp).clip(OmbShapes.button).clickable(role = Role.Button) { open = !open }.semantics { stateDescription = state }.padding(BUTTON_SIDE, BUTTON_OVER),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(label, Modifier.weight(1f, fill = false), style = Omb.text.note, color = Omb.colors.primary)
            Icon(painterResource(if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more), null, Modifier.size(18.dp), tint = Omb.colors.primary)
        }
        if (open) notes.forEach { Text(it, style = Omb.text.rowSub, color = Omb.colors.textSecondary) }
    }
}

/** Plain secondary text, e.g. a footnote under a group. */
@Composable
fun Footnote(text: String, modifier: Modifier = Modifier) {
    Text(text, style = Omb.text.footnote, color = Omb.colors.textSecondary, modifier = modifier.onPage())
}
