package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.RepGoalsStore
import club.touchtech.openmemeband.health.WristQuestionStore
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.protocol.activity.WristQuestions
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.overview.MadeLife
import club.touchtech.openmemeband.ui.theme.LightOmbColors
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.monthFormat
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where the texts of a page stand: those on the page itself begin with the titles of its sections, and the words of a text button with the texts around it.
 * And what lies on a page or a sheet shows there, though both have the colour of what lies on a card.
 */
class PageMarginTest : WholeTexts() {
    /** How many of each kind were looked at: a rule that found none of its kind proves nothing. */
    private val seen = mutableMapOf<String, Int>()

    private fun count(kind: String, more: Int) = seen.merge(kind, more, Int::plus)

    private val SemanticsNode.dp get() = layoutInfo.density.density
    private val SemanticsNode.left get() = boundsInRoot.left / dp

    /** How large its letters are. */
    private val SemanticsNode.letters get() = laid().layoutInput.style.fontSize.value

    private fun SemanticsNode.isCentred() = laid().layoutInput.style.textAlign == TextAlign.Center

    /**
     * From where to where its first line goes. Compose tells the lines of a text as if it filled all the room that it was offered, and one in the
     * middle of that room stands further in than the text itself does when it takes less.
     */
    private fun SemanticsNode.firstLine(): Pair<Float, Float> {
        val laid = laid()
        val left = boundsInRoot.left - if (isCentred()) (laid.multiParagraph.width - size.width) / 2 else 0f
        return left + laid.getLineLeft(0) to left + laid.getLineRight(0)
    }

    /** The title of a section, on one line. */
    private fun SemanticsNode.isTitle() = SemanticsProperties.Heading in config && laid().let { it.layoutInput.style.fontSize == 16.sp && it.lineCount == 1 }

    /** The name and the figure of a cell that has the one over the other. */
    private fun SemanticsNode.named(): Pair<SemanticsNode, SemanticsNode>? = all(this).filter { SemanticsActions.GetTextLayoutResult in it.config }.takeIf { it.size > 1 }?.let { (name, figure) ->
        (name to figure).takeIf { figure.letters > name.letters && figure.boundsInRoot.top >= name.boundsInRoot.bottom - 1 }
    }

    /** Whether one colour lies on the line of [y] from [from] to [to]. */
    private fun Bitmap.plain(from: Float, to: Float, y: Float): Boolean {
        val line = y.toInt().coerceIn(0, height - 1)
        return (from.toInt() + 1 until to.toInt() - 1).all { near(getPixel(it, line), getPixel(from.toInt(), line)) }
    }

    private fun SemanticsNode.isButton() = SemanticsActions.OnClick in config && SemanticsActions.SetText !in config && config.getOrNull(SemanticsProperties.Role) in setOf(null, Role.Button)

    /** What a finger presses with [text] alone, 8 to 16 dp beside its words, and with no ground or outline of its own. */
    private fun Bitmap.buttonOf(text: SemanticsNode): SemanticsNode? = generateSequence(text.parent) { it.parent }.firstOrNull { SemanticsActions.OnClick in it.config }?.takeIf { b ->
        b.isButton() && text.left - b.left in 0f..16f && all(b).count { SemanticsActions.GetTextLayoutResult in it.config } == 1 && plain(b.boundsInRoot.left - 3 * b.dp, text.boundsInRoot.left, b.boundsInRoot.center.y)
    }

    /** The words of [button] when nothing says that it can be pressed: they have the colours of any other text, and nothing is drawn at its edge. Those of a text button have a colour of their own, and the day over Hoje is a title. */
    private fun Bitmap.lost(button: SemanticsNode, onSheet: Boolean = false): SemanticsNode? {
        val texts = all(button).filter { SemanticsActions.GetTextLayoutResult in it.config }
        val plainWords = texts.all { text -> text.laid().layoutInput.style.let { it.color in setOf(LightOmbColors.text, LightOmbColors.textSecondary) && it.fontSize <= 16.sp } }
        val box = button.boundsInRoot
        fun hasArrow() = !plain(texts.maxOf { it.boundsInRoot.right }, box.right, box.center.y)
        // On a page, the title of what opens under it says so with an arrow.
        return texts.firstOrNull()?.takeIf { plainWords && plain(maxOf(0f, box.left - 3 * button.dp), box.left + 3 * button.dp, box.center.y) && (onSheet || !hasArrow()) }
    }

