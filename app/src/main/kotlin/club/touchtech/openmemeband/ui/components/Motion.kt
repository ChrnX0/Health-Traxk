package club.touchtech.openmemeband.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion

private const val ARRIVE_MS = 220

/**
 * What takes the place of a neighbour, a tab or a day, comes in from the side it lives on: [key] later than the one before comes from the end,
 * earlier from the start. Nothing moves the first time, nor with "less motion".
 */
@Composable
fun <T : Comparable<T>> Modifier.arrives(key: T, by: Dp = 24.dp): Modifier {
    val still = LocalReduceMotion.current
    val from = remember { mutableStateOf(key) }
    val side = remember { mutableIntStateOf(0) }
    val left = remember { Animatable(0f) }
    if (from.value != key) {
        side.intValue = if (key > from.value) 1 else -1
        from.value = key
    }
    LaunchedEffect(key) {
        if (still || side.intValue == 0) return@LaunchedEffect
        left.snapTo(1f)
        left.animateTo(0f, tween(ARRIVE_MS, easing = FastOutSlowInEasing))
    }
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    return graphicsLayer {
        translationX = left.value * side.intValue * by.toPx() * if (mirrored) -1f else 1f
        alpha = 1f - left.value
    }
}

/** Where on the screen the next page is opened from, when what was tapped is what the page is about. */
@Stable
class OpenedFrom {
    var next: Rect? = null
}

val LocalOpenedFrom = compositionLocalOf { OpenedFrom() }

/** Counts the taps on the tab already open, which take its page back to the top. */
@Stable
class ToTop {
    var taps by mutableIntStateOf(0)
}

val LocalToTop = compositionLocalOf { ToTop() }

/** A window from [from] to the whole screen as [shown] goes from 0 to 1: the page grows out of what was tapped and goes back into it. */
class Opening(private val from: Rect, private val shown: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val now = lerp(from, Rect(0f, 0f, size.width, size.height), shown)
        val round = with(density) { 24.dp.toPx() } * (1f - shown)
        return Outline.Rounded(RoundRect(now, CornerRadius(round)))
    }
}
