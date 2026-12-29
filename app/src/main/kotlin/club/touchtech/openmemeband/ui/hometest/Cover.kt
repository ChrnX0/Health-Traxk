package club.touchtech.openmemeband.ui.hometest

import android.content.pm.ActivityInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.ui.theme.Omb

// What the covers have in common that keep the time of a test: all of the screen, with a ring in the middle and under it what to do now.

/** How wide the ring may be in a window of this size: the words under it need their room too. */
internal fun ringIn(width: Dp, height: Dp): Dp = minOf(240.dp, width * 0.7f, height * 0.45f).coerceAtLeast(120.dp)

/** A ring of this [size] that fills with [hue] by the [share] of the time that is over, as a clock goes, around what is [inside]. */
@Composable
internal fun TimeRing(size: Dp, hue: Color, share: () -> Float, inside: @Composable () -> Unit) {
    val track = Omb.colors.surfaceContainer
    Box(
        Modifier.size(size).drawBehind {
            val wide = 12.dp.toPx()
            val from = Offset(wide / 2, wide / 2)
            val round = Size(this.size.width - wide, this.size.height - wide)
            drawArc(track, 0f, 360f, useCenter = false, from, round, style = Stroke(wide))
            val over = share().coerceIn(0f, 1f)
            if (over > 0) drawArc(hue, -90f, 360f * over, useCenter = false, from, round, style = Stroke(wide, cap = StrokeCap.Round))
        },
        contentAlignment = Alignment.Center,
    ) { inside() }
}

/** The middle of a cover, which scrolls only where the window is too low for all of it. */
@Composable
internal fun ColumnScope.CoverMiddle(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    Column(
        Modifier.weight(1f).fillMaxWidth().then(modifier).verticalScroll(scroll, enabled = scroll.maxValue > 0).padding(horizontal = 32.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/** What to do now, in lines of about the same length, with a hyphen in none of them. */
@Composable
internal fun CoverHeadline(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier, style = Omb.text.sheetTitle.copy(lineBreak = LineBreak.Heading, hyphens = Hyphens.None), color = Omb.colors.text, textAlign = TextAlign.Center,
)

/** What there is to add to it. */
@Composable
internal fun CoverNote(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = Omb.text.body, color = Omb.colors.text, textAlign = TextAlign.Center)

/** Whoever moves with the phone tilts it. Turning, the screen would be made anew, and a touch at that moment lost. */
@Composable
internal fun ScreenDoesNotTurn() {
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
}