    /** Whether the choice that [option] belongs to has the colour of what it lies on. Seen over an option of its first line that is not chosen. */
    private fun Bitmap.trackless(option: SemanticsNode, all: List<SemanticsNode>): Boolean {
        val box = option.boundsInRoot
        val over = box.top - 7 * option.dp
        if (option.config.getOrNull(SemanticsProperties.Selected) != false || over < 0 || all.any { over in it.boundsInRoot.run { top..bottom } }) return false
        val x = box.center.x.toInt()
        val ground = getPixel(x, over.toInt())
        return (over.toInt() until (box.top + 2 * option.dp).toInt()).all { y -> near(getPixel(x, y), ground) }
    }

    /** Whether [button] lies on the page itself with a ground of its own, and is no card: one is higher. */
    private fun Bitmap.isPill(button: SemanticsNode): Boolean {
        val box = button.boundsInRoot
        val (y, dp) = box.center.y to button.dp
        val ground = getPixel(2, y.toInt().coerceIn(0, height - 1))
        fun isGround(x: Float) = near(getPixel(x.toInt().coerceIn(0, width - 1), y.toInt().coerceIn(0, height - 1)), ground)
        return box.height in 30 * dp..60 * dp && box.width > 60 * dp && isGround(box.left - 3 * dp) && isGround(box.right + 3 * dp) && !isGround(box.left + 4 * dp)
    }

    /**
     * The title of [card] when it is pressed as a whole and nothing at the end of the title's line says so: no arrow, switch or figure. A row has its own in
     * the middle. A picture with its name under it is a button by itself, and a field to pick a date in has its name in small letters and the picture of a calendar.
     */
    private fun Bitmap.mute(card: SemanticsNode): SemanticsNode? {
        val title = all(card).firstOrNull { SemanticsActions.GetTextLayoutResult in it.config }?.takeIf { it.letters > 13 } ?: return null
        val (box, dp) = card.boundsInRoot to card.dp
        val (out, inside) = listOf(-3, 5).map { getPixel((box.left + it * dp).toInt().coerceIn(0, width - 1), box.center.y.toInt().coerceIn(0, height - 1)) }
        if (box.height < 60 * dp || title.isCentred() || !near(out, getPixel(2, 2)) || near(out, inside)) return null
        val line = title.boundsInRoot.top + title.laid().run { getLineTop(0) + getLineBottom(0) } / 2
        // With large text a row is as much higher.
        val middle = if (box.height < 120 * dp * title.laid().layoutInput.density.fontScale) box.center.y else line
        return title.takeIf { (minOf(line, middle).toInt()..maxOf(line, middle).toInt()).all { y -> plain(box.right - 44 * dp, box.right - 14 * dp, y.toFloat()) } }
    }

    /** Whether nothing but the page itself lies on the line of [y]. */
    private fun Bitmap.isBare(y: Int) = (0 until width step 4).all { near(getPixel(it, y), getPixel(2, 2)) }

    /** Whether [y] goes through a card: it has its colour on both sides and in the middle, right after its corners. */
    private fun Bitmap.isCard(y: Int, dp: Float) = y in 0 until height && listOf(32 * dp, width / 2f, width - 32 * dp).all { !near(getPixel(it.toInt(), y), getPixel(2, 2)) }

    /** How far under the title bar, the one with the button [back], the first card of the page begins, in dp. Null where something else stands over it. */
    private fun Bitmap.firstCard(back: SemanticsNode): Float? {
        val bar = (back.boundsInRoot.center.y * 2).toInt()
        val first = (bar until height).firstOrNull { !isBare(it) } ?: return null
        return ((first - bar) / back.dp).takeIf { isCard(first + (2 * back.dp).toInt(), back.dp) }
    }

    /** The places with nothing between two cards of the page, by where they begin and how high they are, in pixels. */
    private fun Bitmap.betweenCards(dp: Float): List<Pair<Int, Int>> {
        val found = mutableListOf<Pair<Int, Int>>()
        var from = -1
        (0 until height).map { isBare(it) }.forEachIndexed { y, empty ->
            if (empty && from < 0) from = y
            if (!empty && from >= 0) {
                if (isCard(from - (2 * dp).toInt(), dp) && isCard(y + (2 * dp).toInt(), dp)) found += from to y - from
                from = -1
            }
        }
        return found
    }

