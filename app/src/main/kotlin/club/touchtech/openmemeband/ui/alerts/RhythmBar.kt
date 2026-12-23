package club.touchtech.openmemeband.ui.alerts

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.VibrationSegment
import club.touchtech.openmemeband.protocol.features.VibrationStrength
import club.touchtech.openmemeband.ui.settings.number
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.uiLocale

/**
 * A rhythm drawn in time: each stretch is as wide as it is long and as tall as it is strong. The whole width
 * is the rhythm's length, or [atLeastMs] when that is longer. It has no words: see [rhythmWords].
 */
@Composable
internal fun RhythmBar(rhythm: List<VibrationSegment>, modifier: Modifier = Modifier, atLeastMs: Int = 0, color: Color = Omb.colors.primary) {
    Canvas(modifier) {
        val total = maxOf(rhythm.sumOf { it.ms }, atLeastMs)
        val corner = CornerRadius(3.dp.toPx())
        var at = 0f
        rhythm.forEach { stretch ->
            val width = size.width * stretch.ms / total
            stretch.strength?.let {
                val height = size.height * share(it)
                drawRoundRect(color, Offset(at, (size.height - height) / 2), Size(maxOf(width, 2.dp.toPx()), height), corner)
            }
            at += width
        }
    }
}

private fun share(strength: VibrationStrength): Float = when (strength) {
    VibrationStrength.STRONG -> 1f
    VibrationStrength.MEDIUM -> 0.6f
    VibrationStrength.LIGHT -> 0.3f
}

@Composable
internal fun strengthName(strength: VibrationStrength): String = stringResource(
    when (strength) {
        VibrationStrength.STRONG -> R.string.vib_strong
        VibrationStrength.MEDIUM -> R.string.vib_medium
        VibrationStrength.LIGHT -> R.string.vib_light
    },
)

/** [ms] in seconds as the language writes them: "0,2" or "0,15". */
@Composable
internal fun seconds(ms: Int): String = number(ms / 1000.0, if (ms % 100 == 0) 1 else 2)

/** What [RhythmBar] shows, for a screen reader. */
@Composable
internal fun rhythmWords(rhythm: List<VibrationSegment>): String {
    val stretches = rhythm.map { stretch ->
        val name = stretch.strength?.let { strengthName(it) } ?: stringResource(R.string.vib_pause)
        stringResource(R.string.vib_stretch, name.lowercase(uiLocale()), seconds(stretch.ms))
    }
    return stringResource(R.string.vib_rhythm, stretches.joinToString(", "))
}
