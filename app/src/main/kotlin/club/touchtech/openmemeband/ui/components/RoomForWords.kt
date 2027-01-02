package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutModifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.roundToInt

/** A text drawn smaller where its longest word is wider than the whole line, instead of going on in the next line as if it were two words. */
@Composable
internal fun WholeText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, textAlign: TextAlign? = null) =
    Text(text, modifier.wholeWords(style.fontSize, LocalNamesOfLine.current), color, style = style, textAlign = textAlign)

/** The same of a text whose parts differ, as a figure and its unit. */
@Composable
internal fun WholeText(text: AnnotatedString, style: TextStyle, color: Color, modifier: Modifier = Modifier) =
    Text(text, modifier.wholeWords(style.fontSize, LocalNamesOfLine.current), color, style = style)

/** Each line of [text] by itself and a little apart from the next, so that one which takes two lines on the screen doesn't run into it. A screen reader has them one by one. */
@Composable
internal fun WholeLines(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    if ('\n' !in text) WholeText(text, style, color, modifier) else Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) { text.lines().forEach { WholeText(it, style, color) } }
}

/**
 * The last resort for a word with no room, once nothing is beside it any more. A text of [size] never gets smaller than at the usual text size, so
 * the name of a file, which has no spaces, still goes on in the next line. In a cell that has others beside it their line is told of that.
 */
private fun Modifier.wholeWords(size: TextUnit, cells: NamesOfLine?): Modifier = layout { text, constraints ->
    val line = constraints.maxWidth
    val longest = if (constraints.hasBoundedWidth) text.minIntrinsicWidth(Constraints.Infinity) else 0
    if (longest <= line) {
        val laid = text.measure(constraints)
        layout(laid.width, laid.height) { laid.placeRelative(0, 0) }
    } else {
        val grown = size.toPx() / (size.value * density)
        if (longest > line * grown) cells?.split = true
        drawnSmaller(text, constraints, longest.coerceAtMost((line * grown).toInt()).coerceAtLeast(line))
    }
}

/**
 * For a row whose parts may go on in the next line, where it stands among other texts and something is beside them all: it needs the room of its widest part.
 * A column asks each of its parts how wide it must be to stay as low as it is with all the room in the world, and to that such a row answers with the width of
 * all its parts together.
 */
internal fun Modifier.mayWrap(): Modifier = then(MayWrap)

private object MayWrap : LayoutModifier {
    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) = measurable.minIntrinsicWidth(Constraints.Infinity)

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val laid = measurable.measure(constraints)
        return layout(laid.width, laid.height) { laid.placeRelative(0, 0) }
    }
}

/** For what asks for a [width] of its own whatever the window has, as Android's calendar does: where there is less it is drawn smaller, with both its sides. */
internal fun Modifier.wholeFrom(width: Dp): Modifier = layout { part, constraints ->
    if (constraints.maxWidth >= width.roundToPx()) {
        val laid = part.measure(constraints)
        layout(laid.width, laid.height) { laid.placeRelative(0, 0) }
    } else {
        drawnSmaller(part, constraints, width.roundToPx())
    }
}

/** [part] laid out as if the line had [room], and then drawn smaller, as wide as the line that there is. */
private fun MeasureScope.drawnSmaller(part: Measurable, constraints: Constraints, room: Int): MeasureResult {
    val line = constraints.maxWidth
    fun wider(side: Int) = if (side == Constraints.Infinity) side else side * room / line.coerceAtLeast(1)
    val laid = part.measure(Constraints(wider(constraints.minWidth), room, wider(constraints.minHeight), wider(constraints.maxHeight)))
    val share = line / room.toFloat()
    return layout((laid.width * share).roundToInt(), ceil(laid.height * share).toInt()) {
        laid.placeWithLayer(0, 0) {
            scaleX = share
            scaleY = share
            transformOrigin = TransformOrigin(0f, 0f)
        }
    }
}

/**
 * [cells] of the same width, up to [most] to a line, and fewer where a word of one of them would be split. If there are [always] to be as many, a word is
 * drawn smaller first, and only one that even so would be split makes them fewer. The words decide, so it is right for any text size and any window. The
 * cells of a line are as tall as the tallest, and what stands under each [nameOfCell] begins at one height. With [stretch], the last line has no empty
 * place: its cells share it. With [whole] it is not each word but all the words of a cell that have to fit in one line.
 */