    /** How far before the edge of its card the last thing on the line of [text] ends, in dp, or null where no card lies. The outline of a field is its edge. */
    private fun Bitmap.lastOnLine(text: SemanticsNode): Float? {
        val y = text.boundsInRoot.center.y.toInt().coerceIn(0, height - 1)
        val edge = width - 16 * text.dp
        val ground = getPixel((edge - 2 * text.dp).toInt(), y)
        if (near(ground, getPixel(2, y)) || !near(ground, getPixel((18 * text.dp).toInt(), y))) return null
        return ((edge - 2 * text.dp).toInt() downTo (edge - 20 * text.dp).toInt()).firstOrNull { !near(getPixel(it, y), ground) }?.let { (edge - 1 - it) / text.dp }
    }

    /** How much of nothing lies over and under [words], in dp: up to what comes next on their card, or to its edge. The page may [end] first. A chart or a ring is there also where it is empty. In [columns], in pixels, and else on the whole line. */
    private fun Bitmap.nothingAround(words: SemanticsNode, pictures: List<Rect> = emptyList(), columns: IntRange? = null, end: Int = height): List<Float> {
        val box = words.boundsInRoot
        val ground = getPixel(maxOf(0f, box.left - 3 * words.dp).toInt(), box.center.y.toInt())
        val line = columns ?: ((32 * words.dp).toInt() until width - (32 * words.dp).toInt())
        fun isDrawn(y: Int) = pictures.any { y.toFloat() in it.top..it.bottom && (it.bottom <= box.top || it.top >= box.bottom) } || line.any { !near(getPixel(it, y), ground) }
        fun far(rows: IntProgression) = rows.indexOfFirst(::isDrawn).takeIf { it >= 0 }?.let { it / words.dp }
        return listOfNotNull(far(box.top.toInt() - 1 downTo 0), far(box.bottom.toInt() + 1 until end))
    }

    /**
     * Where a ground hardly differs from what it lies on, so that what stands on it only looks pushed aside: a long straight edge between two colours a
     * few shades apart, each of them plain on its own side.
     */
    private fun Bitmap.faintEdges(dp: Float): List<String> {
        fun apart(one: Int, other: Int) = listOf(0, 8, 16).sumOf { abs((one shr it and 0xFF) - (other shr it and 0xFF)) }
        val last = List(4) { IntArray(width) }
        val found = mutableMapOf<Set<Int>, String>()
        for (y in 0 until height) {
            getPixels(last[y % 4], 0, width, 0, y, width, 1)
            if (y < 3) continue
            val (first, over, under, end) = List(4) { last[(y + 1 + it) % 4] }
            var long = 0
            for (x in 0 until width) {
                long = if (over[x] != under[x] && first[x] == over[x] && under[x] == end[x] && apart(over[x], under[x]) in 3..12) long + 1 else 0
                if (long > 16 * dp) found.getOrPut(setOf(over[x], under[x])) { "%06X on %06X at %.0f, %.0f dp".format(under[x] and 0xFFFFFF, over[x] and 0xFFFFFF, x / dp, y / dp) }
            }
        }
        return found.values.toList()
    }

