package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.min

/**
 * [count] columns side by side, each piled up from what [pile] gives: shares of the height with their colour, the lowest
 * first. A share of nothing is a stub; no shares leave the place empty. [line] is a dashed one across, at its share of
 * the height. The first column is on the right in a right-to-left layout: a [ChartScrub] around it takes mirrorInRtl.
 */
@Composable
internal fun Columns(count: Int, height: Dp, gap: Dp, description: String, line: Float? = null, pile: (Int) -> List<Pair<Float, Color>>) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dashes = Omb.colors.textSecondary.copy(alpha = 0.7f)
    Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        val wide = (size.width - gap.toPx() * (count - 1)) / count
        repeat(count) { i -> column((if (rtl) count - 1 - i else i) * (wide + gap.toPx()), wide, pile(i)) }
        if (line != null) {
            val y = size.height * (1 - line)
            drawLine(dashes, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        }
    }
}

private fun DrawScope.column(x: Float, wide: Float, pile: List<Pair<Float, Color>>) {
    var foot = size.height
    pile.forEachIndexed { i, (share, color) ->
        val last = i == pile.lastIndex
        val tall = maxOf(share * size.height, 3.dp.toPx())
        // The line between two pieces is the card showing through.
        val head = foot - tall + if (last) 0f else 2.dp.toPx()
        val round = if (last) CornerRadius(min(4.dp.toPx(), wide / 2)) else CornerRadius.Zero
        drawPath(Path().apply { addRoundRect(RoundRect(x, min(head, foot), x + wide, foot, topLeftCornerRadius = round, topRightCornerRadius = round)) }, color)
        foot -= tall
    }
}