@Composable
internal fun EvenColumns(
    most: Int, gap: Dp, modifier: Modifier = Modifier, lineGap: Dp = gap, stretch: Boolean = false, always: Boolean = false, whole: Boolean = false,
    cells: @Composable () -> Unit,
) {
    val names = remember { NamesOfLine() }
    Layout({ CompositionLocalProvider(LocalNamesOfLine provides names, cells) }, modifier.fillMaxWidth(), EvenPolicy(most, gap, lineGap, stretch, always, whole, names))
}

/** For what stands over the figure of a cell: the figures of a line stay on one line where one name takes two lines and another one. Elsewhere it changes nothing. */
@Composable
internal fun Modifier.nameOfCell(): Modifier = LocalNamesOfLine.current?.let { then(it.name) } ?: this

/** Null in a window of its own: what a cell opens is in no line. */
internal val LocalNamesOfLine = staticCompositionLocalOf<NamesOfLine?> { null }

/** How tall the names are in the line of cells that is being measured. */
internal class NamesOfLine {
    private var tallest = 0
    private var room = 0

    /** Whether a word of a cell goes on in the next line, though it is drawn as small as it may be. */
    var split = false

    val name = object : LayoutModifier {
        override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int {
            val own = measurable.maxIntrinsicHeight(width)
            tallest = maxOf(tallest, own)
            return maxOf(own, room)
        }

        // Compose measures again whatever was asked for its height, also where the line hands it the same room as before.
        override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
            val laid = measurable.measure(constraints)
            return layout(laid.width, maxOf(laid.height, room)) { laid.placeRelative(0, 0) }
        }
    }

    /** The [height] of a line's cells once their names are as tall as the tallest: they are asked for it again when that is known. */
    fun evened(height: () -> Int): Int {
        tallest = 0
        room = 0
        val own = height()
        room = tallest
        return if (room == 0) own else height()
    }
}

private data class EvenPolicy(
    val most: Int, val gap: Dp, val lineGap: Dp, val stretch: Boolean, val always: Boolean, val whole: Boolean, val names: NamesOfLine,
) : MeasurePolicy {
    private fun List<IntrinsicMeasurable>.longestWord() = maxOfOrNull { it.minIntrinsicWidth(Constraints.Infinity) } ?: 0

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val between = gap.roundToPx()
        val longest = if (always) 0 else if (whole) measurables.maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) } ?: 0 else measurables.longestWord()
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else maxIntrinsicWidth(measurables, Constraints.Infinity)
        fun share(columns: Int) = (width - between * (columns - 1)) / columns
        fun splits(columns: Int): Boolean {
            names.split = false
            measurables.forEach { it.maxIntrinsicHeight(share(columns)) }
            return names.split
        }
        // Three to a line and one alone under them would look like a mistake.
        val columns = (most downTo 2).firstOrNull { share(it) >= longest && (it == 2 || it == most || measurables.size % it != 1) && !(always && splits(it)) } ?: 1
        val lines = measurables.chunked(columns).map { line ->
            val wide = share(if (stretch) line.size else columns)
            val tall = names.evened { line.maxOf { it.maxIntrinsicHeight(wide) } }
            line.map { it.measure(Constraints(minWidth = wide, maxWidth = wide, minHeight = tall)) }
        }
        val heights = lines.map { line -> line.maxOf { it.height } }
        return layout(width, heights.sum() + lineGap.roundToPx() * (lines.size - 1).coerceAtLeast(0)) {
            var y = 0
            lines.forEachIndexed { i, line ->
                line.forEachIndexed { n, cell -> cell.placeRelative(n * (cell.width + between), y) }
                y += heights[i] + lineGap.roundToPx()
            }
        }
    }

    // One to a line they need the least.
    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) = measurables.longestWord()

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int {
        val columns = minOf(most, measurables.size)
        return (measurables.maxOfOrNull { it.maxIntrinsicWidth(height) } ?: 0) * columns + gap.roundToPx() * (columns - 1).coerceAtLeast(0)
    }
}

/**
 * [notes] beside a [figure], one above the other at the end of its line. Where the figure would be split to make room for them they go under it, side by
 * side from the start of the line.
 */