    private fun astray(where: String): List<String> {
        val page = screen()
        // A field is as large as its box. What is typed in it begins with the field's name, which is a text of its own.
        val texts = parts().filter { SemanticsActions.GetTextLayoutResult in it.config && SemanticsActions.SetText !in it.config && inWindow(it) && it.boundsInRoot.height > 2 }
        val (inButton, others) = texts.partition { page.buttonOf(it) != null }
        // On the bare page, close to its edge.
        val bare = others.filter { it.left in 6f..30f && !it.isCentred() && page.plain(2f, it.boundsInRoot.left, it.boundsInRoot.top + 8 * it.dp) }
        // The first button of its line, and not what stands beside another.
        val starts = inButton.filter { b -> inButton.none { it.left < b.left && abs(it.boundsInRoot.center.y - b.boundsInRoot.center.y) < 8 * b.dp } && b.left < page.width / b.dp / 2 }
        // The box over a button is as good a line as a text: a card may hold nothing else.
        val lines = (others + parts().filter { SemanticsActions.OnClick in it.config && inWindow(it) }).map { it.left }
        // What counts the things under a title, or changes them, stands beside it.
        val uneven = bare.filter { it.isTitle() }.flatMap { title ->
            val line = title.boundsInRoot
            texts.filter { it.left > title.left && it.boundsInRoot.run { top < line.bottom && bottom > line.top } }
                .map { it to (it.boundsInRoot.center.y - line.center.y) / it.dp }.filter { (_, far) -> abs(far) > 1 }
                .map { (other, far) -> "$where: '${words(other)}' stands $far dp lower than the title '${words(title)}'" }
        }
        // A text of several lines is as wide as the room it was given. On the page it ends 20 dp before the edge, in a card 32.
        val long = others.filter { !it.isCentred() && it.laid().lineCount > 1 }
        val over = long.mapNotNull { text ->
            val (right, end) = text.boundsInRoot.right to (page.width - text.boundsInRoot.right) / text.dp
            val least = if (page.plain(right, page.width - 2f, text.boundsInRoot.top + 8 * text.dp)) 20 else 32
            "$where: '${words(text).take(60)}' ends $end dp before the edge, and not $least".takeIf { end < least - 0.5f }
        }
        // A name over its figure, beside another: the names may take one line and two, and the figures still stand on one.
        val cells = parts().filter { it.config.isMergingSemanticsOfDescendants && inWindow(it) }.mapNotNull { cell -> cell.named()?.let { cell.boundsInRoot to it } }
        val steps = cells.flatMap { (box, named) ->
            val figure = named.second
            cells.filter { (other, _) -> abs(other.top - box.top) < 1 && other.left - box.right in 0f..24 * figure.dp }
                .map { (_, next) -> next.second to (next.second.boundsInRoot.top - figure.boundsInRoot.top) / figure.dp }.filter { (_, far) -> abs(far) > 1 }
                .map { (next, far) -> "$where: '${words(next)}' stands $far dp lower than '${words(figure)}' beside it" }
        }
        count("figures", cells.size)
        // Without an icon the name begins where its figure does.
        val low = cells.map { it.second }.filter { (name, figure) -> name.laid().lineCount > 1 && name.left - figure.left in 20f..30f }.mapNotNull { (name) ->
            val far = (page.iconBeside(name).run { (first + last) / 2f } - name.boundsInRoot.top - name.laid().run { getLineTop(0) + getLineBottom(0) } / 2) / name.dp
            count("icons", 1)
            "$where: the icon of '${words(name)}' stands $far dp lower than the first line".takeIf { abs(far) > 3 }
        }
        val hidden = parts().filter { it.isButton() && inWindow(it) }.mapNotNull { page.lost(it) }
        // A day, a week or a month between the arrows to the one before and the one after.
        val arrows = parts().filter { it.isButton() && inWindow(it) && it.boundsInRoot.width < 60 * it.dp }
        val aside = arrows.filter { button -> all(button).any { "anterior" in words(it) } }.mapNotNull { before ->
            fun isAfter(other: SemanticsNode) = other.left > before.left && before.boundsInRoot.center.y in other.boundsInRoot.run { top..bottom }
            val after = arrows.filter(::isAfter).minByOrNull { it.left } ?: return@mapNotNull null
            val name = texts.filter { isAfter(it) && it.left < after.left }.minByOrNull { it.left } ?: return@mapNotNull null
            val (start, end) = name.firstLine()
            val far = ((start - before.boundsInRoot.right) - (after.boundsInRoot.left - end)) / 2 / name.dp
            count("periods", 1)
            "$where: '${words(name)}' stands ${abs(far)} dp aside of the middle of its arrows".takeIf { abs(far) > 2 }
        }
        val (onBar, options) = parts().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab && inWindow(it) }.partition { it.boundsInRoot.bottom > page.height - 100 * it.dp }
        // Under the last card of a tab comes the bar at the bottom.
        val end = (onBar.minOfOrNull { it.boundsInRoot.top - 40 * it.dp } ?: page.height.toFloat()) / texts.first().dp
        // In the 64 dp of the title bar there are no cards: a line that crosses the back button, a letter of the title and a seal looks like one.
        val holes = page.betweenCards(texts.first().dp).map { (y, high) -> y / texts.first().dp to high / texts.first().dp }.filter { (y, high) -> y > 64 && high > 18 && y + high < end }
            .map { (y, high) -> "$where: $high dp of nothing between two cards, at $y dp" }
        val close = others.mapNotNull { text -> page.lastOnLine(text)?.takeIf { it < 15.5f }?.let { "$where: what ends the line of '${words(text).take(40)}' stands $it dp before the edge of its card" } }
        // A field that opens a calendar or a list, its name over what it holds, lies on a card as the rest of a page does.
        val held = parts().filter { it.isButton() && inWindow(it) && it.boundsInRoot.width > page.width / 2 }.mapNotNull { field ->
            all(field).filter { SemanticsActions.GetTextLayoutResult in it.config }.takeIf { it.size == 2 && it[0].letters < it[1].letters && it[1].boundsInRoot.top >= it[0].boundsInRoot.bottom - 1 }?.let { field to it.joinToString(": ", transform = ::words) }
        }
        val hollow = held.filter { (field, _) ->
            val y = field.boundsInRoot.center.y
            val (out, inside) = listOf(-3, 5).map { maxOf(0f, field.boundsInRoot.left + it * field.dp) }
            !page.plain(out, inside, y) && near(page.getPixel(out.toInt(), y.toInt()), page.getPixel(inside.toInt(), y.toInt()))
        }.map { (_, said) -> "$where: the field '$said' has an outline and no card" }
        count("fields", held.size)
        // Its words stand as near to the rest of the card as any text: what the finger needs besides goes on into the gaps. The title of a section stands the farthest off, 27 dp.
        // A row to press is as high as a finger needs it, whatever it says.
        val pictures = parts().filter { inWindow(it) && it.boundsInRoot.height > 40 * it.dp && (SemanticsProperties.ContentDescription in it.config || it.isButton() && it.boundsInRoot.width > page.width / 2) }.map { it.boundsInRoot }
        val apart = inButton.filter { it.boundsInRoot.bottom < end * it.dp }.flatMap { words -> page.nothingAround(words, pictures, end = (end * words.dp).toInt()).filter { it > 28 }.map { "$where: $it dp of nothing over or under the button '${words(words)}'" } }
        val tight = inButton.filter { it.boundsInRoot.bottom < end * it.dp }.flatMap { words ->
            page.nothingAround(words, columns = words.boundsInRoot.run { left.toInt() until right.toInt() }).filter { it < 10 }.map { "$where: only $it dp over or under the button '${words(words)}'" }
        }
        val mute = parts().filter { it.isButton() && inWindow(it) }.mapNotNull { page.mute(it) }.map { "$where: nothing at the end of the card '${words(it)}' says that it opens" }
        // A button with a ground of its own that stands on the page is as wide as the cards over and under it, or two are together. Names to pick from go on in the next line.
        val pills = parts().filter { it.isButton() && inWindow(it) && page.isPill(it) }
        val short = pills.filter { abs(it.left - 16) < 1 }.mapNotNull { first ->
            fun over(other: SemanticsNode) = first.boundsInRoot.run { maxOf(top - other.boundsInRoot.bottom, other.boundsInRoot.top - bottom) } / first.dp
            val line = pills.filter { over(it) < 0 }
            val end = (page.width - line.maxOf { it.boundsInRoot.right }) / first.dp
            "$where: the button '${words(line.last()).ifEmpty { all(line.last()).map(::words).firstOrNull(String::isNotEmpty) }}' ends $end dp before the edge, and the cards 16".takeIf { end > 17 && line.size < 3 && pills.none { over(it) in 0f..16f } }
        }
        // The days over the older Hoje are pictures, each with its dots and told as a sentence.
        // The names of the subjects of Saúde are the title of its page, in the letters of one.
        val trackless = options.filter { o -> !o.config.isClearingSemantics && all(o).none { SemanticsActions.GetTextLayoutResult in it.config && it.letters > 20 } && page.trackless(o, options) }
        val faint = page.faintEdges(texts.first().dp).map { "$where: hardly to be told apart: $it" }
        // The words of a button are few enough for one line at the usual size of text. Under a picture of its own they may take two.
        val torn = texts.filter { it.isCentred() && it.laid().lineCount > 1 }.filter { text ->
            val b = generateSequence(text.parent) { it.parent }.firstOrNull { SemanticsActions.OnClick in it.config }
            b != null && b.isButton() && all(b).count { SemanticsActions.GetTextLayoutResult in it.config } == 1 && abs(b.boundsInRoot.center.y - text.boundsInRoot.center.y) <= text.dp
        }.map { "$where: the button '${words(it)}' takes ${it.laid().lineCount} lines" }
        // The bar says what the page is about, so no card needs to say it again.
        val title = nodes().firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.PaneTitle) }
        val again = texts.filter { it.letters == 16f && words(it) == title }.map { "$where: a card has the title of the page again, '$title'" }
        val first = nodes().firstOrNull { words(it) == "Voltar" && inWindow(it) }?.let { page.firstCard(it) }
        if (first != null) count("first cards", 1)
        val sunk = listOfNotNull(first).filter { abs(it - 4) > 1 }.map { "$where: the first card begins $it dp under the title bar, and those of the other pages 4" }
        count("on the page", bare.size)
        count("text buttons", starts.size)
        count("in several lines", long.size)
        count("wide buttons", pills.count { it.boundsInRoot.width > page.width * 0.9f })
        return bare.filter { it.left != 20f }.map { "$where: '${words(it).take(60)}' at ${it.left}" } +
            starts.filter { b -> !(b.left == 20f && page.plain(2f, b.boundsInRoot.left, b.boundsInRoot.center.y)) && lines.none { abs(it - b.left) < 1 } }.map { "$where: the button '${words(it)}' at ${it.left}" } +
            hidden.map { "$where: nothing says that '${words(it)}' is a button" } + trackless.map { "$where: the choice of '${all(it).map(::words).firstOrNull(String::isNotEmpty)}' has no track" } + short + uneven + over + steps + low + aside + holes + close + hollow + apart + tight + mute + faint + torn + again + sunk
    }

    /** A day with something of everything, and the app open on it. */
    private fun used() {
        aDay()
        lit()
        app.putSession(at(12, 0), "Supino" to "8x60 5x72.5 12", "Supino reto" to "5x80")
        show()
    }

    /** Opens each of [routes] and looks at it. [atLeast] says how many of what there must be on them. */
    private fun lookAt(routes: List<Route>, vararg atLeast: Pair<String, Int>, before: List<String> = emptyList()) {
        val wrong = before + routes.flatMap { route ->
            go(route)
            settle(300)
            astray("$route").also { back() }
        }
        assertEquals("", wrong.joinToString("\n"))
        assertTrue("only $seen", atLeast.all { (kind, least) -> (seen[kind] ?: 0) >= least })
    }

    @Test
    fun `the texts of a page begin where the titles of the sections do, and the words of a text button with the texts around it`() {
        used()
        val tabs = Tab.entries.flatMap { tab ->
            go(tab)
            settle(1000)
            astray("$tab")
        }
        lookAt(
            listOf(
                Route.Sleep(), Route.Sleep(period = Period.WEEK), Route.Sleep(period = Period.MONTH), Route.Records, Route.Discoveries, Route.Explorer, Route.StrengthLog, Route.StrengthExercises, Route.MuscleSets,
                Route.StrengthExercise("Supino"), Route.StrengthExercise("Supino reto"), Route.TrainingCalendar, Route.SportZones, Route.Symptoms, Route.Intake, Route.Labs, Route.Breathing, Route.RibbonField, Route.TrainingWeeks(), Route.TrainingMonths(), Route.Vo2Max, Route.HomeTests, Route.BalanceTest, Route.WalkTest, Route.BalanceTry, Route.WalkRun, Route.ChairTest, Route.ChairTry, Route.StandTest, Route.StandRun, Route.LightMovement(today),
                Route.ActiveMinutes(today), Route.Workout(at(18, 10)), Route.OtherAppMetric("weight"), Route.CpapNight(LocalDate.of(2025, 12, 28)),
            ),
            "on the page" to 20, "text buttons" to 20, "in several lines" to 50, "wide buttons" to 6, "figures" to 40, "icons" to 5, "periods" to 3, "first cards" to 10, before = tabs,
        )
    }

    @Test
    fun `so do those of a measurement of a day`() {
        used()
        lookAt(Metric.entries.map { Route.MetricDetail(it, period = Period.DAY) }, "figures" to 10, "text buttons" to 4, "wide buttons" to 3)
    }

    @Test
    fun `so do those of a measurement of a week or a month`() {
        used()
        lookAt(Metric.entries.flatMap { m -> listOf(Period.WEEK, Period.MONTH).map { Route.MetricDetail(m, period = it) } }, "figures" to 14, "icons" to 5, "wide buttons" to 6)
    }

    /** Nine weeks of everything: a day has too little in it for these to have their charts, what changed and what is recommended. */
    @Test
    fun `so do those of the health as a whole and of its parts`() {
        atHour(14)
        daysOff()
        MadeLife(app.features.health.store).whole()
        show()
        go(Tab.HEALTH)
        assertSees("O que mudou")
        lookAt(HealthArea.entries.map(Route::HealthArea), "figures" to 25, "text buttons" to 10, "in several lines" to 30, "first cards" to 11, before = astray("the tab"))
    }

    /** Hoje as a list, and as it was before the ribbon, can still be chosen. */
    @Test
    fun `so do those of the two other looks of Hoje`() {
        used()
        // Without one of its own the cards of the scale and of the monitor aren't there.
        val reading = PressureReading(today.atTime(7, 10), 121, 78, 62, moved = false, irregular = false, cuffWell = true, wristWell = true)
        app.features.health.store.putOmron(listOf(OmronRecord(0, byteArrayOf(0), reading)), OmronOwner("5f1c09aa", 0), zone)
        fun look(name: String): List<String> {
            go(Tab.TODAY)
            settle(1000)
            return astray(name)
        }
        app.features.update { it.copy(todayList = true) }
        val list = look("Hoje as a list")
        app.features.update { it.copy(todayList = false, todayClassic = true) }
        assertEquals("", (list + look("Hoje as it was")).joinToString("\n"))
        assertSees("Pressão arterial")
        assertTrue("only $seen", seen.getValue("in several lines") > 3)
    }

    @Test
    fun `so do those of Controle and of the settings`() {
        used()
        WristQuestionStore.save(app, WristQuestions.Question("q", "Tomou café depois das 14:00?", 22 * 60))
        lookAt(CONTROL_PAGES, "on the page" to 70, "text buttons" to 12, "in several lines" to 140, "wide buttons" to 12, "fields" to 3, "first cards" to 20)
    }

    /** "Tarefas", and right under it a card "Tarefas". */
    @Test
    fun `so do those of the lists on a band that is away`() {
        used()
        band.disconnect()
        lookAt(listOf(Route.Alarms, Route.Tasks, Route.WorldClocks, Route.FacesApps, Route.SosContacts, Route.QuickReplies, Route.Vibrations, Route.TraxkBand), "first cards" to 4)
    }

    /** From one tab to the next the title jumped up and down: over it stood a line of its own height, the arrows of a day or a round button. */
    @Test
    fun `the titles of the tabs stand at one height, and what is on their line too`() {
        used()
        val titles = Tab.entries.associateWith { tab ->
            go(tab)
            settle(1000)
            val title = parts().filter { SemanticsActions.GetTextLayoutResult in it.config && inWindow(it) && it.letters >= 24 }.minBy { it.boundsInRoot.top }
            val line = title.boundsInRoot
            val beside = parts().filter { it.isButton() && inWindow(it) && it.boundsInRoot.left > line.left && it.boundsInRoot.run { top < line.bottom && bottom > line.top } }
            beside.forEach { assertEquals("$tab: '${all(it).map(::words)}' beside '${words(title)}'", line.center.y / title.dp, it.boundsInRoot.center.y / it.dp, 1f) }
            line.center.y / title.dp
        }
        assertTrue("$titles", titles.values.max() - titles.values.min() < 1)
    }

    /** What the phone or another app writes down has no effect, load or cadence, and an empty line stood in their place. */
    @Test
    fun `a workout without figures of its own leaves no hole in its page`() {
        val start = at(7, 0, today.minusDays(1))
        app.features.health.store.putDone(start, sport = 308, seconds = 3000)
        show()
        go(Route.Workout(start))
        assertSees("Exportar")
        assertEquals("", astray("the workout").joinToString("\n"))
    }

    /** The rest, what the last time was and the marks to beat began 4 dp before the titles of the exercises under them. */
    @Test
    fun `the texts of a strength session begin where its titles do, also while a rest goes on`() {
        aDay()
        app.putSession(at(12, 0, today.minusDays(7)), "Supino" to "12x60 11x60")
        RepGoalsStore.choose(app, "Supino", 10)
        app.putSession(at(22, 15), "Agachamento" to "8x60 8x60")
        show()
        go(Route.StrengthSession(at(22, 15)))
        tap("Supino")
        tap("Quanto descansar")
        listOf("O tempo escolhido vale para Agachamento.", "Da última vez: 12 × 60 kg", "Recorde: ", "Dá para subir a carga: ").forEach { assertSees(it) }
        assertEquals("", astray("the session").joinToString("\n"))
        assertTrue("only $seen", seen.getValue("on the page") > 8)
    }

    /** The rows of "Todas" lay on no card, and the hour of the reminder and what a wrong record can be were just words. */
    @Test
    fun `what can be pressed on a sheet shows it`() {
        aDay()
        show()
        val wrong = mutableListOf<String>()
        var pressed = 0
        fun look(sheet: String) {
            tap(sheet)
            val page = screen()
            val buttons = inFront().filter { it.isButton() }
            pressed += buttons.size
            wrong += buttons.mapNotNull { page.lost(it, onSheet = true) }.map { "$sheet: nothing says that '${words(it)}' is a button" }
        }
        go(Tab.TODAY)
        look("Todas")
        look("Rotina para dormir")
        go(Route.Sleep(today))
        look("Registro errado?")
        tap("Não era sono: ocultar")
        look("Registros ocultos (1)")
        assertEquals("", wrong.joinToString("\n"))
        assertTrue("only $pressed buttons", pressed > 12)
    }

    /** What the band has not told yet is said on a card. In a sheet it lay on nothing, and hung 12 dp further in than the rest. */
    @Test
    fun `a sheet without the band has its card too`() {
        show()
        band.disconnect()
        go(Tab.BAND)
        tap("O que ela mede")
        // Beside its switch, which has the same name.
        find("Lembretes para levantar") { SemanticsActions.OnClick in it.config && SemanticsProperties.ToggleableState !in it.config }.config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
        val page = screen()
        val words = inFront().first { words(it) == "A conexão permite consultar e alterar esta opção" && SemanticsActions.GetTextLayoutResult in it.config }
        val y = words.boundsInRoot.center.y.toInt()
        // The sheet begins its texts and cards at 24 dp.
        assertFalse("the sheet has no card", near(page.getPixel((12 * words.dp).toInt(), y), page.getPixel((30 * words.dp).toInt(), y)))
    }

    /** The arrow of a month stood alone on the page, and that of the week, on its card, on a disc. */
    @Test
    fun `the arrow of what opens has its disc on a page as on a card`() {
        aDay()
        show()
        go(Tab.WORKOUTS)
        val page = screen()
        val month = monthFormat(Locale.forLanguageTag("pt-BR")).format(today).replace('\u00a0', ' ').replaceFirstChar(Char::titlecase)
        listOf("Esta semana" to 16, month to 4).forEach { (title, inside) ->
            val box = inFront().first { SemanticsActions.OnClick in it.config && words(it).startsWith(title) }
            // A disc of 24 dp in the middle of the title's line, or of the title and the line under it.
            val (right, y) = box.boundsInRoot.right - (inside + 12) * box.dp to (if (inside == 4) box else parts().first { words(it) == title && SemanticsActions.GetTextLayoutResult in it.config }).boundsInRoot.center.y
            assertFalse("the arrow of '$title' has no disc", near(page.getPixel(right.toInt(), (y - 10.5f * box.dp).toInt()), page.getPixel(right.toInt(), (y - 13.5f * box.dp).toInt())))
        }
    }

    /** "Escolha a pulseira e adicione a chave" went on to 20 dp before the edge of the screen, in a card where everything else ends at 32. */
    @Test
    fun `with large text, and no band yet, Hoje and its cards have the same margins`() {
        open(height = 3600, fontScale = 1.5f, width = 384)
        settle(800)
        assertEquals("", Tab.entries.flatMap { tab ->
            go(tab)
            settle(600)
            astray("$tab")
        }.joinToString("\n"))
        assertTrue("only $seen", seen.getValue("in several lines") > 10)
    }

    /** "27 dez. 2026 – 2 jan. 2027" takes two lines with large text, and the first of them stood 20 dp aside of the middle. */
    @Test
    fun `the dates of a period that goes on into another year stay in the middle of its arrows`() {
        open(height = 3600, fontScale = 1.5f, width = 384)
        go(Tab.TRENDS)
        tap("Trimestre")
        settle(600)
        // The page beside is drawn too, out of the window, with arrows of its own.
        fun dates() = parts().filter { inWindow(it) }.map(::words).first { "–" in it }
        fun years() = Regex("\\b20\\d\\d\\b").findAll(dates()).count()
        fun before() = parts().first { button -> button.isButton() && inWindow(button) && all(button).any { "anterior" in words(it) } }
        repeat(4) {
            if (years() < 2) before().config[SemanticsActions.OnClick].action?.invoke()
            settle(600)
        }
        assertEquals("the years in '${dates()}'", 2, years())
        assertEquals("", astray(dates()).joinToString("\n"))
        assertTrue("no dates between two arrows", seen.getValue("periods") > 0)
    }
}
