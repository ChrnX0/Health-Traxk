package club.touchtech.openmemeband.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R

// The look of the day's line: its colours and its letters (Instrument Sans). The other screens take it on later.

/** The colours of the line: each says one thing. Blue is the hours asleep, orange how far above the usual, grey the usual. */
internal class LineInk(
    val line: Color, val nightLine: Color, val nightBand: Color,
    val deep: Color, val rem: Color, val light: Color, val over: Color, val overText: Color,
)

private val DayInk = LineInk(
    Color(0xFF10151F), Color(0xFF1F55E0), Color(0xFFCFDDFD),
    Color(0xFF12348C), Color(0xFF5B8DF6), Color(0xFFB4CBFC), Color(0xFFFF5A1F), Color(0xFFC23E00),
)
private val NightInk = LineInk(
    Color(0xFFF1F4F9), Color(0xFF7FA8FF), Color(0xFF1E3263),
    Color(0xFFD3E0FF), Color(0xFF6A97FA), Color(0xFF2F4F9E), Color(0xFFFF6A2E), Color(0xFFFF8A57),
)

@Composable
internal fun lineInk(): LineInk = if (Omb.colors.surface.luminance() > 0.5f) DayInk else NightInk

@OptIn(ExperimentalTextApi::class)
private val Letters = FontFamily(listOf(400, 500, 600, 700).map { OneWeight(R.font.instrument_sans, FontWeight(it)) })

internal fun words(size: Int, weight: Int = 400, tight: Float = 0f, line: Float = 1.3f) =
    TextStyle(fontFamily = Letters, fontSize = size.sp, fontWeight = FontWeight(weight), letterSpacing = tight.em, lineHeight = line.em)