@Composable
internal fun FigureWithNotes(modifier: Modifier = Modifier, figure: @Composable () -> Unit, notes: @Composable () -> Unit) =
    Layout(listOf(figure, notes), modifier.fillMaxWidth()) { (first, rest), constraints ->
        val gap = 12.dp.roundToPx()
        val between = 6.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val big = first.single().measure(loose)
        val small = rest.map { it.measure(loose) }
        val needed = big.width + (small.maxOfOrNull { gap + it.width } ?: 0)
        val room = if (constraints.hasBoundedWidth) constraints.maxWidth else needed
        val beside = needed <= room
        val lines = mutableListOf<List<Placeable>>()
        small.forEach { note ->
            val line = lines.lastOrNull()
            if (!beside && line != null && line.sumOf { it.width + between } + note.width <= room) lines[lines.lastIndex] = line + note else lines += listOf(note)
        }
        val tall = lines.sumOf { line -> line.maxOf { it.height } } + between * (lines.size - 1).coerceAtLeast(0)
        val height = if (beside) maxOf(big.height, tall) else big.height + gap + tall
        layout(room, height) {
            big.placeRelative(0, if (beside) (height - big.height) / 2 else 0)
            var y = if (beside) (height - tall) / 2 else height - tall
            lines.forEach { line ->
                var x = if (beside) room - line.single().width else 0
                line.forEach {
                    it.placeRelative(x, y)
                    x += it.width + between
                }
                y += line.maxOf { it.height } + between
            }
        }
    }

/**
 * What is written under a chart, from its start to its end, each of [labels] whole and at its own place. Where there is no room for all, one in two
 * is left out, and so on. The two ends always show: the last goes under the first if they would touch. A screen reader passes over them: the chart
 * tells the day or the hour with each of its values.
 */
@Composable
internal fun LabelsAlong(labels: List<String>, style: TextStyle, color: Color, modifier: Modifier = Modifier) =
    Layout({ labels.forEach { Text(it, Modifier.forTheEye(), style = style, color = color, maxLines = 1, softWrap = false) } }, modifier.fillMaxWidth()) { all, constraints ->
        // Each with the width it asks for: without one, a card that only asks how tall this is takes every label for endless.
        val texts = all.map { it.measure(Constraints(maxWidth = it.maxIntrinsicWidth(Constraints.Infinity))) }
        val gap = 6.dp.roundToPx()
        val last = texts.lastIndex
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else texts.sumOf { it.width + gap }
        val starts = texts.mapIndexed { i, text ->
            if (i == 0) 0 else (width * i / last.toFloat() - text.width / 2f).roundToInt().coerceIn(0, (width - text.width).coerceAtLeast(0))
        }
        val every = (1..last).firstOrNull { step -> last % step == 0 && (step..last step step).all { starts[it - step] + texts[it - step].width + gap <= starts[it] } }
        val line = texts.maxOfOrNull { it.height } ?: 0
        val under = if (last > 0 && every == null) line else 0
        layout(width, line + under) {
            texts.forEachIndexed { i, text -> if (i % (every ?: last.coerceAtLeast(1)) == 0) text.placeRelative(starts[i], if (i == last) under else 0) }
        }
    }

/** Drawn for the eye alone: what stands beside it, the chart over a scale or the field under its label, says the same to a screen reader. */
internal fun Modifier.forTheEye(): Modifier = semantics { hideFromAccessibility() }

/** For a name and its figure, and whatever else says nothing alone: a screen reader stops once and says all of it. Never one inside another, which would be a stop of its own. */
internal fun Modifier.saidAsOne(): Modifier = semantics(mergeDescendants = true) {}

/** For the value between a − and a +: pressed again and again, they say what it has come to. */
internal fun Modifier.saidWhenChanged(): Modifier = semantics { liveRegion = LiveRegionMode.Polite }

/** What a field asks for, said together with what was typed in it. A contentDescription would be said in the place of that. */
internal fun Modifier.asksFor(what: String): Modifier = semantics { hintText = what }

/** This style drawn at [share] of its size. Android enlarges small letters more than big ones, so a share of the sp would not be the same. */
internal fun TextStyle.drawnAt(share: Float, density: Density): TextStyle = with(density) { copy(fontSize = (fontSize.toPx() * share).toSp()) }
